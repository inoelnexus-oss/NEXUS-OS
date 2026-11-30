package me.champdev.weblock;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.LinearInterpolator;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local Game-Style User Profiles (100% offline in SharedPreferences & internal storage, zero Firebase).
 * Features:
 * - Circular portrait frames ("marco redondo") across top bar, TV rail, settings, and slot picker
 * - 19 bundled local 4K Anime, Movie, Series, Game & Original NEXUS portraits (zero internet required)
 * - Online 4K circular portrait gallery (all 11 requested collections) loading strictly one by one even at 100 KB/s
 * - Zero-permission Android Photo Picker integration for selecting custom photos from Gallery
 */
final class Profiles {
    private static final String PREF_LIST = "profiles_v1";
    private static final String PREF_ACTIVE = "active_profile_v1";
    private static final String PREF_PROMPT = "profile_prompt_launch";

    static final String[] AVATAR_ICONS = {
        "🎮", "⚡", "🔥", "🐉", "🌟", "🦊", "👑", "🚀",
        "🤞", "👁", "💥", "🎋", "👹", "🌫", "🕶", "💎", "🧢", "🕷", "⚔"
    };
    static final int[] BUNDLED_RES = {
        R.drawable.img_avatar_anime_hero,
        R.drawable.img_avatar_cyber_girl,
        R.drawable.img_avatar_kitsune,
        R.drawable.img_avatar_scifi_knight,
        R.drawable.img_avatar_shadow_ninja,
        R.drawable.img_avatar_dragon_mage,
        R.drawable.img_avatar_mech_pilot,
        R.drawable.img_avatar_retro_gamer,
        // 11 Featured Character Portraits (indices 8..18)
        R.drawable.img_char_gojo,
        R.drawable.img_char_lelouch,
        R.drawable.img_char_vegeta,
        R.drawable.img_char_nezuko,
        R.drawable.img_char_sukuna,
        R.drawable.img_char_muichiro,
        R.drawable.img_char_tony_montana,
        R.drawable.img_char_thanos,
        R.drawable.img_char_joe_goldberg,
        R.drawable.img_char_miles_morales,
        R.drawable.img_char_vergil
    };
    static final String[] AVATAR_LABELS = {
        "Héroe", "Cyber", "Kitsune", "Knight", "Ninja", "Dragón", "Mecha", "Gamer",
        "Satoru Gojo", "Lelouch", "Vegeta", "Nezuko", "Sukuna", "Muichiro",
        "Tony Montana", "Thanos", "Joe Goldberg", "Miles Morales", "Vergil"
    };
    static final String[] AVATAR_CATS = {
        "NEXUS", "NEXUS", "NEXUS", "NEXUS", "NEXUS", "NEXUS", "NEXUS", "NEXUS",
        "Anime · JJK", "Anime · Geass", "Anime · DBZ", "Anime · KNY", "Anime · JJK", "Anime · KNY",
        "Películas", "Avengers", "Series · You", "Spider-Verse", "Videojuegos"
    };
    static final int[] AVATAR_COLORS = {
        0xFF2979FF, // Gamer Blue
        0xFF06B6D4, // Cyber Cyan
        0xFFEF4444, // Shonen Crimson
        0xFF10B981, // Dragon Emerald
        0xFF8B5CF6, // Star Violet
        0xFFF59E0B, // Kitsune Amber
        0xFFEAB308, // King Gold
        0xFF6366F1, // Pilot Indigo
        0xFF38BDF8, // Gojo Infinity Cyan
        0xFFA855F7, // Lelouch Geass Purple
        0xFF3B82F6, // Vegeta Royal Blue
        0xFFF472B6, // Nezuko Sakura Pink
        0xFFDC2626, // Sukuna Crimson
        0xFF2DD4BF, // Muichiro Mist Teal
        0xFFE2E8F0, // Tony Montana Classic Silver
        0xFF9333EA, // Thanos Titan Violet
        0xFF64748B, // Joe Goldberg Dark Slate
        0xFFEF4444, // Miles Morales Spider Red
        0xFF2563EB  // Vergil Yamato Blue
    };

    static final class Profile {
        String id = "p1";
        String name = "Jugador 1";
        int avatarIndex;
        String photoPath = "";
        int xp;
        int watched;
        boolean kidMode;
        String pinHash = "";
        long createdAt;
        long lastUsedAt;

        boolean hasPin() {
            return pinHash != null && !pinHash.isEmpty();
        }

        boolean verifyPin(String candidate) {
            if (!hasPin()) return true;
            if (candidate == null || candidate.trim().isEmpty()) return false;
            return pinHash.equals(hashPin(id, candidate.trim()));
        }

        void setPin(String rawPin) {
            String c = rawPin == null ? "" : rawPin.trim();
            pinHash = c.isEmpty() ? "" : hashPin(id, c);
        }

        static String hashPin(String salt, String pin) {
            try {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                byte[] d = md.digest(("nexus_pin:" + salt + ":" + pin).getBytes(StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder(d.length * 2);
                for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xff));
                return sb.toString();
            } catch (Exception e) {
                return Integer.toHexString((salt + ":" + pin).hashCode());
            }
        }

        int level() {
            return LevelsRewards.levelForXp(xp);
        }

        int xpInLevel() {
            return LevelsRewards.xpIntoLevel(xp);
        }

        int xpNextLevel() {
            return LevelsRewards.xpNeededForLevel(level());
        }

        String rank() {
            return LevelsRewards.rankName(level());
        }

        String icon() {
            return AVATAR_ICONS[Math.abs(avatarIndex) % AVATAR_ICONS.length];
        }

        int bundledRes() {
            return BUNDLED_RES[Math.abs(avatarIndex) % BUNDLED_RES.length];
        }

        int color() {
            return AVATAR_COLORS[Math.abs(avatarIndex) % AVATAR_COLORS.length];
        }

        int frameColor(boolean isActive) {
            if (!isActive) return color();
            LevelsRewards.FrameDef f = LevelsRewards.equippedFrame();
            return (f == null || "default".equals(f.id) || f.colors.length == 0) ? color() : f.colors[0];
        }

        boolean hasCustomPhoto() {
            return photoPath != null && !photoPath.isEmpty() && new File(photoPath).exists();
        }
    }

    static boolean isKidActive() {
        try { return current().kidMode; } catch (Throwable t) { return false; }
    }

    static boolean isAdultAllowed() {
        return !isKidActive();
    }

    static boolean isSafeQuery(String q) {
        if (!isKidActive() || q == null) return true;
        String low = " " + q.toLowerCase(Locale.ROOT) + " ";
        String[] bad = {" xxx ", " porn", "hentai", "erotic", "nsfw", "18+", "adult ", "ecchi", "fetish", "nude", "sexo", "porno", "onlyfans"};
        for (String b : bad) if (low.contains(b) || low.trim().equals(b.trim())) return false;
        return true;
    }

    static boolean isTitleAllowedForCurrent(Catalog.Title t) {
        if (!isKidActive() || t == null) return true;
        if (t.adult) return false;
        String hay = ((t.name == null ? "" : t.name) + " " + (t.genres == null ? "" : t.genres) + " " + (t.overview == null ? "" : t.overview)).toLowerCase(Locale.ROOT);
        String[] blocked = {"erotica", "erotic", "ecchi", "hentai", "adult", "porn", "xxx", "nc-17", "x-rated", "gore", "slasher", "fetish", "softcore", "hardcore"};
        for (String b : blocked) {
            if (hay.contains(b)) return false;
        }
        return true;
    }

    static boolean isChannelAllowedForCurrent(Iptv.Channel c) {
        if (!isKidActive() || c == null) return true;
        if (c.adult) return false;
        String cat = c.cats != null && c.cats.length > 0 ? String.join(" ", c.cats) : "";
        String hay = ((c.name == null ? "" : c.name) + " " + (c.group == null ? "" : c.group) + " " + cat).toLowerCase(Locale.ROOT);
        String[] blocked = {"adult", "xxx", "porn", "mature", "18+", "erotic", "hentai", "playboy", "brazzers", "sex"};
        for (String b : blocked) if (hay.contains(b)) return false;
        return true;
    }

    private static List<Profile> cache;
    private static String activeId;

    static File avatarDir() {
        File dir = new File(App.app.getFilesDir(), "avatars");
        dir.mkdirs();
        return dir;
    }

    static synchronized List<Profile> list() {
        if (cache != null) return new ArrayList<>(cache);
        List<Profile> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(App.prefs.getString(PREF_LIST, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Profile p = new Profile();
                p.id = o.optString("id", "p" + (i + 1));
                p.name = o.optString("name", "Jugador " + (i + 1));
                p.avatarIndex = o.optInt("avatar", i % AVATAR_ICONS.length);
                p.photoPath = o.optString("photo", "");
                p.xp = o.optInt("xp", 0);
                p.watched = o.optInt("watched", 0);
                p.kidMode = o.optBoolean("kid", false);
                p.pinHash = o.optString("pin", "");
                p.createdAt = o.optLong("created", System.currentTimeMillis());
                p.lastUsedAt = o.optLong("last", p.createdAt);
                out.add(p);
            }
        } catch (Exception ignored) { }

        if (out.isEmpty()) {
            Profile p1 = new Profile();
            p1.id = "p1";
            p1.name = "Jugador 1";
            p1.avatarIndex = 0;
            p1.createdAt = System.currentTimeMillis();
            p1.lastUsedAt = p1.createdAt;
            out.add(p1);
            activeId = p1.id;
            save(out);
            App.prefs.edit().putString(PREF_ACTIVE, p1.id).apply();
        }
        cache = out;
        return new ArrayList<>(out);
    }

    private static synchronized void save(List<Profile> profiles) {
        cache = new ArrayList<>(profiles);
        JSONArray a = new JSONArray();
        for (Profile p : profiles) {
            try {
                a.put(new JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("avatar", p.avatarIndex)
                    .put("photo", p.photoPath == null ? "" : p.photoPath)
                    .put("xp", p.xp)
                    .put("watched", p.watched)
                    .put("kid", p.kidMode)
                    .put("pin", p.pinHash == null ? "" : p.pinHash)
                    .put("created", p.createdAt)
                    .put("last", p.lastUsedAt));
            } catch (JSONException ignored) { }
        }
        App.prefs.edit().putString(PREF_LIST, a.toString()).apply();
    }

    static synchronized Profile current() {
        List<Profile> all = list();
        if (activeId == null) activeId = App.prefs.getString(PREF_ACTIVE, all.get(0).id);
        for (Profile p : all) if (p.id.equals(activeId)) return p;
        Profile first = all.get(0);
        activeId = first.id;
        App.prefs.edit().putString(PREF_ACTIVE, first.id).apply();
        return first;
    }

    /** Returns the profile-isolated SharedPreferences key for save-slot data, migrating legacy data into p1 once. */
    static String key(String base) {
        String pid = current().id;
        String scoped = "p_" + pid + "_" + base;
        if ("p1".equals(pid) && !App.prefs.contains(scoped) && App.prefs.contains(base)) {
            String legacy = App.prefs.getString(base, null);
            if (legacy != null) App.prefs.edit().putString(scoped, legacy).apply();
        }
        return scoped;
    }

    static synchronized void switchTo(String profileId) {
        List<Profile> all = list();
        for (Profile p : all) {
            if (p.id.equals(profileId)) {
                activeId = p.id;
                p.lastUsedAt = System.currentTimeMillis();
                App.prefs.edit().putString(PREF_ACTIVE, p.id).apply();
                save(all);
                return;
            }
        }
    }

    static synchronized void awardXp(int delta, boolean countWatch) {
        List<Profile> all = list();
        String curId = current().id;
        for (Profile p : all) {
            if (p.id.equals(curId)) {
                int oldLv = p.level();
                int multDelta = Math.round(Math.max(0, delta) * LevelsRewards.xpMultiplier(oldLv));
                p.xp += multDelta;
                if (countWatch) {
                    p.watched++;
                    LevelsRewards.recordStat("watched", 1);
                }
                p.lastUsedAt = System.currentTimeMillis();
                save(all);
                int newLv = p.level();
                if (newLv > oldLv) LevelsRewards.onLevelUp(oldLv, newLv);
                return;
            }
        }
    }

    static boolean promptOnLaunch() {
        return App.prefs.getBoolean(PREF_PROMPT, false) || (list().size() > 1 && App.prefs.getBoolean(PREF_PROMPT, true));
    }

    static void setPromptOnLaunch(boolean on) {
        App.prefs.edit().putBoolean(PREF_PROMPT, on).apply();
    }

    static synchronized Profile create(String name, int avatarIndex, String photoPath, boolean kidMode) {
        return create(name, avatarIndex, photoPath, kidMode, "");
    }

    static synchronized Profile create(String name, int avatarIndex, String photoPath, boolean kidMode, String rawPin) {
        List<Profile> all = list();
        Profile p = new Profile();
        p.id = "p" + Long.toString(System.nanoTime(), 36);
        p.name = cleanName(name, "Jugador " + (all.size() + 1));
        p.avatarIndex = Math.abs(avatarIndex) % AVATAR_ICONS.length;
        p.photoPath = photoPath == null ? "" : photoPath;
        p.kidMode = kidMode;
        p.setPin(rawPin);
        p.createdAt = System.currentTimeMillis();
        p.lastUsedAt = p.createdAt;
        all.add(p);
        save(all);
        if (all.size() == 2 && !App.prefs.contains(PREF_PROMPT)) setPromptOnLaunch(true);
        return p;
    }

    static synchronized void update(String id, String name, int avatarIndex, String photoPath, boolean kidMode) {
        update(id, name, avatarIndex, photoPath, kidMode, null);
    }

    static synchronized void update(String id, String name, int avatarIndex, String photoPath, boolean kidMode, String rawPinOrNullToKeep) {
        List<Profile> all = list();
        for (Profile p : all) {
            if (p.id.equals(id)) {
                p.name = cleanName(name, p.name);
                p.avatarIndex = Math.abs(avatarIndex) % AVATAR_ICONS.length;
                if (photoPath != null) {
                    if (!p.photoPath.isEmpty() && !p.photoPath.equals(photoPath)) {
                        new File(p.photoPath).delete();
                    }
                    p.photoPath = photoPath;
                }
                p.kidMode = kidMode;
                if (rawPinOrNullToKeep != null) p.setPin(rawPinOrNullToKeep);
                save(all);
                return;
            }
        }
    }

    static synchronized boolean delete(String id) {
        List<Profile> all = list();
        if (all.size() <= 1) return false;
        for (Profile p : all) {
            if (p.id.equals(id) && p.photoPath != null && !p.photoPath.isEmpty()) {
                new File(p.photoPath).delete();
            }
        }
        all.removeIf(p -> p.id.equals(id));
        if (id.equals(activeId)) {
            activeId = all.get(0).id;
            App.prefs.edit().putString(PREF_ACTIVE, activeId).apply();
        }
        App.prefs.edit()
            .remove("p_" + id + "_history")
            .remove("p_" + id + "_mylist")
            .remove("p_" + id + "_favs")
            .apply();
        WatchHistoryRepository.clearProfileAsync(id);
        save(all);
        return true;
    }

    private static String cleanName(String s, String fallback) {
        String c = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        if (c.length() > 22) c = c.substring(0, 22).trim();
        return c.isEmpty() ? fallback : c;
    }

    private static int savedCount(String profileId, String key) {
        try {
            return new JSONArray(App.prefs.getString("p_" + profileId + "_" + key, "[]")).length();
        } catch (Exception e) {
            return 0;
        }
    }

    // ---- Circular Frame ("Marco Redondo") Avatar Helpers ----

    static ViewOutlineProvider ovalOutline() {
        return new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        };
    }

    static void makeCircular(View v) {
        v.setOutlineProvider(ovalOutline());
        v.setClipToOutline(true);
    }

    /**
     * Circular avatar container with sculpted multi-layer Canvas ornamental frames
     * (crown, dragon wings/horns, cyberpunk HUD brackets, hex circuits, sun flare, prism gyroscope)
     * plus rotating shader highlights. Battery-safe: runs strictly while attached & visible.
     */
    static final class AnimatedAvatarFrame extends FrameLayout {
        final ImageView imageView;
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ornFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ornStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint gemPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path ornPath = new Path();
        private final RectF arcRect = new RectF();
        private final Matrix shaderMatrix = new Matrix();
        private SweepGradient sweepShader;
        private int[] palette = new int[]{0xFF38BDF8, 0xFF2979FF, 0xFF38BDF8};
        private int strokePx;
        private int ringColor;
        private int level = 1;
        private String frameId = "default";
        private float angle = 0f;
        private ValueAnimator animator;
        private int lastW = -1, lastH = -1;

        AnimatedAvatarFrame(Context c, int ringColor, int strokeDp, int level) {
            this(c, ringColor, strokeDp, level, LevelsRewards.equippedFrameId());
        }

        AnimatedAvatarFrame(Context c, int ringColor, int strokeDp, int level, String frameId) {
            super(c);
            setWillNotDraw(false);
            setClipToPadding(false);
            this.ringColor = ringColor;
            this.strokePx = strokeDp > 0 ? Math.max(2, Home.dp(c, strokeDp)) : 0;
            this.level = Math.max(1, level);
            this.frameId = (frameId == null || frameId.isEmpty()) ? "default" : frameId;

            basePaint.setStyle(Paint.Style.FILL);
            basePaint.setColor(Home.CARD);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeCap(Paint.Cap.ROUND);
            glowPaint.setStyle(Paint.Style.STROKE);
            ornFill.setStyle(Paint.Style.FILL);
            ornStroke.setStyle(Paint.Style.STROKE);
            ornStroke.setStrokeJoin(Paint.Join.ROUND);
            ornStroke.setStrokeCap(Paint.Cap.ROUND);
            gemPaint.setStyle(Paint.Style.FILL);

            imageView = new ImageView(c);
            imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            makeCircular(imageView);
            addView(imageView, new FrameLayout.LayoutParams(-1, -1));

            setBorderStyle(strokeDp, ringColor, this.level, this.frameId);
        }

        String getFrameId() {
            return frameId;
        }

        void setBorderStyle(int strokeDp, int ringColor, int level) {
            setBorderStyle(strokeDp, ringColor, level, LevelsRewards.equippedFrameId());
        }

        void setBorderStyle(int strokeDp, int ringColor, int level, String frameId) {
            this.ringColor = ringColor;
            this.strokePx = strokeDp > 0 ? Math.max(2, Home.dp(getContext(), strokeDp)) : 0;
            this.level = Math.max(1, level);
            this.frameId = (frameId == null || frameId.isEmpty()) ? "default" : frameId;
            boolean ornate = !"default".equals(this.frameId);
            int pad = this.strokePx > 0
                ? (this.strokePx + Home.dp(getContext(), ornate ? 5 : 2))
                : 0;
            setPadding(pad, pad, pad, pad);
            this.palette = buildPalette(ringColor, this.level, this.frameId);
            this.sweepShader = null;
            updateAnimationState();
            invalidate();
        }

        private static int[] buildPalette(int ringColor, int lv, String fId) {
            LevelsRewards.FrameDef def = LevelsRewards.findFrame(fId);
            if (!"default".equals(fId) && def.colors != null && def.colors.length >= 2) {
                int[] arr = new int[def.colors.length + 1];
                System.arraycopy(def.colors, 0, arr, 0, def.colors.length);
                arr[arr.length - 1] = def.colors[0];
                return arr;
            }
            int hi = LevelsRewards.blendLight(ringColor, 0.55f);
            int dark = LevelsRewards.blendDark(ringColor, 0.35f);
            if (lv >= 20) {
                return new int[]{0xFF06B6D4, 0xFF8B5CF6, 0xFFEC4899, 0xFFFACC15, 0xFF34D399, 0xFF06B6D4};
            }
            if (lv >= 12) {
                return new int[]{0xFFFACC15, ringColor, 0xFFF97316, hi, 0xFFFACC15};
            }
            if (lv >= 6) {
                return new int[]{ringColor, 0xFFA855F7, hi, dark, ringColor};
            }
            return new int[]{ringColor, hi, dark, ringColor};
        }

        private boolean animationsAllowed() {
            if (strokePx <= 0) return false;
            try {
                float scale = Settings.Global.getFloat(getContext().getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                return scale > 0f;
            } catch (Throwable ignored) {
                return true;
            }
        }

        private void updateAnimationState() {
            boolean shouldRun = isAttachedToWindow()
                && getWindowVisibility() == View.VISIBLE
                && getVisibility() == View.VISIBLE
                && animationsAllowed();
            if (shouldRun) {
                if (animator == null) {
                    long dur = "nexus_prism".equals(frameId) ? 2600L
                        : ("dragon_fire".equals(frameId) || "royal_gold".equals(frameId)) ? 3200L
                        : (level >= 12 ? 3600L : 4600L);
                    animator = ValueAnimator.ofFloat(0f, 360f);
                    animator.setDuration(dur);
                    animator.setRepeatCount(ValueAnimator.INFINITE);
                    animator.setInterpolator(new LinearInterpolator());
                    animator.addUpdateListener(a -> {
                        angle = (float) a.getAnimatedValue();
                        invalidate();
                    });
                    animator.start();
                } else if (!animator.isStarted()) {
                    animator.start();
                }
            } else if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            updateAnimationState();
        }

        @Override protected void onDetachedFromWindow() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            super.onDetachedFromWindow();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            updateAnimationState();
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            updateAnimationState();
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w > 4 && h > 4) {
                float cx = w * 0.5f;
                float cy = h * 0.5f;
                float pad = Math.max(getPaddingLeft(), strokePx * 0.6f);
                float avatarR = Math.max(4f, Math.min(w, h) * 0.5f - pad);
                float ringR = avatarR + Math.max(1.2f, strokePx * 0.45f);

                canvas.drawCircle(cx, cy, avatarR + 0.5f, basePaint);
                super.dispatchDraw(canvas);

                if (strokePx > 0) {
                    if (sweepShader == null || lastW != w || lastH != h) {
                        sweepShader = new SweepGradient(cx, cy, palette, null);
                        lastW = w;
                        lastH = h;
                    }
                    shaderMatrix.setRotate(angle, cx, cy);
                    sweepShader.setLocalMatrix(shaderMatrix);

                    // 1. Soft atmospheric outer aura
                    glowPaint.setShader(sweepShader);
                    glowPaint.setStrokeWidth(strokePx * 2.1f);
                    glowPaint.setAlpha("default".equals(frameId) ? 45 : 95);
                    canvas.drawCircle(cx, cy, ringR, glowPaint);

                    // 2. Sculpted metallic bevel base + primary gradient ring
                    ornStroke.setShader(null);
                    ornStroke.setColor(0xFF0A0F1E);
                    ornStroke.setStrokeWidth(strokePx * 1.45f);
                    canvas.drawCircle(cx, cy, ringR, ornStroke);

                    ringPaint.setShader(sweepShader);
                    ringPaint.setStrokeWidth(strokePx);
                    ringPaint.setAlpha(255);
                    canvas.drawCircle(cx, cy, ringR, ringPaint);

                    // 3. Real bespoke architectural ornament layer per FrameDef
                    drawOrnateArchitecture(canvas, cx, cy, ringR, pad);
                }
            } else {
                super.dispatchDraw(canvas);
            }
        }

        private void drawOrnateArchitecture(Canvas c, float cx, float cy, float r, float pad) {
            float ext = Math.max(2f, pad * 0.82f);
            float pulse = 0.5f + 0.5f * (float) Math.sin(Math.toRadians(angle * 2.0));
            int prim = palette[0];
            int sec = palette.length > 1 ? palette[1] : LevelsRewards.blendLight(prim, 0.5f);
            int hi = LevelsRewards.blendLight(prim, 0.7f);

            switch (frameId) {
                case "neon_blue": {
                    // Cyberpunk HUD brackets, degree ticks & twin lateral fins
                    ornStroke.setColor(0xFF38BDF8);
                    ornStroke.setStrokeWidth(Math.max(1.5f, strokePx * 0.55f));
                    arcRect.set(cx - r - ext * 0.45f, cy - r - ext * 0.45f, cx + r + ext * 0.45f, cy + r + ext * 0.45f);
                    c.drawArc(arcRect, angle - 35f, 70f, false, ornStroke);
                    c.drawArc(arcRect, angle + 145f, 70f, false, ornStroke);
                    ornStroke.setColor(0xAA93C5FD);
                    ornStroke.setStrokeWidth(Math.max(1f, strokePx * 0.35f));
                    for (int i = 0; i < 12; i++) {
                        double a = Math.toRadians(i * 30.0);
                        float r1 = r + ext * 0.16f;
                        float r2 = r + ext * (i % 3 == 0 ? 0.58f : 0.34f);
                        c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                            cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, ornStroke);
                    }
                    // Lateral HUD chevrons
                    for (int dir = -1; dir <= 1; dir += 2) {
                        drawWingBlade(c, cx + dir * (r + ext * 0.1f), cy, dir, ext * 0.9f, ext * 0.55f, 0xFF0284C7, 0xFFE0F2FE);
                    }
                    break;
                }
                case "cyber_green": {
                    // Emerald PCB matrix arcs + 6 diamond crystal nodes
                    ornStroke.setColor(0xFF34D399);
                    ornStroke.setStrokeWidth(Math.max(1.4f, strokePx * 0.5f));
                    arcRect.set(cx - r - ext * 0.42f, cy - r - ext * 0.42f, cx + r + ext * 0.42f, cy + r + ext * 0.42f);
                    c.drawArc(arcRect, -angle, 110f, false, ornStroke);
                    c.drawArc(arcRect, 180f - angle, 110f, false, ornStroke);
                    for (int i = 0; i < 6; i++) {
                        double a = Math.toRadians(i * 60.0 - 90.0);
                        float nx = cx + (float) Math.cos(a) * (r + ext * 0.32f);
                        float ny = cy + (float) Math.sin(a) * (r + ext * 0.32f);
                        drawDiamondGem(c, nx, ny, ext * 0.32f, 0xFF059669, 0xFFA7F3D0);
                    }
                    break;
                }
                case "solar_amber": {
                    // Heliacal golden sunburst rays rotating slowly around rim
                    ornFill.setShader(new LinearGradient(cx, cy - r - ext, cx, cy + r + ext, 0xFFFDE047, 0xFFD97706, Shader.TileMode.CLAMP));
                    for (int i = 0; i < 16; i++) {
                        double a = Math.toRadians(i * 22.5 + angle * 0.25);
                        float len = (i % 2 == 0) ? ext * 0.95f : ext * 0.52f;
                        float spread = 0.10f;
                        float bx1 = cx + (float) Math.cos(a - spread) * (r + 0.5f);
                        float by1 = cy + (float) Math.sin(a - spread) * (r + 0.5f);
                        float bx2 = cx + (float) Math.cos(a + spread) * (r + 0.5f);
                        float by2 = cy + (float) Math.sin(a + spread) * (r + 0.5f);
                        float tipX = cx + (float) Math.cos(a) * (r + len);
                        float tipY = cy + (float) Math.sin(a) * (r + len);
                        ornPath.reset();
                        ornPath.moveTo(bx1, by1);
                        ornPath.lineTo(tipX, tipY);
                        ornPath.lineTo(bx2, by2);
                        ornPath.close();
                        c.drawPath(ornPath, ornFill);
                    }
                    ornFill.setShader(null);
                    drawDiamondGem(c, cx, cy - r - ext * 0.32f, ext * 0.38f, 0xFFF59E0B, 0xFFFEF9C3);
                    break;
                }
                case "ruby_flame": {
                    // Crimson twin swept side-wings + top faceted ruby jewel + rising embers
                    for (int dir = -1; dir <= 1; dir += 2) {
                        drawTwinWing(c, cx + dir * (r * 0.92f), cy, dir, r, ext, 0xFF991B1B, 0xFFF43F5E, 0xFFFDA4AF);
                    }
                    drawDiamondGem(c, cx, cy - r - ext * 0.28f, ext * 0.44f, 0xFFE11D48, 0xFFFFE4E6);
                    drawSparkOrb(c, cx, cy + r + ext * 0.16f, ext * 0.24f, 0xFFFB7185);
                    break;
                }
                case "geass_purple": {
                    // Baroque imperial violet winged crest + Geass sigil filigree arcs
                    for (int dir = -1; dir <= 1; dir += 2) {
                        drawTwinWing(c, cx + dir * (r * 0.9f), cy - r * 0.1f, dir, r, ext, 0xFF581C87, 0xFFC084FC, 0xFFF5D0FE);
                    }
                    ornStroke.setColor(0xFFEC4899);
                    ornStroke.setStrokeWidth(Math.max(1.4f, strokePx * 0.45f));
                    arcRect.set(cx - r - ext * 0.48f, cy - r - ext * 0.48f, cx + r + ext * 0.48f, cy + r + ext * 0.48f);
                    c.drawArc(arcRect, -135f, 90f, false, ornStroke);
                    c.drawArc(arcRect, 45f, 90f, false, ornStroke);
                    drawDiamondGem(c, cx, cy - r - ext * 0.35f, ext * 0.45f, 0xFF9333EA, 0xFFF0ABFC);
                    drawDiamondGem(c, cx, cy + r + ext * 0.28f, ext * 0.30f, 0xFFEC4899, 0xFFFBCFE8);
                    break;
                }
                case "stellar_platinum": {
                    // Double sculpted platinum ring + 4-point faceted sapphire compass stars + orbital stars
                    ornStroke.setColor(0xFFF1F5F9);
                    ornStroke.setStrokeWidth(Math.max(1.2f, strokePx * 0.42f));
                    c.drawCircle(cx, cy, r + ext * 0.35f, ornStroke);
                    drawFourPointStar(c, cx, cy - r - ext * 0.28f, ext * 0.56f, 0xFF38BDF8, 0xFFFFFFFF);
                    drawFourPointStar(c, cx, cy + r + ext * 0.24f, ext * 0.40f, 0xFF38BDF8, 0xFFE2E8F0);
                    drawFourPointStar(c, cx - r - ext * 0.24f, cy, ext * 0.36f, 0xFF94A3B8, 0xFFFFFFFF);
                    drawFourPointStar(c, cx + r + ext * 0.24f, cy, ext * 0.36f, 0xFF94A3B8, 0xFFFFFFFF);
                    float ox = cx + (float) Math.cos(Math.toRadians(angle)) * (r + ext * 0.35f);
                    float oy = cy + (float) Math.sin(Math.toRadians(angle)) * (r + ext * 0.35f);
                    drawSparkOrb(c, ox, oy, ext * 0.22f, 0xFFE0F2FE);
                    break;
                }
                case "royal_gold": {
                    // 24K Sculpted 3-spire Sovereign Crown + bezel filigree studs + bottom laurel trim
                    drawRoyalCrown(c, cx, cy - r - ext * 0.05f, r * 0.56f, ext * 1.02f);
                    ornStroke.setColor(0xFFFEF08A);
                    ornStroke.setStrokeWidth(Math.max(1.2f, strokePx * 0.36f));
                    arcRect.set(cx - r - ext * 0.34f, cy - r - ext * 0.34f, cx + r + ext * 0.34f, cy + r + ext * 0.34f);
                    c.drawArc(arcRect, 25f, 130f, false, ornStroke);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.toRadians(i * 45.0 + 22.5);
                        gemPaint.setColor(0xFFFDE047);
                        c.drawCircle(cx + (float) Math.cos(a) * r, cy + (float) Math.sin(a) * r, Math.max(1.5f, strokePx * 0.35f), gemPaint);
                    }
                    drawDiamondGem(c, cx, cy + r + ext * 0.28f, ext * 0.36f, 0xFFD97706, 0xFFFEF9C3);
                    break;
                }
                case "dragon_fire": {
                    // Curved dragon horns + layered ember flame crest + blazing core ruby
                    drawDragonHorns(c, cx, cy, r, ext);
                    for (int dir = -1; dir <= 1; dir += 2) {
                        drawTwinWing(c, cx + dir * (r * 0.95f), cy + r * 0.08f, dir, r, ext * 0.95f, 0xFF7C2D12, 0xFFF97316, 0xFFFDE047);
                    }
                    drawFourPointStar(c, cx, cy - r - ext * 0.30f, ext * (0.52f + 0.12f * pulse), 0xFFEF4444, 0xFFFEF08A);
                    drawDiamondGem(c, cx, cy + r + ext * 0.25f, ext * 0.38f, 0xFFDC2626, 0xFFFACC15);
                    break;
                }
                case "nexus_prism": {
                    // Celestial Gyroscope double tilted prism rings + 4 aurora diamonds + cosmic crown star
                    ornStroke.setColor(0x9938BDF8);
                    ornStroke.setStrokeWidth(Math.max(1.3f, strokePx * 0.42f));
                    c.save();
                    c.rotate(angle * 0.45f, cx, cy);
                    arcRect.set(cx - r - ext * 0.62f, cy - r * 0.86f, cx + r + ext * 0.62f, cy + r * 0.86f);
                    c.drawOval(arcRect, ornStroke);
                    c.restore();

                    c.save();
                    c.rotate(-angle * 0.45f, cx, cy);
                    ornStroke.setColor(0x99EC4899);
                    c.drawOval(arcRect, ornStroke);
                    c.restore();

                    drawFourPointStar(c, cx, cy - r - ext * 0.34f, ext * (0.64f + 0.10f * pulse), 0xFF06B6D4, 0xFFFFFFFF);
                    drawDiamondGem(c, cx - r - ext * 0.26f, cy, ext * 0.36f, 0xFF8B5CF6, 0xFFE0F2FE);
                    drawDiamondGem(c, cx + r + ext * 0.26f, cy, ext * 0.36f, 0xFFEC4899, 0xFFFCE7F3);
                    drawDiamondGem(c, cx, cy + r + ext * 0.30f, ext * 0.38f, 0xFFFACC15, 0xFFFFFFFF);
                    break;
                }
                default: {
                    // Sculpted classic metallic double bezel with 4 cardinal micro rivets
                    ornStroke.setColor(LevelsRewards.blendLight(ringColor, 0.55f));
                    ornStroke.setStrokeWidth(Math.max(1f, strokePx * 0.28f));
                    c.drawCircle(cx, cy, r + Math.max(1.5f, strokePx * 0.45f), ornStroke);
                    gemPaint.setColor(hi);
                    float rr = Math.max(1.4f, strokePx * 0.34f);
                    c.drawCircle(cx, cy - r, rr, gemPaint);
                    c.drawCircle(cx, cy + r, rr, gemPaint);
                    c.drawCircle(cx - r, cy, rr, gemPaint);
                    c.drawCircle(cx + r, cy, rr, gemPaint);
                    break;
                }
            }
        }

        private void drawWingBlade(Canvas c, float ax, float ay, int dir, float len, float halfH, int darkC, int hiC) {
            ornPath.reset();
            ornPath.moveTo(ax, ay - halfH * 0.45f);
            ornPath.lineTo(ax + dir * len, ay);
            ornPath.lineTo(ax, ay + halfH * 0.45f);
            ornPath.lineTo(ax + dir * (len * 0.25f), ay);
            ornPath.close();
            ornFill.setShader(new LinearGradient(ax, ay, ax + dir * len, ay, darkC, hiC, Shader.TileMode.CLAMP));
            c.drawPath(ornPath, ornFill);
            ornFill.setShader(null);
        }

        private void drawTwinWing(Canvas c, float anchorX, float anchorY, int dir, float r, float ext, int darkC, int midC, int tipC) {
            ornPath.reset();
            ornPath.moveTo(anchorX, anchorY);
            ornPath.quadTo(anchorX + dir * ext * 0.8f, anchorY - r * 0.45f, anchorX + dir * ext * 0.95f, anchorY - r * 0.65f);
            ornPath.quadTo(anchorX + dir * ext * 0.55f, anchorY - r * 0.08f, anchorX + dir * ext * 0.82f, anchorY + r * 0.25f);
            ornPath.quadTo(anchorX + dir * ext * 0.35f, anchorY + r * 0.16f, anchorX, anchorY + r * 0.24f);
            ornPath.close();
            ornFill.setShader(new LinearGradient(anchorX, anchorY + r * 0.2f, anchorX + dir * ext, anchorY - r * 0.6f,
                new int[]{darkC, midC, tipC}, null, Shader.TileMode.CLAMP));
            c.drawPath(ornPath, ornFill);
            ornFill.setShader(null);
            ornStroke.setColor(tipC);
            ornStroke.setStrokeWidth(Math.max(1f, ext * 0.14f));
            c.drawPath(ornPath, ornStroke);
        }

        private void drawRoyalCrown(Canvas c, float cx, float baseY, float halfW, float crownH) {
            ornPath.reset();
            ornPath.moveTo(cx - halfW, baseY + crownH * 0.18f);
            ornPath.lineTo(cx - halfW * 1.1f, baseY - crownH * 0.42f);
            ornPath.lineTo(cx - halfW * 0.46f, baseY - crownH * 0.08f);
            ornPath.lineTo(cx, baseY - crownH * 0.72f);
            ornPath.lineTo(cx + halfW * 0.46f, baseY - crownH * 0.08f);
            ornPath.lineTo(cx + halfW * 1.1f, baseY - crownH * 0.42f);
            ornPath.lineTo(cx + halfW, baseY + crownH * 0.18f);
            ornPath.close();
            ornFill.setShader(new LinearGradient(cx - halfW, baseY, cx + halfW, baseY - crownH * 0.7f,
                new int[]{0xFFB45309, 0xFFFACC15, 0xFFFEF08A, 0xFFD97706}, null, Shader.TileMode.CLAMP));
            c.drawPath(ornPath, ornFill);
            ornFill.setShader(null);
            ornStroke.setColor(0xFFFEF9C3);
            ornStroke.setStrokeWidth(Math.max(1.2f, crownH * 0.11f));
            c.drawPath(ornPath, ornStroke);
            // Crown ruby & sapphire cabochons
            gemPaint.setColor(0xFFDC2626);
            c.drawCircle(cx, baseY - crownH * 0.18f, Math.max(2f, crownH * 0.16f), gemPaint);
            gemPaint.setColor(0xFF38BDF8);
            c.drawCircle(cx - halfW * 0.7f, baseY - crownH * 0.08f, Math.max(1.5f, crownH * 0.11f), gemPaint);
            c.drawCircle(cx + halfW * 0.7f, baseY - crownH * 0.08f, Math.max(1.5f, crownH * 0.11f), gemPaint);
        }

        private void drawDragonHorns(Canvas c, float cx, float cy, float r, float ext) {
            for (int dir = -1; dir <= 1; dir += 2) {
                ornPath.reset();
                float sx = cx + dir * (r * 0.78f);
                float sy = cy - r * 0.52f;
                ornPath.moveTo(sx - dir * ext * 0.15f, sy + ext * 0.25f);
                ornPath.quadTo(sx + dir * ext * 0.85f, sy - ext * 0.25f, sx + dir * ext * 0.45f, sy - ext * 0.92f);
                ornPath.quadTo(sx + dir * ext * 0.35f, sy - ext * 0.25f, sx + dir * ext * 0.12f, sy - ext * 0.08f);
                ornPath.close();
                ornFill.setShader(new LinearGradient(sx, sy, sx + dir * ext * 0.5f, sy - ext * 0.9f, 0xFF450A0A, 0xFFFACC15, Shader.TileMode.CLAMP));
                c.drawPath(ornPath, ornFill);
                ornFill.setShader(null);
                ornStroke.setColor(0xFFFDE047);
                ornStroke.setStrokeWidth(Math.max(1f, ext * 0.12f));
                c.drawPath(ornPath, ornStroke);
            }
        }

        private void drawDiamondGem(Canvas c, float gx, float gy, float rad, int bodyColor, int specColor) {
            ornPath.reset();
            ornPath.moveTo(gx, gy - rad);
            ornPath.lineTo(gx + rad * 0.78f, gy);
            ornPath.lineTo(gx, gy + rad);
            ornPath.lineTo(gx - rad * 0.78f, gy);
            ornPath.close();
            ornFill.setColor(bodyColor);
            c.drawPath(ornPath, ornFill);
            ornStroke.setColor(specColor);
            ornStroke.setStrokeWidth(Math.max(1f, rad * 0.28f));
            c.drawPath(ornPath, ornStroke);
            gemPaint.setColor(specColor);
            c.drawCircle(gx, gy - rad * 0.22f, Math.max(1f, rad * 0.22f), gemPaint);
        }

        private void drawFourPointStar(Canvas c, float sx, float sy, float outerR, int glowColor, int coreColor) {
            float innerR = outerR * 0.28f;
            ornPath.reset();
            for (int i = 0; i < 8; i++) {
                double a = Math.toRadians(i * 45.0 - 90.0);
                float rad = (i % 2 == 0) ? outerR : innerR;
                float px = sx + (float) Math.cos(a) * rad;
                float py = sy + (float) Math.sin(a) * rad;
                if (i == 0) ornPath.moveTo(px, py); else ornPath.lineTo(px, py);
            }
            ornPath.close();
            ornFill.setColor(glowColor);
            c.drawPath(ornPath, ornFill);
            gemPaint.setColor(coreColor);
            c.drawCircle(sx, sy, outerR * 0.26f, gemPaint);
        }

        private void drawSparkOrb(Canvas c, float ox, float oy, float rad, int col) {
            ornFill.setShader(new RadialGradient(ox, oy, rad * 1.4f, 0xFFFFFFFF, LevelsRewards.applyAlpha(col, 0), Shader.TileMode.CLAMP));
            c.drawCircle(ox, oy, rad * 1.4f, ornFill);
            ornFill.setShader(null);
            gemPaint.setColor(col);
            c.drawCircle(ox, oy, rad * 0.55f, gemPaint);
        }
    }

    /** Renders a profile's photo (Gallery, 4K download, or bundled preset) inside an animated ornate circular frame. */
    static FrameLayout circularAvatar(Context c, String customPhotoPath, int bundledResId, int ringColor, int sizeDp, int strokeDp) {
        return circularAvatar(c, customPhotoPath, bundledResId, ringColor, sizeDp, strokeDp, current().level(), LevelsRewards.equippedFrameId());
    }

    static FrameLayout circularAvatar(Context c, String customPhotoPath, int bundledResId, int ringColor, int sizeDp, int strokeDp, int level) {
        return circularAvatar(c, customPhotoPath, bundledResId, ringColor, sizeDp, strokeDp, level, LevelsRewards.equippedFrameId());
    }

    static FrameLayout circularAvatar(Context c, String customPhotoPath, int bundledResId, int ringColor, int sizeDp, int strokeDp, int level, String frameId) {
        int px = Home.dp(c, sizeDp);
        AnimatedAvatarFrame outer = new AnimatedAvatarFrame(c, ringColor, strokeDp, level, frameId);
        bindAvatarImage(outer.imageView, customPhotoPath, bundledResId, Math.max(128, px));
        return outer;
    }

    static void updateCircularAvatar(FrameLayout container, String customPhotoPath, int bundledResId, int ringColor, int strokeDp, int level, int reqPx) {
        updateCircularAvatar(container, customPhotoPath, bundledResId, ringColor, strokeDp, level, reqPx, LevelsRewards.equippedFrameId());
    }

    static void updateCircularAvatar(FrameLayout container, String customPhotoPath, int bundledResId, int ringColor, int strokeDp, int level, int reqPx, String frameId) {
        if (container instanceof AnimatedAvatarFrame) {
            AnimatedAvatarFrame af = (AnimatedAvatarFrame) container;
            af.setBorderStyle(strokeDp, ringColor, level, frameId);
            bindAvatarImage(af.imageView, customPhotoPath, bundledResId, reqPx);
        } else if (container != null && container.getChildCount() > 0 && container.getChildAt(0) instanceof ImageView) {
            bindAvatarImage((ImageView) container.getChildAt(0), customPhotoPath, bundledResId, reqPx);
        }
    }

    static void bindAvatarImage(ImageView img, String customPhotoPath, int bundledResId, int reqPx) {
        if (customPhotoPath != null && !customPhotoPath.isEmpty() && new File(customPhotoPath).exists()) {
            String key = "avfile:" + customPhotoPath + "@" + reqPx;
            img.setTag(key);
            Bitmap hit = Home.images.get(key);
            if (hit != null) {
                img.setImageBitmap(hit);
                return;
            }
            img.setImageResource(bundledResId);
            App.io.execute(() -> {
                Bitmap b = decodeSampledFile(customPhotoPath, reqPx);
                if (b != null) {
                    Home.images.put(key, b);
                    App.main.post(() -> {
                        if (key.equals(img.getTag())) img.setImageBitmap(b);
                    });
                }
            });
        } else {
            img.setTag(null);
            img.setImageResource(bundledResId);
        }
    }

    private static Bitmap decodeSampledFile(String path, int reqPx) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            int s = 1;
            int minSide = Math.min(o.outWidth, o.outHeight);
            while (minSide / (s * 2) >= reqPx) s *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = s;
            return BitmapFactory.decodeFile(path, o);
        } catch (Throwable t) {
            return null;
        }
    }

    static String saveUriToAvatarFile(Context c, Uri uri) {
        if (uri == null) return "";
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) return "";
            File tmp = new File(avatarDir(), "pick_" + System.nanoTime() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
            }
            return normalizeSquareAvatarFile(tmp);
        } catch (Exception e) {
            return "";
        }
    }

    private static String normalizeSquareAvatarFile(File srcTmp) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(srcTmp.getAbsolutePath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) {
                srcTmp.delete();
                return "";
            }
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= 1024) s *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = s;
            Bitmap bmp = BitmapFactory.decodeFile(srcTmp.getAbsolutePath(), o);
            srcTmp.delete();
            if (bmp == null) return "";
            int side = Math.min(bmp.getWidth(), bmp.getHeight());
            int x = (bmp.getWidth() - side) / 2;
            int y = (bmp.getHeight() - side) / 2;
            Bitmap cropped = Bitmap.createBitmap(bmp, x, y, side, side);
            if (cropped != bmp) bmp.recycle();
            if (side > 1080) {
                Bitmap scaled = Bitmap.createScaledBitmap(cropped, 1080, 1080, true);
                cropped.recycle();
                cropped = scaled;
            }
            File out = new File(avatarDir(), "av_" + System.currentTimeMillis() + ".jpg");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                cropped.compress(Bitmap.CompressFormat.JPEG, 94, fos);
            }
            cropped.recycle();
            return out.getAbsolutePath();
        } catch (Throwable t) {
            srcTmp.delete();
            return "";
        }
    }

    // ---- Game Save-Slot Style Profile Picker & Creator Dialogs ----

    static void showPicker(Home a, Runnable onSwitch) {
        if (a == null || a.isFinishing()) return;
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 18), Home.dp(a, 14), Home.dp(a, 18), Home.dp(a, 14));

        TextView sub = new TextView(a);
        sub.setText(App.t(R.string.profiles_subtitle));
        sub.setTextColor(Home.MUTED);
        sub.setTextSize(12);
        sub.setPadding(0, 0, 0, Home.dp(a, 10));
        root.addView(sub);

        ScrollView sc = new ScrollView(a);
        LinearLayout slots = new LinearLayout(a);
        slots.setOrientation(LinearLayout.VERTICAL);
        sc.addView(slots);
        root.addView(sc, new LinearLayout.LayoutParams(-1, Home.dp(a, 340)));

        LinearLayout bottomRow = new LinearLayout(a);
        LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(-1, -2);
        brp.topMargin = Home.dp(a, 12);

        TextView addBtn = new TextView(a);
        addBtn.setText("+  " + App.t(R.string.profiles_create));
        addBtn.setTextColor(0xFFFFFFFF);
        addBtn.setTextSize(12);
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        addBtn.setPadding(Home.dp(a, 10), Home.dp(a, 11), Home.dp(a, 10), Home.dp(a, 11));
        addBtn.setBackground(Home.rounded(Home.ACCENT, Home.dp(a, 12)));
        addBtn.setFocusable(true);
        addBtn.setClickable(true);
        LinearLayout.LayoutParams alp1 = new LinearLayout.LayoutParams(0, -2, 1f);
        alp1.rightMargin = Home.dp(a, 6);
        bottomRow.addView(addBtn, alp1);

        TextView lvlBtn = new TextView(a);
        lvlBtn.setText(App.t(R.string.levels_title));
        lvlBtn.setTextColor(0xFFFFFFFF);
        lvlBtn.setTextSize(12);
        lvlBtn.setGravity(Gravity.CENTER);
        lvlBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        lvlBtn.setPadding(Home.dp(a, 10), Home.dp(a, 11), Home.dp(a, 10), Home.dp(a, 11));
        lvlBtn.setBackground(Home.rounded(Home.CARD_HI, Home.dp(a, 12)));
        lvlBtn.setFocusable(true);
        lvlBtn.setClickable(true);
        AnimUtil.attachPressSpring(addBtn);
        AnimUtil.attachPressSpring(lvlBtn);
        bottomRow.addView(lvlBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(bottomRow, brp);

        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(App.t(R.string.profiles_title))
            .setView(root)
            .setNegativeButton(App.t(R.string.home_close), null)
            .create();

        Runnable[] populate = new Runnable[1];
        populate[0] = () -> {
            slots.removeAllViews();
            List<Profile> all = list();
            String curId = current().id;
            for (Profile p : all) {
                boolean active = p.id.equals(curId);
                slots.addView(slotCard(a, p, active, all.size() > 1,
                    () -> requirePin(a, p, "Entrar a " + p.name, () -> {
                        switchTo(p.id);
                        dlg.dismiss();
                        Toast.makeText(a, App.t(R.string.profiles_switched, p.name, p.level()), Toast.LENGTH_SHORT).show();
                        if (onSwitch != null) onSwitch.run();
                    }),
                    () -> requirePin(a, p, "Editar " + p.name, () -> showEditor(a, p, () -> {
                        populate[0].run();
                        if (onSwitch != null) onSwitch.run();
                    })),
                    () -> requirePin(a, p, "Eliminar " + p.name, () -> new AlertDialog.Builder(a)
                        .setTitle(App.t(R.string.profiles_delete_title, p.name))
                        .setMessage(App.t(R.string.profiles_delete_msg))
                        .setPositiveButton(App.t(R.string.dl_delete), (d2, w2) -> {
                            delete(p.id);
                            populate[0].run();
                            if (onSwitch != null) onSwitch.run();
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show())));
            }
        };
        populate[0].run();

        addBtn.setOnClickListener(v -> showEditor(a, null, () -> {
            populate[0].run();
            if (onSwitch != null) onSwitch.run();
        }));
        lvlBtn.setOnClickListener(v -> LevelsRewards.show(a, () -> {
            populate[0].run();
            if (onSwitch != null) onSwitch.run();
        }));
        dlg.show();
    }

    private static View slotCard(Context c, Profile p, boolean active, boolean canDelete,
                                 Runnable onSelect, Runnable onEdit, Runnable onDelete) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Home.dp(c, 12), Home.dp(c, 10), Home.dp(c, 12), Home.dp(c, 10));
        int fColor = p.frameColor(active);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(active ? Home.CARD_HI : Home.CARD);
        bg.setCornerRadius(Home.dp(c, 14));
        bg.setStroke(Home.dp(c, active ? 2 : 1), active ? fColor : Home.BORDER);
        card.setBackground(bg);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = Home.dp(c, 8);
        card.setLayoutParams(clp);
        card.setFocusable(true);
        card.setClickable(true);
        AnimUtil.attachPressSpring(card);
        card.setOnClickListener(v -> onSelect.run());

        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout avatar = circularAvatar(c, p.photoPath, p.bundledRes(), fColor, 54, active ? 3 : 2, p.level());
        LinearLayout.LayoutParams avp = new LinearLayout.LayoutParams(Home.dp(c, 54), Home.dp(c, 54));
        avp.rightMargin = Home.dp(c, 12);
        top.addView(avatar, avp);

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout titleRow = new LinearLayout(c);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView nameTv = new TextView(c);
        nameTv.setText((p.hasPin() ? "🔒 " : "") + p.name);
        nameTv.setTextColor(Home.TEXT);
        nameTv.setTextSize(15);
        nameTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        nameTv.setSingleLine();
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1));

        titleRow.addView(LevelsRewards.createLevelTagView(c, p.level(), false));
        info.addView(titleRow);

        int hist = savedCount(p.id, "history");
        int mine = savedCount(p.id, "mylist");
        TextView meta = new TextView(c);
        meta.setText((active ? "★ «" + LevelsRewards.equippedTitleText() + "» · " : "")
            + hist + " " + App.t(R.string.profiles_watched_items) + " · " + mine + " " + App.t(R.string.profiles_saved_items)
            + (p.kidMode ? " · Infantil" : "") + (p.hasPin() ? " · PIN" : ""));
        meta.setTextColor(active ? Home.GREEN : Home.MUTED);
        meta.setTextSize(11);
        meta.setSingleLine();
        meta.setEllipsize(TextUtils.TruncateAt.END);
        meta.setPadding(0, Home.dp(c, 2), 0, Home.dp(c, 4));
        info.addView(meta);

        ProgressBar xpBar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        xpBar.setMax(Math.max(1, p.xpNextLevel()));
        xpBar.setProgress(p.xpInLevel());
        xpBar.setProgressTintList(ColorStateList.valueOf(fColor));
        xpBar.setProgressBackgroundTintList(ColorStateList.valueOf(0x26FFFFFF));
        info.addView(xpBar, new LinearLayout.LayoutParams(-1, Home.dp(c, 4)));

        top.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView edit = new TextView(c);
        edit.setText("✏");
        edit.setTextColor(Home.TEXT);
        edit.setTextSize(14);
        edit.setGravity(Gravity.CENTER);
        edit.setPadding(Home.dp(c, 10), Home.dp(c, 6), Home.dp(c, 10), Home.dp(c, 6));
        edit.setBackground(Home.rounded(Home.CARD, Home.dp(c, 10)));
        edit.setFocusable(true);
        edit.setClickable(true);
        edit.setOnClickListener(v -> onEdit.run());
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-2, -2);
        ep.leftMargin = Home.dp(c, 8);
        top.addView(edit, ep);

        if (canDelete) {
            TextView del = new TextView(c);
            del.setText("🗑");
            del.setTextColor(0xFFF87171);
            del.setTextSize(14);
            del.setGravity(Gravity.CENTER);
            del.setPadding(Home.dp(c, 10), Home.dp(c, 6), Home.dp(c, 10), Home.dp(c, 6));
            del.setBackground(Home.rounded(Home.CARD, Home.dp(c, 10)));
            del.setFocusable(true);
            del.setClickable(true);
            del.setOnClickListener(v -> onDelete.run());
            LinearLayout.LayoutParams dpLp = new LinearLayout.LayoutParams(-2, -2);
            dpLp.leftMargin = Home.dp(c, 6);
            top.addView(del, dpLp);
        }

        card.addView(top);
        return card;
    }

    static void showEditor(Home a, Profile existing, Runnable onDone) {
        ScrollView sv = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Home.BG);
        box.setPadding(Home.dp(a, 18), Home.dp(a, 14), Home.dp(a, 18), Home.dp(a, 12));
        sv.addView(box);

        final int[] picked = {existing != null ? Math.abs(existing.avatarIndex) % BUNDLED_RES.length : (8 + (list().size() % 11))};
        final String[] customPhoto = {existing != null ? existing.photoPath : ""};

        // Live Circular Preview ("Marco Redondo")
        FrameLayout previewWrap = new FrameLayout(a);
        final int previewLv = existing != null ? existing.level() : 1;
        FrameLayout previewCircle = circularAvatar(a, customPhoto[0], BUNDLED_RES[picked[0]], AVATAR_COLORS[picked[0]], 88, 3, previewLv);
        FrameLayout.LayoutParams pvp = new FrameLayout.LayoutParams(Home.dp(a, 88), Home.dp(a, 88));
        pvp.gravity = Gravity.CENTER;
        previewWrap.addView(previewCircle, pvp);
        LinearLayout.LayoutParams pwlp = new LinearLayout.LayoutParams(-1, -2);
        pwlp.bottomMargin = Home.dp(a, 12);
        box.addView(previewWrap, pwlp);

        Runnable refreshPreview = () ->
            updateCircularAvatar(previewCircle, customPhoto[0], BUNDLED_RES[picked[0]], AVATAR_COLORS[picked[0]], 3, previewLv, Home.dp(a, 172));

        EditText nameIn = WebActivity.field(a, App.t(R.string.profiles_name_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        nameIn.setTextColor(Home.TEXT);
        nameIn.setHintTextColor(Home.MUTED);
        nameIn.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));
        nameIn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        if (existing != null) nameIn.setText(existing.name);
        box.addView(nameIn);

        // Action Buttons: Gallery Picker (with Crop/Rotate/Zoom Editor) + 4K Portrait Browser
        LinearLayout photoBtns = new LinearLayout(a);
        photoBtns.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, -2);
        pblp.topMargin = Home.dp(a, 10);

        FrameLayout[] tiles = new FrameLayout[BUNDLED_RES.length];
        TextView adjustBtn = actionBtn(a, "✂  " + App.t(R.string.profiles_crop_reedit), Home.CARD_HI, Home.BORDER);
        Runnable paintTiles = () -> {
            boolean custom = customPhoto[0] != null && !customPhoto[0].isEmpty();
            adjustBtn.setVisibility(custom ? View.VISIBLE : View.GONE);
            for (int i = 0; i < tiles.length; i++) {
                if (tiles[i] == null) continue;
                boolean sel = !custom && i == picked[0];
                if (tiles[i] instanceof AnimatedAvatarFrame) {
                    ((AnimatedAvatarFrame) tiles[i]).setBorderStyle(sel ? 3 : 2, sel ? 0xFFFFFFFF : AVATAR_COLORS[i], sel ? Math.max(6, previewLv) : 1);
                }
                tiles[i].setAlpha(sel ? 1f : 0.78f);
            }
        };

        TextView galleryBtn = actionBtn(a, "🖼  " + App.t(R.string.profiles_pick_gallery), Home.CARD_HI, Home.ACCENT_LIGHT);
        galleryBtn.setOnClickListener(v -> a.pickProfilePhoto(AVATAR_COLORS[picked[0]], savedPath -> {
            if (savedPath != null && !savedPath.isEmpty()) {
                customPhoto[0] = savedPath;
                paintTiles.run();
                refreshPreview.run();
                Toast.makeText(a, App.t(R.string.profiles_avatar_saved), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(a, App.t(R.string.profiles_avatar_err), Toast.LENGTH_SHORT).show();
            }
        }));
        photoBtns.addView(galleryBtn);

        LinearLayout.LayoutParams adjp = new LinearLayout.LayoutParams(-1, -2);
        adjp.topMargin = Home.dp(a, 8);
        adjustBtn.setLayoutParams(adjp);
        adjustBtn.setOnClickListener(v -> {
            if (customPhoto[0] == null || customPhoto[0].isEmpty()) return;
            AvatarCropEditor.openFile(a, customPhoto[0], AVATAR_COLORS[picked[0]], editedPath -> {
                if (editedPath != null && !editedPath.isEmpty()) {
                    customPhoto[0] = editedPath;
                    paintTiles.run();
                    refreshPreview.run();
                    Toast.makeText(a, App.t(R.string.profiles_avatar_saved), Toast.LENGTH_SHORT).show();
                }
            });
        });
        photoBtns.addView(adjustBtn);

        TextView search4kBtn = actionBtn(a, "✨  " + App.t(R.string.profiles_search_4k), Home.ACCENT, 0);
        LinearLayout.LayoutParams s4p = new LinearLayout.LayoutParams(-1, -2);
        s4p.topMargin = Home.dp(a, 8);
        search4kBtn.setLayoutParams(s4p);
        search4kBtn.setOnClickListener(v -> show4kAvatarGallery(a, picked[0], selIdx -> {
            picked[0] = selIdx;
            customPhoto[0] = "";
            paintTiles.run();
            refreshPreview.run();
            Toast.makeText(a, App.t(R.string.profiles_avatar_saved), Toast.LENGTH_SHORT).show();
        }, onlineSavedPath -> {
            if (onlineSavedPath != null && !onlineSavedPath.isEmpty()) {
                customPhoto[0] = onlineSavedPath;
                paintTiles.run();
                refreshPreview.run();
                Toast.makeText(a, App.t(R.string.profiles_avatar_saved), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(a, App.t(R.string.profiles_avatar_err), Toast.LENGTH_SHORT).show();
            }
        }));
        photoBtns.addView(search4kBtn);
        box.addView(photoBtns, pblp);

        TextView vipLabel = new TextView(a);
        vipLabel.setText("⭐  " + App.t(R.string.profiles_vip_collection));
        vipLabel.setTextColor(Home.ACCENT_LIGHT);
        vipLabel.setTextSize(12);
        vipLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        vipLabel.setPadding(0, Home.dp(a, 14), 0, Home.dp(a, 6));
        box.addView(vipLabel);

        // 11 Requested Character Portraits (indices 8..18) in a 3-column circular grid with Name & Category
        LinearLayout vipGrid = new LinearLayout(a);
        vipGrid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout vipRow = null;
        for (int idx = 8; idx < BUNDLED_RES.length; idx++) {
            int pos = idx - 8;
            if (pos % 3 == 0) {
                vipRow = new LinearLayout(a);
                vipRow.setGravity(Gravity.CENTER_HORIZONTAL);
                vipGrid.addView(vipRow);
            }
            final int selIdx = idx;
            LinearLayout cell = new LinearLayout(a);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(Home.dp(a, 3), Home.dp(a, 4), Home.dp(a, 3), Home.dp(a, 8));
            cell.setFocusable(true);
            cell.setClickable(true);

            FrameLayout tile = circularAvatar(a, "", BUNDLED_RES[idx], AVATAR_COLORS[idx], 62, 2);
            tiles[idx] = tile;
            cell.addView(tile, new LinearLayout.LayoutParams(Home.dp(a, 62), Home.dp(a, 62)));

            TextView nm = new TextView(a);
            nm.setText(AVATAR_LABELS[idx]);
            nm.setTextColor(Home.TEXT);
            nm.setTextSize(11);
            nm.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            nm.setGravity(Gravity.CENTER);
            nm.setSingleLine();
            nm.setEllipsize(TextUtils.TruncateAt.END);
            nm.setPadding(0, Home.dp(a, 3), 0, 0);
            cell.addView(nm);

            TextView cat = new TextView(a);
            cat.setText(AVATAR_CATS[idx]);
            cat.setTextColor(Home.MUTED);
            cat.setTextSize(9);
            cat.setGravity(Gravity.CENTER);
            cat.setSingleLine();
            cat.setEllipsize(TextUtils.TruncateAt.END);
            cell.addView(cat);

            cell.setOnClickListener(v -> {
                picked[0] = selIdx;
                customPhoto[0] = "";
                paintTiles.run();
                refreshPreview.run();
            });
            vipRow.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        if ((BUNDLED_RES.length - 8) % 3 != 0 && vipRow != null) {
            int rem = 3 - ((BUNDLED_RES.length - 8) % 3);
            for (int k = 0; k < rem; k++) vipRow.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
        }
        box.addView(vipGrid);

        TextView avLabel = new TextView(a);
        avLabel.setText(App.t(R.string.profiles_classic_avatars));
        avLabel.setTextColor(Home.MUTED);
        avLabel.setTextSize(12);
        avLabel.setPadding(0, Home.dp(a, 10), 0, Home.dp(a, 6));
        box.addView(avLabel);

        LinearLayout grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int row = 0; row < 2; row++) {
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER);
            for (int c = 0; c < 4; c++) {
                int idx = row * 4 + c;
                FrameLayout tile = circularAvatar(a, "", BUNDLED_RES[idx], AVATAR_COLORS[idx], 56, 2);
                tile.setFocusable(true);
                tile.setClickable(true);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(Home.dp(a, 56), Home.dp(a, 56));
                tlp.setMargins(Home.dp(a, 5), Home.dp(a, 5), Home.dp(a, 5), Home.dp(a, 5));
                tile.setOnClickListener(v -> {
                    picked[0] = idx;
                    customPhoto[0] = "";
                    paintTiles.run();
                    refreshPreview.run();
                });
                tiles[idx] = tile;
                r.addView(tile, tlp);
            }
            grid.addView(r);
        }
        paintTiles.run();
        box.addView(grid);

        CheckBox kid = new CheckBox(a);
        kid.setText(App.t(R.string.profiles_kid_mode));
        kid.setTextColor(Home.TEXT);
        kid.setChecked(existing != null && existing.kidMode);
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(-1, -2);
        klp.topMargin = Home.dp(a, 8);
        box.addView(kid, klp);

        TextView pinLbl = new TextView(a);
        pinLbl.setText(existing != null && existing.hasPin()
            ? "🔒 PIN actual activo (escribe un nuevo PIN de 4-8 dígitos o deja vacío para mantener)"
            : "🔒 PIN de Seguridad opcional (4-8 dígitos para entrar y editar)");
        pinLbl.setTextColor(Home.MUTED);
        pinLbl.setTextSize(11.5f);
        pinLbl.setPadding(0, Home.dp(a, 8), 0, Home.dp(a, 4));
        box.addView(pinLbl);

        EditText pinIn = WebActivity.field(a, "PIN numérico (4-8 dígitos)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pinIn.setTextColor(Home.TEXT);
        pinIn.setHintTextColor(Home.MUTED);
        pinIn.setBackground(Home.roundedCard(Home.CARD, Home.BORDER, Home.dp(a, 10)));
        pinIn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        box.addView(pinIn);

        final boolean[] clearPin = {false};
        if (existing != null && existing.hasPin()) {
            TextView remPin = actionBtn(a, "🔓 Quitar PIN de este perfil", Home.CARD_HI, 0xFFF87171);
            remPin.setOnClickListener(v -> {
                clearPin[0] = true;
                pinIn.setText("");
                pinLbl.setText("🔓 El PIN se eliminará al guardar.");
                remPin.setEnabled(false);
                remPin.setAlpha(0.5f);
            });
            LinearLayout.LayoutParams rplp = new LinearLayout.LayoutParams(-1, -2);
            rplp.topMargin = Home.dp(a, 6);
            box.addView(remPin, rplp);
        }

        new AlertDialog.Builder(a)
            .setTitle(existing == null ? App.t(R.string.profiles_create) : App.t(R.string.profiles_edit))
            .setView(sv)
            .setPositiveButton(App.t(R.string.home_save), (d, w) -> {
                String nm = nameIn.getText().toString().trim();
                String newPin = pinIn.getText().toString().trim();
                if (!newPin.isEmpty() && (newPin.length() < 4 || newPin.length() > 8)) {
                    Toast.makeText(a, "El PIN debe tener entre 4 y 8 dígitos", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (existing == null) {
                    Profile created = create(nm, picked[0], customPhoto[0], kid.isChecked(), newPin);
                    switchTo(created.id);
                    Toast.makeText(a, App.t(R.string.profiles_created_ok, created.name), Toast.LENGTH_SHORT).show();
                } else {
                    String pinAction = clearPin[0] ? "" : (newPin.isEmpty() ? null : newPin);
                    update(existing.id, nm, picked[0], customPhoto[0], kid.isChecked(), pinAction);
                }
                if (onDone != null) onDone.run();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    static void requirePin(Activity a, Profile p, Runnable onUnlocked) {
        requirePin(a, p, "Desbloquear perfil", onUnlocked);
    }

    static void requirePin(Activity a, Profile p, String actionTitle, Runnable onUnlocked) {
        if (p == null || !p.hasPin()) {
            if (onUnlocked != null) onUnlocked.run();
            return;
        }
        if (a == null || a.isFinishing()) return;
        EditText input = new EditText(a);
        input.setHint("PIN de 4-8 dígitos");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setGravity(Gravity.CENTER);
        input.setTextSize(20);
        new AlertDialog.Builder(a)
            .setTitle("🔒 " + actionTitle)
            .setMessage("Ingresa el PIN de seguridad del perfil «" + p.name + "».")
            .setView(WebActivity.box(a, input))
            .setPositiveButton("Desbloquear", (d, w) -> {
                if (p.verifyPin(input.getText().toString())) {
                    if (onUnlocked != null) onUnlocked.run();
                } else {
                    Toast.makeText(a, "❌ PIN incorrecto", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private static TextView actionBtn(Context c, String label, int fillColor, int strokeColor) {
        TextView btn = new TextView(c);
        btn.setText(label);
        btn.setTextColor(0xFFFFFFFF);
        btn.setTextSize(13);
        btn.setGravity(Gravity.CENTER);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btn.setPadding(Home.dp(c, 12), Home.dp(c, 10), Home.dp(c, 12), Home.dp(c, 10));
        GradientDrawable g = Home.rounded(fillColor, Home.dp(c, 12));
        if (strokeColor != 0) g.setStroke(Math.max(1, Home.dp(c, 1)), strokeColor);
        btn.setBackground(g);
        btn.setFocusable(true);
        btn.setClickable(true);
        return btn;
    }

    // ---- Local & Online 4K Circular Avatar Gallery (with strict one-by-one progressive loading) ----

    private static boolean isAnimeLocalAvatar(int idx) {
        // Indices 0..7: NEXUS anime/gamer originals; 8..13: Gojo, Lelouch, Vegeta, Nezuko, Sukuna, Muichiro
        return idx <= 13;
    }

    private static final class OnlineAvatarItem {
        final String label, category, thumbUrl, fullUrl;
        final int ringColor;
        OnlineAvatarItem(String label, String category, String thumbUrl, String fullUrl, int ringColor) {
            this.label = label;
            this.category = category;
            this.thumbUrl = thumbUrl;
            this.fullUrl = fullUrl;
            this.ringColor = ringColor;
        }
    }

    private static final String[][] ONLINE_PRESETS = {
        {"all", "✨ Todos (11)", "", "", ""},
        {"gojo", "🤞 Satoru Gojo", "Satoru Gojo", "Satoru Gojou", "gojou_satoru"},
        {"lelouch", "👁 Lelouch", "Lelouch Lamperouge", "Lelouch Lamperouge", "lelouch_lamperouge"},
        {"vegeta", "💥 Vegeta", "Vegeta Dragon Ball", "Vegeta", "vegeta"},
        {"nezuko", "🎋 Nezuko", "Nezuko Kamado", "Nezuko Kamado", "kamado_nezuko"},
        {"sukuna", "👹 Sukuna", "Ryomen Sukuna", "Sukuna", "ryomen_sukuna"},
        {"muichiro", "🌫 Muichiro", "Muichiro Tokito", "Muichirou Tokitou", "tokitou_muichirou"},
        {"tony", "🕶 Tony Montana", "Scarface Tony Montana", "", ""},
        {"thanos", "💎 Thanos", "Thanos Avengers Endgame", "", ""},
        {"joe", "🧢 Joe Goldberg", "Joe Goldberg You", "", ""},
        {"miles", "🕷 Miles Morales", "Miles Morales Spider-Verse", "", "miles_morales"},
        {"vergil", "⚔ Vergil DMC5", "Vergil Devil May Cry", "", "vergil_(devil_may_cry)"}
    };

    private static final java.util.concurrent.ConcurrentHashMap<String, List<OnlineAvatarItem>> ONLINE_CACHE =
        new java.util.concurrent.ConcurrentHashMap<>();

    private static void show4kAvatarGallery(Home host, int currentIdx,
                                            java.util.function.Consumer<Integer> onPickedLocal,
                                            java.util.function.Consumer<String> onPickedOnlineFile) {
        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(host, 16), Home.dp(host, 12), Home.dp(host, 16), Home.dp(host, 12));

        // Top Source Switch: Local 4K vs Online 4K
        final boolean[] onlineSource = {false};
        LinearLayout sourceRow = new LinearLayout(host);
        TextView srcLocal = new TextView(host), srcOnline = new TextView(host);
        for (TextView sb : new TextView[]{srcLocal, srcOnline}) {
            sb.setTextSize(12);
            sb.setGravity(Gravity.CENTER);
            sb.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            sb.setPadding(Home.dp(host, 10), Home.dp(host, 8), Home.dp(host, 10), Home.dp(host, 8));
            sb.setFocusable(true);
            sb.setClickable(true);
        }
        srcLocal.setText("📱  " + App.t(R.string.profiles_tab_local));
        srcOnline.setText("🌐  " + App.t(R.string.profiles_tab_online));
        LinearLayout.LayoutParams slp1 = new LinearLayout.LayoutParams(0, -2, 1f);
        slp1.rightMargin = Home.dp(host, 6);
        sourceRow.addView(srcLocal, slp1);
        sourceRow.addView(srcOnline, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams srWrap = new LinearLayout.LayoutParams(-1, -2);
        srWrap.bottomMargin = Home.dp(host, 10);
        root.addView(sourceRow, srWrap);

        // Local Category Tabs: All / Anime & Heroes / Movies, Series & Games
        final String[] mode = {"all"};
        LinearLayout localTabs = new LinearLayout(host);
        localTabs.setGravity(Gravity.CENTER_VERTICAL);
        TextView tabAll = new TextView(host), tabAnime = new TextView(host), tabFamous = new TextView(host);
        Runnable paintLocalTabs = () -> {
            boolean isAll = "all".equals(mode[0]);
            boolean isAn = "anime".equals(mode[0]);
            boolean isFm = "famous".equals(mode[0]);
            tabAll.setBackground(Home.rounded(isAll ? Home.ACCENT : Home.CARD, Home.dp(host, 18)));
            tabAll.setTextColor(isAll ? 0xFFFFFFFF : Home.MUTED);
            tabAnime.setBackground(Home.rounded(isAn ? Home.ACCENT : Home.CARD, Home.dp(host, 18)));
            tabAnime.setTextColor(isAn ? 0xFFFFFFFF : Home.MUTED);
            tabFamous.setBackground(Home.rounded(isFm ? Home.ACCENT : Home.CARD, Home.dp(host, 18)));
            tabFamous.setTextColor(isFm ? 0xFFFFFFFF : Home.MUTED);
        };
        for (TextView tb : new TextView[]{tabAll, tabAnime, tabFamous}) {
            tb.setTextSize(11);
            tb.setGravity(Gravity.CENTER);
            tb.setSingleLine();
            tb.setEllipsize(TextUtils.TruncateAt.END);
            tb.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tb.setPadding(Home.dp(host, 8), Home.dp(host, 7), Home.dp(host, 8), Home.dp(host, 7));
            tb.setFocusable(true);
            tb.setClickable(true);
        }
        tabAll.setText("✨ " + App.t(R.string.profiles_tab_all));
        tabAnime.setText("🎌 " + App.t(R.string.profiles_tab_anime));
        tabFamous.setText("🎬 " + App.t(R.string.profiles_tab_famous));
        LinearLayout.LayoutParams tlp1 = new LinearLayout.LayoutParams(0, -2, 0.8f);
        tlp1.rightMargin = Home.dp(host, 5);
        LinearLayout.LayoutParams tlp2 = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp2.rightMargin = Home.dp(host, 5);
        localTabs.addView(tabAll, tlp1);
        localTabs.addView(tabAnime, tlp2);
        localTabs.addView(tabFamous, new LinearLayout.LayoutParams(0, -2, 1.15f));
        paintLocalTabs.run();
        root.addView(localTabs);

        // Online 11-character Preset Chips
        final String[] onlinePreset = {"all"};
        final int[] onlinePage = {1};
        android.widget.HorizontalScrollView onlineChipsScroll = new android.widget.HorizontalScrollView(host);
        onlineChipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout onlineChips = new LinearLayout(host);
        onlineChipsScroll.addView(onlineChips);
        onlineChipsScroll.setVisibility(View.GONE);
        root.addView(onlineChipsScroll);

        // Search input + optional Online search trigger button
        LinearLayout searchRow = new LinearLayout(host);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText qIn = WebActivity.field(host, App.t(R.string.profiles_search_4k_hint), InputType.TYPE_CLASS_TEXT);
        qIn.setTextColor(Home.TEXT);
        qIn.setHintTextColor(Home.MUTED);
        qIn.setBackground(Home.rounded(Home.CARD, Home.dp(host, 10)));
        qIn.setPadding(Home.dp(host, 12), Home.dp(host, 9), Home.dp(host, 12), Home.dp(host, 9));
        TextView onlineGoBtn = actionBtn(host, "Buscar 4K", Home.ACCENT, 0);
        onlineGoBtn.setPadding(Home.dp(host, 12), Home.dp(host, 9), Home.dp(host, 12), Home.dp(host, 9));
        onlineGoBtn.setVisibility(View.GONE);
        searchRow.addView(qIn, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams oglp = new LinearLayout.LayoutParams(-2, -2);
        oglp.leftMargin = Home.dp(host, 6);
        searchRow.addView(onlineGoBtn, oglp);

        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(-1, -2);
        qlp.topMargin = Home.dp(host, 8);
        qlp.bottomMargin = Home.dp(host, 8);
        root.addView(searchRow, qlp);

        TextView status = new TextView(host);
        status.setTextColor(Home.MUTED);
        status.setTextSize(12);
        status.setPadding(0, 0, 0, Home.dp(host, 8));
        root.addView(status);

        ScrollView sc = new ScrollView(host);
        LinearLayout grid = new LinearLayout(host);
        grid.setOrientation(LinearLayout.VERTICAL);
        sc.addView(grid);
        root.addView(sc, new LinearLayout.LayoutParams(-1, Home.dp(host, 340)));

        AlertDialog dlg = new AlertDialog.Builder(host)
            .setTitle("🖼  " + App.t(R.string.profiles_search_4k))
            .setView(root)
            .setNegativeButton(App.t(R.string.home_close), null)
            .create();

        final int[] loadGen = {0};
        final ExecutorService oneByOnePool = Executors.newSingleThreadExecutor();
        dlg.setOnDismissListener(d -> {
            loadGen[0]++;
            oneByOnePool.shutdownNow();
        });

        Runnable renderLocal = () -> {
            String q = qIn.getText().toString().trim().toLowerCase(Locale.ROOT);
            String m = mode[0];
            List<Integer> matched = new ArrayList<>();
            // Put the 11 iconic character portraits (8..18) first, then the 8 original NEXUS heroes (0..7)
            for (int pass = 0; pass < 2; pass++) {
                int start = pass == 0 ? 8 : 0;
                int end = pass == 0 ? BUNDLED_RES.length : 8;
                for (int i = start; i < end; i++) {
                    if ("anime".equals(m) && !isAnimeLocalAvatar(i)) continue;
                    if ("famous".equals(m) && isAnimeLocalAvatar(i)) continue;
                    String hay = (AVATAR_LABELS[i] + " " + AVATAR_CATS[i]).toLowerCase(Locale.ROOT);
                    if (!q.isEmpty() && !hay.contains(q)) continue;
                    matched.add(i);
                }
            }
            grid.removeAllViews();
            if (matched.isEmpty()) {
                status.setVisibility(View.VISIBLE);
                status.setText(App.t(R.string.profiles_no_avatars));
                return;
            }
            status.setVisibility(View.VISIBLE);
            status.setText(matched.size() + " avatares locales 4K disponibles al instante");
            LinearLayout curRow = null;
            for (int i = 0; i < matched.size(); i++) {
                if (i % 3 == 0) {
                    curRow = new LinearLayout(host);
                    curRow.setGravity(Gravity.CENTER_HORIZONTAL);
                    grid.addView(curRow);
                }
                final int avIdx = matched.get(i);
                boolean selected = avIdx == currentIdx;
                LinearLayout cell = new LinearLayout(host);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(Home.dp(host, 4), Home.dp(host, 6), Home.dp(host, 4), Home.dp(host, 8));
                cell.setFocusable(true);
                cell.setClickable(true);

                FrameLayout circle = circularAvatar(host, "", BUNDLED_RES[avIdx], selected ? 0xFFFFFFFF : AVATAR_COLORS[avIdx], 76, selected ? 3 : 2);
                cell.addView(circle, new LinearLayout.LayoutParams(Home.dp(host, 76), Home.dp(host, 76)));

                TextView nm = new TextView(host);
                nm.setText(AVATAR_LABELS[avIdx]);
                nm.setTextColor(Home.TEXT);
                nm.setTextSize(11);
                nm.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                nm.setGravity(Gravity.CENTER);
                nm.setMaxLines(1);
                nm.setEllipsize(TextUtils.TruncateAt.END);
                nm.setPadding(0, Home.dp(host, 4), 0, 0);
                cell.addView(nm);

                TextView cat = new TextView(host);
                cat.setText(AVATAR_CATS[avIdx]);
                cat.setTextColor(Home.MUTED);
                cat.setTextSize(9);
                cat.setGravity(Gravity.CENTER);
                cat.setMaxLines(1);
                cat.setEllipsize(TextUtils.TruncateAt.END);
                cell.addView(cat);

                cell.setOnClickListener(v -> {
                    dlg.dismiss();
                    onPickedLocal.accept(avIdx);
                });
                curRow.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
            }
            if (matched.size() % 3 != 0 && curRow != null) {
                int rem = 3 - (matched.size() % 3);
                for (int k = 0; k < rem; k++) curRow.addView(new View(host), new LinearLayout.LayoutParams(0, 1, 1));
            }
        };

        Runnable[] startOnline = new Runnable[1];
        Runnable paintOnlineChips = () -> {
            onlineChips.removeAllViews();
            for (String[] pr : ONLINE_PRESETS) {
                boolean active = pr[0].equals(onlinePreset[0]);
                TextView c = new TextView(host);
                c.setText(pr[1]);
                c.setTextSize(11);
                c.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                c.setTextColor(active ? 0xFFFFFFFF : Home.TEXT);
                c.setBackground(host.roundedCard(active ? Home.ACCENT : Home.CARD_HI, active ? Home.ACCENT_LIGHT : Home.BORDER, Home.dp(host, 18)));
                c.setPadding(Home.dp(host, 10), Home.dp(host, 6), Home.dp(host, 10), Home.dp(host, 6));
                c.setFocusable(true);
                c.setClickable(true);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
                clp.rightMargin = Home.dp(host, 6);
                c.setOnClickListener(v -> {
                    onlinePreset[0] = pr[0];
                    onlinePage[0] = 1;
                    if (!"all".equals(pr[0])) qIn.setText("");
                    startOnline[0].run();
                });
                onlineChips.addView(c, clp);
            }
        };

        startOnline[0] = () -> {
            paintOnlineChips.run();
            final int gen = ++loadGen[0];
            final String customQ = qIn.getText().toString().trim();
            final String presetKey = customQ.isEmpty() ? onlinePreset[0] : "q:" + customQ.toLowerCase(Locale.ROOT);
            final int pg = onlinePage[0];
            final String cacheKey = presetKey + "#p" + pg;

            if (pg == 1) grid.removeAllViews();
            status.setVisibility(View.VISIBLE);
            status.setText(App.t(R.string.profiles_loading_avatars));

            App.io.execute(() -> {
                List<OnlineAvatarItem> list = ONLINE_CACHE.get(cacheKey);
                if (list == null) {
                    list = fetchOnline4kAvatars(presetKey, customQ, pg);
                    if (!list.isEmpty()) ONLINE_CACHE.put(cacheKey, list);
                }
                final List<OnlineAvatarItem> items = list;
                host.runOnUiThread(() -> {
                    if (gen != loadGen[0] || host.isFinishing() || !dlg.isShowing()) return;
                    if (pg == 1) grid.removeAllViews();
                    View oldMore = grid.findViewWithTag("load_more_4k");
                    if (oldMore != null) grid.removeView(oldMore);
                    if (items.isEmpty()) {
                        if (pg == 1) status.setText(App.t(R.string.profiles_no_avatars));
                        else status.setText("Sin más resultados por ahora.");
                        return;
                    }
                    final int total = items.size();
                    status.setText(App.t(R.string.profiles_loading_one_by_one, 0, total));

                    List<ImageView> imgViews = new ArrayList<>();
                    List<ProgressBar> spinners = new ArrayList<>();
                    LinearLayout curRow = null;
                    for (int i = 0; i < items.size(); i++) {
                        if (i % 3 == 0) {
                            curRow = new LinearLayout(host);
                            curRow.setGravity(Gravity.CENTER_HORIZONTAL);
                            grid.addView(curRow);
                        }
                        final OnlineAvatarItem item = items.get(i);
                        LinearLayout cell = new LinearLayout(host);
                        cell.setOrientation(LinearLayout.VERTICAL);
                        cell.setGravity(Gravity.CENTER);
                        cell.setPadding(Home.dp(host, 4), Home.dp(host, 6), Home.dp(host, 4), Home.dp(host, 8));
                        cell.setFocusable(true);
                        cell.setClickable(true);

                        int px = Home.dp(host, 76);
                        int st = Home.dp(host, 2);
                        FrameLayout circle = new FrameLayout(host);
                        GradientDrawable ringBg = new GradientDrawable();
                        ringBg.setShape(GradientDrawable.OVAL);
                        ringBg.setColor(Home.CARD);
                        ringBg.setStroke(st, item.ringColor);
                        circle.setBackground(ringBg);
                        circle.setPadding(st, st, st, st);

                        ImageView img = new ImageView(host);
                        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        makeCircular(img);
                        img.setAlpha(0f);
                        circle.addView(img, new FrameLayout.LayoutParams(-1, -1));
                        imgViews.add(img);

                        ProgressBar sp = new ProgressBar(host);
                        sp.setIndeterminateTintList(ColorStateList.valueOf(item.ringColor));
                        FrameLayout.LayoutParams splp = new FrameLayout.LayoutParams(Home.dp(host, 22), Home.dp(host, 22));
                        splp.gravity = Gravity.CENTER;
                        circle.addView(sp, splp);
                        spinners.add(sp);

                        cell.addView(circle, new LinearLayout.LayoutParams(px, px));

                        TextView nm = new TextView(host);
                        nm.setText(item.label);
                        nm.setTextColor(Home.TEXT);
                        nm.setTextSize(11);
                        nm.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                        nm.setGravity(Gravity.CENTER);
                        nm.setMaxLines(1);
                        nm.setEllipsize(TextUtils.TruncateAt.END);
                        nm.setPadding(0, Home.dp(host, 4), 0, 0);
                        cell.addView(nm);

                        TextView cat = new TextView(host);
                        cat.setText(item.category);
                        cat.setTextColor(Home.MUTED);
                        cat.setTextSize(9);
                        cat.setGravity(Gravity.CENTER);
                        cat.setMaxLines(1);
                        cat.setEllipsize(TextUtils.TruncateAt.END);
                        cell.addView(cat);

                        cell.setOnClickListener(v -> downloadAndPickOnlineAvatar(host, dlg, item, onPickedOnlineFile));
                        curRow.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
                    }
                    if (items.size() % 3 != 0 && curRow != null) {
                        int rem = 3 - (items.size() % 3);
                        for (int k = 0; k < rem; k++) curRow.addView(new View(host), new LinearLayout.LayoutParams(0, 1, 1));
                    }

                    TextView moreBtn = actionBtn(host, "⬇  " + App.t(R.string.profiles_load_more) + " (Pág. " + (pg + 1) + ")", Home.CARD_HI, Home.ACCENT_LIGHT);
                    moreBtn.setTag("load_more_4k");
                    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
                    mlp.topMargin = Home.dp(host, 10);
                    mlp.bottomMargin = Home.dp(host, 6);
                    moreBtn.setOnClickListener(v -> {
                        onlinePage[0] = pg + 1;
                        startOnline[0].run();
                    });
                    grid.addView(moreBtn, mlp);

                    // Strict ONE-BY-ONE sequential thumbnail download on single-thread executor (100 KB/s safe)
                    oneByOnePool.execute(() -> {
                        int done = 0;
                        for (int i = 0; i < items.size(); i++) {
                            if (gen != loadGen[0] || Thread.currentThread().isInterrupted()) return;
                            final int idx = i;
                            OnlineAvatarItem it = items.get(idx);
                            Bitmap bmp = fetchCircularThumbBitmap(it.thumbUrl, Home.dp(host, 152));
                            if (gen != loadGen[0]) return;
                            done++;
                            final int curDone = done;
                            final Bitmap resBmp = bmp;
                            host.runOnUiThread(() -> {
                                if (gen != loadGen[0] || host.isFinishing() || !dlg.isShowing()) return;
                                ProgressBar sp = spinners.get(idx);
                                sp.setVisibility(View.GONE);
                                ImageView iv = imgViews.get(idx);
                                if (resBmp != null) {
                                    iv.setImageBitmap(resBmp);
                                    iv.animate().alpha(1f).setDuration(180).start();
                                } else {
                                    iv.setImageResource(R.drawable.img_char_gojo);
                                    iv.setAlpha(0.35f);
                                }
                                status.setText(curDone >= total
                                    ? App.t(R.string.profiles_online_ready, total)
                                    : App.t(R.string.profiles_loading_one_by_one, curDone, total));
                            });
                        }
                    });
                });
            });
        };

        Runnable paintSourceToggle = () -> {
            boolean on = onlineSource[0];
            srcLocal.setBackground(host.roundedCard(!on ? Home.ACCENT : Home.CARD, !on ? Home.ACCENT_LIGHT : Home.BORDER, Home.dp(host, 14)));
            srcLocal.setTextColor(!on ? 0xFFFFFFFF : Home.MUTED);
            srcOnline.setBackground(host.roundedCard(on ? Home.ACCENT : Home.CARD, on ? Home.ACCENT_LIGHT : Home.BORDER, Home.dp(host, 14)));
            srcOnline.setTextColor(on ? 0xFFFFFFFF : Home.MUTED);
            localTabs.setVisibility(on ? View.GONE : View.VISIBLE);
            onlineChipsScroll.setVisibility(on ? View.VISIBLE : View.GONE);
            onlineGoBtn.setVisibility(on ? View.VISIBLE : View.GONE);
            if (!on) {
                loadGen[0]++;
                renderLocal.run();
            } else {
                onlinePage[0] = 1;
                startOnline[0].run();
            }
        };

        srcLocal.setOnClickListener(v -> { if (onlineSource[0]) { onlineSource[0] = false; paintSourceToggle.run(); } });
        srcOnline.setOnClickListener(v -> { if (!onlineSource[0]) { onlineSource[0] = true; paintSourceToggle.run(); } });
        tabAll.setOnClickListener(v -> { mode[0] = "all"; paintLocalTabs.run(); renderLocal.run(); });
        tabAnime.setOnClickListener(v -> { mode[0] = "anime"; paintLocalTabs.run(); renderLocal.run(); });
        tabFamous.setOnClickListener(v -> { mode[0] = "famous"; paintLocalTabs.run(); renderLocal.run(); });
        onlineGoBtn.setOnClickListener(v -> {
            if (onlineSource[0]) {
                onlinePage[0] = 1;
                startOnline[0].run();
            }
        });
        qIn.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) { }
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (!onlineSource[0]) renderLocal.run();
            }
        });

        dlg.show();
        paintSourceToggle.run();
    }

    private static Bitmap fetchCircularThumbBitmap(String url, int reqPx) {
        if (url == null || url.isEmpty()) return null;
        String cacheKey = "avthumb:" + url;
        Bitmap hit = Home.images.get(cacheKey);
        if (hit != null) return hit;
        try {
            byte[] raw;
            try (InputStream in = Warp.openPublic(url, 8000, 15000)) {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0 && bos.size() < (6 << 20)) bos.write(buf, 0, n);
                raw = bos.toByteArray();
            }
            if (raw.length == 0) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int s = 1;
            int minSide = Math.min(o.outWidth, o.outHeight);
            while (minSide / (s * 2) >= Math.max(128, reqPx)) s *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = s;
            Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
            if (bmp != null) Home.images.put(cacheKey, bmp);
            return bmp;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void downloadAndPickOnlineAvatar(Home host, AlertDialog parentDlg, OnlineAvatarItem item,
                                                    java.util.function.Consumer<String> onPickedOnlineFile) {
        AlertDialog waitDlg = new AlertDialog.Builder(host)
            .setMessage(App.t(R.string.profiles_downloading_avatar))
            .setCancelable(false)
            .show();
        App.io.execute(() -> {
            String saved = downloadUrlToAvatarFile(item.fullUrl);
            if ((saved == null || saved.isEmpty()) && !item.fullUrl.equals(item.thumbUrl)) {
                saved = downloadUrlToAvatarFile(item.thumbUrl);
            }
            final String finalSaved = saved;
            host.runOnUiThread(() -> {
                try { waitDlg.dismiss(); } catch (Exception ignored) { }
                if (!host.isFinishing()) {
                    if (finalSaved != null && !finalSaved.isEmpty()) parentDlg.dismiss();
                    onPickedOnlineFile.accept(finalSaved);
                }
            });
        });
    }

    private static String downloadUrlToAvatarFile(String url) {
        if (url == null || url.isEmpty()) return "";
        File tmp = new File(avatarDir(), "on4k_" + System.nanoTime() + ".tmp");
        try (InputStream in = Warp.openPublic(url, 10000, 25000);
             FileOutputStream fos = new FileOutputStream(tmp)) {
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
            fos.flush();
            return normalizeSquareAvatarFile(tmp);
        } catch (Exception e) {
            tmp.delete();
            return "";
        }
    }

    private static List<OnlineAvatarItem> fetchOnline4kAvatars(String presetKey, String customQ, int page) {
        List<OnlineAvatarItem> out = new ArrayList<>();
        try {
            if ("all".equals(presetKey)) {
                if (page == 1) out.addAll(fetchAniListBatch());
                String[][] whBatch = {
                    {"Satoru Gojo", "JJK · 4K", "Satoru Gojo", "3", String.valueOf(AVATAR_COLORS[8])},
                    {"Lelouch", "Code Geass · 4K", "Lelouch Lamperouge", "2", String.valueOf(AVATAR_COLORS[9])},
                    {"Vegeta", "Dragon Ball · 4K", "Vegeta", "3", String.valueOf(AVATAR_COLORS[10])},
                    {"Nezuko Kamado", "Demon Slayer · 4K", "Nezuko Kamado", "2", String.valueOf(AVATAR_COLORS[11])},
                    {"Ryomen Sukuna", "JJK · 4K", "Ryomen Sukuna", "2", String.valueOf(AVATAR_COLORS[12])},
                    {"Muichiro", "Demon Slayer · 4K", "Muichiro Tokito", "2", String.valueOf(AVATAR_COLORS[13])},
                    {"Tony Montana", "Scarface · 4K", "Scarface", "3", String.valueOf(AVATAR_COLORS[14])},
                    {"Thanos", "Avengers · 4K", "Thanos", "3", String.valueOf(AVATAR_COLORS[15])},
                    {"Joe Goldberg", "You · 4K", "Joe Goldberg", "2", String.valueOf(AVATAR_COLORS[16])},
                    {"Miles Morales", "Spider-Verse · 4K", "Miles Morales", "3", String.valueOf(AVATAR_COLORS[17])},
                    {"Vergil", "DMC5 · 4K", "Vergil Devil May Cry", "3", String.valueOf(AVATAR_COLORS[18])}
                };
                for (String[] wb : whBatch) {
                    int lim = 2;
                    try { lim = Integer.parseInt(wb[3]); } catch (Exception ignored) { }
                    int col = Home.ACCENT;
                    try { col = Integer.parseInt(wb[4]); } catch (Exception ignored) { }
                    out.addAll(fetchWallhavenAvatars(wb[0], wb[1], wb[2], lim, col, page, page > 1 ? "favorites" : "relevance"));
                }
                for (int i = 1; i < ONLINE_PRESETS.length; i++) {
                    String tag = ONLINE_PRESETS[i][4];
                    if (!tag.isEmpty()) {
                        out.addAll(fetchSafebooruAvatars(ONLINE_PRESETS[i][2], "Art · 4K", tag, 2,
                            AVATAR_COLORS[Math.min(7 + i, AVATAR_COLORS.length - 1)], Math.max(0, page - 1)));
                    }
                }
                return dedupOnline(out);
            }

            if (!customQ.isEmpty()) {
                out.addAll(fetchAniListSingle(customQ, customQ + " · 4K", Home.ACCENT_LIGHT, page));
                out.addAll(fetchWallhavenAvatars(customQ, "Online 4K", customQ, 24, Home.ACCENT, page, "relevance"));
                if (page == 1) out.addAll(fetchWallhavenAvatars(customQ, "Top 4K", customQ, 12, Home.ACCENT_LIGHT, 1, "favorites"));
                return dedupOnline(out);
            }

            for (int idx = 1; idx < ONLINE_PRESETS.length; idx++) {
                String[] pr = ONLINE_PRESETS[idx];
                if (pr[0].equals(presetKey)) {
                    String catLabel = AVATAR_CATS[Math.min(7 + idx, AVATAR_CATS.length - 1)];
                    int ringCol = AVATAR_COLORS[Math.min(7 + idx, AVATAR_COLORS.length - 1)];
                    if (!pr[3].isEmpty()) {
                        out.addAll(fetchAniListSingle(pr[3], catLabel, ringCol, page));
                    }
                    out.addAll(fetchWallhavenAvatars(pr[2], catLabel, pr[2], 24, ringCol, page, "relevance"));
                    out.addAll(fetchWallhavenAvatars(pr[2], "Top · " + catLabel, pr[2], 12, ringCol, page, "favorites"));
                    if (!pr[4].isEmpty()) {
                        out.addAll(fetchSafebooruAvatars(pr[2], catLabel, pr[4], 16, ringCol, Math.max(0, page - 1)));
                    }
                    if (pr[2].contains(" ")) {
                        String shortQ = pr[2].split("\\s+")[0];
                        if (shortQ.length() >= 3) {
                            out.addAll(fetchWallhavenAvatars(pr[2], catLabel, shortQ, 12, ringCol, page, "toplist"));
                        }
                    }
                    break;
                }
            }
        } catch (Exception ignored) { }
        return dedupOnline(out);
    }

    private static List<OnlineAvatarItem> dedupOnline(List<OnlineAvatarItem> src) {
        java.util.LinkedHashMap<String, OnlineAvatarItem> map = new java.util.LinkedHashMap<>();
        for (OnlineAvatarItem it : src) {
            if (it.thumbUrl != null && !it.thumbUrl.isEmpty()) {
                map.putIfAbsent(it.thumbUrl, it);
            }
        }
        return new ArrayList<>(map.values());
    }

    private static List<OnlineAvatarItem> fetchAniListBatch() {
        List<OnlineAvatarItem> out = new ArrayList<>();
        try {
            String gql = "{ "
                + "gojo: Character(search: \"Satoru Gojou\") { name { full } image { large } } "
                + "lelouch: Character(search: \"Lelouch Lamperouge\") { name { full } image { large } } "
                + "vegeta: Character(search: \"Vegeta\") { name { full } image { large } } "
                + "nezuko: Character(search: \"Nezuko Kamado\") { name { full } image { large } } "
                + "sukuna: Character(search: \"Sukuna\") { name { full } image { large } } "
                + "muichiro: Character(search: \"Muichirou Tokitou\") { name { full } image { large } } "
                + "}";
            JSONObject data = postAniListGraphQl(gql).optJSONObject("data");
            if (data == null) return out;
            String[][] keys = {
                {"gojo", "Satoru Gojo", "Anime · JJK", String.valueOf(AVATAR_COLORS[8])},
                {"lelouch", "Lelouch", "Anime · Geass", String.valueOf(AVATAR_COLORS[9])},
                {"vegeta", "Vegeta", "Anime · DBZ", String.valueOf(AVATAR_COLORS[10])},
                {"nezuko", "Nezuko Kamado", "Anime · KNY", String.valueOf(AVATAR_COLORS[11])},
                {"sukuna", "Sukuna", "Anime · JJK", String.valueOf(AVATAR_COLORS[12])},
                {"muichiro", "Muichiro", "Anime · KNY", String.valueOf(AVATAR_COLORS[13])}
            };
            for (String[] k : keys) {
                JSONObject ch = data.optJSONObject(k[0]);
                if (ch == null) continue;
                JSONObject im = ch.optJSONObject("image");
                String u = im == null ? "" : im.optString("large");
                if (!u.isEmpty()) {
                    out.add(new OnlineAvatarItem(k[1], k[2], u, u, Integer.parseInt(k[3])));
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static List<OnlineAvatarItem> fetchAniListSingle(String charName, String cat, int color, int page) {
        List<OnlineAvatarItem> out = new ArrayList<>();
        try {
            String escaped = charName.replace("\"", "\\\"");
            String gql = "{ Page(page: " + Math.max(1, page) + ", perPage: 10) { characters(search: \"" + escaped + "\") { name { full } image { large } } } }";
            JSONObject data = postAniListGraphQl(gql).optJSONObject("data");
            JSONObject pageObj = data == null ? null : data.optJSONObject("Page");
            JSONArray chars = pageObj == null ? null : pageObj.optJSONArray("characters");
            if (chars != null) {
                for (int i = 0; i < chars.length(); i++) {
                    JSONObject ch = chars.getJSONObject(i);
                    JSONObject im = ch.optJSONObject("image");
                    String u = im == null ? "" : im.optString("large");
                    String nm = ch.optJSONObject("name") != null ? ch.optJSONObject("name").optString("full", charName) : charName;
                    if (!u.isEmpty()) out.add(new OnlineAvatarItem(nm, cat, u, u, color));
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static JSONObject postAniListGraphQl(String query) throws Exception {
        String body = new JSONObject().put("query", query).toString();
        HttpURLConnection c = (HttpURLConnection) new URL("https://graphql.anilist.co").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(6000);
        c.setReadTimeout(10000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Accept", "application/json");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.getBytes(StandardCharsets.UTF_8));
        }
        try (InputStream in = c.getInputStream()) {
            return new JSONObject(Sites.readAll(in));
        } finally {
            c.disconnect();
        }
    }

    private static List<OnlineAvatarItem> fetchWallhavenAvatars(String label, String cat, String query, int limit, int color, int page, String sorting) {
        List<OnlineAvatarItem> out = new ArrayList<>();
        try {
            String url = "https://wallhaven.cc/api/v1/search?q=" + Uri.encode(query)
                + "&purity=100&sorting=" + Uri.encode(sorting) + "&page=" + Math.max(1, page);
            String raw = StremioAddons.httpGet(url, 6000, 12000);
            JSONArray data = new JSONObject(raw).optJSONArray("data");
            if (data == null) return out;
            int n = Math.min(limit, data.length());
            for (int i = 0; i < n; i++) {
                JSONObject o = data.getJSONObject(i);
                String full = o.optString("path");
                JSONObject thumbs = o.optJSONObject("thumbs");
                String th = thumbs != null ? thumbs.optString("large", thumbs.optString("original", full)) : full;
                if (th.isEmpty()) th = full;
                if (full.isEmpty()) full = th;
                String res = o.optString("resolution", "4K");
                if (!th.isEmpty()) {
                    out.add(new OnlineAvatarItem(label, res + " · " + cat, th, full, color));
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static List<OnlineAvatarItem> fetchSafebooruAvatars(String label, String cat, String tag, int limit, int color, int pid) {
        List<OnlineAvatarItem> out = new ArrayList<>();
        try {
            String url = "https://safebooru.org/index.php?page=dapi&s=post&q=index&json=1&limit=" + Math.min(30, Math.max(4, limit))
                + "&pid=" + Math.max(0, pid) + "&tags=" + Uri.encode(tag);
            String raw = StremioAddons.httpGet(url, 6000, 12000);
            if (raw == null || !raw.trim().startsWith("[")) return out;
            JSONArray data = new JSONArray(raw);
            for (int i = 0; i < data.length() && out.size() < limit; i++) {
                JSONObject o = data.getJSONObject(i);
                String dir = o.optString("directory");
                String imgName = o.optString("image");
                if (dir.isEmpty() || imgName.isEmpty()) continue;
                String lower = imgName.toLowerCase(Locale.ROOT);
                if (!lower.endsWith(".jpg") && !lower.endsWith(".jpeg") && !lower.endsWith(".png") && !lower.endsWith(".webp")) continue;
                String full = o.optString("file_url");
                if (full.isEmpty()) full = "https://safebooru.org/images/" + dir + "/" + Uri.encode(imgName);
                String th = o.optString("sample_url");
                if (th.isEmpty()) th = "https://safebooru.org/samples/" + dir + "/sample_" + imgName.replaceFirst("\\.[^.]+$", ".jpg");
                String res = o.optInt("width", 0) > 0 ? o.optInt("width") + "x" + o.optInt("height") : "HD";
                out.add(new OnlineAvatarItem(label, res + " · " + cat, th, full, color));
            }
        } catch (Exception ignored) { }
        return out;
    }
}
