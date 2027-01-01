package me.champdev.weblock;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.widget.Toast;

import java.util.Arrays;

/** Manages dynamic launcher shortcuts, pinned home screen shortcuts, and widget pinning. */
final class NexusShortcutsHelper {
    private NexusShortcutsHelper() { }

    static void registerDynamicShortcuts(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return;
        try {
            ShortcutManager sm = ctx.getSystemService(ShortcutManager.class);
            if (sm == null) return;
            ShortcutInfo yt = new ShortcutInfo.Builder(ctx, "sc_nexustube")
                .setShortLabel("Nexus-Tube")
                .setLongLabel("Abrir Nexus-Tube")
                .setIcon(Icon.createWithResource(ctx, R.drawable.ic_movie))
                .setIntent(new Intent(ctx, YouTubeActivity.class).setAction(Intent.ACTION_VIEW))
                .build();
            ShortcutInfo dl = new ShortcutInfo.Builder(ctx, "sc_downloads")
                .setShortLabel("Descargas")
                .setLongLabel("Abrir Descargas")
                .setIcon(Icon.createWithResource(ctx, R.drawable.ic_download))
                .setIntent(new Intent(ctx, DownloadsActivity.class).setAction(Intent.ACTION_VIEW))
                .build();
            ShortcutInfo srch = new ShortcutInfo.Builder(ctx, "sc_search")
                .setShortLabel("Buscar")
                .setLongLabel("Buscar en NEXUS OS")
                .setIcon(Icon.createWithResource(ctx, R.drawable.ic_search))
                .setIntent(new Intent(ctx, SearchActivity.class).setAction(Intent.ACTION_VIEW))
                .build();
            ShortcutInfo flt = new ShortcutInfo.Builder(ctx, "sc_floating")
                .setShortLabel("Flotante")
                .setLongLabel("Activar botón flotante de descargas")
                .setIcon(Icon.createWithResource(ctx, R.drawable.ic_download))
                .setIntent(new Intent(ctx, Home.class).setAction(Intent.ACTION_VIEW).putExtra("toggle_floating", true))
                .build();
            sm.setDynamicShortcuts(Arrays.asList(yt, dl, srch, flt));
        } catch (Throwable ignored) { }
    }

    static void showPinMenu(Context ctx) {
        String[] options = {
            "Widget NEXUS OS en pantalla de inicio",
            "Acceso directo: Nexus-Tube",
            "Acceso directo: Descargas",
            "Acceso directo: Buscar",
            "Acceso directo: Doramas",
            "Acceso directo: Botón Flotante"
        };
        new AlertDialog.Builder(ctx)
            .setTitle("Widgets y accesos directos")
            .setItems(options, (d, which) -> {
                switch (which) {
                    case 0: pinWidget(ctx); break;
                    case 1: pinShortcut(ctx, "pin_yt", "Nexus-Tube", R.drawable.ic_movie, new Intent(ctx, YouTubeActivity.class).setAction(Intent.ACTION_VIEW)); break;
                    case 2: pinShortcut(ctx, "pin_dl", "Descargas", R.drawable.ic_download, new Intent(ctx, DownloadsActivity.class).setAction(Intent.ACTION_VIEW)); break;
                    case 3: pinShortcut(ctx, "pin_search", "Buscar", R.drawable.ic_search, new Intent(ctx, SearchActivity.class).setAction(Intent.ACTION_VIEW)); break;
                    case 4: pinShortcut(ctx, "pin_doramas", "Doramas", R.drawable.ic_tv, new Intent(ctx, DoramasActivity.class).setAction(Intent.ACTION_VIEW)); break;
                    case 5: pinShortcut(ctx, "pin_float", "Flotante DL", R.drawable.ic_download, new Intent(ctx, Home.class).setAction(Intent.ACTION_VIEW).putExtra("toggle_floating", true)); break;
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    static void pinWidget(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(ctx, "Mantén pulsada la pantalla de inicio para añadir el widget de NEXUS OS", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            ComponentName provider = new ComponentName(ctx, NexusQuickWidgetProvider.class);
            if (mgr.isRequestPinAppWidgetSupported()) {
                Intent cb = new Intent(ctx, Home.class);
                PendingIntent pi = PendingIntent.getActivity(ctx, 300, cb, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                mgr.requestPinAppWidget(provider, null, pi);
            } else {
                Toast.makeText(ctx, "Mantén pulsada tu pantalla de inicio → Widgets → NEXUS OS", Toast.LENGTH_LONG).show();
            }
        } catch (Throwable t) {
            Toast.makeText(ctx, "Mantén pulsada tu pantalla de inicio → Widgets → NEXUS OS", Toast.LENGTH_LONG).show();
        }
    }

    private static void pinShortcut(Context ctx, String id, String label, int iconRes, Intent target) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(ctx, "Tu launcher requiere Android 8+ para accesos directos fijados", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            ShortcutManager sm = ctx.getSystemService(ShortcutManager.class);
            if (sm != null && sm.isRequestPinShortcutSupported()) {
                ShortcutInfo info = new ShortcutInfo.Builder(ctx, id)
                    .setShortLabel(label)
                    .setLongLabel(label)
                    .setIcon(Icon.createWithResource(ctx, iconRes))
                    .setIntent(target)
                    .build();
                sm.requestPinShortcut(info, null);
                Toast.makeText(ctx, "✓ Añadiendo acceso directo: " + label, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(ctx, "Tu launcher no permite fijar accesos directos automáticamente", Toast.LENGTH_LONG).show();
            }
        } catch (Throwable ignored) { }
    }
}
