package me.champdev.weblock;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * NEXUS OS Levels, XP Progression, Vector Rank Tags, Equippable Animated Circular Frames,
 * Profile Titles, and Collectible Geometric Emblems (no reward chests or gift prompts).
 * 100% local & persistent per active profile in SharedPreferences.
 */
final class LevelsRewards {

    static final class FrameDef {
        final String id, name;
        final int unlockLevel;
        final int[] colors;
        final String tag;

        FrameDef(String id, String name, int unlockLevel, String tag, int... colors) {
            this.id = id;
            this.name = name;
            this.unlockLevel = unlockLevel;
            this.tag = tag;
            this.colors = colors;
        }
    }

    static final class TitleDef {
        final String id, title, desc;
        final int unlockLevel;
        final int color;

        TitleDef(String id, String title, String desc, int unlockLevel, int color) {
            this.id = id;
            this.title = title;
            this.desc = desc;
            this.unlockLevel = unlockLevel;
            this.color = color;
        }
    }

    static final class BadgeDef {
        final String id, name, desc;
        final int unlockLevel, color, tierKind;

        BadgeDef(String id, int tierKind, String name, String desc, int unlockLevel, int color) {
            this.id = id;
            this.tierKind = tierKind;
            this.name = name;
            this.desc = desc;
            this.unlockLevel = unlockLevel;
            this.color = color;
        }
    }

    static final FrameDef[] FRAMES = {
        new FrameDef("default", "Clásico del Perfil", 1, "Nv.1", 0xFF38BDF8),
        new FrameDef("neon_blue", "Azul Eléctrico", 2, "Nv.2", 0xFF2979FF, 0xFF38BDF8),
        new FrameDef("cyber_green", "Esmeralda Cyber", 3, "Nv.3", 0xFF10B981, 0xFF34D399),
        new FrameDef("solar_amber", "Atardecer Ámbar", 4, "Nv.4", 0xFFF59E0B, 0xFFFDE047),
        new FrameDef("ruby_flame", "Rubí Carmesí", 6, "Nv.6", 0xFFEF4444, 0xFFFB7185),
        new FrameDef("geass_purple", "Púrpura Geass", 8, "Nv.8", 0xFFA855F7, 0xFFEC4899),
        new FrameDef("stellar_platinum", "Platino Estelar", 10, "Nv.10", 0xFFE2E8F0, 0xFF94A3B8, 0xFF38BDF8),
        new FrameDef("royal_gold", "Oro Real 24K", 12, "Nv.12", 0xFFFACC15, 0xFFD97706, 0xFFFEF08A),
        new FrameDef("dragon_fire", "Fuego Dragón", 15, "Nv.15", 0xFFDC2626, 0xFFF97316, 0xFFFACC15),
        new FrameDef("nexus_prism", "Prisma Galáctico S+", 20, "Nv.20", 0xFF06B6D4, 0xFF8B5CF6, 0xFFEC4899, 0xFFFACC15)
    };

    static final TitleDef[] TITLES = {
        new TitleDef("t1", "Espectador Nexus", "Tu aventura comienza aquí", 1, 0xFF94A3B8),
        new TitleDef("t2", "Cazador de Estrenos", "Siempre listo para el próximo capítulo", 2, 0xFF38BDF8),
        new TitleDef("t3", "Explorador IPTV", "Navegante de canales en vivo", 3, 0xFF34D399),
        new TitleDef("t4", "Otaku Nocturno", "Amante del anime sin límites", 4, 0xFFF472B6),
        new TitleDef("t5", "Guerrero Sayayin", "Poder de reproducción desatado", 5, 0xFF3B82F6),
        new TitleDef("t7", "Ninja de Sombra", "Rápido incluso en red lenta", 7, 0xFF2DD4BF),
        new TitleDef("t9", "Maestro del Cine", "Experto en catálogos y colecciones", 9, 0xFFA855F7),
        new TitleDef("t11", "Señor del Streaming", "Dominio total de addons y fuentes", 11, 0xFFF59E0B),
        new TitleDef("t13", "Coleccionista 4K", "Solo lo mejor para tu galería local", 13, 0xFFE2E8F0),
        new TitleDef("t16", "Comandante WARP", "Privacidad y velocidad blindadas", 16, 0xFFEF4444),
        new TitleDef("t20", "Arquitecto Nexus", "Élite legendaria de la plataforma", 20, 0xFFFACC15),
        new TitleDef("t25", "Leyenda Inmortal S+", "Rango máximo absoluto en NEXUS OS", 25, 0xFF06B6D4)
    };

    static final BadgeDef[] BADGES = {
        new BadgeDef("b1", 0, "Cinéfilo", "Desbloqueado en Nivel 1", 1, 0xFF38BDF8),
        new BadgeDef("b2", 1, "Rayo Nexus", "Desbloqueado en Nivel 2", 2, 0xFF2979FF),
        new BadgeDef("b3", 1, "Pulso Constante", "Desbloqueado en Nivel 3", 3, 0xFFF97316),
        new BadgeDef("b4", 2, "Espíritu Otaku", "Desbloqueado en Nivel 4", 4, 0xFFF472B6),
        new BadgeDef("b5", 2, "Diamante HD", "Desbloqueado en Nivel 5", 5, 0xFF06B6D4),
        new BadgeDef("b6", 3, "Alma Dragón", "Desbloqueado en Nivel 7", 7, 0xFF10B981),
        new BadgeDef("b7", 3, "Maestro Addon", "Desbloqueado en Nivel 9", 9, 0xFFA855F7),
        new BadgeDef("b8", 4, "Escudo WARP", "Desbloqueado en Nivel 11", 11, 0xFF34D399),
        new BadgeDef("b9", 4, "Bóveda Pro", "Desbloqueado en Nivel 13", 13, 0xFF3B82F6),
        new BadgeDef("b10", 5, "Corona Real", "Desbloqueado en Nivel 16", 16, 0xFFFACC15),
        new BadgeDef("b11", 5, "Turbo S+", "Desbloqueado en Nivel 20", 20, 0xFFEF4444),
        new BadgeDef("b12", 6, "Mito Inmortal", "Desbloqueado en Nivel 25", 25, 0xFFEC4899)
    };

    static final class MissionDef {
        final String id, title, desc, statKey;
        final int target, rewardXp, tierKind, accent;

        MissionDef(String id, String title, String desc, String statKey, int target, int rewardXp, int tierKind, int accent) {
            this.id = id;
            this.title = title;
            this.desc = desc;
            this.statKey = statKey;
            this.target = target;
            this.rewardXp = rewardXp;
            this.tierKind = tierKind;
            this.accent = accent;
        }
    }

    static final MissionDef[] MISSIONS = {
        new MissionDef("m_first_party", "Primera Sala Watch Party", "Crea o inicia tu primera sala sincronizada con amigos", "watch_party_created", 1, 150, 3, 0xFF818CF8),
        new MissionDef("m_first_dl", "Primera Descarga Offline", "Completa tu primera descarga de video, HLS o torrent", "downloads_done", 1, 125, 2, 0xFF34D399),
        new MissionDef("m_first_share", "Puente Wi-Fi / Bluetooth", "Envía o comparte un archivo desde Radar Cercano", "shared", 1, 125, 1, 0xFF38BDF8),
        new MissionDef("m_translator", "Traductor Ninja", "Traduce al menos 1 página de manga o archivo de subtítulos", "translated", 1, 140, 2, 0xFFF472B6),
        new MissionDef("m_iptv", "Explorador Mundial IPTV", "Sintoniza 3 canales IPTV en vivo", "iptv", 3, 100, 1, 0xFF22D3EE),
        new MissionDef("m_mylist", "Coleccionista Mi Lista", "Guarda 3 títulos en Mi Lista", "mylist", 3, 90, 0, 0xFFF59E0B),
        new MissionDef("m_marathon", "Maratón Legendario", "Reproduce 5 películas o capítulos completos", "watched", 5, 220, 4, 0xFFEC4899),
        new MissionDef("m_host_supreme", "Anfitrión Supremo Watch Party", "Organiza 3 salas de visionado conjunto", "watch_party_created", 3, 300, 5, 0xFFFACC15)
    };

    static int missionProgress(MissionDef m) {
        return m == null ? 0 : Math.min(m.target, statCount(m.statKey));
    }

    static boolean isMissionCompleted(MissionDef m) {
        return m != null && statCount(m.statKey) >= m.target;
    }

    static boolean isMissionClaimed(String missionId) {
        return App.prefs != null && missionId != null && App.prefs.getBoolean(pKey("mission_claimed_" + missionId), false);
    }

    static synchronized boolean claimMission(String missionId) {
        if (missionId == null || App.prefs == null) return false;
        MissionDef target = null;
        for (MissionDef m : MISSIONS) {
            if (m.id.equals(missionId)) { target = m; break; }
        }
        if (target == null || !isMissionCompleted(target) || isMissionClaimed(missionId)) return false;
        App.prefs.edit().putBoolean(pKey("mission_claimed_" + missionId), true).apply();
        Profiles.awardXp(target.rewardXp, true);
        return true;
    }

    static int claimableMissionsCount() {
        int n = 0;
        for (MissionDef m : MISSIONS) if (isMissionCompleted(m) && !isMissionClaimed(m.id)) n++;
        return n;
    }

    // ---- XP & Level Mathematics ----

    static int xpNeededForLevel(int level) {
        return 80 + Math.max(0, level - 1) * 35;
    }

    static int levelForXp(int totalXp) {
        int rem = Math.max(0, totalXp);
        int lv = 1;
        while (lv < 100) {
            int need = xpNeededForLevel(lv);
            if (rem < need) break;
            rem -= need;
            lv++;
        }
        return lv;
    }

    static int xpIntoLevel(int totalXp) {
        int rem = Math.max(0, totalXp);
        int lv = 1;
        while (lv < 100) {
            int need = xpNeededForLevel(lv);
            if (rem < need) return rem;
            rem -= need;
            lv++;
        }
        return rem;
    }

    static float xpMultiplier(int level) {
        if (level >= 15) return 1.50f;
        if (level >= 7) return 1.25f;
        if (level >= 3) return 1.10f;
        return 1.0f;
    }

    static String rankName(int lv) {
        if (lv >= 30) return "NEXUS S+";
        if (lv >= 21) return "Leyenda";
        if (lv >= 16) return "Gran Maestro";
        if (lv >= 12) return "Maestro";
        if (lv >= 9) return "Élite";
        if (lv >= 6) return "Veterano";
        if (lv >= 4) return "Cazador";
        if (lv >= 2) return "Explorador";
        return "Novato";
    }

    static int rankColor(int lv) {
        if (lv >= 30) return 0xFF06B6D4;
        if (lv >= 21) return 0xFFFACC15;
        if (lv >= 16) return 0xFFEC4899;
        if (lv >= 12) return 0xFFEF4444;
        if (lv >= 9) return 0xFFF59E0B;
        if (lv >= 6) return 0xFFA855F7;
        if (lv >= 4) return 0xFF34D399;
        if (lv >= 2) return 0xFF38BDF8;
        return 0xFF94A3B8;
    }

    static int rankTier(int lv) {
        if (lv >= 25) return 6;
        if (lv >= 20) return 5;
        if (lv >= 12) return 4;
        if (lv >= 8) return 3;
        if (lv >= 4) return 2;
        if (lv >= 2) return 1;
        return 0;
    }

    // ---- Per-Profile Persistence Helpers ----

    private static String pKey(String suffix) {
        return "lvl_" + Profiles.current().id + "_" + suffix;
    }

    static void recordStat(String statKey, int delta) {
        try {
            String k = pKey("stat_" + statKey);
            int next = Math.max(0, App.prefs.getInt(k, 0) + delta);
            App.prefs.edit().putInt(k, next).apply();
        } catch (Throwable ignored) { }
    }

    static int statCount(String statKey) {
        switch (statKey) {
            case "watched":
                return Math.max(Profiles.current().watched, App.prefs.getInt(pKey("stat_watched"), 0));
            case "mylist":
                return Catalog.mine().size();
            case "addons":
                return StremioAddons.activeCount() + SeanimeExtensions.activeCount();
            case "favs":
                return Sites.favorites().size();
            default:
                return App.prefs.getInt(pKey("stat_" + statKey), 0);
        }
    }

    static String equippedFrameId() {
        String id = App.prefs.getString(pKey("frame"), "default");
        FrameDef def = findFrame(id);
        return Profiles.current().level() >= def.unlockLevel ? def.id : "default";
    }

    static void equipFrame(String id) {
        App.prefs.edit().putString(pKey("frame"), id).apply();
    }

    static FrameDef findFrame(String id) {
        for (FrameDef f : FRAMES) if (f.id.equals(id)) return f;
        return FRAMES[0];
    }

    static FrameDef equippedFrame() {
        return findFrame(equippedFrameId());
    }

    static String equippedTitleId() {
        String id = App.prefs.getString(pKey("title"), "t1");
        TitleDef def = findTitle(id);
        return Profiles.current().level() >= def.unlockLevel ? def.id : "t1";
    }

    static void equipTitle(String id) {
        App.prefs.edit().putString(pKey("title"), id).apply();
    }

    static TitleDef findTitle(String id) {
        for (TitleDef t : TITLES) if (t.id.equals(id)) return t;
        return TITLES[0];
    }

    static String equippedTitleText() {
        return findTitle(equippedTitleId()).title;
    }

    static int unlockedBadgesCount(int lv) {
        int n = 0;
        for (BadgeDef b : BADGES) if (lv >= b.unlockLevel) n++;
        return n;
    }

    static final int SWIPE_BAR_MIN_LEVEL = 1;
    static final int VOL_300_MIN_LEVEL = 1;

    static boolean isSwipeBarUnlocked() {
        return true;
    }

    static boolean isVolume300Unlocked() {
        return true;
    }

    static boolean isSwipeBarEnabled() {
        return App.prefs.getBoolean(pKey("swipe_bar_on"), true);
    }

    static void setSwipeBarEnabled(boolean on) {
        App.prefs.edit().putBoolean(pKey("swipe_bar_on"), on).apply();
    }

    static boolean needsLevel10BarPrompt() {
        return false;
    }

    static void markLevel10BarPromptShown() {
        App.prefs.edit().putBoolean(pKey("swipe_bar_prompted"), true).apply();
    }

    static void onLevelUp(int oldLv, int newLv) {
        if (newLv <= oldLv) return;
        final List<String> unlocked = new ArrayList<>();
        for (FrameDef f : FRAMES) if (f.unlockLevel > oldLv && f.unlockLevel <= newLv) unlocked.add("Marco " + f.name);
        for (TitleDef t : TITLES) if (t.unlockLevel > oldLv && t.unlockLevel <= newLv) unlocked.add("Título \"" + t.title + "\"");
        for (BadgeDef b : BADGES) if (b.unlockLevel > oldLv && b.unlockLevel <= newLv) unlocked.add("Emblema " + b.name);
        App.main.post(() -> {
            Toast.makeText(App.app, App.t(R.string.levels_levelup_toast, newLv, rankName(newLv)), Toast.LENGTH_LONG).show();
            if (!unlocked.isEmpty()) {
                Toast.makeText(App.app, App.t(R.string.levels_unlock_toast, TextUtils.join(" · ", unlocked)), Toast.LENGTH_LONG).show();
            }
        });
    }

    /** Creates a framed circular drawable fallback when needed. */
    static GradientDrawable frameDrawable(Context c, int fallbackColor, int strokeDp, FrameDef f) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(Home.CARD);
        int st = strokeDp > 0 ? Math.max(1, Home.dp(c, strokeDp)) : 0;
        int col = (f == null || "default".equals(f.id) || f.colors.length == 0) ? fallbackColor : f.colors[0];
        if (st > 0) gd.setStroke(st, col);
        return gd;
    }

    // ---- Professional Vector Level Tag & Geometric Crest Components (Zero Emojis) ----

    /**
     * Builds a sleek metallic-bevel pill tag displaying a custom Canvas geometric crest
     * + bold uppercase tier label (e.g. "NV. 12 · MAESTRO" or compact "NV. 12").
     */
    static LinearLayout createLevelTagView(Context c, int level, boolean compact) {
        int col = rankColor(level);
        int darkFill = blendDark(col, 0.22f);
        int midFill = blendDark(col, 0.36f);

        LinearLayout pill = new LinearLayout(c);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(
            Home.dp(c, compact ? 6 : 8),
            Home.dp(c, compact ? 3 : 4),
            Home.dp(c, compact ? 7 : 10),
            Home.dp(c, compact ? 3 : 4)
        );

        GradientDrawable bg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{midFill, darkFill}
        );
        bg.setCornerRadius(Home.dp(c, 99));
        bg.setStroke(Math.max(1, Home.dp(c, 1)), applyAlpha(col, 210));
        pill.setBackground(bg);

        LevelCrestView crest = new LevelCrestView(c, rankTier(level), col);
        int cSz = Home.dp(c, compact ? 13 : 15);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(cSz, cSz);
        clp.rightMargin = Home.dp(c, compact ? 4 : 6);
        pill.addView(crest, clp);

        TextView label = new TextView(c);
        String txt = compact
            ? ("NV." + level)
            : ("NV." + level + "  ·  " + rankName(level).toUpperCase(Locale.ROOT));
        label.setText(txt);
        label.setTextColor(blendLight(col, 0.72f));
        label.setTextSize(compact ? 9.5f : 10.5f);
        label.setLetterSpacing(0.06f);
        label.setSingleLine(true);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        pill.addView(label);
        return pill;
    }

    /** Custom geometric Canvas crest scaled by tier (Diamond -> Shield -> Winged Chevron -> Crowned Star -> Sovereign Hex). */
    static final class LevelCrestView extends View {
        private final int tier;
        private final int accent;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Path innerPath = new Path();

        LevelCrestView(Context c, int tier, int accent) {
            super(c);
            this.tier = Math.max(0, tier);
            this.accent = accent;
            fillPaint.setStyle(Paint.Style.FILL);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            corePaint.setStyle(Paint.Style.FILL);
            corePaint.setColor(0xFFFFFFFF);
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 2 || h <= 2) return;
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float r = Math.min(w, h) * 0.44f;

            fillPaint.setShader(new LinearGradient(0, 0, w, h,
                blendLight(accent, 0.35f), blendDark(accent, 0.7f), Shader.TileMode.CLAMP));
            strokePaint.setStrokeWidth(Math.max(1.2f, r * 0.16f));
            strokePaint.setColor(blendLight(accent, 0.75f));

            path.reset();
            innerPath.reset();

            if (tier <= 0) {
                // Tier 0: Crisp Diamond
                path.moveTo(cx, cy - r);
                path.lineTo(cx + r, cy);
                path.lineTo(cx, cy + r);
                path.lineTo(cx - r, cy);
                path.close();
                canvas.drawPath(path, fillPaint);
                canvas.drawPath(path, strokePaint);
                canvas.drawCircle(cx, cy, r * 0.22f, corePaint);
            } else if (tier == 1) {
                // Tier 1: Dual Chevron / Kinetic Octagon
                for (int i = 0; i < 6; i++) {
                    double a = Math.toRadians(60 * i - 90);
                    float px = cx + (float) Math.cos(a) * r;
                    float py = cy + (float) Math.sin(a) * r;
                    if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
                }
                path.close();
                canvas.drawPath(path, fillPaint);
                canvas.drawPath(path, strokePaint);
                innerPath.moveTo(cx - r * 0.42f, cy + r * 0.12f);
                innerPath.lineTo(cx, cy - r * 0.32f);
                innerPath.lineTo(cx + r * 0.42f, cy + r * 0.12f);
                strokePaint.setColor(0xFFFFFFFF);
                canvas.drawPath(innerPath, strokePaint);
            } else if (tier == 2) {
                // Tier 2: Twin-edge Shield
                drawShieldPath(path, cx, cy, r);
                canvas.drawPath(path, fillPaint);
                canvas.drawPath(path, strokePaint);
                corePaint.setAlpha(235);
                innerPath.moveTo(cx, cy - r * 0.48f);
                innerPath.lineTo(cx + r * 0.32f, cy + r * 0.04f);
                innerPath.lineTo(cx, cy + r * 0.48f);
                innerPath.lineTo(cx - r * 0.32f, cy + r * 0.04f);
                innerPath.close();
                canvas.drawPath(innerPath, corePaint);
            } else if (tier == 3) {
                // Tier 3: Winged Shield with Double Chevron
                drawShieldPath(path, cx, cy, r);
                canvas.drawPath(path, fillPaint);
                canvas.drawPath(path, strokePaint);
                strokePaint.setColor(0xFFFFFFFF);
                strokePaint.setStrokeWidth(Math.max(1.3f, r * 0.18f));
                innerPath.moveTo(cx - r * 0.42f, cy + r * 0.08f);
                innerPath.lineTo(cx, cy - r * 0.35f);
                innerPath.lineTo(cx + r * 0.42f, cy + r * 0.08f);
                canvas.drawPath(innerPath, strokePaint);
                canvas.drawCircle(cx, cy + r * 0.35f, r * 0.14f, corePaint);
            } else if (tier == 4) {
                // Tier 4: Crowned Crest
                drawShieldPath(path, cx, cy + r * 0.06f, r * 0.92f);
                canvas.drawPath(path, fillPaint);
                canvas.drawPath(path, strokePaint);
                drawStarPath(innerPath, cx, cy + r * 0.04f, r * 0.44f, r * 0.2f, 4);
                canvas.drawPath(innerPath, corePaint);
            } else if (tier == 5) {
                // Tier 5: Crown Emblem
                path.moveTo(cx - r * 0.88f, cy + r * 0.65f);
                path.lineTo(cx - r * 0.95f, cy - r * 0.42f);
                path.lineTo(cx - r * 0.38f, cy + r * 0.05f);
                path.lineTo(cx, cy - r * 0.78f);
                path.lineTo(cx + r * 0.38f, cy + r * 0.05f);
                path.lineTo(cx + r * 0.95f, cy - r * 0.42f);
                path.lineTo(cx + r * 0.88f, cy + r * 0.65f);
                path.close();
                canvas.drawPath(path, fillPaint);
                canvas.drawPath(path, strokePaint);
                canvas.drawCircle(cx, cy + r * 0.28f, r * 0.18f, corePaint);
            } else {
                // Tier 6+: Sovereign Aurora Hex Crest
                for (int i = 0; i < 6; i++) {
                    double a = Math.toRadians(60 * i - 90);
                    float px = cx + (float) Math.cos(a) * r;
                    float py = cy + (float) Math.sin(a) * r;
                    if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
                }
                path.close();
                canvas.drawPath(path, fillPaint);
                canvas.drawPath(path, strokePaint);
                drawStarPath(innerPath, cx, cy, r * 0.58f, r * 0.24f, 6);
                canvas.drawPath(innerPath, corePaint);
            }
        }

        private static void drawShieldPath(Path p, float cx, float cy, float r) {
            p.moveTo(cx, cy - r);
            p.lineTo(cx + r * 0.86f, cy - r * 0.65f);
            p.lineTo(cx + r * 0.78f, cy + r * 0.22f);
            p.lineTo(cx, cy + r);
            p.lineTo(cx - r * 0.78f, cy + r * 0.22f);
            p.lineTo(cx - r * 0.86f, cy - r * 0.65f);
            p.close();
        }

        private static void drawStarPath(Path p, float cx, float cy, float outerR, float innerR, int points) {
            for (int i = 0; i < points * 2; i++) {
                double a = Math.toRadians(i * (180.0 / points) - 90.0);
                float rad = (i % 2 == 0) ? outerR : innerR;
                float px = cx + (float) Math.cos(a) * rad;
                float py = cy + (float) Math.sin(a) * rad;
                if (i == 0) p.moveTo(px, py); else p.lineTo(px, py);
            }
            p.close();
        }
    }

    static int applyAlpha(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)), Color.red(color), Color.green(color), Color.blue(color));
    }

    static int blendDark(int color, float factor) {
        int r = Math.round(Color.red(color) * factor);
        int g = Math.round(Color.green(color) * factor);
        int b = Math.round(Color.blue(color) * factor);
        return Color.rgb(Math.max(8, r), Math.max(12, g), Math.max(20, b));
    }

    static int blendLight(int color, float mixWhite) {
        float inv = 1f - mixWhite;
        int r = Math.round(Color.red(color) * inv + 255 * mixWhite);
        int g = Math.round(Color.green(color) * inv + 255 * mixWhite);
        int b = Math.round(Color.blue(color) * inv + 255 * mixWhite);
        return Color.rgb(Math.min(255, r), Math.min(255, g), Math.min(255, b));
    }

    // ---- Full Interactive Levels, Animated Frames & Emblems Dialog (Zero Reward Chests) ----

    static void show(Home a, Runnable onUpdated) {
        show(a, 0, onUpdated);
    }

    static void showMissions(Home a, Runnable onUpdated) {
        show(a, 3, onUpdated);
    }

    static void show(Home a, int initialTab, Runnable onUpdated) {
        if (a == null || a.isFinishing()) return;
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 14), Home.dp(a, 10), Home.dp(a, 14), Home.dp(a, 10));

        final LinearLayout headerSlot = new LinearLayout(a);
        headerSlot.setOrientation(LinearLayout.VERTICAL);
        root.addView(headerSlot);

        // 4 Clean Category Tabs: Niveles / Marcos / Emblemas / Misiones
        final int[] activeTab = {Math.max(0, Math.min(3, initialTab))};
        String[] tabLabels = {"Niveles", "Marcos", "Emblemas", "🎯 Misiones"};
        LinearLayout tabRow = new LinearLayout(a);
        LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(-1, -2);
        trp.topMargin = Home.dp(a, 10);
        trp.bottomMargin = Home.dp(a, 8);
        root.addView(tabRow, trp);

        ScrollView scroll = new ScrollView(a);
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, Home.dp(a, 370)));

        Runnable[] render = new Runnable[1];
        TextView[] tabBtns = new TextView[tabLabels.length];
        for (int i = 0; i < tabLabels.length; i++) {
            final int idx = i;
            TextView b = new TextView(a);
            b.setText(tabLabels[i]);
            b.setTextSize(11);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine();
            b.setEllipsize(TextUtils.TruncateAt.END);
            b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            b.setPadding(Home.dp(a, 6), Home.dp(a, 9), Home.dp(a, 6), Home.dp(a, 9));
            b.setFocusable(true);
            b.setClickable(true);
            AnimUtil.attachPressSpring(b);
            b.setOnClickListener(v -> {
                activeTab[0] = idx;
                render[0].run();
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i < tabLabels.length - 1) blp.rightMargin = Home.dp(a, 5);
            tabRow.addView(b, blp);
            tabBtns[i] = b;
        }

        Runnable notifyUpdate = () -> {
            if (onUpdated != null) onUpdated.run();
        };

        render[0] = () -> {
            Profiles.Profile p = Profiles.current();
            int lv = p.level();
            int curXp = xpIntoLevel(p.xp);
            int needXp = xpNeededForLevel(lv);
            FrameDef eqFrame = equippedFrame();
            int frameCol = "default".equals(eqFrame.id) ? p.color() : eqFrame.colors[0];

            for (int i = 0; i < tabBtns.length; i++) {
                boolean on = i == activeTab[0];
                tabBtns[i].setBackground(Home.rounded(on ? Home.ACCENT : Home.CARD, Home.dp(a, 14)));
                tabBtns[i].setTextColor(on ? 0xFFFFFFFF : Home.MUTED);
            }

            headerSlot.removeAllViews();
            LinearLayout card = new LinearLayout(a);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(Home.dp(a, 12), Home.dp(a, 12), Home.dp(a, 12), Home.dp(a, 12));
            GradientDrawable hbg = new GradientDrawable();
            hbg.setColor(Home.CARD);
            hbg.setCornerRadius(Home.dp(a, 14));
            hbg.setStroke(Home.dp(a, 1), frameCol);
            card.setBackground(hbg);

            LinearLayout top = new LinearLayout(a);
            top.setGravity(Gravity.CENTER_VERTICAL);
            FrameLayout av = Profiles.circularAvatar(a, p.photoPath, p.bundledRes(), frameCol, 60, 3, lv);
            LinearLayout.LayoutParams avp = new LinearLayout.LayoutParams(Home.dp(a, 60), Home.dp(a, 60));
            avp.rightMargin = Home.dp(a, 12);
            top.addView(av, avp);

            LinearLayout info = new LinearLayout(a);
            info.setOrientation(LinearLayout.VERTICAL);

            LinearLayout nameRow = new LinearLayout(a);
            nameRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView nameTv = new TextView(a);
            nameTv.setText(p.name);
            nameTv.setTextColor(Home.TEXT);
            nameTv.setTextSize(16);
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            nameTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            nameRow.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1));
            nameRow.addView(createLevelTagView(a, lv, false));
            info.addView(nameRow);

            TitleDef eqTitle = findTitle(equippedTitleId());
            TextView titleTv = new TextView(a);
            titleTv.setText("« " + eqTitle.title + " »  ·  Multiplicador XP x" + String.format(Locale.US, "%.2g", xpMultiplier(lv)));
            titleTv.setTextColor(eqTitle.color);
            titleTv.setTextSize(12);
            titleTv.setPadding(0, Home.dp(a, 3), 0, Home.dp(a, 5));
            info.addView(titleTv);

            ProgressBar xpBar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
            xpBar.setMax(needXp);
            xpBar.setProgress(curXp);
            xpBar.setProgressTintList(ColorStateList.valueOf(frameCol));
            xpBar.setProgressBackgroundTintList(ColorStateList.valueOf(0x28FFFFFF));
            info.addView(xpBar, new LinearLayout.LayoutParams(-1, Home.dp(a, 5)));

            TextView xpSub = new TextView(a);
            xpSub.setText(curXp + " / " + needXp + " XP hacia Nivel " + (lv + 1) + "  ·  Total: " + p.xp + " XP");
            xpSub.setTextColor(Home.MUTED);
            xpSub.setTextSize(10.5f);
            xpSub.setPadding(0, Home.dp(a, 4), 0, 0);
            info.addView(xpSub);

            top.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(top);
            headerSlot.addView(card);

            body.removeAllViews();
            if (activeTab[0] == 0) {
                buildLevelsLadderTab(a, body, lv);
            } else if (activeTab[0] == 1) {
                buildFramesAndTitlesTab(a, body, p, lv, render[0], notifyUpdate);
            } else if (activeTab[0] == 2) {
                buildStatsAndBadgesTab(a, body, lv);
            } else {
                buildMissionsTab(a, body, render[0], notifyUpdate);
            }
        };

        render[0].run();

        new AlertDialog.Builder(a)
            .setTitle(App.t(R.string.levels_title))
            .setView(root)
            .setNegativeButton(App.t(R.string.home_close), null)
            .show();
    }

    private static void buildLevelsLadderTab(Home a, LinearLayout body, int lv) {
        addSectionTitle(a, body, "Cómo ganar XP automáticamente");
        String[][] sources = {
            {"Reproducir películas o capítulos", "+25 XP base por reproducción"},
            {"Leer capítulos de manga", "+15 XP por capítulo leído"},
            {"Descargar videos, torrents o mangas offline", "+20 XP por descarga"},
            {"Ver canales IPTV en vivo", "+15 XP por sintonización"},
            {"Compartir archivos por Radar Cercano / Wi-Fi", "+25 XP por envío"},
            {"Personalizar tu foto de perfil circular", "+15 XP al editar avatar"}
        };
        for (String[] src : sources) {
            body.addView(vectorInfoRow(a, 1, Home.ACCENT_LIGHT, src[0], src[1], true, "AUTO", Home.CARD_HI, Home.ACCENT_LIGHT, null));
        }

        addSectionTitle(a, body, "Escalera de Niveles, Rangos y Ventajas (Nv.1 - Nv.30+)");
        String[][] roadmap = {
            {"1", "Rango Novato", "Marco animado Clásico + Título Espectador Nexus + Emblema Cinéfilo"},
            {"2", "Rango Explorador", "Marco Azul Eléctrico + Título Cazador de Estrenos + Emblema Rayo"},
            {"3", "Impulso XP x1.10", "Bono permanente x1.10 XP + Marco Esmeralda Cyber + Título Explorador IPTV"},
            {"4", "Rango Cazador", "Marco Atardecer Ámbar + Escudo Cazador + Emblema Espíritu Otaku"},
            {"5", "Estabilidad HD", "Título Guerrero Sayayin + Emblema Diamante HD"},
            {"6", "Rango Veterano", "Marco Rubí Carmesí + Etiqueta de Rango Púrpura"},
            {"7", "Impulso XP x1.25", "Multiplicador XP x1.25 + Título Ninja de Sombra + Emblema Alma Dragón"},
            {"8", "Poder Geass", "Marco animado Púrpura Geass + Cresta Alada Doble"},
            {"9", "Rango Élite", "Título Maestro del Cine + Emblema Maestro Addon"},
            {"10", "Platino Estelar", "Desbloquea el exclusivo Marco Platino Estelar y Cresta Imperial"},
            {"11", "Dominio Streaming", "Título Señor del Streaming + Emblema Escudo WARP"},
            {"12", "Rango Maestro", "Marco animado Oro Real 24K + Cresta Real con Corona"},
            {"13", "Coleccionista 4K", "Título Coleccionista 4K + Emblema Bóveda Pro"},
            {"15", "Modo Épico XP x1.50", "Desbloquea Marco Fuego Dragón, Título legendario y XP x1.50 permanente (Volumen 300% sin distorsión activo desde Nv.1)"},
            {"16", "Rango Gran Maestro", "Título Comandante WARP + Emblema Corona Real"},
            {"20", "Prisma Galáctico S+", "Marco animado Prisma S+ + Título Arquitecto Nexus + Emblema Turbo"},
            {"21", "Rango Leyenda", "Etiqueta Dorada de Rango Leyenda en todo tu perfil"},
            {"25", "Mito Inmortal", "Título Leyenda Inmortal S+ + Emblema Hexagonal Mito Inmortal"},
            {"30", "NEXUS S+ Definitivo", "Rango supremo absoluto NEXUS S+ en toda la aplicación"}
        };
        for (String[] row : roadmap) {
            int reqLv = Integer.parseInt(row[0]);
            boolean un = lv >= reqLv;
            int col = rankColor(reqLv);
            body.addView(levelMilestoneRow(a, reqLv, row[1], row[2], un, col));
        }
    }

    private static void buildFramesAndTitlesTab(Home a, LinearLayout body, Profiles.Profile p, int lv, Runnable refresh, Runnable notify) {
        addSectionTitle(a, body, "Marcos Esculpidos y Animados para tu Perfil (" + FRAMES.length + ")");
        String eqFrame = equippedFrameId();
        for (FrameDef f : FRAMES) {
            boolean unlocked = lv >= f.unlockLevel;
            boolean equipped = eqFrame.equals(f.id);
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Home.dp(a, 10), Home.dp(a, 10), Home.dp(a, 10), Home.dp(a, 10));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(equipped ? Home.CARD_HI : Home.CARD);
            bg.setCornerRadius(Home.dp(a, 12));
            bg.setStroke(Home.dp(a, equipped ? 2 : 1), equipped ? f.colors[0] : Home.BORDER);
            row.setBackground(bg);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = Home.dp(a, 7);
            row.setLayoutParams(rlp);

            int ringCol = "default".equals(f.id) ? p.color() : f.colors[0];
            FrameLayout preview = Profiles.circularAvatar(a, p.photoPath, p.bundledRes(), ringCol, 56, 3, Math.max(lv, f.unlockLevel), f.id);
            LinearLayout.LayoutParams pvp = new LinearLayout.LayoutParams(Home.dp(a, 56), Home.dp(a, 56));
            pvp.rightMargin = Home.dp(a, 11);
            row.addView(preview, pvp);

            LinearLayout col = new LinearLayout(a);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(a);
            t.setText(f.name);
            t.setTextColor(unlocked ? Home.TEXT : Home.MUTED);
            t.setTextSize(13);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            col.addView(t);
            TextView s = new TextView(a);
            s.setText(unlocked ? "Desbloqueado (" + f.tag + ") · Diseño ornamental real" : "Se desbloquea en Nivel " + f.unlockLevel);
            s.setTextColor(unlocked ? Home.GREEN : Home.MUTED);
            s.setTextSize(11);
            col.addView(s);
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));

            TextView btn = new TextView(a);
            btn.setText(equipped ? "Equipado" : (unlocked ? "Equipar" : f.tag));
            btn.setTextColor(equipped ? Home.GREEN : (unlocked ? 0xFFFFFFFF : Home.MUTED));
            btn.setTextSize(11);
            btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            btn.setPadding(Home.dp(a, 10), Home.dp(a, 6), Home.dp(a, 10), Home.dp(a, 6));
            btn.setBackground(Home.rounded(equipped ? 0x2234D399 : (unlocked ? Home.ACCENT : Home.CARD_HI), Home.dp(a, 10)));
            row.addView(btn);

            if (unlocked && !equipped) {
                row.setFocusable(true);
                row.setClickable(true);
                AnimUtil.attachPressSpring(row);
                row.setOnClickListener(v -> {
                    equipFrame(f.id);
                    Toast.makeText(a, "Marco animado equipado: " + f.name, Toast.LENGTH_SHORT).show();
                    refresh.run();
                    notify.run();
                });
            }
            body.addView(row);
        }

        addSectionTitle(a, body, "Títulos de Perfil (" + TITLES.length + ")");
        String eqTitle = equippedTitleId();
        for (TitleDef t : TITLES) {
            boolean unlocked = lv >= t.unlockLevel;
            boolean equipped = eqTitle.equals(t.id);
            body.addView(vectorInfoRow(a, rankTier(t.unlockLevel), t.color,
                t.title + " (Nv." + t.unlockLevel + ")", t.desc, unlocked,
                equipped ? "Equipado" : (unlocked ? "Equipar" : "Nv." + t.unlockLevel),
                equipped ? 0x2234D399 : (unlocked ? Home.ACCENT : Home.CARD_HI),
                equipped ? Home.GREEN : (unlocked ? 0xFFFFFFFF : Home.MUTED),
                unlocked && !equipped ? v -> {
                    equipTitle(t.id);
                    Toast.makeText(a, "Título equipado: " + t.title, Toast.LENGTH_SHORT).show();
                    refresh.run();
                    notify.run();
                } : null));
        }
    }

    private static void buildStatsAndBadgesTab(Home a, LinearLayout body, int lv) {
        addSectionTitle(a, body, "Emblemas de Rango Desbloqueables (" + unlockedBadgesCount(lv) + "/" + BADGES.length + ")");
        LinearLayout grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = null;
        for (int i = 0; i < BADGES.length; i++) {
            BadgeDef b = BADGES[i];
            boolean un = lv >= b.unlockLevel;
            if (i % 3 == 0) {
                row = new LinearLayout(a);
                grid.addView(row);
            }
            LinearLayout cell = new LinearLayout(a);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(Home.dp(a, 6), Home.dp(a, 10), Home.dp(a, 6), Home.dp(a, 9));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(un ? Home.CARD_HI : Home.CARD);
            bg.setCornerRadius(Home.dp(a, 10));
            bg.setStroke(Home.dp(a, 1), un ? b.color : Home.BORDER);
            cell.setBackground(bg);
            cell.setAlpha(un ? 1f : 0.45f);

            LevelCrestView emblem = new LevelCrestView(a, b.tierKind, un ? b.color : Home.MUTED);
            int eSz = Home.dp(a, 24);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(eSz, eSz);
            elp.bottomMargin = Home.dp(a, 4);
            cell.addView(emblem, elp);

            TextView nm = new TextView(a);
            nm.setText(b.name);
            nm.setTextColor(un ? Home.TEXT : Home.MUTED);
            nm.setTextSize(10);
            nm.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            nm.setGravity(Gravity.CENTER);
            nm.setSingleLine();
            nm.setEllipsize(TextUtils.TruncateAt.END);
            cell.addView(nm);

            TextView sub = new TextView(a);
            sub.setText("NV." + b.unlockLevel);
            sub.setTextColor(un ? b.color : Home.MUTED);
            sub.setTextSize(9);
            sub.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            cell.addView(sub);

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
            clp.setMargins(Home.dp(a, 3), Home.dp(a, 3), Home.dp(a, 3), Home.dp(a, 3));
            row.addView(cell, clp);
        }
        body.addView(grid);

        addSectionTitle(a, body, "Estadísticas de Actividad del Perfil");
        String[][] stats = {
            {"Películas / Episodios vistos", String.valueOf(statCount("watched"))},
            {"Títulos guardados en Mi Lista", String.valueOf(statCount("mylist"))},
            {"Capítulos de manga leídos", String.valueOf(statCount("manga_read"))},
            {"Descargas offline iniciadas", String.valueOf(statCount("downloads"))},
            {"Canales IPTV sintonizados", String.valueOf(statCount("iptv"))},
            {"Sitios web favoritos", String.valueOf(statCount("favs"))},
            {"Addons y Extensiones activos", String.valueOf(statCount("addons"))},
            {"Envíos por Radar / Wi-Fi", String.valueOf(statCount("shared"))},
            {"Multiplicador XP activo", "x" + String.format(Locale.US, "%.2g", xpMultiplier(lv))}
        };
        for (int i = 0; i < stats.length; i++) {
            String[] st = stats[i];
            body.addView(vectorInfoRow(a, Math.min(6, i / 2 + 1), Home.ACCENT_LIGHT, st[0], "", true, st[1], Home.CARD_HI, Home.ACCENT_LIGHT, null));
        }
    }

    private static void buildMissionsTab(Home a, LinearLayout body, Runnable refresh, Runnable notify) {
        int ready = claimableMissionsCount();
        addSectionTitle(a, body, "Misiones Épicas (" + MISSIONS.length + ")" + (ready > 0 ? "  ·  " + ready + " lista(s) para reclamar" : ""));
        for (MissionDef m : MISSIONS) {
            int cur = Math.min(m.target, statCount(m.statKey));
            boolean done = cur >= m.target;
            boolean claimed = isMissionClaimed(m.id);

            LinearLayout card = new LinearLayout(a);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(Home.dp(a, 11), Home.dp(a, 10), Home.dp(a, 11), Home.dp(a, 10));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(done && !claimed ? Home.CARD_HI : Home.CARD);
            bg.setCornerRadius(Home.dp(a, 12));
            bg.setStroke(Home.dp(a, 1), done && !claimed ? Home.GREEN : Home.BORDER);
            card.setBackground(bg);

            LinearLayout top = new LinearLayout(a);
            top.setGravity(Gravity.CENTER_VERTICAL);
            LevelCrestView crest = new LevelCrestView(a, m.tierKind, done ? m.accent : Home.MUTED);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(Home.dp(a, 22), Home.dp(a, 22));
            clp.rightMargin = Home.dp(a, 10);
            top.addView(crest, clp);

            LinearLayout info = new LinearLayout(a);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView tv = new TextView(a);
            tv.setText(m.title);
            tv.setTextColor(claimed ? Home.MUTED : Color.WHITE);
            tv.setTextSize(13);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            info.addView(tv);

            TextView dv = new TextView(a);
            dv.setText(m.desc);
            dv.setTextColor(Home.MUTED);
            dv.setTextSize(11);
            info.addView(dv);
            top.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView btn = new TextView(a);
            if (claimed) {
                btn.setText("✓ Hecha");
                btn.setTextColor(Home.GREEN);
                btn.setBackground(Home.rounded(0x2234D399, Home.dp(a, 9)));
            } else if (done) {
                btn.setText("Reclamar +" + m.rewardXp + " XP");
                btn.setTextColor(0xFF042F2E);
                btn.setBackground(Home.rounded(Home.GREEN, Home.dp(a, 9)));
                btn.setOnClickListener(v -> {
                    if (claimMission(m.id)) {
                        Toast.makeText(a, "🎯 Misión completada: +" + m.rewardXp + " XP", Toast.LENGTH_SHORT).show();
                        refresh.run();
                        notify.run();
                    }
                });
            } else {
                btn.setText("+" + m.rewardXp + " XP");
                btn.setTextColor(m.accent);
                btn.setBackground(Home.rounded(Home.CARD_HI, Home.dp(a, 9)));
            }
            btn.setTextSize(11);
            btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            btn.setPadding(Home.dp(a, 9), Home.dp(a, 6), Home.dp(a, 9), Home.dp(a, 6));
            top.addView(btn);
            card.addView(top);

            ProgressBar pb = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(m.target);
            pb.setProgress(cur);
            pb.setProgressTintList(ColorStateList.valueOf(done ? Home.GREEN : m.accent));
            pb.setProgressBackgroundTintList(ColorStateList.valueOf(0x24FFFFFF));
            LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, Home.dp(a, 4));
            pblp.topMargin = Home.dp(a, 7);
            card.addView(pb, pblp);

            TextView progTv = new TextView(a);
            progTv.setText("Progreso: " + cur + " / " + m.target);
            progTv.setTextColor(Home.MUTED);
            progTv.setTextSize(10);
            progTv.setPadding(0, Home.dp(a, 3), 0, 0);
            card.addView(progTv);

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = Home.dp(a, 7);
            body.addView(card, rlp);
        }
    }

    private static void addSectionTitle(Context c, LinearLayout parent, String text) {
        TextView h = new TextView(c);
        h.setText(text);
        h.setTextColor(Home.ACCENT_LIGHT);
        h.setTextSize(12);
        h.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        h.setPadding(0, Home.dp(c, 10), 0, Home.dp(c, 6));
        parent.addView(h);
    }

    private static View levelMilestoneRow(Context c, int reqLv, String title, String subtitle, boolean unlocked, int col) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Home.dp(c, 10), Home.dp(c, 9), Home.dp(c, 10), Home.dp(c, 9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Home.CARD);
        bg.setCornerRadius(Home.dp(c, 12));
        bg.setStroke(Home.dp(c, 1), unlocked ? applyAlpha(col, 140) : Home.BORDER);
        row.setBackground(bg);
        row.setAlpha(unlocked ? 1f : 0.72f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Home.dp(c, 6);
        row.setLayoutParams(lp);

        LinearLayout tag = createLevelTagView(c, reqLv, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.rightMargin = Home.dp(c, 10);
        row.addView(tag, tlp);

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(unlocked ? Home.TEXT : Home.MUTED);
        t.setTextSize(13);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        info.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(c);
            sub.setText(subtitle);
            sub.setTextColor(Home.MUTED);
            sub.setTextSize(11);
            info.addView(sub);
        }
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView badge = new TextView(c);
        badge.setText(unlocked ? "Activo" : "Nv." + reqLv);
        badge.setTextColor(unlocked ? Home.GREEN : Home.MUTED);
        badge.setTextSize(10.5f);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        badge.setPadding(Home.dp(c, 9), Home.dp(c, 5), Home.dp(c, 9), Home.dp(c, 5));
        badge.setBackground(Home.rounded(unlocked ? 0x2234D399 : Home.CARD_HI, Home.dp(c, 10)));
        row.addView(badge);
        return row;
    }

    private static View vectorInfoRow(Context c, int tierKind, int crestColor, String title, String subtitle, boolean unlocked,
                                      String badgeText, int badgeBg, int badgeTextCol, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Home.dp(c, 10), Home.dp(c, 8), Home.dp(c, 10), Home.dp(c, 8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Home.CARD);
        bg.setCornerRadius(Home.dp(c, 12));
        bg.setStroke(Home.dp(c, 1), unlocked ? Home.BORDER : 0x10FFFFFF);
        row.setBackground(bg);
        row.setAlpha(unlocked || click != null ? 1f : 0.72f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Home.dp(c, 6);
        row.setLayoutParams(lp);

        LevelCrestView crest = new LevelCrestView(c, tierKind, unlocked ? crestColor : Home.MUTED);
        int cSz = Home.dp(c, 18);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(cSz, cSz);
        clp.rightMargin = Home.dp(c, 10);
        row.addView(crest, clp);

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(unlocked ? Home.TEXT : Home.MUTED);
        t.setTextSize(13);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        info.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(c);
            sub.setText(subtitle);
            sub.setTextColor(Home.MUTED);
            sub.setTextSize(11);
            info.addView(sub);
        }
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView badge = new TextView(c);
        badge.setText(badgeText);
        badge.setTextColor(badgeTextCol);
        badge.setTextSize(11);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        badge.setPadding(Home.dp(c, 9), Home.dp(c, 5), Home.dp(c, 9), Home.dp(c, 5));
        badge.setBackground(Home.rounded(badgeBg, Home.dp(c, 10)));
        row.addView(badge);

        if (click != null) {
            row.setFocusable(true);
            row.setClickable(true);
            AnimUtil.attachPressSpring(row);
            row.setOnClickListener(click);
        }
        return row;
    }
}
