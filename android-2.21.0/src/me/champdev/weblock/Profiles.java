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
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local User Profiles stored lightly in SharedPreferences.
 * Features:
 * - Circular portrait frames ("marco redondo") across top bar, TV rail, settings, and slot picker
 * - 19 bundled local 4K portraits (zero internet required)
 * - Optional profile photo strictly via http/https URL link loaded into RAM only (zero files written to disk)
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
        String userId = "";
        String name = "Jugador 1";
        String nickname = "";
        int age = 0;
        String description = "";
        int avatarIndex;
        String photoPath = "";
        int xp;
        int watched;
        boolean kidMode;
        String pinHash = "";
        String patternHash = "";
        boolean fingerprintLock;
        String vipBadgeId = "";
        long createdAt;
        long lastUsedAt;

        boolean hasPin() {
            return pinHash != null && !pinHash.isEmpty();
        }

        boolean hasProtection() {
            if (hasPin()) return true;
            if (!kidMode && NexusVipEntitlements.canUseBiometricOrPatternLock(App.app)) {
                return (patternHash != null && !patternHash.isEmpty()) || fingerprintLock;
            }
            return false;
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
            return !normalizePhotoUrl(photoPath).isEmpty();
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

    private static final ExecutorService AVATAR_IO = Executors.newFixedThreadPool(2);
    private static final android.util.LruCache<String, Bitmap> AVATAR_MEM_CACHE =
        new android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
            @Override protected int sizeOf(String key, Bitmap value) {
                return value == null ? 0 : value.getByteCount();
            }
        };

    static String normalizePhotoUrl(String raw) {
        if (raw == null) return "";
        String clean = raw.trim();
        if (clean.isEmpty() || clean.length() > 1024) return "";
        for (int i = 0; i < clean.length(); i++) {
            if (Character.isWhitespace(clean.charAt(i))) return "";
        }
        String low = clean.toLowerCase(Locale.US);
        if (!low.startsWith("http://") && !low.startsWith("https://")) return "";
        try {
            Uri u = Uri.parse(clean);
            String host = u.getHost();
            if (host == null || host.trim().isEmpty()) return "";
        } catch (Throwable t) {
            return "";
        }
        return clean;
    }

    static File avatarDir() {
        File dir = new File(App.app.getFilesDir(), "avatars");
        dir.mkdirs();
        return dir;
    }

    private static void purgeStoredAvatarImages() {
        try {
            File dir = new File(App.app.getFilesDir(), "avatars");
            if (!dir.exists() || !dir.isDirectory()) return;
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File f : files) {
                if (f != null && f.isFile()) f.delete();
            }
        } catch (Throwable ignored) { }
    }

    static String generateUserId() {
        final String alpha = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
        java.security.SecureRandom rng = new java.security.SecureRandom();
        StringBuilder sb = new StringBuilder("NX-");
        for (int i = 0; i < 6; i++) {
            sb.append(alpha.charAt(rng.nextInt(alpha.length())));
        }
        return sb.toString();
    }

    static synchronized List<Profile> list() {
        if (cache != null) return new ArrayList<>(cache);
        purgeStoredAvatarImages();
        List<Profile> out = new ArrayList<>();
        boolean dirty = false;
        try {
            JSONArray a = new JSONArray(App.prefs.getString(PREF_LIST, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Profile p = new Profile();
                p.id = o.optString("id", "p" + (i + 1));
                p.userId = o.optString("userId", "");
                if (p.userId.isEmpty()) {
                    p.userId = generateUserId();
                    dirty = true;
                }
                p.name = o.optString("name", "Jugador " + (i + 1));
                p.nickname = o.optString("nickname", "");
                p.age = Math.max(0, o.optInt("age", 0));
                p.description = o.optString("desc", "");
                p.avatarIndex = o.optInt("avatar", i % AVATAR_ICONS.length);
                String rawPhoto = o.optString("photo", "");
                String cleanPhoto = normalizePhotoUrl(rawPhoto);
                if (!rawPhoto.equals(cleanPhoto)) dirty = true;
                p.photoPath = cleanPhoto;
                p.xp = o.optInt("xp", 0);
                p.watched = o.optInt("watched", 0);
                p.kidMode = o.optBoolean("kid", false);
                p.pinHash = o.optString("pin", "");
                p.patternHash = o.optString("pattern", "");
                p.fingerprintLock = o.optBoolean("bio", false);
                p.vipBadgeId = o.optString("vipBadge", "");
                p.createdAt = o.optLong("created", System.currentTimeMillis());
                p.lastUsedAt = o.optLong("last", p.createdAt);
                out.add(p);
            }
        } catch (Exception ignored) { }

        if (out.isEmpty()) {
            Profile p1 = new Profile();
            p1.id = "p1";
            p1.userId = generateUserId();
            p1.name = "Jugador 1";
            p1.avatarIndex = 0;
            p1.createdAt = System.currentTimeMillis();
            p1.lastUsedAt = p1.createdAt;
            out.add(p1);
            activeId = p1.id;
            save(out);
            App.prefs.edit().putString(PREF_ACTIVE, p1.id).apply();
        } else if (dirty) {
            save(out);
        }
        cache = out;
        return new ArrayList<>(out);
    }

    private static synchronized void save(List<Profile> profiles) {
        cache = new ArrayList<>(profiles);
        JSONArray a = new JSONArray();
        for (Profile p : profiles) {
            try {
                if (p.userId == null || p.userId.isEmpty()) p.userId = generateUserId();
                p.photoPath = normalizePhotoUrl(p.photoPath);
                a.put(new JSONObject()
                    .put("id", p.id)
                    .put("userId", p.userId)
                    .put("name", p.name)
                    .put("nickname", p.nickname == null ? "" : p.nickname)
                    .put("age", Math.max(0, p.age))
                    .put("desc", p.description == null ? "" : p.description)
                    .put("avatar", p.avatarIndex)
                    .put("photo", p.photoPath)
                    .put("xp", p.xp)
                    .put("watched", p.watched)
                    .put("kid", p.kidMode)
                    .put("pin", p.pinHash == null ? "" : p.pinHash)
                    .put("pattern", p.patternHash == null ? "" : p.patternHash)
                    .put("bio", p.fingerprintLock)
                    .put("vipBadge", p.vipBadgeId == null ? "" : p.vipBadgeId)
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
        return create(name, avatarIndex, photoPath, kidMode, "", "", 0, "");
    }

    static synchronized Profile create(String name, int avatarIndex, String photoPath, boolean kidMode, String rawPin) {
        return create(name, avatarIndex, photoPath, kidMode, rawPin, "", 0, "");
    }

    static synchronized Profile create(String name, int avatarIndex, String photoPath, boolean kidMode,
                                         String rawPin, String nickname, int age, String description) {
        List<Profile> all = list();
        Profile p = new Profile();
        p.id = "p" + Long.toString(System.nanoTime(), 36);
        p.userId = generateUserId();
        p.name = cleanName(name, "Jugador " + (all.size() + 1));
        p.nickname = cleanText(nickname, 24);
        p.age = Math.max(0, Math.min(120, age));
        p.description = cleanText(description, 160);
        p.avatarIndex = Math.abs(avatarIndex) % AVATAR_ICONS.length;
        p.photoPath = normalizePhotoUrl(photoPath);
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
        update(id, name, avatarIndex, photoPath, kidMode, null, null, null, null);
    }

    static synchronized void update(String id, String name, int avatarIndex, String photoPath, boolean kidMode, String rawPinOrNullToKeep) {
        update(id, name, avatarIndex, photoPath, kidMode, rawPinOrNullToKeep, null, null, null);
    }

    static synchronized void update(String id, String name, int avatarIndex, String photoPath, boolean kidMode,
                                    String rawPinOrNullToKeep, String nicknameOrNull, Integer ageOrNull, String descOrNull) {
        List<Profile> all = list();
        for (Profile p : all) {
            if (p.id.equals(id)) {
                p.name = cleanName(name, p.name);
                if (nicknameOrNull != null) p.nickname = cleanText(nicknameOrNull, 24);
                if (ageOrNull != null) p.age = Math.max(0, Math.min(120, ageOrNull));
                if (descOrNull != null) p.description = cleanText(descOrNull, 160);
                p.avatarIndex = Math.abs(avatarIndex) % AVATAR_ICONS.length;
                if (photoPath != null) p.photoPath = normalizePhotoUrl(photoPath);
                p.kidMode = kidMode;
                if (rawPinOrNullToKeep != null) p.setPin(rawPinOrNullToKeep);
                save(all);
                return;
            }
        }
    }

    static synchronized void updatePhotoUrl(String id, String photoUrl) {
        if (id == null) return;
        List<Profile> all = list();
        for (Profile p : all) {
            if (p.id.equals(id)) {
                p.photoPath = normalizePhotoUrl(photoUrl);
                save(all);
                return;
            }
        }
    }

    static synchronized void updateSecurityAndBadge(String id, String patternHashOrNull, Boolean fingerprintOrNull, String vipBadgeIdOrNull) {
        List<Profile> all = list();
        for (Profile p : all) {
            if (p.id.equals(id)) {
                if (patternHashOrNull != null) p.patternHash = patternHashOrNull;
                if (fingerprintOrNull != null) p.fingerprintLock = fingerprintOrNull;
                if (vipBadgeIdOrNull != null) p.vipBadgeId = vipBadgeIdOrNull;
                if (p.kidMode) {
                    p.patternHash = "";
                    p.fingerprintLock = false;
                }
                save(all);
                return;
            }
        }
    }

    static synchronized boolean delete(String id) {
        List<Profile> all = list();
        if (all.size() <= 1) return false;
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

    private static String cleanText(String s, int maxLen) {
        String c = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        if (c.length() > maxLen) c = c.substring(0, maxLen).trim();
        return c;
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
        img.setImageResource(bundledResId);
        final String url = normalizePhotoUrl(customPhotoPath);
        if (url.isEmpty()) {
            img.setTag(null);
            return;
        }
        Bitmap cached = AVATAR_MEM_CACHE.get(url);
        if (cached != null && !cached.isRecycled()) {
            img.setTag(url);
            img.setImageBitmap(cached);
            return;
        }
        img.setTag(url);
        final int targetPx = Math.max(128, reqPx);
        AVATAR_IO.execute(() -> {
            try (InputStream in = Warp.openPublic(url, 8000, 12000, "image/*,*/*;q=0.8")) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int total = 0;
                int n;
                while ((n = in.read(buf)) >= 0) {
                    total += n;
                    if (total > 4 * 1024 * 1024) return;
                    baos.write(buf, 0, n);
                }
                byte[] bytes = baos.toByteArray();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                int sample = 1;
                int longest = Math.max(bounds.outWidth, bounds.outHeight);
                while (longest / sample > targetPx * 2) sample *= 2;
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = Math.max(1, sample);
                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                if (bmp != null) {
                    AVATAR_MEM_CACHE.put(url, bmp);
                    App.main.post(() -> {
                        if (url.equals(img.getTag())) img.setImageBitmap(bmp);
                    });
                }
            } catch (Throwable ignored) { }
        });
    }

    /** Builds a clean circular avatar for an Nhost account: renders the real photo (URL, file, content, base64) or an initial badge. */
    static FrameLayout nhostCircularAvatar(Context c, String photoSource, String displayName, int ringColor, int sizeDp, int strokeDp) {
        int px = Home.dp(c, sizeDp);
        AnimatedAvatarFrame outer = new AnimatedAvatarFrame(c, ringColor, strokeDp, 1, "default");
        bindNhostAvatarImage(outer.imageView, photoSource, displayName, Math.max(96, px), ringColor);
        return outer;
    }

    static void updateNhostCircularAvatar(FrameLayout container, String photoSource, String displayName, int ringColor, int strokeDp, int reqPx) {
        if (container instanceof AnimatedAvatarFrame) {
            AnimatedAvatarFrame af = (AnimatedAvatarFrame) container;
            af.setBorderStyle(strokeDp, ringColor, 1, "default");
            bindNhostAvatarImage(af.imageView, photoSource, displayName, Math.max(96, reqPx), ringColor);
        } else if (container != null && container.getChildCount() > 0 && container.getChildAt(0) instanceof ImageView) {
            bindNhostAvatarImage((ImageView) container.getChildAt(0), photoSource, displayName, Math.max(96, reqPx), ringColor);
        }
    }

    private static Bitmap makeInitialAvatarBitmap(String displayName, int sizePx, int ringColor) {
        int sz = Math.max(96, sizePx);
        Bitmap bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        android.graphics.Paint bg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new android.graphics.LinearGradient(
            0, 0, sz, sz,
            new int[]{0xFF1E3A8A, ringColor == 0xFFFACC15 ? 0xFFB45309 : 0xFF0284C7},
            null,
            android.graphics.Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(sz / 2f, sz / 2f, sz / 2f, bg);

        String clean = displayName == null ? "" : displayName.trim();
        if (clean.startsWith("@") && clean.length() > 1) clean = clean.substring(1);
        String letter = "N";
        for (int i = 0; i < clean.length(); i++) {
            char ch = clean.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                letter = String.valueOf(Character.toUpperCase(ch));
                break;
            }
        }
        android.graphics.Paint tp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        tp.setColor(android.graphics.Color.WHITE);
        tp.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tp.setTextAlign(android.graphics.Paint.Align.CENTER);
        tp.setTextSize(sz * 0.46f);
        android.graphics.Paint.FontMetrics fm = tp.getFontMetrics();
        float baseline = sz / 2f - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(letter, sz / 2f, baseline, tp);
        return bmp;
    }

    private static void bindNhostAvatarImage(ImageView img, String photoSource, String displayName, int reqPx, int ringColor) {
        final String key = (photoSource == null ? "" : photoSource.trim());
        final int targetPx = Math.max(96, reqPx);
        String fallbackKey = "nhost_init:" + (displayName == null ? "N" : displayName.trim()) + ":" + ringColor;
        Bitmap initBmp = AVATAR_MEM_CACHE.get(fallbackKey);
        if (initBmp == null || initBmp.isRecycled()) {
            initBmp = makeInitialAvatarBitmap(displayName, targetPx, ringColor);
            AVATAR_MEM_CACHE.put(fallbackKey, initBmp);
        }
        if (key.isEmpty()) {
            img.setTag(null);
            img.setImageBitmap(initBmp);
            return;
        }
        Bitmap cached = AVATAR_MEM_CACHE.get("nhost:" + key);
        if (cached != null && !cached.isRecycled()) {
            img.setTag(key);
            img.setImageBitmap(cached);
            return;
        }
        img.setTag(key);
        img.setImageBitmap(initBmp);
        final Bitmap fallback = initBmp;
        AVATAR_IO.execute(() -> {
            Bitmap decoded = null;
            try {
                if (key.startsWith("data:image/")) {
                    int comma = key.indexOf(',');
                    if (comma > 0) {
                        byte[] raw = android.util.Base64.decode(key.substring(comma + 1), android.util.Base64.DEFAULT);
                        decoded = BitmapFactory.decodeByteArray(raw, 0, raw.length);
                    }
                } else if (key.startsWith("http://") || key.startsWith("https://")) {
                    try (InputStream in = Warp.openPublic(key, 7000, 12000, "image/*,*/*;q=0.8")) {
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n, total = 0;
                        while ((n = in.read(buf)) >= 0) {
                            total += n;
                            if (total > 4 * 1024 * 1024) break;
                            baos.write(buf, 0, n);
                        }
                        byte[] bytes = baos.toByteArray();
                        decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    }
                } else if (key.startsWith("content://") || key.startsWith("file://")) {
                    try (InputStream in = img.getContext().getContentResolver().openInputStream(Uri.parse(key))) {
                        if (in != null) decoded = BitmapFactory.decodeStream(in);
                    }
                } else {
                    File f = new File(key);
                    if (f.isFile() && f.length() > 64L) {
                        decoded = BitmapFactory.decodeFile(f.getAbsolutePath());
                    }
                }
            } catch (Throwable ignored) { }
            final Bitmap finalBmp = decoded != null ? decoded : fallback;
            if (decoded != null) AVATAR_MEM_CACHE.put("nhost:" + key, decoded);
            App.main.post(() -> {
                if (key.equals(img.getTag())) img.setImageBitmap(finalBmp);
            });
        });
    }

    static String saveUriToAvatarFile(Context c, Uri uri) {
        return "";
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

        String vipEmoji = NexusVipEntitlements.isGodModeActive(c)
            ? "∞"
            : NexusVipEntitlements.activeBadgeEmoji(c, p.vipBadgeId);
        TextView nameTv = new TextView(c);
        String nickPart = (p.nickname != null && !p.nickname.isEmpty()) ? (" (@" + p.nickname + ")") : "";
        String agePart = p.age > 0 ? (" · " + p.age + " años") : "";
        nameTv.setText((p.hasProtection() ? "🔒 " : "") + (vipEmoji.isEmpty() ? "" : vipEmoji + " ") + p.name + nickPart + agePart);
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
        boolean vipOn = NexusVipEntitlements.canUseBiometricOrPatternLock(c);
        String lockDesc = (p.hasPin() ? " · PIN" : "")
            + (vipOn && !p.kidMode && p.patternHash != null && !p.patternHash.isEmpty() ? " · Patrón" : "")
            + (vipOn && !p.kidMode && p.fingerprintLock ? " · Huella" : "");
        TextView meta = new TextView(c);
        String descSnippet = (p.description != null && !p.description.isEmpty()) ? ("\n" + p.description) : "";
        meta.setText((active ? "★ «" + LevelsRewards.equippedTitleText() + "» · " : "")
            + "ID " + p.userId + " · "
            + hist + " " + App.t(R.string.profiles_watched_items) + " · " + mine + " " + App.t(R.string.profiles_saved_items)
            + (p.kidMode ? " · Infantil" : "") + lockDesc + descSnippet);
        meta.setTextColor(active ? Home.GREEN : Home.MUTED);
        meta.setTextSize(11);
        meta.setMaxLines(2);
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
        final String[] pendingPhotoUrl = {existing != null ? normalizePhotoUrl(existing.photoPath) : ""};
        final String displayId = (existing != null && existing.userId != null && !existing.userId.isEmpty())
            ? existing.userId : generateUserId();

        // Live Circular Preview ("Marco Redondo")
        FrameLayout previewWrap = new FrameLayout(a);
        final int previewLv = existing != null ? existing.level() : 1;
        FrameLayout previewCircle = circularAvatar(a, pendingPhotoUrl[0], BUNDLED_RES[picked[0]], AVATAR_COLORS[picked[0]], 88, 3, previewLv);
        FrameLayout.LayoutParams pvp = new FrameLayout.LayoutParams(Home.dp(a, 88), Home.dp(a, 88));
        pvp.gravity = Gravity.CENTER;
        previewWrap.addView(previewCircle, pvp);
        LinearLayout.LayoutParams pwlp = new LinearLayout.LayoutParams(-1, -2);
        pwlp.bottomMargin = Home.dp(a, 8);
        box.addView(previewWrap, pwlp);

        TextView idChip = actionBtn(a, "🆔 ID único: " + displayId + "  (tocar para copiar)", Home.CARD_HI, Home.ACCENT_LIGHT);
        idChip.setTextSize(11.5f);
        idChip.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Nexus Profile ID", displayId));
            Toast.makeText(a, "ID copiado: " + displayId, Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams idlp = new LinearLayout.LayoutParams(-1, -2);
        idlp.bottomMargin = Home.dp(a, 10);
        box.addView(idChip, idlp);

        Runnable refreshPreview = () ->
            updateCircularAvatar(previewCircle, pendingPhotoUrl[0], BUNDLED_RES[picked[0]], AVATAR_COLORS[picked[0]], 3, previewLv, Home.dp(a, 172));

        EditText nameIn = WebActivity.field(a, App.t(R.string.profiles_name_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        nameIn.setTextColor(Home.TEXT);
        nameIn.setHintTextColor(Home.MUTED);
        nameIn.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));
        nameIn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        if (existing != null) nameIn.setText(existing.name);
        box.addView(nameIn);

        LinearLayout nickAgeRow = new LinearLayout(a);
        LinearLayout.LayoutParams nalp = new LinearLayout.LayoutParams(-1, -2);
        nalp.topMargin = Home.dp(a, 8);

        EditText nickIn = WebActivity.field(a, "Apodo (ej: Ghost)", InputType.TYPE_CLASS_TEXT);
        nickIn.setTextColor(Home.TEXT);
        nickIn.setHintTextColor(Home.MUTED);
        nickIn.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));
        nickIn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        if (existing != null && existing.nickname != null) nickIn.setText(existing.nickname);
        LinearLayout.LayoutParams nklp = new LinearLayout.LayoutParams(0, -2, 1.5f);
        nklp.rightMargin = Home.dp(a, 8);
        nickAgeRow.addView(nickIn, nklp);

        EditText ageIn = WebActivity.field(a, "Edad", InputType.TYPE_CLASS_NUMBER);
        ageIn.setTextColor(Home.TEXT);
        ageIn.setHintTextColor(Home.MUTED);
        ageIn.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));
        ageIn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        if (existing != null && existing.age > 0) ageIn.setText(String.valueOf(existing.age));
        nickAgeRow.addView(ageIn, new LinearLayout.LayoutParams(0, -2, 0.8f));
        box.addView(nickAgeRow, nalp);

        EditText descIn = WebActivity.field(a, "Descripción breve (gustos, bio...)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        descIn.setTextColor(Home.TEXT);
        descIn.setHintTextColor(Home.MUTED);
        descIn.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));
        descIn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        descIn.setMaxLines(2);
        if (existing != null && existing.description != null) descIn.setText(existing.description);
        LinearLayout.LayoutParams dslp = new LinearLayout.LayoutParams(-1, -2);
        dslp.topMargin = Home.dp(a, 8);
        box.addView(descIn, dslp);

        EditText photoUrlIn = WebActivity.field(a, "Enlace de foto de perfil (solo URL https://...)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        photoUrlIn.setTextColor(Home.TEXT);
        photoUrlIn.setHintTextColor(Home.MUTED);
        photoUrlIn.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));
        photoUrlIn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        photoUrlIn.setSingleLine(true);
        photoUrlIn.setText(pendingPhotoUrl[0]);
        LinearLayout.LayoutParams phlp = new LinearLayout.LayoutParams(-1, -2);
        phlp.topMargin = Home.dp(a, 8);
        box.addView(photoUrlIn, phlp);

        LinearLayout photoBtnRow = new LinearLayout(a);
        LinearLayout.LayoutParams pbrLp = new LinearLayout.LayoutParams(-1, -2);
        pbrLp.topMargin = Home.dp(a, 6);
        TextView previewUrlBtn = actionBtn(a, "🔗 Probar enlace de foto", Home.CARD_HI, Home.ACCENT_LIGHT);
        previewUrlBtn.setMinimumHeight(Home.dp(a, 48));
        previewUrlBtn.setOnClickListener(v -> {
            String raw = photoUrlIn.getText().toString().trim();
            if (raw.isEmpty()) {
                pendingPhotoUrl[0] = "";
                refreshPreview.run();
                return;
            }
            String norm = normalizePhotoUrl(raw);
            if (norm.isEmpty()) {
                Toast.makeText(a, "El enlace de la foto debe comenzar con http:// o https://", Toast.LENGTH_LONG).show();
                return;
            }
            pendingPhotoUrl[0] = norm;
            refreshPreview.run();
        });
        TextView clearUrlBtn = actionBtn(a, "Quitar foto URL", Home.CARD_HI, 0xFFF87171);
        clearUrlBtn.setMinimumHeight(Home.dp(a, 48));
        clearUrlBtn.setOnClickListener(v -> {
            photoUrlIn.setText("");
            pendingPhotoUrl[0] = "";
            refreshPreview.run();
        });
        LinearLayout.LayoutParams pb1 = new LinearLayout.LayoutParams(0, -2, 1.3f);
        pb1.rightMargin = Home.dp(a, 6);
        photoBtnRow.addView(previewUrlBtn, pb1);
        photoBtnRow.addView(clearUrlBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(photoBtnRow, pbrLp);

        TextView liteNote = new TextView(a);
        liteNote.setText("⚡ Perfil ligero: guarda datos, listas y ajustes. Foto de perfil solo mediante enlace URL (sin ocupar espacio en el dispositivo).");
        liteNote.setTextColor(Home.GREEN);
        liteNote.setTextSize(11f);
        liteNote.setPadding(0, Home.dp(a, 8), 0, Home.dp(a, 2));
        box.addView(liteNote);

        FrameLayout[] tiles = new FrameLayout[BUNDLED_RES.length];
        Runnable paintTiles = () -> {
            for (int i = 0; i < tiles.length; i++) {
                if (tiles[i] == null) continue;
                boolean sel = i == picked[0];
                if (tiles[i] instanceof AnimatedAvatarFrame) {
                    ((AnimatedAvatarFrame) tiles[i]).setBorderStyle(sel ? 3 : 2, sel ? 0xFFFFFFFF : AVATAR_COLORS[i], sel ? Math.max(6, previewLv) : 1);
                }
                tiles[i].setAlpha(sel ? 1f : 0.78f);
            }
        };

        TextView vipLabel = new TextView(a);
        vipLabel.setText("⭐  Elige un emblema ligero");
        vipLabel.setTextColor(Home.ACCENT_LIGHT);
        vipLabel.setTextSize(12);
        vipLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        vipLabel.setPadding(0, Home.dp(a, 10), 0, Home.dp(a, 6));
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

        final String[] pendingPatternHash = {existing != null ? existing.patternHash : ""};
        final boolean[] pendingFingerprint = {existing != null && existing.fingerprintLock};
        final String[] pendingBadgeId = {existing != null ? existing.vipBadgeId : ""};
        final String lockScopeId = existing != null ? existing.id : ("new_profile_" + System.currentTimeMillis());

        boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(a);
        LinearLayout adultLockBox = new LinearLayout(a);
        adultLockBox.setOrientation(LinearLayout.VERTICAL);
        adultLockBox.setPadding(Home.dp(a, 10), Home.dp(a, 10), Home.dp(a, 10), Home.dp(a, 10));
        adultLockBox.setBackground(Home.roundedCard(Home.CARD_HI, Home.BORDER, Home.dp(a, 10)));
        LinearLayout.LayoutParams albLp = new LinearLayout.LayoutParams(-1, -2);
        albLp.topMargin = Home.dp(a, 10);
        adultLockBox.setLayoutParams(albLp);

        TextView adultSecLbl = new TextView(a);
        adultSecLbl.setText("🛡️ Protección Parental Adulto (Patrón + Huella VIP)");
        adultSecLbl.setTextColor(vipUnlocked ? Home.ACCENT_LIGHT : Home.AMBER);
        adultSecLbl.setTextSize(12f);
        adultSecLbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        adultLockBox.addView(adultSecLbl);

        CheckBox bioCheck = new CheckBox(a);
        bioCheck.setText((vipUnlocked ? "🖐️ " : "👑 VIP · 🖐️ ") + "Bloquear con Huella dactilar");
        bioCheck.setTextColor(vipUnlocked ? Home.TEXT : Home.AMBER);
        bioCheck.setChecked(vipUnlocked && pendingFingerprint[0]);
        bioCheck.setOnCheckedChangeListener((bv, checked) -> {
            if (checked && !NexusVipEntitlements.canUseBiometricOrPatternLock(a)) {
                bioCheck.setChecked(false);
                NexusVipEntitlements.showVipUpgradeDialog(a,
                    "La protección parental con Huella y Patrón 3x3 en perfiles de adultos es exclusiva de Nexus VIP (10 USDT/mes).");
                return;
            }
            if (checked && !AdultParentalLock.isBiometricAvailable(a)) {
                bioCheck.setChecked(false);
                Toast.makeText(a, "Este dispositivo no tiene huella biométrica configurada.", Toast.LENGTH_LONG).show();
                return;
            }
            pendingFingerprint[0] = checked;
        });
        adultLockBox.addView(bioCheck);

        TextView patternBtn = actionBtn(a,
            (vipUnlocked ? "🔐 " : "👑 VIP · 🔐 ") + (pendingPatternHash[0].isEmpty() ? "Configurar Patrón 3x3" : "Cambiar Patrón 3x3 ✓"),
            Home.CARD, vipUnlocked ? Home.ACCENT_LIGHT : Home.AMBER);
        patternBtn.setOnClickListener(v -> {
            AdultParentalLock.showPatternCreateDialog(a, lockScopeId, "Patrón del perfil adulto", hashed -> {
                pendingPatternHash[0] = hashed;
                patternBtn.setText("🔐 Patrón 3x3 configurado ✓");
                return kotlin.Unit.INSTANCE;
            });
        });
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(-1, -2);
        ptlp.topMargin = Home.dp(a, 6);
        adultLockBox.addView(patternBtn, ptlp);

        if (!pendingPatternHash[0].isEmpty() && vipUnlocked) {
            TextView remPat = actionBtn(a, "🔓 Quitar Patrón 3x3", Home.CARD, 0xFFF87171);
            remPat.setOnClickListener(v -> {
                pendingPatternHash[0] = "";
                patternBtn.setText("🔐 Configurar Patrón 3x3");
                remPat.setVisibility(View.GONE);
            });
            LinearLayout.LayoutParams rpt = new LinearLayout.LayoutParams(-1, -2);
            rpt.topMargin = Home.dp(a, 6);
            adultLockBox.addView(remPat, rpt);
        }

        adultLockBox.setVisibility(kid.isChecked() ? View.GONE : View.VISIBLE);
        kid.setOnCheckedChangeListener((cv, isKid) -> {
            adultLockBox.setVisibility(isKid ? View.GONE : View.VISIBLE);
            if (isKid) {
                pendingPatternHash[0] = "";
                pendingFingerprint[0] = false;
                bioCheck.setChecked(false);
            }
        });
        box.addView(adultLockBox);

        // Exclusive VIP Profile Badges Selector
        LinearLayout badgeBox = new LinearLayout(a);
        badgeBox.setOrientation(LinearLayout.VERTICAL);
        badgeBox.setPadding(Home.dp(a, 10), Home.dp(a, 10), Home.dp(a, 10), Home.dp(a, 10));
        badgeBox.setBackground(Home.roundedCard(Home.CARD_HI, vipUnlocked ? Home.AMBER : Home.BORDER, Home.dp(a, 10)));
        LinearLayout.LayoutParams bblp = new LinearLayout.LayoutParams(-1, -2);
        bblp.topMargin = Home.dp(a, 10);
        badgeBox.setLayoutParams(bblp);

        TextView badgeLbl = new TextView(a);
        badgeLbl.setText(vipUnlocked
            ? "👑 Insignia Exclusiva de Perfil VIP"
            : "👑 Insignias Exclusivas VIP (Nexus VIP · 10 USDT/mes)");
        badgeLbl.setTextColor(Home.AMBER);
        badgeLbl.setTextSize(12f);
        badgeLbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        badgeBox.addView(badgeLbl);

        HorizontalScrollView badgeScroll = new HorizontalScrollView(a);
        badgeScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout badgeRow = new LinearLayout(a);
        badgeRow.setPadding(0, Home.dp(a, 6), 0, 0);
        Runnable[] paintBadges = new Runnable[1];
        paintBadges[0] = () -> {
            badgeRow.removeAllViews();
            for (NexusVipEntitlements.BadgeDef bd : NexusVipEntitlements.VIP_BADGES) {
                boolean sel = bd.getId().equals(pendingBadgeId[0]);
                TextView chip = new TextView(a);
                chip.setText(bd.getEmoji() + " " + bd.getName() + (sel ? " ✓" : ""));
                chip.setTextColor(sel ? 0xFF0B0B0B : Home.TEXT);
                chip.setTextSize(11.5f);
                chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                chip.setPadding(Home.dp(a, 10), Home.dp(a, 7), Home.dp(a, 10), Home.dp(a, 7));
                chip.setBackground(Home.roundedCard(sel ? Home.AMBER : Home.CARD, sel ? 0xFFFFFFFF : bd.getColor(), Home.dp(a, 16)));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
                clp.rightMargin = Home.dp(a, 6);
                chip.setLayoutParams(clp);
                chip.setOnClickListener(v -> {
                    if (!NexusVipEntitlements.isVipUnlocked(a)) {
                        NexusVipEntitlements.showVipUpgradeDialog(a,
                            "Las insignias exclusivas para perfiles y comentarios («" + bd.getEmoji() + " " + bd.getName() + "») requieren Nexus VIP (10 USDT/mes).");
                        return;
                    }
                    pendingBadgeId[0] = sel ? "" : bd.getId();
                    paintBadges[0].run();
                });
                badgeRow.addView(chip);
            }
        };
        paintBadges[0].run();
        badgeScroll.addView(badgeRow);
        badgeBox.addView(badgeScroll);
        box.addView(badgeBox);

        new AlertDialog.Builder(a)
            .setTitle(existing == null ? App.t(R.string.profiles_create) : App.t(R.string.profiles_edit))
            .setView(sv)
            .setPositiveButton(App.t(R.string.home_save), (d, w) -> {
                String nm = nameIn.getText().toString().trim();
                String nick = nickIn.getText().toString().trim();
                int ageVal = 0;
                try {
                    String ageStr = ageIn.getText().toString().trim();
                    if (!ageStr.isEmpty()) ageVal = Math.max(0, Math.min(120, Integer.parseInt(ageStr)));
                } catch (Exception ignored) { }
                String descVal = descIn.getText().toString().trim();
                String rawPhotoUrl = photoUrlIn.getText().toString().trim();
                String cleanPhotoUrl = normalizePhotoUrl(rawPhotoUrl);
                if (!rawPhotoUrl.isEmpty() && cleanPhotoUrl.isEmpty()) {
                    Toast.makeText(a, "El enlace de la foto debe comenzar con http:// o https://", Toast.LENGTH_LONG).show();
                    return;
                }
                String newPin = pinIn.getText().toString().trim();
                if (!newPin.isEmpty() && (newPin.length() < 4 || newPin.length() > 8)) {
                    Toast.makeText(a, "El PIN debe tener entre 4 y 8 dígitos", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (existing == null) {
                    Profile created = create(nm, picked[0], cleanPhotoUrl, kid.isChecked(), newPin, nick, ageVal, descVal);
                    created.userId = displayId;
                    save(list());
                    String remappedPattern = "";
                    if (!kid.isChecked() && !pendingPatternHash[0].isEmpty()) {
                        remappedPattern = pendingPatternHash[0];
                    }
                    updateSecurityAndBadge(created.id, remappedPattern, !kid.isChecked() && pendingFingerprint[0], pendingBadgeId[0]);
                    switchTo(created.id);
                    Toast.makeText(a, App.t(R.string.profiles_created_ok, created.name), Toast.LENGTH_SHORT).show();
                } else {
                    String pinAction = clearPin[0] ? "" : (newPin.isEmpty() ? null : newPin);
                    update(existing.id, nm, picked[0], cleanPhotoUrl, kid.isChecked(), pinAction, nick, ageVal, descVal);
                    updateSecurityAndBadge(existing.id,
                        kid.isChecked() ? "" : pendingPatternHash[0],
                        !kid.isChecked() && pendingFingerprint[0],
                        pendingBadgeId[0]);
                }
                if (!pendingBadgeId[0].isEmpty() && vipUnlocked) {
                    NexusVipEntitlements.setGlobalBadgeId(a, pendingBadgeId[0]);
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
        if (p == null || !p.hasProtection()) {
            if (onUnlocked != null) onUnlocked.run();
            return;
        }
        if (a == null || a.isFinishing()) return;
        AdultParentalLock.verifyAdultProtection(
            a,
            p.id,
            actionTitle,
            "Ingresa tu autenticación del perfil «" + p.name + "».",
            p.hasPin(),
            candidate -> {
                if (p.verifyPin(candidate)) return true;
                return false;
            },
            p.kidMode ? "" : p.patternHash,
            !p.kidMode && p.fingerprintLock,
            onUnlocked != null ? onUnlocked : () -> { }
        );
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

    // Online 4K image downloads intentionally removed so profiles remain zero-disk-footprint.
}
