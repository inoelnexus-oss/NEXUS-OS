package me.champdev.weblock;

import android.app.Activity;
import android.app.Application;
import android.app.UiModeManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class App extends Application {
    static App app;
    static SharedPreferences prefs;
    static final Handler main = new Handler(Looper.getMainLooper());
    static final ExecutorService io = Executors.newFixedThreadPool(12);
    static boolean tv;
    static String flavor = "";   // "tv" or "android": which APK this is (updates fetch the same one)

    static boolean slowNet() { return NetSpeedGuard.isUltraSlow(); }

    private static volatile android.content.Context localizedCtx;
    private static volatile String localizedTag = "";

    static String selectedLanguageTag() {
        return prefs == null ? AppLanguages.AUTO : prefs.getString(AppLanguages.PREF_APP_LANG, AppLanguages.AUTO);
    }

    static AppLanguages.LangInfo currentLanguageInfo() {
        return AppLanguages.resolve(selectedLanguageTag());
    }

    static String currentLanguageCode() {
        return currentLanguageInfo().translateCode;
    }

    static void setSelectedLanguage(String tag) {
        String clean = (tag == null || tag.trim().isEmpty()) ? AppLanguages.AUTO : tag.trim();
        if (prefs != null) prefs.edit().putString(AppLanguages.PREF_APP_LANG, clean).apply();
        localizedCtx = null;
        localizedTag = "";
        TextTranslator.invalidateCacheForLangChange();
    }

    static android.content.Context wrapContext(android.content.Context base) {
        if (base == null) return null;
        android.content.SharedPreferences sp = prefs != null ? prefs
            : base.getSharedPreferences("fmhyplay", MODE_PRIVATE);
        String tag = sp.getString(AppLanguages.PREF_APP_LANG, AppLanguages.AUTO);
        if (AppLanguages.AUTO.equalsIgnoreCase(tag) || tag.trim().isEmpty()) {
            return base;
        }
        AppLanguages.LangInfo info = AppLanguages.findByTag(tag);
        String effTag = info != null ? info.bcp47 : tag.trim();
        java.util.Locale locale = java.util.Locale.forLanguageTag(effTag);
        if (locale.getLanguage() == null || locale.getLanguage().isEmpty()) return base;
        java.util.Locale.setDefault(locale);
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.setLocale(locale);
        return base.createConfigurationContext(cfg);
    }

    private static android.content.Context getLocalizedAppContext() {
        if (app == null) return null;
        String sel = selectedLanguageTag();
        if (AppLanguages.AUTO.equalsIgnoreCase(sel) || sel.trim().isEmpty()) {
            return app;
        }
        if (localizedCtx != null && sel.equals(localizedTag)) {
            return localizedCtx;
        }
        android.content.Context wrapped = wrapContext(app);
        localizedCtx = wrapped != null ? wrapped : app;
        localizedTag = sel;
        return localizedCtx;
    }

    /** UI text in the user's selected language (or device language when Auto), with format arguments. */
    static String t(int id, Object... args) {
        android.content.Context c = getLocalizedAppContext();
        if (c == null) return "";
        return args.length == 0 ? c.getString(id) : c.getString(id, args);
    }

    /**
     * Active region selection mode in Settings ("-" = All countries / Global default,
     * "auto" = detect viewer's country, or a 2-letter ISO country code like "ES", "JP").
     */
    static String regionMode() {
        return prefs == null ? "-" : prefs.getString("region", "-");
    }

    /**
     * The viewer's selected country ("IN"), or "" when All Countries (Global) is active.
     * Auto-detection via network/SIM/timezone/locale only runs when regionMode() is "auto".
     */
    static String region() {
        String set = regionMode();
        if (set.isEmpty() || set.equals("-") || set.equalsIgnoreCase("all")) return "";
        if (!set.equals("auto")) return set.toUpperCase(java.util.Locale.ROOT);
        String c = "";
        try {
            android.telephony.TelephonyManager tm = app.getSystemService(android.telephony.TelephonyManager.class);
            if (tm != null) c = tm.getNetworkCountryIso();
            if ((c == null || c.isEmpty()) && tm != null) c = tm.getSimCountryIso();
        } catch (RuntimeException ignored) { }
        try {
            if (c == null || c.isEmpty()) c = android.icu.util.TimeZone.getRegion(java.util.TimeZone.getDefault().getID());
        } catch (RuntimeException ignored) { }   // a zone with no country (UTC)
        if (c == null || c.length() != 2) c = java.util.Locale.getDefault().getCountry();
        return c.toUpperCase(java.util.Locale.ROOT);
    }

    /** The system is nearly out of memory, or we left the screen: decoded pictures go, they are on disk. */
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL) Home.images.evictAll();
    }

    private static volatile boolean supportPromptPending;

    static void recordVideoStarted() {
        if (prefs == null) return;
        int count = prefs.getInt("support_vid_count", 0) + 1;
        int target = prefs.getInt("support_vid_target", 2);
        prefs.edit().putInt("support_vid_count", count).apply();
        if (count >= target) {
            supportPromptPending = true;
        }
    }

    static void recordInteraction() {
        if (prefs == null) return;
        int n = prefs.getInt("support_act_count", 0) + 1;
        prefs.edit().putInt("support_act_count", n).apply();
        long lastShown = prefs.getLong("support_prompt_ts", 0L);
        long now = System.currentTimeMillis();
        if (n >= 4 && now - lastShown >= 180_000L) {
            supportPromptPending = true;
        }
    }

    static boolean consumeSupportPromptDue() {
        if (prefs == null) return false;
        long lastShown = prefs.getLong("support_prompt_ts", 0L);
        long now = System.currentTimeMillis();
        if (supportPromptPending && now - lastShown >= 60_000L) {
            supportPromptPending = false;
            int nextTarget = prefs.getInt("support_vid_target", 2) == 2 ? 3 : 2;
            prefs.edit()
                .putInt("support_vid_count", 0)
                .putInt("support_act_count", 0)
                .putInt("support_vid_target", nextTarget)
                .putLong("support_prompt_ts", now)
                .apply();
            return true;
        }
        return false;
    }

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(wrapContext(base));
    }

    @Override public void onCreate() {
        super.onCreate();
        app = this;
        final Thread.UncaughtExceptionHandler prevHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                java.io.StringWriter sw = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(sw));
                java.io.File out = new java.io.File(getFilesDir(), "last_crash.txt");
                try (java.io.FileWriter fw = new java.io.FileWriter(out, false)) {
                    fw.write(new java.util.Date() + "\nThread: " + t.getName() + "\n" + sw);
                }
            } catch (Throwable ignored) { }
            if (prevHandler != null) prevHandler.uncaughtException(t, e);
        });
        System.setProperty("http.keepAlive", "true");
        System.setProperty("http.maxConnections", "12");
        prefs = getSharedPreferences("fmhyplay", MODE_PRIVATE);   // the name from before the rename: changing it would wipe everyone's settings
        localizedCtx = null;
        localizedTag = "";
        Update.schedule(this, false);   // the hourly check, with the app closed too
        // The TV and Android builds each carry a "flavor" asset; anything else (old builds) guesses from the device
        try (java.io.InputStream in = getAssets().open("flavor")) { byte[] b = new byte[16]; flavor = new String(b, 0, Math.max(0, in.read(b))).trim(); } catch (java.io.IOException ignored) { }
        // Phones and tablets (touchscreen, not in TV mode) are never "tv", whichever APK was installed
        boolean looksLikeTv = getSystemService(UiModeManager.class).getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION
            || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        tv = "tv".equals(flavor) || (!"android".equals(flavor) && looksLikeTv);

        // WebLock kept one locked URL; carry it over as a favorite
        String old = getSharedPreferences("weblock", MODE_PRIVATE).getString("url", null);
        if (old != null && !prefs.getBoolean("migrated", false)) {
            Sites.addCustom(old);
            prefs.edit().putBoolean("migrated", true).apply();
        }

        // v2.1 makes the cursor the default way to browse a site: switch it on once for people updating from 2.0
        if (!prefs.getBoolean("cursorDefault21", false)) prefs.edit().putBoolean("pointer", true).putBoolean("cursorDefault21", true).apply();

        // Default to showing content from all countries globally unless user chooses otherwise afterwards
        if (!prefs.getBoolean("globalRegionV1", false)) {
            prefs.edit().putString("region", "-").putBoolean("globalRegionV1", true).apply();
        }

        // Default Smart Features: Auto-Trailers, Chrome → NEXUS Player, and Wi-Fi-only Smart Downloads ON
        if (!prefs.contains(SmartFeatures.PREF_AUTO_TRAILERS)) {
            prefs.edit().putBoolean(SmartFeatures.PREF_AUTO_TRAILERS, true).apply();
        }
        if (!prefs.contains(SmartFeatures.PREF_SMART_WIFI_ONLY)) {
            prefs.edit().putBoolean(SmartFeatures.PREF_SMART_WIFI_ONLY, true).apply();
        }
        if (!prefs.contains(SmartFeatures.PREF_CHROME_AUTO_OPEN)) {
            SmartFeatures.setChromeVideoAutoOpen(this, true);
        }

        Profiles.current();
        Sources.seedDefaultSources();
        StremioAddons.seedDefaultStreamAddons();
        SeanimeExtensions.seedDefaultExtensions();
        AddonRepos.seedDefaults();
        AddonRepos.seedDefaultActiveBookmarks();

        NetSpeedGuard.startMonitor(this);
        if (Warp.isEnabled()) Warp.start();
        io.execute(AdBlock::load);
        io.execute(() -> { try { Sources.loadEvents(true); } catch (Throwable ignored) { } });
        // The TV listens for casts from phones (not in the WebView's sandboxed processes, which also start an App)
        if (android.os.Build.VERSION.SDK_INT < 28 || getPackageName().equals(getProcessName())) {
            NhostVipManager.bootstrapSessionOnLaunch(this);
            PasswordVault.restoreWebCookiesIfNeeded(this, false);
            if (tv) Cast.start(this);
            else Cast.discover(this, () -> main.post(() -> { if (PlayerActivity.current != null) PlayerActivity.current.refreshChips(); }));   // TVs to cast to, ready before the player opens
        }

        // Keep WARP alive continuously whenever enabled by the user (only manual toggle turns it off)
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            int visible;

            @Override public void onActivityStarted(Activity a) {
                visible++;
                AppAudioEngine.setAppForeground(true);
                NhostVipManager.ensureAutoRefreshActive(App.this);
                if (Warp.isEnabled() && (Warp.state == Warp.State.OFF || Warp.state == Warp.State.FAILED)) {
                    Warp.start();
                }
            }

            @Override public void onActivityStopped(Activity a) {
                if (--visible <= 0) {
                    visible = 0;
                    AppAudioEngine.setAppForeground(false);
                }
            }

            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityResumed(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }
}
