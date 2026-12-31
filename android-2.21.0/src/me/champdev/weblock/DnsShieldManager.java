package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.VpnService;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Clean, truthful VPN-style DNS & Ad-Blocker manager for NEXUS OS.
 * Reports actual VPN tunnel state (never fakes "Connected"), supports DoH fallback presets,
 * and keeps copy concise and scannable.
 */
final class DnsShieldManager {
    static final int REQ_VPN_CONSENT = 941;
    private static final String PREF_DNS_ID = "pref_dns_shield_id";
    private static final String PREF_DNS_ON = "pref_dns_shield_on";
    private static final String PREF_BLOCKED_COUNT = "pref_dns_blocked_today";

    static final class DnsPreset {
        final String id;
        final String title;
        final String shortTitle;
        final String badge;
        final String primaryIp;
        final String secondaryIp;
        final String dohUrl;
        final String purpose;
        final int accentColor;
        final boolean adBlocking;

        DnsPreset(String id, String title, String shortTitle, String badge,
                  String primaryIp, String secondaryIp, String dohUrl,
                  String purpose, int accentColor, boolean adBlocking) {
            this.id = id;
            this.title = title;
            this.shortTitle = shortTitle;
            this.badge = badge;
            this.primaryIp = primaryIp;
            this.secondaryIp = secondaryIp;
            this.dohUrl = dohUrl;
            this.purpose = purpose;
            this.accentColor = accentColor;
            this.adBlocking = adBlocking;
        }
    }

    static final DnsPreset[] PRESETS = {
        new DnsPreset(
            "adguard",
            "AdGuard DNS",
            "AdGuard",
            "ANTI-ADS",
            "94.140.14.14",
            "94.140.15.15",
            "https://dns.adguard-dns.com/dns-query",
            "Bloquea anuncios, pop-ups y rastreadores en toda la app y navegadores.",
            0xFF10B981,
            true
        ),
        new DnsPreset(
            "adguard_family",
            "AdGuard Familiar",
            "Familiar",
            "FAMILIAR",
            "94.140.14.15",
            "94.140.15.16",
            "https://family.adguard-dns.com/dns-query",
            "Quita anuncios y bloquea sitios para adultos automáticamente en perfiles familiares.",
            0xFF34D399,
            true
        ),
        new DnsPreset(
            "cloudflare",
            "Cloudflare 1.1.1.1",
            "Cloudflare",
            "RÁPIDO",
            "1.1.1.1",
            "1.0.0.1",
            "https://cloudflare-dns.com/dns-query",
            "Baja la latencia y acelera la apertura de catálogos, servidores y streams.",
            0xFFF59E0B,
            false
        ),
        new DnsPreset(
            "google",
            "Google DNS 8.8.8.8",
            "Google",
            "ESTABLE",
            "8.8.8.8",
            "8.8.4.4",
            "https://dns.google/dns-query",
            "Alta compatibilidad global para evitar cortes al cargar IPTV y videos.",
            0xFF38BDF8,
            false
        ),
        new DnsPreset(
            "quad9",
            "Quad9 Seguridad",
            "Quad9",
            "SEGURIDAD",
            "9.9.9.9",
            "149.112.112.112",
            "https://dns.quad9.net/dns-query",
            "Bloquea dominios maliciosos, phishing, estafas y descargas inseguras.",
            0xFFA855F7,
            false
        ),
        new DnsPreset(
            "controld",
            "ControlD Anti-Ads",
            "ControlD",
            "ANTI-POPUPS",
            "76.76.2.2",
            "76.76.10.2",
            "https://freedns.controld.com/p2",
            "Alternativa sin registros enfocada en bloquear publicidad agresiva y telemetría.",
            0xFFEC4899,
            true
        )
    };

    private static final List<Runnable> listeners = new ArrayList<>();
    private static volatile Activity pendingActivity;
    private static volatile Runnable pendingOnReady;

    private DnsShieldManager() { }

    static void addListener(Runnable r) {
        if (r != null && !listeners.contains(r)) listeners.add(r);
    }

    static void removeListener(Runnable r) {
        listeners.remove(r);
    }

    static void notifyListeners() {
        App.main.post(() -> {
            for (Runnable r : new ArrayList<>(listeners)) {
                try { r.run(); } catch (Throwable ignored) { }
            }
        });
    }

    static String activePresetId() {
        return App.prefs == null ? "adguard" : App.prefs.getString(PREF_DNS_ID, "adguard");
    }

    static DnsPreset activePreset() {
        String id = activePresetId();
        for (DnsPreset p : PRESETS) {
            if (p.id.equals(id)) return p;
        }
        return PRESETS[0];
    }

    static DnsPreset selectedPreset() {
        return activePreset();
    }

    static boolean isVpnActive() {
        return NexusDnsVpnService.running.get();
    }

    static boolean isShieldDesiredOn() {
        return App.prefs != null && App.prefs.getBoolean(PREF_DNS_ON, false);
    }

    static String lastError() {
        String e = NexusDnsVpnService.lastError.get();
        return e == null ? "" : e;
    }

    static long blockedToday() {
        long stored = App.prefs == null ? 0L : App.prefs.getLong(PREF_BLOCKED_COUNT, 0L);
        return Math.max(stored, NexusDnsVpnService.blockedTotal.get());
    }

    static void incrementBlockedToday() {
        if (App.prefs == null) return;
        long next = blockedToday() + 1L;
        App.prefs.edit().putLong(PREF_BLOCKED_COUNT, next).apply();
    }

    static void selectPreset(DnsPreset p) {
        if (p == null || App.prefs == null) return;
        App.prefs.edit()
            .putString(PREF_DNS_ID, p.id)
            .putString("warpDns", p.primaryIp + "," + p.secondaryIp)
            .putBoolean("adblock", p.adBlocking || AdBlock.enabled())
            .apply();
    }

    private static boolean hasWarpBinary() {
        try {
            if (App.app == null) return false;
            String bin = App.app.getApplicationInfo().nativeLibraryDir + "/libwarp.so";
            return new File(bin).exists();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Applies selected DNS preset and starts Android DNS-only VPN shield (with real status callback). */
    static void activateAutomatically(Activity a, DnsPreset p, Runnable onStarted) {
        if (p == null) p = activePreset();
        selectPreset(p);
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_DNS_ON, true).apply();

        if (hasWarpBinary() && App.prefs != null && App.prefs.getBoolean("warp", true)) {
            Warp.stop();
            Warp.start();
        }

        if (a == null) {
            if (onStarted != null) onStarted.run();
            return;
        }
        try {
            Intent prep = VpnService.prepare(a);
            if (prep != null) {
                pendingActivity = a;
                pendingOnReady = onStarted;
                a.startActivityForResult(prep, REQ_VPN_CONSENT);
                return;
            }
            startVpnService(a);
            awaitServiceStateThen(onStarted, 0);
        } catch (Throwable t) {
            NexusDnsVpnService.lastError.set(t.getMessage() != null ? t.getMessage() : "No se pudo iniciar VPN");
            if (onStarted != null) App.main.post(onStarted);
        }
    }

    private static void awaitServiceStateThen(Runnable cb, int attempt) {
        if (cb == null) return;
        if (isVpnActive() || !lastError().isEmpty() || attempt >= 8) {
            App.main.post(cb);
            return;
        }
        App.main.postDelayed(() -> awaitServiceStateThen(cb, attempt + 1), 150L);
    }

    static void deactivate(Activity a) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_DNS_ON, false).apply();
        if (a != null) {
            try {
                a.startService(new Intent(a, NexusDnsVpnService.class).setAction(NexusDnsVpnService.ACTION_STOP));
            } catch (Throwable ignored) { }
        }
        NexusDnsVpnService.running.set(false);
        NexusDnsVpnService.lastError.set("");
        notifyListeners();
    }

    static boolean handleActivityResult(int requestCode, int resultCode) {
        if (requestCode != REQ_VPN_CONSENT) return false;
        Activity a = pendingActivity;
        Runnable cb = pendingOnReady;
        pendingActivity = null;
        pendingOnReady = null;
        if (resultCode == Activity.RESULT_OK && a != null) {
            startVpnService(a);
            awaitServiceStateThen(cb, 0);
        } else {
            NexusDnsVpnService.lastError.set("Permiso VPN cancelado");
            if (cb != null) App.main.post(cb);
        }
        notifyListeners();
        return true;
    }

    private static void startVpnService(Activity a) {
        try {
            Intent in = new Intent(a, NexusDnsVpnService.class).setAction(NexusDnsVpnService.ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) a.startForegroundService(in);
            else a.startService(in);
        } catch (Throwable t) {
            NexusDnsVpnService.lastError.set(t.getMessage() != null ? t.getMessage() : "Error al iniciar servicio VPN");
        }
    }

    /** Clean, uncluttered DNS Shield dialog showing live status, error state (if any), and concise presets. */
    static void showDialog(Activity a, Runnable onChanged) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        ScrollView sv = new ScrollView(a);
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Home.dp(a, 16), Home.dp(a, 16), Home.dp(a, 16), Home.dp(a, 14));
        card.setBackground(Home.roundedCard(0xFF0A1020, 0x5538BDF8, Home.dp(a, 20)));

        // Minimal Hero Power Card
        LinearLayout powerBox = new LinearLayout(a);
        powerBox.setOrientation(LinearLayout.VERTICAL);
        powerBox.setGravity(Gravity.CENTER_HORIZONTAL);
        powerBox.setPadding(Home.dp(a, 14), Home.dp(a, 16), Home.dp(a, 14), Home.dp(a, 14));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, -2);
        pblp.bottomMargin = Home.dp(a, 12);
        card.addView(powerBox, pblp);

        FrameLayout powerBtnWrap = new FrameLayout(a);
        int btnSz = Home.dp(a, 74);
        ImageView powerIcon = new ImageView(a);
        powerIcon.setImageResource(R.drawable.ic_shield_check);
        powerIcon.setContentDescription("Activar o desactivar escudo DNS");
        int pad = Home.dp(a, 18);
        powerIcon.setPadding(pad, pad, pad, pad);
        powerBtnWrap.addView(powerIcon, new FrameLayout.LayoutParams(btnSz, btnSz, Gravity.CENTER));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(btnSz, btnSz);
        wlp.bottomMargin = Home.dp(a, 10);
        powerBox.addView(powerBtnWrap, wlp);

        TextView statusTitle = new TextView(a);
        statusTitle.setTextSize(17f);
        statusTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        statusTitle.setGravity(Gravity.CENTER);
        powerBox.addView(statusTitle);

        TextView statusSub = new TextView(a);
        statusSub.setTextSize(12f);
        statusSub.setTextColor(0xFF94A3B8);
        statusSub.setGravity(Gravity.CENTER);
        statusSub.setPadding(0, Home.dp(a, 4), 0, Home.dp(a, 10));
        powerBox.addView(statusSub);

        ProgressBar spinner = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        spinner.setIndeterminate(true);
        spinner.setVisibility(View.GONE);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFF38BDF8));
        LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(-1, Home.dp(a, 6));
        splp.bottomMargin = Home.dp(a, 8);
        powerBox.addView(spinner, splp);

        TextView powerPill = new TextView(a);
        powerPill.setTextSize(13f);
        powerPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        powerPill.setGravity(Gravity.CENTER);
        powerPill.setPadding(Home.dp(a, 18), Home.dp(a, 10), Home.dp(a, 18), Home.dp(a, 10));
        powerPill.setMinHeight(Home.dp(a, 48));
        AnimUtil.attachPressSpring(powerPill, 0.94f, 1.03f);
        powerBox.addView(powerPill, new LinearLayout.LayoutParams(-1, -2));

        // Stats strip (only visible when connected)
        TextView statsLine = new TextView(a);
        statsLine.setTextSize(11.5f);
        statsLine.setTextColor(0xFFA7F3D0);
        statsLine.setGravity(Gravity.CENTER);
        statsLine.setPadding(0, Home.dp(a, 8), 0, 0);
        statsLine.setVisibility(View.GONE);
        powerBox.addView(statsLine);

        TextView guideHead = new TextView(a);
        guideHead.setText("Servidor DNS");
        guideHead.setTextColor(0xFFCBD5E1);
        guideHead.setTextSize(13f);
        guideHead.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        guideHead.setPadding(Home.dp(a, 2), 0, 0, Home.dp(a, 8));
        card.addView(guideHead);

        LinearLayout presetsCol = new LinearLayout(a);
        presetsCol.setOrientation(LinearLayout.VERTICAL);
        card.addView(presetsCol);

        final boolean[] connecting = {false};
        final Runnable[] renderUi = new Runnable[1];

        final java.util.function.Consumer<DnsPreset> runConnect = preset -> {
            if (connecting[0]) return;
            connecting[0] = true;
            AppAudioEngine.playBoost(powerBox);
            spinner.setVisibility(View.VISIBLE);
            powerPill.setText("Conectando…");
            statusSub.setText("Aplicando " + preset.shortTitle + " con respaldo DoH…");
            activateAutomatically(a, preset, () -> {
                connecting[0] = false;
                spinner.setVisibility(View.GONE);
                if (isVpnActive()) AppAudioEngine.playUnlock(powerBox);
                renderUi[0].run();
                if (onChanged != null) onChanged.run();
            });
        };

        renderUi[0] = () -> {
            boolean vpnOn = isVpnActive();
            String err = lastError();
            DnsPreset cur = activePreset();
            int accent = vpnOn ? cur.accentColor : 0xFF38BDF8;
            powerBox.setBackground(Home.roundedCard(
                vpnOn ? 0x1E10B981 : 0xFF11192E,
                vpnOn ? 0x8810B981 : (!err.isEmpty() ? 0x88EF4444 : 0x4438BDF8),
                Home.dp(a, 16)));

            GradientDrawable orb = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                vpnOn ? new int[]{cur.accentColor, 0xFF059669} : new int[]{0xFF1E293B, 0xFF0F172A});
            orb.setShape(GradientDrawable.OVAL);
            orb.setStroke(Home.dp(a, 2), vpnOn ? 0xFFA7F3D0 : (!err.isEmpty() ? 0xFFEF4444 : 0x6638BDF8));
            powerBtnWrap.setBackground(orb);
            powerIcon.setColorFilter(vpnOn ? Color.WHITE : 0xFF7DD3FC);

            statusTitle.setText(vpnOn ? ("Activo · " + cur.shortTitle) : cur.title);
            statusTitle.setTextColor(vpnOn ? 0xFF34D399 : Color.WHITE);
            if (!vpnOn && !err.isEmpty()) {
                statusSub.setText("Error: " + err);
                statusSub.setTextColor(0xFFFCA5A5);
            } else {
                statusSub.setText(vpnOn
                    ? (cur.primaryIp + " · DoH activo")
                    : cur.purpose);
                statusSub.setTextColor(0xFF94A3B8);
            }

            if (vpnOn) {
                statsLine.setVisibility(View.VISIBLE);
                statsLine.setText("Consultas: " + NexusDnsVpnService.queriesTotal.get()
                    + "  ·  Bloqueados: " + blockedToday()
                    + "  ·  Caché: " + NexusDnsVpnService.cacheHits.get());
            } else {
                statsLine.setVisibility(View.GONE);
            }

            powerPill.setText(vpnOn ? "Desactivar" : ("Activar " + cur.shortTitle));
            powerPill.setTextColor(vpnOn ? Color.WHITE : 0xFF042F2E);
            powerPill.setBackground(Home.rounded(vpnOn ? 0xFFEF4444 : accent, Home.dp(a, 12)));

            presetsCol.removeAllViews();
            for (DnsPreset p : PRESETS) {
                boolean selected = p.id.equals(cur.id);
                LinearLayout row = new LinearLayout(a);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
                row.setBackground(Home.roundedCard(
                    selected ? 0x2238BDF8 : 0xFF11192E,
                    selected ? p.accentColor : 0x22FFFFFF,
                    Home.dp(a, 12)));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.bottomMargin = Home.dp(a, 7);

                LinearLayout top = new LinearLayout(a);
                top.setGravity(Gravity.CENTER_VERTICAL);
                TextView name = new TextView(a);
                name.setText(p.title);
                name.setTextColor(Color.WHITE);
                name.setTextSize(13.5f);
                name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

                TextView pill = new TextView(a);
                pill.setText(selected && vpnOn ? "ACTIVO" : p.badge);
                pill.setTextSize(10f);
                pill.setTextColor(0xFF04101D);
                pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                pill.setPadding(Home.dp(a, 8), Home.dp(a, 3), Home.dp(a, 8), Home.dp(a, 3));
                pill.setBackground(Home.rounded(p.accentColor, Home.dp(a, 10)));
                top.addView(pill);
                row.addView(top);

                TextView desc = new TextView(a);
                desc.setText(p.primaryIp + " · " + p.purpose);
                desc.setTextColor(0xFF94A3B8);
                desc.setTextSize(11.5f);
                desc.setMaxLines(2);
                desc.setPadding(0, Home.dp(a, 3), 0, 0);
                row.addView(desc);

                AnimUtil.attachPressSpring(row, 0.97f, 1.01f);
                row.setOnClickListener(v -> runConnect.accept(p));
                presetsCol.addView(row, rlp);
            }
        };

        View.OnClickListener togglePower = v -> {
            if (connecting[0]) return;
            if (isVpnActive()) {
                AppAudioEngine.playToggle(v, false);
                deactivate(a);
                renderUi[0].run();
                if (onChanged != null) onChanged.run();
            } else {
                runConnect.accept(activePreset());
            }
        };
        powerBtnWrap.setOnClickListener(togglePower);
        powerPill.setOnClickListener(togglePower);

        renderUi[0].run();

        AlertDialog dlg = new AlertDialog.Builder(a).setView(sv).create();
        TextView closeBtn = new TextView(a);
        closeBtn.setText(App.t(R.string.home_close));
        closeBtn.setTextColor(0xFF94A3B8);
        closeBtn.setTextSize(13.5f);
        closeBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setMinHeight(Home.dp(a, 48));
        closeBtn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 4));
        closeBtn.setOnClickListener(v -> {
            AppAudioEngine.playTap(v);
            dlg.dismiss();
        });
        card.addView(closeBtn);
        sv.addView(card);
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
    }
}
