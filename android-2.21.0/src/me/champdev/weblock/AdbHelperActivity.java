package me.champdev.weblock;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Guía honesta de ADB y prioridad de batería/descargas para Nexus OS.
 * - Explica con transparencia qué SÍ permite Android vía ADB (eximir batería / segundo plano)
 *   y qué NO es posible sin root real (no puede simular root ni limitar el internet de otras apps).
 */
public class AdbHelperActivity extends Home {
    @Override boolean tabs() { return false; }

    private static final String PREF_HIGH_PRIORITY_DL = "nexus_high_priority_dl";

    public static boolean isHighPriorityDownloadsEnabled() {
        return App.prefs != null && App.prefs.getBoolean(PREF_HIGH_PRIORITY_DL, true);
    }

    @Override void build() {
        col.removeAllViews();
        firstCard = null;

        TextView title = text("Optimización ADB y Batería", sp(24, 20), TEXT, true);
        col.addView(title);
        TextView sub = text("Mejora la estabilidad de descargas y reproducción en segundo plano sin root.", sp(12.5f, 11.5f), MUTED, false);
        sub.setPadding(0, dp(3), 0, dp(12));
        col.addView(sub);

        // Estado real de exención de batería
        boolean ignoring = isIgnoringBatteryOptimizations();
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        statusCard.setBackground(roundedCard(CARD, ignoring ? 0x8834D399 : 0x88FBBF24, dp(14)));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.bottomMargin = dp(10);
        statusCard.addView(text(
            ignoring ? "✓ Nexus OS sin restricción de batería" : "⚠ Android puede pausar Nexus OS en segundo plano",
            sp(14.5f, 13.5f), ignoring ? GREEN : AMBER, true
        ));
        TextView sd = text(
            ignoring
                ? "Las descargas y el reproductor pueden seguir activos con la pantalla apagada."
                : "Toca abajo para permitir que Nexus OS siga descargando sin que Android lo cierre.",
            sp(12.5f, 11.5f), MUTED, false
        );
        sd.setPadding(0, dp(4), 0, dp(10));
        statusCard.addView(sd);

        TextView optBtn = actionBtn(ignoring ? "Abrir ajustes de batería" : "Permitir sin restricción",
            ignoring ? CARD_HI : 0xFF2563EB, 0xFFFFFFFF, () -> openBatteryOptSettings());
        statusCard.addView(optBtn);
        col.addView(statusCard, slp);
        if (firstCard == null) firstCard = optBtn;

        // Prioridad alta interna en Nexus OS
        boolean highPrio = isHighPriorityDownloadsEnabled();
        LinearLayout prioCard = new LinearLayout(this);
        prioCard.setOrientation(LinearLayout.VERTICAL);
        prioCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        prioCard.setBackground(roundedCard(CARD, BORDER, dp(14)));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.bottomMargin = dp(12);
        prioCard.addView(text("Prioridad interna de descargas: " + (highPrio ? "ACTIVA" : "Normal"),
            sp(14, 13), highPrio ? GREEN : TEXT, true));
        TextView pd = text("Usa más margen de reconexión y prioridad dentro de Nexus OS (útil con VPN o señal lenta).",
            sp(12, 11), MUTED, false);
        pd.setPadding(0, dp(4), 0, dp(8));
        prioCard.addView(pd);
        prioCard.addView(actionBtn(highPrio ? "Cambiar a Normal" : "Activar prioridad alta",
            highPrio ? 0x2610B981 : CARD_HI, highPrio ? GREEN : TEXT, () -> {
                App.prefs.edit().putBoolean(PREF_HIGH_PRIORITY_DL, !highPrio).apply();
                toast(!highPrio ? "✓ Prioridad alta activada" : "Prioridad normal");
                rebuild();
            }));
        col.addView(prioCard, plp);

        // Aviso honesto sobre root y ancho de banda
        LinearLayout limitCard = new LinearLayout(this);
        limitCard.setOrientation(LinearLayout.VERTICAL);
        limitCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        limitCard.setBackground(roundedCard(0x1AFBBF24, 0x66FBBF24, dp(14)));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
        llp.bottomMargin = dp(12);
        limitCard.addView(text("ℹ Aclaración importante sobre Root y Red", sp(13.5f, 12.5f), AMBER, true));
        TextView lt = text(
            "Android NO permite sin root real:\n" +
            "• Simular permisos root (su) frente a otras apps.\n" +
            "• Limitar el 50%–60% del internet de otras aplicaciones.\n" +
            "• Cerrar por la fuerza servicios del sistema.\n\n" +
            "Lo que SÍ puedes hacer de forma real con ADB (Depuración inalámbrica o PC) es evitar que Android suspenda Nexus OS durante descargas largas.",
            sp(12, 11), TEXT, false
        );
        lt.setPadding(0, dp(5), 0, 0);
        limitCard.addView(lt);
        col.addView(limitCard, llp);

        // Comandos ADB copiables paso a paso
        TextView adbHdr = text("Comandos ADB opcionales (Depuración inalámbrica / PC)", sp(15, 14), TEXT, true);
        adbHdr.setPadding(0, dp(4), 0, dp(6));
        col.addView(adbHdr);

        String pkg = getPackageName();
        addCopyCmd("1. Evitar que Doze duerma Nexus OS:",
            "adb shell dumpsys deviceidle whitelist +" + pkg);
        addCopyCmd("2. Permitir ejecución en segundo plano:",
            "adb shell cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow");
        addCopyCmd("3. Abrir ajustes de desarrollador para activar Depuración inalámbrica:",
            null);

        TextView devBtn = actionBtn("Abrir Opciones de desarrollador", CARD_HI, ACCENT_LIGHT, () -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            } catch (Throwable ignored) {
                toast("Activa primero «Opciones de desarrollador» en Ajustes → Acerca del teléfono.");
            }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.topMargin = dp(6);
        col.addView(devBtn, dlp);
    }

    private void addCopyCmd(String label, String cmd) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(roundedCard(CARD, BORDER, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.addView(text(label, sp(12.5f, 11.5f), TEXT, true));
        if (cmd != null) {
            TextView code = text(cmd, sp(11.5f, 10.5f), ACCENT_LIGHT, false);
            code.setPadding(0, dp(4), 0, dp(8));
            card.addView(code);
            card.addView(actionBtn("Copiar comando", CARD_HI, TEXT, () -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ADB", cmd));
                toast("✓ Comando copiado");
            }));
        }
        col.addView(card, lp);
    }

    private TextView actionBtn(String label, int bg, int fg, Runnable click) {
        TextView b = text(label, sp(13, 12), fg, true);
        b.setGravity(Gravity.CENTER);
        b.setMinimumHeight(dp(48));
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setBackground(rounded(bg, dp(12)));
        focusable(b, dp(12));
        b.setOnClickListener(v -> click.run());
        return b;
    }

    private boolean isIgnoringBatteryOptimizations() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
            }
        } catch (Throwable ignored) { }
        return true;
    }

    private void openBatteryOptSettings() {
        try {
            if (Build.VERSION.SDK_INT >= 23 && !isIgnoringBatteryOptimizations()) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            }
        } catch (Throwable ignored) { }
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Throwable ignored) {
            toast("Ajuste de batería no disponible");
        }
    }
}
