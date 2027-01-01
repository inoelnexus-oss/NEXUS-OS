package me.champdev.weblock;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * Dark-styled NEXUS OS home screen widget with live status and 1-tap shortcuts to
 * Nexus-Tube, Search, Downloads, and the Floating Download Overlay toggle.
 */
public class NexusQuickWidgetProvider extends AppWidgetProvider {

    static void refreshAll(Context ctx) {
        if (ctx == null) return;
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, NexusQuickWidgetProvider.class));
            if (ids != null && ids.length > 0) {
                for (int id : ids) updateWidget(ctx, mgr, id);
            }
        } catch (Throwable ignored) { }
    }

    @Override public void onUpdate(Context context, AppWidgetManager mgr, int[] appWidgetIds) {
        if (appWidgetIds == null) return;
        for (int id : appWidgetIds) {
            updateWidget(context, mgr, id);
        }
    }

    private static void updateWidget(Context ctx, AppWidgetManager mgr, int id) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_nexus_quick);

        boolean floatOn = FloatingDownloadService.isRunning();
        int detected = FloatingDownloadService.detectedCount();
        int activeDl = Downloads.active();

        String status;
        if (activeDl > 0) {
            status = activeDl + (activeDl == 1 ? " descarga activa" : " descargas activas");
        } else if (floatOn && detected > 0) {
            status = detected + " medios detectados";
        } else if (floatOn) {
            status = "Flotante activo";
        } else {
            status = "Listo para reproducir";
        }
        rv.setTextViewText(R.id.widget_status, status);
        rv.setTextViewText(R.id.widget_btn_float_label, floatOn ? "Flotante ON" : "Flotante");
        rv.setTextColor(R.id.widget_btn_float_label, floatOn ? 0xFF38BDF8 : 0xFFE2E8F0);

        rv.setOnClickPendingIntent(R.id.widget_header, activityPi(ctx, 200, new Intent(ctx, Home.class)));
        rv.setOnClickPendingIntent(R.id.widget_btn_yt, activityPi(ctx, 201, new Intent(ctx, YouTubeActivity.class)));
        rv.setOnClickPendingIntent(R.id.widget_btn_search, activityPi(ctx, 202, new Intent(ctx, SearchActivity.class)));
        rv.setOnClickPendingIntent(R.id.widget_btn_dl, activityPi(ctx, 203, new Intent(ctx, DownloadsActivity.class)));

        Intent toggleFloat = new Intent(ctx, NexusQuickActionReceiver.class)
            .setAction(NexusQuickActionReceiver.ACTION_TOGGLE_FLOATING);
        rv.setOnClickPendingIntent(R.id.widget_btn_float, PendingIntent.getBroadcast(
            ctx, 204, toggleFloat, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));

        mgr.updateAppWidget(id, rv);
    }

    private static PendingIntent activityPi(Context ctx, int reqCode, Intent intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(ctx, reqCode, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
