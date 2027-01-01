package me.champdev.weblock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.text.format.Formatter;
import android.widget.Toast;

/** Handles quick actions triggered from home screen widgets and storage notifications. */
public class NexusQuickActionReceiver extends BroadcastReceiver {
    static final String ACTION_CLEAR_CACHE = "me.champdev.weblock.action.CLEAR_CACHE";
    static final String ACTION_TOGGLE_FLOATING = "me.champdev.weblock.action.TOGGLE_FLOATING";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        if (ACTION_CLEAR_CACHE.equals(action)) {
            final PendingResult pr = goAsync();
            App.io.execute(() -> {
                try {
                    long freed = StorageUsageHelper.clearCaches(context, false);
                    String txt = Formatter.formatShortFileSize(context, freed);
                    App.main.post(() -> Toast.makeText(context, "✓ Caché borrada (" + txt + " liberados)", Toast.LENGTH_LONG).show());
                    NexusQuickWidgetProvider.refreshAll(context);
                } finally {
                    pr.finish();
                }
            });
        } else if (ACTION_TOGGLE_FLOATING.equals(action)) {
            FloatingDownloadService.toggle(context);
        }
    }
}
