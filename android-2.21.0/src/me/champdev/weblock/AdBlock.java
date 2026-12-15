package me.champdev.weblock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Domain blocklist (HaGeZi Pro mini + pop-up ads). Bundled copy, refreshed weekly. */
final class AdBlock {
    static final String[] SOURCES = {
        "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/pro.mini-onlydomains.txt",
        "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/popupads-onlydomains.txt"};
    static final long WEEK = 7L * 24 * 3600 * 1000;

    // ponytail: ~120k domains in a HashSet is ~12MB; switch to a sorted array if low-RAM TVs struggle
    static volatile Set<String> hosts = Collections.emptySet();
    private static volatile Boolean cachedEnabled = null;
    private static final AtomicBoolean REFRESHING = new AtomicBoolean(false);

    static void invalidateEnabledCache() {
        cachedEnabled = null;
    }

    static boolean enabled() {
        Boolean c = cachedEnabled;
        if (c != null) return c;
        if (App.prefs == null) return true;
        boolean val = App.prefs.getBoolean("adblock", true);
        cachedEnabled = val;
        return val;
    }

    /** True for the host or any parent domain on the list. */
    static boolean blocked(String host) {
        if (host == null || host.isEmpty()) return false;
        Set<String> set = hosts;
        for (String h = host.toLowerCase(Locale.ROOT); h != null; ) {
            if (set.contains(h)) return true;
            int dot = h.indexOf('.');
            h = dot < 0 ? null : h.substring(dot + 1);
        }
        return false;
    }

    static void load() {
        if (App.prefs != null) {
            cachedEnabled = App.prefs.getBoolean("adblock", true);
            App.prefs.registerOnSharedPreferenceChangeListener((prefs, key) -> {
                if ("adblock".equals(key)) cachedEnabled = prefs.getBoolean("adblock", true);
            });
        }
        if (App.app == null) return;
        File f = new File(App.app.getFilesDir(), "blocklist.txt");
        try (InputStream in = f.exists() ? new java.io.FileInputStream(f) : App.app.getAssets().open("blocklist.txt")) {
            hosts = read(in, new HashSet<>());
        } catch (IOException ignored) { }
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > WEEK) {
            Warp.whenSettled(() -> App.io.execute(() -> refresh(f)));
        }
    }

    static void refresh(File f) {
        if (!REFRESHING.compareAndSet(false, true)) return;
        try {
            Set<String> fresh = new HashSet<>();
            boolean anyOk = false;
            for (String url : SOURCES) {
                HttpURLConnection conn = null;
                try {
                    conn = Warp.open(url);
                    try (InputStream in = conn.getInputStream()) {
                        read(in, fresh);
                        anyOk = true;
                    }
                } catch (IOException ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
            if (!anyOk || fresh.size() < 10000) return;
            File tmp = new File(f.getPath() + ".tmp");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(String.join("\n", fresh).getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                if (tmp.exists()) tmp.delete();
                return;
            }
            try {
                try {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException atomicUnsupported) {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                hosts = Collections.unmodifiableSet(fresh);
            } catch (IOException e) {
                if (tmp.renameTo(f)) {
                    hosts = Collections.unmodifiableSet(fresh);
                } else if (tmp.exists()) {
                    tmp.delete();
                }
            }
        } finally {
            REFRESHING.set(false);
        }
    }

    static Set<String> read(InputStream in, Set<String> into) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                int comment = line.indexOf('#');
                if (comment >= 0) line = line.substring(0, comment);
                line = line.trim().toLowerCase(Locale.ROOT);
                if (line.startsWith("*.")) line = line.substring(2);
                else if (line.startsWith(".")) line = line.substring(1);
                if (line.isEmpty() || line.length() > 253) continue;
                if (!line.contains(".") || line.contains(" ") || line.contains("<") || line.contains(">") || line.contains("/")) {
                    continue;
                }
                into.add(line);
            }
        }
        return into;
    }
}

