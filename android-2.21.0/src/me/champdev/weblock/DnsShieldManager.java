package me.champdev.weblock;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.VpnService;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Modern VPN-style DNS & Ad-Blocker Hub for NEXUS OS.
 * Allows one-tap automatic activation of AdGuard DNS, AdGuard Family, Cloudflare 1.1.1.1,
 * Google 8.8.8.8, Quad9, and ControlD with animated progress bar & plain-language guide
 * explaining what each DNS does (no manual Android settings required).
 */
final class DnsShieldManager {
    static final int REQ_VPN_CONSENT = 941;
    private static final String PREF_DNS_ID = "pref_dns_shield_id";
    private static final String PREF_DNS_ON = "pref_dns_shield_on";
    private static final String PREF_BLOCKED_COUNT = "pref_dns_blocked_today";

    static final class DnsPreset {
        final String id;
        final String title;
        final String badge;
        final String primaryIp;
        final String secondaryIp;
        final String purpose;
        final int accentColor;
        final boolean adBlocking;

        DnsPreset(String id, String title, String badge, String primaryIp, String secondaryIp,
                  String purpose, int accentColor, boolean adBlocking) {
            this.id = id;
            this.title = title;
            this.badge = badge;
            this.primaryIp = primaryIp;
            this.secondaryIp = secondaryIp;
            this.purpose = purpose;
            this.accentColor = accentColor;
            this.adBlocking = adBlocking;
        }
    }

    static final DnsPreset[] PRESETS = {
        new DnsPreset(
            "adguard",
            "🛡️ AdGuard DNS (Recomendado)",
            "QUITA ANUNCIOS",
            "94.140.14.14",
            "94.140.15.15",
            "Bloquea automáticamente anuncios, banners, pop-ups y rastreadores en toda la app, navegadores y reproductores sin configuraciones manuales.",
            0xFF10B981,
            true
        ),
        new DnsPreset(
            "adguard_family",
            "👨‍👩‍👧 AdGuard Protección Familiar",
            "FAMILIAR +18 OFF",
            "94.140.14.15",
            "94.140.15.16",
            "Quita anuncios + bloquea sitios y contenido para adultos automáticamente y activa búsqueda segura (ideal para perfiles infantiles).",
            0xFF34D399,
            true
        ),
        new DnsPreset(
            "cloudflare",
            "⚡ Cloudflare 1.1.1.1",
            "ULTRA VELOZ",
            "1.1.1.1",
            "1.0.0.1",
            "El DNS más rápido del mundo. Reduce la latencia y acelera la apertura de catálogos, servidores y streams en redes lentas de 50-100 KB/s.",
            0xFFF59E0B,
            false
        ),
        new DnsPreset(
            "google",
            "🌐 Google Public DNS",
            "ESTABLE",
            "8.8.8.8",
            "8.8.4.4",
            "Máxima estabilidad y compatibilidad global para evitar errores de conexión o cortes al cargar IPTV, YouTube y servidores externos.",
            0xFF38BDF8,
            false
        ),
        new DnsPreset(
            "quad9",
            "🔒 Quad9 Seguridad",
            "ANTI-MALWARE",
            "9.9.9.9",
            "149.112.112.112",
            "Protege tu dispositivo bloqueando dominios maliciosos, enlaces de phishing, estafas y descargas peligrosas.",
            0xFFA855F7,
            false
        ),
        new DnsPreset(
            "controld",
            "🚫 ControlD Anti-Ads",
            "ANTI-POPUPS",
            "76.76.2.2",
            "76.76.10.2",
            "DNS alternativo sin registros enfocado en bloquear publicidad agresiva, ventanas emergentes y telemetría.",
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

    static boolean isVpnActive() {
        return NexusDnsVpnService.running.get();
    }

    static boolean isShieldDesiredOn() {
        return App.prefs != null && App.prefs.getBoolean(PREF_DNS_ON, false);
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

    /** Applies selected DNS inside WARP + AdBlock + starts Android DNS-only VPN shield automatically. */
    static void activateAutomatically(Activity a, DnsPreset p, Runnable onStarted) {
        if (p == null) p = activePreset();
        selectPreset(p);
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_DNS_ON, true).apply();

        // Sync WARP DNS immediately so WebViews & HTTP calls use the selected DNS too
        if (App.prefs != null && App.prefs.getBoolean("warp", true)) {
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
            if (onStarted != null) onStarted.run();
        } catch (Throwable t) {
            if (onStarted != null) onStarted.run();
        }
    }

    static void deactivate(Activity a) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_DNS_ON, false).apply();
        if (a != null) {
            try {
                a.startService(new Intent(a, NexusDnsVpnService.class).setAction(NexusDnsVpnService.ACTION_STOP));
            } catch (Throwable ignored) { }
        }
        notifyListeners();
    }

    static DnsPreset selectedPreset() {
        return activePreset();
    }

    static boolean handleActivityResult(int requestCode, int resultCode) {
        if (requestCode != REQ_VPN_CONSENT) return false;
        Activity a = pendingActivity;
        Runnable cb = pendingOnReady;
        pendingActivity = null;
        pendingOnReady = null;
        if (resultCode == Activity.RESULT_OK && a != null) {
            startVpnService(a);
        }
        if (cb != null) App.main.post(cb);
        notifyListeners();
        return true;
    }

    private static void startVpnService(Activity a) {
        try {
            Intent in = new Intent(a, NexusDnsVpnService.class).setAction(NexusDnsVpnService.ACTION_START);
            if (android.os.Build.VERSION.SDK_INT >= 26) a.startForegroundService(in);
            else a.startService(in);
        } catch (Throwable ignored) { }
    }

    /** Modern VPN + AdGuard DNS Shield dialog with animated connection progress bar & DNS guide. */
    static void showDialog(Activity a, Runnable onChanged) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        ScrollView sv = new ScrollView(a);
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Home.dp(a, 16), Home.dp(a, 16), Home.dp(a, 16), Home.dp(a, 14));
        card.setBackground(Home.roundedCard(0xFF0A1020, 0x6638BDF8, Home.dp(a, 20)));

        // Header badge
        TextView topBadge = new TextView(a);
        topBadge.setText("🛡️ ESCUDO VPN · DNS INTELIGENTE & ANTI-ANUNCIOS");
        topBadge.setTextSize(11f);
        topBadge.setTextColor(0xFF7DD3FC);
        topBadge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        topBadge.setPadding(Home.dp(a, 10), Home.dp(a, 4), Home.dp(a, 10), Home.dp(a, 4));
        topBadge.setBackground(Home.roundedCard(0x2838BDF8, 0x6638BDF8, Home.dp(a, 20)));
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(-2, -2);
        tblp.bottomMargin = Home.dp(a, 10);
        card.addView(topBadge, tblp);

        // Modern VPN Power Hero Card
        LinearLayout powerBox = new LinearLayout(a);
        powerBox.setOrientation(LinearLayout.VERTICAL);
        powerBox.setGravity(Gravity.CENTER_HORIZONTAL);
        powerBox.setPadding(Home.dp(a, 14), Home.dp(a, 14), Home.dp(a, 14), Home.dp(a, 14));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, -2);
        pblp.bottomMargin = Home.dp(a, 12);
        card.addView(powerBox, pblp);

        // Circular power button
        FrameLayout powerBtnWrap = new FrameLayout(a);
        int btnSz = Home.dp(a, 86);
        ImageView powerIcon = new ImageView(a);
        powerIcon.setImageResource(R.drawable.ic_shield_check);
        int pad = Home.dp(a, 22);
        powerIcon.setPadding(pad, pad, pad, pad);
        powerBtnWrap.addView(powerIcon, new FrameLayout.LayoutParams(btnSz, btnSz, Gravity.CENTER));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(btnSz, btnSz);
        wlp.bottomMargin = Home.dp(a, 8);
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
        statusSub.setPadding(0, Home.dp(a, 3), 0, Home.dp(a, 8));
        powerBox.addView(statusSub);

        // Modern animated connection progress bar + percentage label
        LinearLayout progressWrap = new LinearLayout(a);
        progressWrap.setOrientation(LinearLayout.VERTICAL);
        progressWrap.setVisibility(View.GONE);
        progressWrap.setPadding(Home.dp(a, 4), Home.dp(a, 4), Home.dp(a, 4), Home.dp(a, 6));
        ProgressBar progressBar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF10B981));
        progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        progressWrap.addView(progressBar, new LinearLayout.LayoutParams(-1, Home.dp(a, 8)));

        TextView progressStep = new TextView(a);
        progressStep.setTextSize(11.5f);
        progressStep.setTextColor(0xFF34D399);
        progressStep.setGravity(Gravity.CENTER);
        progressStep.setPadding(0, Home.dp(a, 4), 0, 0);
        progressWrap.addView(progressStep);
        powerBox.addView(progressWrap, new LinearLayout.LayoutParams(-1, -2));

        TextView powerPill = new TextView(a);
        powerPill.setTextSize(13f);
        powerPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        powerPill.setGravity(Gravity.CENTER);
        powerPill.setPadding(Home.dp(a, 18), Home.dp(a, 10), Home.dp(a, 18), Home.dp(a, 10));
        powerPill.setMinHeight(Home.dp(a, 48));
        AnimUtil.attachPressSpring(powerPill, 0.94f, 1.03f);
        powerBox.addView(powerPill, new LinearLayout.LayoutParams(-1, -2));

        // Dedicated "Quitar Anuncios" quick modern card
        LinearLayout antiAdsCard = new LinearLayout(a);
        antiAdsCard.setOrientation(LinearLayout.HORIZONTAL);
        antiAdsCard.setGravity(Gravity.CENTER_VERTICAL);
        antiAdsCard.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        antiAdsCard.setBackground(Home.roundedCard(0x2210B981, 0x6610B981, Home.dp(a, 14)));
        LinearLayout.LayoutParams aalp = new LinearLayout.LayoutParams(-1, -2);
        aalp.bottomMargin = Home.dp(a, 12);
        LinearLayout antiInfo = new LinearLayout(a);
        antiInfo.setOrientation(LinearLayout.VERTICAL);
        TextView antiTitle = new TextView(a);
        antiTitle.setText("🚫 Sección Anti-Anuncios Automática");
        antiTitle.setTextColor(Color.WHITE);
        antiTitle.setTextSize(13.5f);
        antiTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        antiInfo.addView(antiTitle);
        TextView antiSub = new TextView(a);
        antiSub.setTextColor(0xFFA7F3D0);
        antiSub.setTextSize(11.5f);
        antiInfo.addView(antiSub);
        antiAdsCard.addView(antiInfo, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView antiSwitch = new TextView(a);
        antiSwitch.setTextSize(11.5f);
        antiSwitch.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        antiSwitch.setPadding(Home.dp(a, 10), Home.dp(a, 6), Home.dp(a, 10), Home.dp(a, 6));
        antiAdsCard.addView(antiSwitch);
        card.addView(antiAdsCard, aalp);

        TextView guideHead = new TextView(a);
        guideHead.setText("Elige un servidor DNS (la app te explica para qué sirve cada uno):");
        guideHead.setTextColor(0xFFCBD5E1);
        guideHead.setTextSize(12.5f);
        guideHead.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        guideHead.setPadding(0, 0, 0, Home.dp(a, 8));
        card.addView(guideHead);

        LinearLayout presetsCol = new LinearLayout(a);
        presetsCol.setOrientation(LinearLayout.VERTICAL);
        card.addView(presetsCol);

        final boolean[] connecting = {false};
        final Runnable[] renderUi = new Runnable[1];

        final java.util.function.Consumer<DnsPreset> runAnimatedConnect = preset -> {
            if (connecting[0]) return;
            connecting[0] = true;
            AppAudioEngine.playBoost(powerBox);
            progressWrap.setVisibility(View.VISIBLE);
            powerPill.setText("Conectando automáticamente…");
            progressBar.setProgress(0);
            progressStep.setText("0% · Iniciando escudo local…");

            ValueAnimator anim = ValueAnimator.ofInt(0, 100);
            anim.setDuration(1150);
            anim.setInterpolator(new DecelerateInterpolator());
            anim.addUpdateListener(va -> {
                int p = (Integer) va.getAnimatedValue();
                progressBar.setProgress(p);
                if (p < 30) {
                    progressStep.setText(p + "% · Preparando túnel DNS seguro…");
                } else if (p < 65) {
                    progressStep.setText(p + "% · Aplicando " + preset.title + " (" + preset.primaryIp + ")…");
                } else if (p < 95) {
                    progressStep.setText(p + "% · Activando filtro anti-anuncios automático…");
                } else {
                    progressStep.setText("100% · ✓ ¡Escudo activo! Sin ajustes manuales");
                }
            });
            anim.start();

            App.main.postDelayed(() -> activateAutomatically(a, preset, () -> {
                connecting[0] = false;
                AppAudioEngine.playUnlock(powerBox);
                progressWrap.setVisibility(View.GONE);
                renderUi[0].run();
                if (onChanged != null) onChanged.run();
            }), 1180);
        };

        renderUi[0] = () -> {
            boolean vpnOn = isVpnActive();
            DnsPreset cur = activePreset();
            int accent = vpnOn ? cur.accentColor : 0xFF38BDF8;
            powerBox.setBackground(Home.roundedCard(vpnOn ? 0x1E10B981 : 0xFF11192E, vpnOn ? 0x8810B981 : 0x4438BDF8, Home.dp(a, 16)));

            GradientDrawable orb = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                vpnOn ? new int[]{cur.accentColor, 0xFF059669} : new int[]{0xFF1E293B, 0xFF0F172A});
            orb.setShape(GradientDrawable.OVAL);
            orb.setStroke(Home.dp(a, 2), vpnOn ? 0xFFA7F3D0 : 0x6638BDF8);
            powerBtnWrap.setBackground(orb);
            powerIcon.setColorFilter(vpnOn ? Color.WHITE : 0xFF7DD3FC);

            statusTitle.setText(vpnOn ? ("CONECTADO · " + cur.title) : ("Listo: " + cur.title));
            statusTitle.setTextColor(vpnOn ? 0xFF34D399 : Color.WHITE);
            statusSub.setText(vpnOn
                ? ("DNS automático " + cur.primaryIp + " · " + NexusDnsVpnService.queriesTotal.get() + " consultas · " + blockedToday() + " anuncios bloqueados")
                : "Toca el botón para cambiar el DNS y bloquear anuncios al instante (sin ir a Ajustes)");

            powerPill.setText(vpnOn ? "⏹ DESCONECTAR ESCUDO VPN" : ("⚡ ACTIVAR " + cur.title.toUpperCase(java.util.Locale.ROOT)));
            powerPill.setTextColor(vpnOn ? Color.WHITE : 0xFF042F2E);
            powerPill.setBackground(Home.rounded(vpnOn ? 0xFFEF4444 : accent, Home.dp(a, 12)));

            boolean adOn = AdBlock.enabled();
            antiSub.setText("Filtro DNS + WebView (" + AdBlock.hosts.size() + "+ dominios) · Bloqueados: " + blockedToday());
            antiSwitch.setText(adOn && vpnOn ? "ACTIVO" : (adOn ? "APP ON" : "OFF"));
            antiSwitch.setTextColor(adOn ? 0xFF042F2E : 0xFFCBD5E1);
            antiSwitch.setBackground(Home.rounded(adOn ? 0xFF34D399 : 0xFF1E293B, Home.dp(a, 10)));

            presetsCol.removeAllViews();
            for (DnsPreset p : PRESETS) {
                boolean selected = p.id.equals(cur.id);
                LinearLayout row = new LinearLayout(a);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
                row.setBackground(Home.roundedCard(
                    selected ? 0x2638BDF8 : 0xFF11192E,
                    selected ? p.accentColor : 0x24FFFFFF,
                    Home.dp(a, 13)));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.bottomMargin = Home.dp(a, 8);

                LinearLayout top = new LinearLayout(a);
                top.setGravity(Gravity.CENTER_VERTICAL);
                TextView name = new TextView(a);
                name.setText(p.title);
                name.setTextColor(Color.WHITE);
                name.setTextSize(13.5f);
                name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

                TextView pill = new TextView(a);
                pill.setText(selected && vpnOn ? "✓ ACTIVO" : p.badge);
                pill.setTextSize(10f);
                pill.setTextColor(0xFF04101D);
                pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                pill.setPadding(Home.dp(a, 8), Home.dp(a, 3), Home.dp(a, 8), Home.dp(a, 3));
                pill.setBackground(Home.rounded(p.accentColor, Home.dp(a, 10)));
                top.addView(pill);
                row.addView(top);

                TextView ips = new TextView(a);
                ips.setText("IP: " + p.primaryIp + " · " + p.secondaryIp);
                ips.setTextColor(0xFF7DD3FC);
                ips.setTextSize(11f);
                ips.setTypeface(Typeface.MONOSPACE);
                ips.setPadding(0, Home.dp(a, 3), 0, Home.dp(a, 3));
                row.addView(ips);

                TextView desc = new TextView(a);
                desc.setText(p.purpose);
                desc.setTextColor(0xFFCBD5E1);
                desc.setTextSize(12f);
                row.addView(desc);

                AnimUtil.attachPressSpring(row, 0.97f, 1.01f);
                row.setOnClickListener(v -> runAnimatedConnect.accept(p));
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
                runAnimatedConnect.accept(activePreset());
            }
        };
        powerBtnWrap.setOnClickListener(togglePower);
        powerPill.setOnClickListener(togglePower);

        antiAdsCard.setOnClickListener(v -> {
            if (isVpnActive() && activePreset().adBlocking && AdBlock.enabled()) {
                AppAudioEngine.playToggle(v, false);
                if (App.prefs != null) App.prefs.edit().putBoolean("adblock", false).apply();
                deactivate(a);
                renderUi[0].run();
                if (onChanged != null) onChanged.run();
            } else {
                if (App.prefs != null) App.prefs.edit().putBoolean("adblock", true).apply();
                runAnimatedConnect.accept(PRESETS[0]); // AdGuard DNS automatically
            }
        });

        renderUi[0].run();

        AlertDialog dlg = new AlertDialog.Builder(a).setView(sv).create();
        TextView closeBtn = new TextView(a);
        closeBtn.setText(App.t(R.string.home_close));
        closeBtn.setTextColor(0xFF94A3B8);
        closeBtn.setTextSize(13.5f);
        closeBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 4));
        closeBtn.setOnClickListener(v -> {
            AppAudioEngine.playTap(v);
            dlg.dismiss();
        });
        card.addView(closeBtn);
        sv.addView(card);
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
    }
}
