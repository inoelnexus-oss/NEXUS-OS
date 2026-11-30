package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.Patterns;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.regex.Matcher;

/**
 * Intercepts video links opened or shared from Google Chrome (when enabled in the Multifunction Bar)
 * and routes them straight to NEXUS Player (or WebActivity with forceNative=true to auto-sniff & play).
 */
public final class ChromeVideoActivity extends Activity {

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String url = extractVideoOrPageUrl(getIntent());
        if (url.isEmpty()) {
            Toast.makeText(this, "No se detectó enlace de video válido", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        launchInNexus(this, url);
        finish();
    }

    /** Extracts a playable http/https/content URL from ACTION_VIEW or Chrome's ACTION_SEND text/plain share intent. */
    static String extractVideoOrPageUrl(Intent in) {
        if (in == null) return "";
        String act = in.getAction();
        if (Intent.ACTION_VIEW.equals(act) && in.getDataString() != null) {
            return in.getDataString().trim();
        }
        if (Intent.ACTION_SEND.equals(act)) {
            String txt = in.getStringExtra(Intent.EXTRA_TEXT);
            if (txt != null) {
                Matcher m = Patterns.WEB_URL.matcher(txt);
                while (m.find()) {
                    String cand = m.group().trim();
                    if (cand.startsWith("http://") || cand.startsWith("https://")) return cand;
                }
                if (txt.trim().startsWith("http")) return txt.trim();
            }
            Uri stream = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream != null) return stream.toString();
        }
        if (in.getDataString() != null) return in.getDataString().trim();
        return "";
    }

    static boolean isDirectVideoUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        String low = url.toLowerCase(Locale.ROOT);
        int q = low.indexOf('?');
        String path = q >= 0 ? low.substring(0, q) : low;
        if (low.startsWith("content://") || low.startsWith("file://")) return true;
        return path.endsWith(".mp4") || path.endsWith(".m3u8") || path.endsWith(".mpd")
            || path.endsWith(".mkv") || path.endsWith(".webm") || path.endsWith(".ts")
            || path.endsWith(".mov") || path.endsWith(".avi") || path.endsWith(".flv")
            || low.contains("/master.m3u8") || low.contains(".m3u8?") || low.contains(".mp4?")
            || low.contains("mime=video");
    }

    static void launchInNexus(Context c, String url) {
        if (c == null || url == null || url.isEmpty()) return;
        boolean dash = url.toLowerCase(Locale.ROOT).contains(".mpd");
        if (isDirectVideoUrl(url)) {
            Intent p = PlayerActivity.open(c, url, dash, new HashMap<>(), new ArrayList<>(), "Video desde Chrome");
            if (!(c instanceof Activity)) p.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(p);
        } else {
            Intent w = WebActivity.open(c, "Chrome → NEXUS", url, url)
                .putExtra("forceNative", true)
                .putExtra("showUrlBar", true);
            if (!(c instanceof Activity)) w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(w);
        }
    }

    static void showConfigDialog(Home a) {
        if (a == null || a.isFinishing()) return;
        int dp12 = Home.dp(a, 12), dp8 = Home.dp(a, 8);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 14), dp12, Home.dp(a, 14), dp12);

        TextView head = new TextView(a);
        head.setText("🌐 Chrome → Reproductor NEXUS Automático");
        head.setTextColor(Color.WHITE);
        head.setTextSize(15);
        head.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        root.addView(head);

        TextView desc = new TextView(a);
        desc.setText("Cuando ves un video en Google Chrome:\n"
            + "1) Activa abajo la intercepción para enlaces de video (.mp4 / .m3u8 / .mkv) o páginas compartidas.\n"
            + "2) En Chrome toca «Compartir → NEXUS Player» o toca un enlace directo de video.\n"
            + "3) NEXUS abrirá automáticamente el video en su reproductor nativo sin anuncios.");
        desc.setTextColor(Home.MUTED);
        desc.setTextSize(12);
        desc.setPadding(0, dp8, 0, dp12);
        root.addView(desc);

        TextView toggleBtn = new TextView(a);
        Runnable refreshBtn = () -> {
            boolean on = SmartFeatures.isChromeVideoAutoOpen();
            toggleBtn.setText(on ? "✓ Intercepción Chrome → NEXUS: ACTIVADA" : "Activar Chrome → NEXUS Automático");
            toggleBtn.setTextColor(on ? 0xFF042F2E : Color.WHITE);
            toggleBtn.setBackground(Home.rounded(on ? Home.GREEN : Home.ACCENT, Home.dp(a, 10)));
        };
        toggleBtn.setGravity(Gravity.CENTER);
        toggleBtn.setTextSize(13);
        toggleBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        toggleBtn.setPadding(dp12, dp12, dp12, dp12);
        toggleBtn.setOnClickListener(v -> {
            boolean next = !SmartFeatures.isChromeVideoAutoOpen();
            SmartFeatures.setChromeVideoAutoOpen(a, next);
            refreshBtn.run();
            Toast.makeText(a, next ? "✓ Videos de Chrome configurados para abrir en NEXUS" : "Intercepción desactivada", Toast.LENGTH_SHORT).show();
        });
        refreshBtn.run();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.bottomMargin = dp12;
        root.addView(toggleBtn, tlp);

        TextView pasteLbl = new TextView(a);
        pasteLbl.setText("Abrir enlace copiado de Chrome ahora:");
        pasteLbl.setTextColor(Home.ACCENT_LIGHT);
        pasteLbl.setTextSize(12);
        pasteLbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        root.addView(pasteLbl);

        EditText urlBox = new EditText(a);
        urlBox.setHint("https://... enlace de video o página de Chrome");
        urlBox.setSingleLine(true);
        urlBox.setTextColor(Color.WHITE);
        urlBox.setHintTextColor(Home.MUTED);
        urlBox.setPadding(dp12, dp8, dp12, dp8);
        urlBox.setBackground(Home.rounded(Home.CARD_HI, Home.dp(a, 10)));
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0) {
                    CharSequence cs = cd.getItemAt(0).coerceToText(a);
                    if (cs != null && cs.toString().trim().startsWith("http")) {
                        urlBox.setText(cs.toString().trim());
                    }
                }
            }
        } catch (Throwable ignored) { }
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-1, -2);
        ulp.topMargin = dp8 / 2;
        root.addView(urlBox, ulp);

        new AlertDialog.Builder(a)
            .setView(root)
            .setPositiveButton("Abrir en NEXUS Player", (d, w) -> {
                String u = urlBox.getText().toString().trim();
                if (u.startsWith("http")) launchInNexus(a, u);
                else Toast.makeText(a, "Pega un enlace https:// válido", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Cerrar", null)
            .show();
    }
}
