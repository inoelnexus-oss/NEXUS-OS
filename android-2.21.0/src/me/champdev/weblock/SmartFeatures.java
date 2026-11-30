package me.champdev.weblock;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Smart Features Engine (Auto-Trailers & Smart Downloads):
 * IMPORTANT: BOTH Auto-Trailers and Smart Downloads are strictly DISABLED (false) by default,
 * and can be freely enabled/disabled independently by the user in Settings.
 */
final class SmartFeatures {
    static final String PREF_AUTO_TRAILERS = "pref_auto_trailers";
    static final String PREF_SMART_DOWNLOADS = "pref_smart_downloads";
    static final String PREF_SMART_WIFI_ONLY = "pref_smart_wifi_only";
    static final String PREF_SMART_AUTO_DEL = "pref_smart_auto_delete";
    static final String PREF_CHROME_AUTO_OPEN = "pref_chrome_auto_open";
    private static final String PREF_SMART_MAP = "smart_dl_items_v1";

    private static final Set<String> triggeredThisSession = Collections.synchronizedSet(new HashSet<>());

    /** Strictly FALSE by default until user enables it in Settings. */
    static boolean isAutoTrailersEnabled() {
        return App.prefs != null && App.prefs.getBoolean(PREF_AUTO_TRAILERS, false);
    }

    static void setAutoTrailersEnabled(boolean on) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_AUTO_TRAILERS, on).apply();
    }

    /** Strictly FALSE by default until user enables it in Settings. */
    static boolean isSmartDownloadsEnabled() {
        return App.prefs != null && App.prefs.getBoolean(PREF_SMART_DOWNLOADS, false);
    }

    static void setSmartDownloadsEnabled(boolean on) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_SMART_DOWNLOADS, on).apply();
    }

    static boolean isWifiOnly() {
        return App.prefs == null || App.prefs.getBoolean(PREF_SMART_WIFI_ONLY, true);
    }

    static void setWifiOnly(boolean on) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_SMART_WIFI_ONLY, on).apply();
    }

    /** Strictly FALSE by default until user explicitly turns on auto-delete watched videos. */
    static boolean isAutoDeleteWatched() {
        return App.prefs != null && App.prefs.getBoolean(PREF_SMART_AUTO_DEL, false);
    }

    static void setAutoDeleteWatched(boolean on) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_SMART_AUTO_DEL, on).apply();
    }

    /** When enabled, links/videos opened or shared from Google Chrome automatically launch NEXUS Player. */
    static boolean isChromeVideoAutoOpen() {
        return App.prefs != null && App.prefs.getBoolean(PREF_CHROME_AUTO_OPEN, false);
    }

    static void setChromeVideoAutoOpen(Context c, boolean on) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_CHROME_AUTO_OPEN, on).apply();
        if (c == null) return;
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            android.content.ComponentName alias = new android.content.ComponentName(
                c.getPackageName(), "me.champdev.weblock.ChromeVideoAlias");
            pm.setComponentEnabledSetting(
                alias,
                on ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                   : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                android.content.pm.PackageManager.DONT_KILL_APP
            );
        } catch (Throwable ignored) { }
    }

    static boolean isOnWifi(Context c) {
        if (c == null) return false;
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network nw = cm.getActiveNetwork();
            if (nw == null) return false;
            NetworkCapabilities nc = cm.getNetworkCapabilities(nw);
            return nc != null && (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Throwable t) {
            return false;
        }
    }

    /** Resolves an ad-free YouTube trailer videoId for the title (respects user toggle check at caller or here). */
    static String resolveTrailerVideoId(Catalog.Title t) {
        if (t == null) return "";
        if (t.trailer != null && !t.trailer.trim().isEmpty()) {
            String raw = t.trailer.trim();
            if (raw.matches("[A-Za-z0-9_-]{11}")) return raw;
        }
        try {
            String q = (t.name + " " + (t.year != null ? t.year : "") + " official trailer").trim();
            YouTubeEngine.FeedResult res = YouTubeEngine.search(q, "all", "");
            if (res != null && !res.videos.isEmpty()) {
                return res.videos.get(0).videoId;
            }
        } catch (Exception ignored) { }
        return "";
    }

    /**
     * Checks whether Smart Downloads should pre-download S{season}E{episode+1} (at >=85% or episode end).
     * Does nothing if Smart Downloads is disabled (default).
     */
    static void onPlaybackProgress(Context c, Catalog.Title t, int season, int episode, long posMs, long durMs) {
        if (!isSmartDownloadsEnabled()) return;
        if (t == null || !t.series() || season <= 0 || episode <= 0) return;
        if (durMs <= 0 || posMs < (durMs * 85L / 100L)) return;
        if (isWifiOnly() && !isOnWifi(c)) return;

        String key = t.id + ":" + season + ":" + episode;
        if (!triggeredThisSession.add(key)) return;

        App.io.execute(() -> {
            try {
                // Clean up previous Smart-Downloaded episode (episode - 1) if enabled
                if (isAutoDeleteWatched() && episode > 1) {
                    cleanupSmartDownloadedItem(t.id + ":" + season + ":" + (episode - 1));
                }
                int nextEp = episode + 1;
                String nextKey = t.id + ":" + season + ":" + nextEp;
                if (hasSmartRecord(nextKey)) return;

                String vidId = t.id + ":" + season + ":" + nextEp;
                List<StremioAddons.StreamItem> streams = StremioAddons.fetchStreams("series", vidId);
                String dlName = t.name + " - " + String.format(Locale.ROOT, "S%02dE%02d", season, nextEp);
                if (streams != null) {
                    for (StremioAddons.StreamItem s : streams) {
                        if (s.isDirectPlayable() && !s.url.isEmpty()) {
                            String hdrJson = s.headers.isEmpty() ? "{}" : new JSONObject(s.headers).toString();
                            boolean dash = s.isDash();
                            Downloads.Plan plan = Downloads.plan(s.url, hdrJson, dash);
                            Downloads.Item it = Downloads.enqueue(s.url, hdrJson, dlName, dash, plan);
                            if (it != null) saveSmartRecord(nextKey, it.id);
                            return;
                        }
                    }
                    for (StremioAddons.StreamItem s : streams) {
                        if (s.isTorrent()) {
                            Downloads.Item it = Downloads.enqueueTorrent(dlName, s.magnetUri(dlName), s.infoHash, nextEp);
                            if (it != null) saveSmartRecord(nextKey, it.id);
                            return;
                        }
                    }
                }
            } catch (Exception ignored) { }
        });
    }

    private static void saveSmartRecord(String epKey, String dlItemId) {
        if (App.prefs == null) return;
        try {
            JSONObject map = new JSONObject(App.prefs.getString(PREF_SMART_MAP, "{}"));
            map.put(epKey, dlItemId);
            App.prefs.edit().putString(PREF_SMART_MAP, map.toString()).apply();
        } catch (Exception ignored) { }
    }

    private static boolean hasSmartRecord(String epKey) {
        if (App.prefs == null) return false;
        try {
            JSONObject map = new JSONObject(App.prefs.getString(PREF_SMART_MAP, "{}"));
            String id = map.optString(epKey);
            return !id.isEmpty() && Downloads.findById(id) != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static void cleanupSmartDownloadedItem(String epKey) {
        if (App.prefs == null) return;
        try {
            JSONObject map = new JSONObject(App.prefs.getString(PREF_SMART_MAP, "{}"));
            String id = map.optString(epKey);
            if (!id.isEmpty()) {
                Downloads.Item it = Downloads.findById(id);
                if (it != null) Downloads.remove(it, true);
                map.remove(epKey);
                App.prefs.edit().putString(PREF_SMART_MAP, map.toString()).apply();
            }
        } catch (Exception ignored) { }
    }
}
