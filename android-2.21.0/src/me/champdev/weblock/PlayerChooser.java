package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * In-app video engine chooser between ExoPlayer (Media3) and the integrated on-demand VLC module.
 * Never links to external player APKs or app stores.
 */
final class PlayerChooser {

    static final String PREF_ENGINE = "preferred_video_engine";
    static final String ENGINE_ASK = "ask";
    static final String ENGINE_EXO = "exo";
    static final String ENGINE_VLC = "vlc";

    private PlayerChooser() { }

    static boolean isVlcInstalled(Context ctx) {
        return ctx != null && OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_LIBVLC);
    }

    static String savedPreference() {
        if (App.prefs == null) return ENGINE_ASK;
        String v = App.prefs.getString(PREF_ENGINE, ENGINE_ASK);
        if (ENGINE_EXO.equals(v) || ENGINE_VLC.equals(v)) return v;
        return ENGINE_ASK;
    }

    static void savePreference(String mode) {
        if (App.prefs == null) return;
        String clean = (ENGINE_EXO.equals(mode) || ENGINE_VLC.equals(mode)) ? mode : ENGINE_ASK;
        App.prefs.edit().putString(PREF_ENGINE, clean).apply();
    }

    static String prefLabel(Context ctx) {
        if (!isVlcInstalled(ctx)) return "ExoPlayer";
        String p = savedPreference();
        if (ENGINE_EXO.equals(p)) return "ExoPlayer";
        if (ENGINE_VLC.equals(p)) return "VLC";
        return "Preguntar (ExoPlayer / VLC)";
    }

    /**
     * Launches directly with ExoPlayer when VLC module is not downloaded.
     * When VLC is installed, respects the saved default or asks the user to choose ExoPlayer or VLC.
     */
    static void showOrLaunch(Activity a, String uri, String title, long posMs, Runnable exoLaunch) {
        if (a == null || a.isFinishing() || a.isDestroyed()) {
            if (exoLaunch != null) exoLaunch.run();
            return;
        }
        if (!isVlcInstalled(a)) {
            if (exoLaunch != null) exoLaunch.run();
            return;
        }
        String pref = savedPreference();
        if (ENGINE_EXO.equals(pref)) {
            if (exoLaunch != null) exoLaunch.run();
            return;
        }
        if (ENGINE_VLC.equals(pref)) {
            LibVlcPlayerActivity.open(a, uri, title, posMs);
            return;
        }
        showChooser(a, uri, title, posMs, "Elige con qué reproductor integrado abrir este video:", exoLaunch, true);
    }

    /** Always displays the in-app ExoPlayer / VLC chooser (or offers to open Módulos if VLC is missing). */
    static void showEngineDialog(Activity a, String uri, String title, long posMs, String reason, Runnable exoLaunch) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        if (!isVlcInstalled(a)) {
            new AlertDialog.Builder(a)
                .setTitle("Reproductor de video")
                .setMessage((reason == null || reason.isEmpty() ? "" : reason + "\n\n")
                    + "Descarga el módulo integrado VLC o FFmpeg desde Módulos para reproducir códecs raros dentro de la app.")
                .setPositiveButton("Ir a Módulos", (d, w) ->
                    a.startActivity(NexusComposeActivity.open(a, NexusComposeActivity.TAB_MODULES)))
                .setNeutralButton(exoLaunch != null ? "Seguir con ExoPlayer" : "Cerrar", (d, w) -> {
                    if (exoLaunch != null) exoLaunch.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
            return;
        }
        showChooser(a, uri, title, posMs, reason, exoLaunch, false);
    }

    private static void showChooser(
        Activity a,
        String uri,
        String title,
        long posMs,
        String reason,
        Runnable exoLaunch,
        boolean showRemember
    ) {
        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(16 * d), Math.round(12 * d), Math.round(16 * d), Math.round(8 * d));

        if (reason != null && !reason.isEmpty()) {
            TextView banner = new TextView(a);
            banner.setText(reason);
            banner.setTextColor(0xFFCBD5E1);
            banner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
            blp.bottomMargin = Math.round(10 * d);
            box.addView(banner, blp);
        }

        CheckBox rememberCb = new CheckBox(a);
        rememberCb.setText("Recordar esta elección");
        rememberCb.setTextColor(0xFFE2E8F0);

        AlertDialog[] holder = new AlertDialog[1];

        LinearLayout exoCard = optionCard(a, d, "ExoPlayer (Media3)", "Rápido, ligero y con aceleración hardware.", 0xFF38BDF8);
        exoCard.setOnClickListener(v -> {
            if (showRemember && rememberCb.isChecked()) savePreference(ENGINE_EXO);
            if (holder[0] != null) holder[0].dismiss();
            if (exoLaunch != null) exoLaunch.run();
        });
        box.addView(exoCard);

        LinearLayout vlcCard = optionCard(a, d, "VLC (Integrado)", "Soporte para códecs raros: AVI, DivX, WMV, RMVB, DTS, AC3.", 0xFF34D399);
        vlcCard.setOnClickListener(v -> {
            if (showRemember && rememberCb.isChecked()) savePreference(ENGINE_VLC);
            if (holder[0] != null) holder[0].dismiss();
            LibVlcPlayerActivity.open(a, uri, title, posMs);
        });
        box.addView(vlcCard);

        if (showRemember) {
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
            clp.topMargin = Math.round(4 * d);
            box.addView(rememberCb, clp);
        }

        holder[0] = new AlertDialog.Builder(a)
            .setTitle("Elegir reproductor")
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        holder[0].show();
    }

    static void showDefaultEnginePrefDialog(Activity a, Runnable onChanged) {
        if (a == null || a.isFinishing()) return;
        if (!isVlcInstalled(a)) {
            a.startActivity(NexusComposeActivity.open(a, NexusComposeActivity.TAB_MODULES));
            return;
        }
        String[] labels = {
            "Preguntar cada vez (ExoPlayer / VLC)",
            "Usar siempre ExoPlayer (Media3)",
            "Usar siempre VLC (Integrado)"
        };
        String[] vals = {ENGINE_ASK, ENGINE_EXO, ENGINE_VLC};
        String cur = savedPreference();
        int checked = 0;
        for (int i = 0; i < vals.length; i++) if (vals[i].equals(cur)) checked = i;
        new AlertDialog.Builder(a)
            .setTitle("Reproductor predeterminado")
            .setSingleChoiceItems(labels, checked, (d, which) -> {
                savePreference(vals[which]);
                d.dismiss();
                if (onChanged != null) onChanged.run();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private static LinearLayout optionCard(Activity a, float d, String title, String subtitle, int accent) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Math.round(56 * d));
        row.setPadding(Math.round(14 * d), Math.round(12 * d), Math.round(14 * d), Math.round(12 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1E293B);
        bg.setCornerRadius(12 * d);
        bg.setStroke(Math.round(1.2f * d), (accent & 0x00FFFFFF) | 0x88000000);
        row.setBackground(bg);

        TextView t = new TextView(a);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        row.addView(t);

        TextView s = new TextView(a);
        s.setText(subtitle);
        s.setTextColor(0xFFCBD5E1);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        row.addView(s);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Math.round(8 * d);
        row.setLayoutParams(lp);
        return row;
    }
}
