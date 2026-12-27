package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Policy-safe companion player catalog, rare-codec detector, periodic recommender,
 * and launcher for official external Android video players (VLC, Next Player / FFmpeg,
 * mpv, MX Player, Nova Video Player, and system chooser).
 *
 * No dynamic code loading (.so/.dex/.jar): keeps NEXUS OS lightweight (~60+ MB smaller)
 * and Play-compliant while letting users play any obscure codec smoothly.
 */
final class ExternalPlayers {

    static final String PREFS = "nexus_ext_players";
    private static final String KEY_LAST_PROMPT_MS = "last_prompt_ms";
    private static final String KEY_NEVER_REMIND = "never_remind";
    static final long REMINDER_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L; // 7 days

    private static final Set<String> RARE_EXTS = new HashSet<>(Arrays.asList(
        "avi", "wmv", "flv", "rmvb", "divx", "vob", "ogv", "asf", "3gp", "m2ts", "mts", "mpg", "mpeg"
    ));

    static final class PlayerOption {
        final String name;
        final String packageName;
        final String altPackage;
        final String description;
        final String badge;
        final String playStoreUrl;

        PlayerOption(String name, String packageName, String altPackage, String description, String badge) {
            this.name = name;
            this.packageName = packageName;
            this.altPackage = altPackage;
            this.description = description;
            this.badge = badge;
            this.playStoreUrl = "https://play.google.com/store/apps/details?id=" + packageName;
        }
    }

    static final List<PlayerOption> CATALOG = Collections.unmodifiableList(Arrays.asList(
        new PlayerOption(
            "VLC for Android",
            "org.videolan.vlc",
            "",
            "Códecs raros: AVI, DivX, WMV, FLV, RMVB, VOB, DTS y AC3",
            "Recomendado"
        ),
        new PlayerOption(
            "Next Player (FFmpeg)",
            "dev.anilbeesetti.nextplayer",
            "",
            "Muy ligero, basado en Media3 + FFmpeg para MKV/HEVC/AC3/DTS",
            "Ligero"
        ),
        new PlayerOption(
            "mpv-android",
            "is.xyz.mpv",
            "",
            "Ideal para anime, MKV pesados y subtítulos .ASS/.SSA",
            "Anime / ASS"
        ),
        new PlayerOption(
            "MX Player",
            "com.mxtech.videoplayer.ad",
            "com.mxtech.videoplayer.pro",
            "Decodificación HW/SW muy compatible en móviles y TV",
            "Popular"
        ),
        new PlayerOption(
            "Nova Video Player",
            "org.courville.nova",
            "",
            "Excelente para películas, series y Android TV",
            "TV / Cine"
        )
    ));

    static final List<PlayerOption> TRANSLATE_OCR_CATALOG = Collections.unmodifiableList(Arrays.asList(
        new PlayerOption(
            "Google Translate",
            "com.google.android.apps.translate",
            "",
            "Traducción offline con paquetes de idiomas descargables aparte",
            "Traducción"
        ),
        new PlayerOption(
            "Google Lens (OCR)",
            "com.google.ar.lens",
            "",
            "Reconocimiento de texto (OCR) en imágenes, cámara y capturas",
            "OCR"
        )
    ));

    private ExternalPlayers() { }

    static boolean isRareCodecOrExtension(String urlOrPath) {
        if (urlOrPath == null || urlOrPath.trim().isEmpty()) return false;
        String clean = urlOrPath.trim().toLowerCase(Locale.ROOT);
        int q = clean.indexOf('?');
        if (q >= 0) clean = clean.substring(0, q);
        int h = clean.indexOf('#');
        if (h >= 0) clean = clean.substring(0, h);
        int dot = clean.lastIndexOf('.');
        if (dot >= 0 && dot < clean.length() - 1) {
            String ext = clean.substring(dot + 1);
            if (RARE_EXTS.contains(ext)) return true;
        }
        return clean.contains("ac3") || clean.contains("eac3") || clean.contains("dts")
            || clean.contains("truehd") || clean.contains("divx") || clean.contains("xvid")
            || clean.contains("rmvb") || clean.contains("hi10p");
    }

    static String installedPackage(Context ctx, PlayerOption opt) {
        if (ctx == null || opt == null) return "";
        PackageManager pm = ctx.getPackageManager();
        if (isPkgInstalled(pm, opt.packageName)) return opt.packageName;
        if (!opt.altPackage.isEmpty() && isPkgInstalled(pm, opt.altPackage)) return opt.altPackage;
        return "";
    }

    static void openCompanionAppOrStore(Context ctx, PlayerOption opt) {
        if (ctx == null || opt == null) return;
        String pkg = installedPackage(ctx, opt);
        if (!pkg.isEmpty()) {
            try {
                Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(launch);
                    return;
                }
            } catch (Throwable ignored) { }
        }
        try {
            ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + opt.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {
            try {
                ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(opt.playStoreUrl))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t) {
                Toast.makeText(ctx, "No se pudo abrir la tienda de apps.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static boolean isPkgInstalled(PackageManager pm, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean hasAnyRecommendedPlayer(Context ctx) {
        for (PlayerOption opt : CATALOG) {
            if (!installedPackage(ctx, opt).isEmpty()) return true;
        }
        return false;
    }

    static boolean shouldShowPeriodicReminder(Context ctx, long nowMs) {
        if (ctx == null) return false;
        if (hasAnyRecommendedPlayer(ctx)) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.getBoolean(KEY_NEVER_REMIND, false)) return false;
        long last = sp.getLong(KEY_LAST_PROMPT_MS, 0L);
        return (nowMs - last) >= REMINDER_INTERVAL_MS;
    }

    static void markPromptShown(Context ctx, long nowMs) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_PROMPT_MS, nowMs).apply();
    }

    static void setNeverRemind(Context ctx, boolean never) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_NEVER_REMIND, never)
            .putLong(KEY_LAST_PROMPT_MS, System.currentTimeMillis())
            .apply();
    }

    static Uri toShareableUri(Context ctx, String urlOrPath) {
        if (urlOrPath == null || urlOrPath.trim().isEmpty()) return null;
        String raw = urlOrPath.trim();
        if (raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("content://")
            || raw.startsWith("rtsp://") || raw.startsWith("rtmp://")) {
            return Uri.parse(raw);
        }
        if (raw.startsWith("file://")) {
            String p = Uri.parse(raw).getPath();
            if (p != null) {
                Uri safe = ApkProvider.mediaUri(new File(p));
                if (safe != null) return safe;
            }
            return Uri.parse(raw);
        }
        if (raw.startsWith("/")) {
            File f = new File(raw);
            Uri safe = ApkProvider.mediaUri(f);
            if (safe != null) return safe;
            return Uri.fromFile(f);
        }
        return Uri.parse(raw);
    }

    static boolean launchInPackage(Activity a, String pkg, String urlOrPath, String title, long posMs) {
        Uri uri = toShareableUri(a, urlOrPath);
        if (uri == null) return false;
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, guessMime(urlOrPath));
        if (pkg != null && !pkg.isEmpty()) i.setPackage(pkg);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        if (title != null && !title.isEmpty()) {
            i.putExtra("title", title);
            i.putExtra("name", title);
        }
        if (posMs > 0L) {
            i.putExtra("position", (int) Math.min(Integer.MAX_VALUE, posMs));
            i.putExtra("from_start", false);
        }
        try {
            a.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static void launchSystemChooser(Activity a, String urlOrPath, String title, long posMs) {
        Uri uri = toShareableUri(a, urlOrPath);
        if (uri == null) {
            Toast.makeText(a, "No hay video activo para abrir.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, guessMime(urlOrPath));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (title != null && !title.isEmpty()) i.putExtra("title", title);
        if (posMs > 0L) i.putExtra("position", (int) Math.min(Integer.MAX_VALUE, posMs));
        try {
            a.startActivity(Intent.createChooser(i, "Abrir con otro reproductor"));
        } catch (Throwable t) {
            Toast.makeText(a, "No se encontró un reproductor compatible.", Toast.LENGTH_SHORT).show();
        }
    }

    static void openStore(Activity a, PlayerOption opt) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + opt.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(opt.playStoreUrl))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t) {
                Toast.makeText(a, "No se pudo abrir la tienda de apps.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static String guessMime(String urlOrPath) {
        if (urlOrPath == null) return "video/*";
        String low = urlOrPath.toLowerCase(Locale.ROOT);
        if (low.endsWith(".mp3") || low.endsWith(".m4a") || low.endsWith(".flac")
            || low.endsWith(".ogg") || low.endsWith(".opus") || low.endsWith(".wav")) {
            return "audio/*";
        }
        return "video/*";
    }

    static void showChooserDialog(
        Activity a,
        String urlOrPath,
        String title,
        long posMs,
        String reasonBanner,
        boolean periodicMode
    ) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        markPromptShown(a, System.currentTimeMillis());

        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * d);
        ScrollView sv = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, Math.round(12 * d), pad, Math.round(8 * d));
        sv.addView(box);

        if (reasonBanner != null && !reasonBanner.isEmpty()) {
            TextView banner = new TextView(a);
            banner.setText(reasonBanner);
            banner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            banner.setTextColor(0xFFFDE68A);
            banner.setPadding(Math.round(12 * d), Math.round(9 * d), Math.round(12 * d), Math.round(9 * d));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x33F59E0B);
            bg.setCornerRadius(10 * d);
            bg.setStroke(Math.round(1 * d), 0x88F59E0B);
            banner.setBackground(bg);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
            blp.bottomMargin = Math.round(10 * d);
            box.addView(banner, blp);
        }

        boolean hasMedia = urlOrPath != null && !urlOrPath.trim().isEmpty();
        AlertDialog[] holder = new AlertDialog[1];

        for (PlayerOption opt : CATALOG) {
            final String installedPkg = installedPackage(a, opt);
            final boolean installed = !installedPkg.isEmpty();

            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Math.round(56 * d));
            row.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
            GradientDrawable rbg = new GradientDrawable();
            rbg.setColor(installed ? 0x2222C55E : 0xFF1E293B);
            rbg.setCornerRadius(12 * d);
            rbg.setStroke(Math.round(1 * d), installed ? 0x884ADE80 : 0x33FFFFFF);
            row.setBackground(rbg);

            LinearLayout meta = new LinearLayout(a);
            meta.setOrientation(LinearLayout.VERTICAL);
            TextView tvName = new TextView(a);
            tvName.setText(opt.name + "  ·  " + opt.badge);
            tvName.setTextColor(Color.WHITE);
            tvName.setTypeface(null, Typeface.BOLD);
            tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            meta.addView(tvName);

            TextView tvDesc = new TextView(a);
            tvDesc.setText(opt.description);
            tvDesc.setTextColor(0xFFCBD5E1);
            tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvDesc.setMaxLines(2);
            tvDesc.setEllipsize(TextUtils.TruncateAt.END);
            meta.addView(tvDesc);
            row.addView(meta, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView action = new TextView(a);
            action.setText(installed ? (hasMedia ? "ABRIR" : "LISTO") : "DESCARGAR");
            action.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            action.setTypeface(null, Typeface.BOLD);
            action.setTextColor(installed ? 0xFF4ADE80 : 0xFF38BDF8);
            action.setPadding(Math.round(10 * d), Math.round(6 * d), Math.round(4 * d), Math.round(6 * d));
            row.addView(action);

            row.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                if (installed) {
                    if (hasMedia) {
                        if (!launchInPackage(a, installedPkg, urlOrPath, title, posMs)) {
                            launchSystemChooser(a, urlOrPath, title, posMs);
                        }
                    } else {
                        Toast.makeText(a, opt.name + " ya está instalado y listo.", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    openStore(a, opt);
                }
            });

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = Math.round(8 * d);
            box.addView(row, rlp);
        }

        if (hasMedia) {
            TextView sysBtn = new TextView(a);
            sysBtn.setText("Elegir otro reproductor del teléfono…");
            sysBtn.setGravity(Gravity.CENTER);
            sysBtn.setMinimumHeight(Math.round(48 * d));
            sysBtn.setTextColor(Color.WHITE);
            sysBtn.setTypeface(null, Typeface.BOLD);
            sysBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            GradientDrawable sbg = new GradientDrawable();
            sbg.setColor(0xFF334155);
            sbg.setCornerRadius(12 * d);
            sysBtn.setBackground(sbg);
            sysBtn.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                launchSystemChooser(a, urlOrPath, title, posMs);
            });
            box.addView(sysBtn, new LinearLayout.LayoutParams(-1, -2));
        }

        AlertDialog.Builder b = new AlertDialog.Builder(a)
            .setTitle(periodicMode ? "Reproductores extra para códecs raros" : "Abrir o descargar otro reproductor")
            .setView(sv)
            .setNegativeButton("Ahora no", null);

        if (periodicMode) {
            b.setNeutralButton("No recordar más", (d1, w) -> setNeverRemind(a, true));
        }
        holder[0] = b.create();
        holder[0].show();
    }
}
