package me.champdev.weblock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Where sites, channels and title links come from. The app carries none: an index (a JSON list; ours is offered by default)
 * names sources, and only the ones added in Settings, Sources are downloaded, cached in filesDir and read.
 */
final class Sources {
    /** The one address built into the app, listed in Settings, Sources and added only when the user asks. */
    static final String INDEX = "https://raw.githubusercontent.com/AnantPlay/index/main/index.json";
    static final String SITES = "sites", PLAYLIST = "playlist", DEEPLINKS = "deeplinks", EVENTS = "events";
    static final long REFRESH = 12L * 3600 * 1000, LINKS_REFRESH = 3600_000L, EVENTS_REFRESH = 30L * 60 * 1000;

    static final class EventLink {
        String name = "", url = "";
    }

    static final class SportEvent {
        String title = "", league = "", sport = "";
        long startSec, endSec;
        int popularity;
        final List<String> logos = new ArrayList<>();
        final List<String> countries = new ArrayList<>();
        final List<EventLink> links = new ArrayList<>();

        boolean isLive(long nowSec) {
            if (startSec <= 0) return false;
            long effectiveEnd = endSec > startSec ? endSec : startSec + 7200L;
            return nowSec >= startSec - 300L && nowSec <= effectiveEnd;
        }
    }

    static final class Source {
        String id = "", name = "", description = "", type = "", url = "", languages = "", index = "";
        boolean adult, isDefault;

        /** A type this version can read; others are listed greyed out. */
        boolean known() {
            return type.equals(SITES) || type.equals(PLAYLIST) || type.equals(DEEPLINKS) || type.equals(EVENTS);
        }

        JSONObject json() throws JSONException {
            return new JSONObject().put("id", id).put("name", name).put("description", description).put("type", type).put("url", url)
                .put("languages", languages).put("index", index).put("adult", adult).put("default", isDefault);
        }

        static Source of(JSONObject o, String index) {
            Source s = new Source();
            s.url = o.optString("url").trim();
            s.id = o.optString("id", s.url);
            s.name = o.optString("name");
            s.description = o.optString("description");
            s.type = o.optString("type");
            s.languages = o.optString("languages").trim();
            s.adult = o.optBoolean("adult");
            s.isDefault = o.optBoolean("default");
            s.index = index != null ? index : o.optString("index");
            return s;
        }
    }

    /** An index: JSON ({"sources": [...]}) or the older text list ("label|url", "label|url|18", "@deeplinks|url"; # = note). */
    static List<Source> parseIndex(String text, String indexUrl) {
        List<Source> out = new ArrayList<>();
        String t = text.trim();
        if (t.startsWith("{")) {
            try {
                JSONArray a = new JSONObject(t).getJSONArray("sources");
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    Source s = o == null ? null : Source.of(o, indexUrl);
                    if (s != null && s.url.matches("(?i)https?://.+") && !contains(out, s.url)) out.add(s);
                }
            } catch (JSONException ignored) { }
            return out;
        }
        for (String line : t.split("\n")) {
            String[] f = line.trim().split("\\|", 3);
            if (line.trim().startsWith("#") || f.length < 2 || !f[1].trim().matches("(?i)https?://.+") || contains(out, f[1].trim())) continue;
            Source s = new Source();
            s.url = s.id = f[1].trim();
            s.index = indexUrl;
            s.isDefault = true;
            if (f[0].trim().equals("@deeplinks")) s.type = DEEPLINKS;   // named on screen (App.t), this stays pure for the tests
            else if (f[0].trim().startsWith("@")) continue;
            else {
                s.type = PLAYLIST;
                s.name = f[0].trim();
                s.adult = f.length > 2 && f[2].trim().equals("18");
            }
            out.add(s);
        }
        return out;
    }

    static boolean contains(List<Source> list, String url) {
        for (Source s : list) if (s.url.equals(url)) return true;
        return false;
    }

    // ---- what the user added (prefs "indexes" and "sources") ----

    static List<String> indexes() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(App.prefs.getString("indexes", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException ignored) { }
        return out;
    }

    static void addIndex(String url) {
        List<String> all = indexes();
        if (!all.contains(url)) all.add(url);
        App.prefs.edit().putString("indexes", new JSONArray(all).toString()).apply();
    }

    /** Removes the index and every source that was added from it. */
    static void removeIndex(String url) {
        List<String> all = indexes();
        all.remove(url);
        App.prefs.edit().putString("indexes", new JSONArray(all).toString()).apply();
        for (Source s : added()) if (s.index.equals(url)) remove(s.url);
        indexFile(url).delete();
    }

    static List<Source> added() {
        List<Source> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(App.prefs.getString("sources", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(Source.of(a.getJSONObject(i), null));
        } catch (JSONException ignored) { }
        return out;
    }

    static List<Source> added(String type) {
        List<Source> out = new ArrayList<>();
        for (Source s : added()) if (s.type.equals(type)) out.add(s);
        return out;
    }

    static boolean isAdded(String url) {
        return contains(added(), url);
    }

    static void add(Source s) {
        List<Source> all = added();
        if (!contains(all, s.url)) all.add(s);
        save(all);
    }

    static void remove(String url) {
        List<Source> all = added(), kept = new ArrayList<>();
        for (Source s : all) {
            if (!s.url.equals(url) || s.isDefault) kept.add(s);
            else { data(s).delete(); if (!s.languages.isEmpty()) langData(s).delete(); }
        }
        save(kept);
        changed();
    }

    static void save(List<Source> all) {
        JSONArray a = new JSONArray();
        try { for (Source s : all) a.put(s.json()); } catch (JSONException ignored) { }
        App.prefs.edit().putString("sources", a.toString()).apply();
    }

    /** What the index offers (its last downloaded copy). */
    static List<Source> listed(String indexUrl) {
        return parseIndex(read(indexFile(indexUrl)), indexUrl);
    }

    /** Is there anything 18+ on offer? Without it Settings has no 18+ switch. */
    static boolean adultListed() {
        for (Source s : added()) if (s.adult) return true;
        for (String i : indexes()) for (Source s : listed(i)) if (s.adult) return true;
        return false;
    }

    // ---- files ----

    static File file(String url, String ext) {
        return new File(App.app.getFilesDir(), "src-" + Integer.toHexString(url.hashCode()) + ext);
    }

    static File indexFile(String url) {
        return file(url, ".index");
    }

    static File data(Source s) {
        return file(s.url, s.type.equals(PLAYLIST) ? ".m3u" : ".json");
    }

    static File langData(Source s) {
        return file(s.languages, ".m3u");
    }

    static String read(File f) {
        if (f == null || !f.exists()) return "";
        try (FileInputStream fis = new FileInputStream(f)) {
            return Sites.readAll(fis);
        } catch (IOException e) {
            return "";
        }
    }

    /** Downloads text from url with proxy-first and automatic direct (NO_PROXY) fallback. */
    private static String downloadWithFallback(String url) throws IOException {
        IOException firstErr = null;
        try {
            return Iptv.download(url);
        } catch (IOException e) {
            firstErr = e;
        }
        // Fallback directly without proxy in case WARP is still connecting or blocks the host
        java.net.HttpURLConnection c = null;
        try {
            java.net.URL u = new java.net.URL(url);
            c = (java.net.HttpURLConnection) u.openConnection(java.net.Proxy.NO_PROXY);
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(12000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Mobile Safari/537.36");
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("HTTP " + code);
            return Sites.readAll(c.getInputStream());
        } catch (IOException directErr) {
            throw firstErr != null ? firstErr : directErr;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Downloads into f when the answer looks like the type it should be (a site's error page never replaces a good copy); true if it changed. */
    static boolean fetch(String url, File f, String type) {
        File tmp = new File(f.getPath() + ".tmp");
        try {
            String text = downloadWithFallback(url), t = text.trim();
            boolean ok = type.equals(PLAYLIST) ? t.startsWith("#EXTM3U") || t.startsWith("#EXTINF") : type.equals("index") ? t.startsWith("{") || t.contains("|http") : t.startsWith("{");
            if (!ok || text.equals(read(f))) { if (ok) f.setLastModified(System.currentTimeMillis()); return false; }
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(text.getBytes(StandardCharsets.UTF_8)); }
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (IOException atomicUnsupported) {
                try {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    return true;
                } catch (IOException fallback) {
                    if (tmp.renameTo(f)) return true;
                    if (tmp.exists()) tmp.delete();
                    return false;
                }
            }
        } catch (IOException e) {
            if (tmp.exists()) tmp.delete();
            return false;
        }
    }

    /**
     * Downloads an index; true when it could be read. Sources added from it follow it (a list that moved, a new name),
     * so an index can relocate its lists without anyone adding them again.
     */
    static boolean fetchIndex(String url) {
        fetch(url, indexFile(url), "index");
        List<Source> listed = listed(url);
        if (listed.isEmpty()) return false;
        List<Source> all = added();
        boolean moved = false;
        for (int i = 0; i < all.size(); i++) {
            Source s = all.get(i), l = null;
            if (!s.index.equals(url)) continue;
            for (Source x : listed) if (x.id.equals(s.id)) l = x;
            if (l == null || !l.url.equals(s.url) && contains(all, l.url)) continue;
            if (!l.url.equals(s.url)) { data(s).delete(); moved = true; }
            all.set(i, l);
        }
        save(all);
        if (moved) changed();
        return true;
    }

    static boolean fetch(Source s) {
        boolean c = fetch(s.url, data(s), s.type);
        if (!s.languages.isEmpty()) c |= fetch(s.languages, langData(s), PLAYLIST);
        return c;
    }

    static boolean old(File f, long age) {
        return !f.exists() || System.currentTimeMillis() - f.lastModified() > age;
    }

    /** Something added was never downloaded, or is older than 12 hours. */
    static boolean stale() {
        for (String i : indexes()) if (old(indexFile(i), REFRESH)) return true;
        for (Source s : added()) if (old(data(s), REFRESH)) return true;
        return false;
    }

    /** Downloads the indexes and the added sources (only one type when given); true if any of them changed. Off the main thread. */
    static boolean refresh(String type) {
        boolean c = false;
        if (type == null) for (String i : indexes()) fetchIndex(i);
        for (Source s : added()) if (type == null || s.type.equals(type)) c |= fetch(s);
        if (c) changed();
        return c;
    }

    /** Title links change often: at app start when older than an hour. Off the main thread. */
    static void refreshLinks() {
        boolean c = false;
        for (Source s : added(DEEPLINKS)) if (old(data(s), LINKS_REFRESH)) c |= fetch(s);
        if (c) Sites.reloadDeeplinks();
    }

    /** Parses real AnantPlay events.json into sorted live/upcoming SportEvent items. */
    static List<SportEvent> parseEvents(String jsonText, long nowSec) {
        List<SportEvent> out = new ArrayList<>();
        if (jsonText == null || jsonText.trim().isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(jsonText.trim());
            JSONArray arr = root.optJSONArray("events");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                SportEvent ev = new SportEvent();
                ev.title = o.optString("title").trim();
                if (ev.title.isEmpty()) continue;
                ev.league = o.optString("league").trim();
                ev.sport = o.optString("sport").trim();
                ev.startSec = o.optLong("start", 0L);
                ev.endSec = o.optLong("end", 0L);
                ev.popularity = o.optInt("popularity", 0);
                // Skip events that finished more than 2 hours ago
                if (ev.endSec > 0 && nowSec > 0 && ev.endSec < nowSec - 7200L) continue;
                JSONArray logos = o.optJSONArray("logos");
                if (logos != null) {
                    for (int k = 0; k < logos.length(); k++) {
                        String u = logos.optString(k).trim();
                        if (!u.isEmpty()) ev.logos.add(u);
                    }
                }
                JSONArray countries = o.optJSONArray("countries");
                if (countries != null) {
                    for (int k = 0; k < countries.length(); k++) {
                        String c = countries.optString(k).trim();
                        if (!c.isEmpty()) ev.countries.add(c);
                    }
                }
                JSONArray links = o.optJSONArray("links");
                if (links != null) {
                    for (int k = 0; k < links.length(); k++) {
                        JSONObject lo = links.optJSONObject(k);
                        if (lo == null) continue;
                        String lu = lo.optString("url").trim();
                        if (!lu.matches("(?i)https?://.+")) continue;
                        EventLink el = new EventLink();
                        el.name = lo.optString("name", Sites.hostOf(lu)).trim();
                        el.url = lu;
                        ev.links.add(el);
                    }
                }
                if (!ev.links.isEmpty()) out.add(ev);
            }
            out.sort((a, b) -> {
                boolean la = a.isLive(nowSec), lb = b.isLive(nowSec);
                if (la != lb) return la ? -1 : 1;
                if (a.popularity != b.popularity) return Integer.compare(b.popularity, a.popularity);
                return Long.compare(a.startSec, b.startSec);
            });
        } catch (JSONException ignored) { }
        return out;
    }

    /** Loads cached sports events from added EVENTS sources (refreshing stale or forced files off main thread). */
    static List<SportEvent> loadEvents(boolean allowNetworkRefresh) {
        return loadEvents(allowNetworkRefresh, false);
    }

    static List<SportEvent> loadEvents(boolean allowNetworkRefresh, boolean forceRefresh) {
        ensureDefaultEventsSource();
        long nowSec = System.currentTimeMillis() / 1000L;
        List<SportEvent> out = new ArrayList<>();
        for (Source s : added(EVENTS)) {
            File f = data(s);
            if (forceRefresh || (allowNetworkRefresh && old(f, EVENTS_REFRESH))) {
                fetch(s);
            }
            if (f.exists()) {
                out.addAll(parseEvents(read(f), nowSec));
            }
        }
        return out;
    }

    static long lastEventsUpdatedMs() {
        long latest = 0L;
        for (Source s : added(EVENTS)) {
            File f = data(s);
            if (f.exists() && f.lastModified() > latest) latest = f.lastModified();
        }
        return latest;
    }

    /** Adds or repairs the default public events.json source so Deportes always has a valid EVENTS source. */
    static void ensureDefaultEventsSource() {
        if (App.prefs == null) return;
        String url = "https://raw.githubusercontent.com/AnantPlay/scraper/main/events.json";
        List<Source> all = added();
        boolean found = false, changed = false;
        for (Source s : all) {
            if (url.equals(s.url)) {
                found = true;
                if (!EVENTS.equals(s.type) || !s.isDefault) {
                    s.type = EVENTS;
                    s.isDefault = true;
                    changed = true;
                }
                break;
            }
        }
        if (!found) {
            all.add(makeSource("events", "Sports events",
                "Live and coming-up sports events, updated every 30 minutes", EVENTS, url, ""));
            changed = true;
        }
        if (changed) save(all);
    }

    /** Readers forget what they parsed, so the next look uses the files now on disk. */
    static void changed() {
        Sites.reloadDeeplinks();
        Iptv.reloadExtras();
    }

    // ---- updating from 2.20.1 or older, which had its sources built in ----

    /** Files only those versions wrote. */
    static final String[] LEGACY = {"fmhy-video.md", "fmhy-nonenglish.md", "iptv-extras.txt", "iptv.m3u", "iptv-lang.m3u", "deeplinks.json"};

    /** Data an older version left (it downloads its lists at first start); migrate() deletes it, so this is true once per install at most. */
    static boolean legacy() {
        for (String n : LEGACY) if (new File(App.app.getFilesDir(), n).exists()) return true;
        return false;
    }

    static Sources.Source makeSource(String id, String name, String desc, String type, String url, String languages) {
        Source s = new Source();
        s.id = id;
        s.name = name;
        s.description = desc;
        s.type = type;
        s.url = url;
        s.languages = languages;
        s.adult = false;
        s.isDefault = true;
        s.index = INDEX;
        return s;
    }

    /** Pre-configures and keeps active all 4 default non-adult sources from AnantPlay/index automatically. */
    static void seedDefaultSources() {
        if (!indexes().contains(INDEX)) addIndex(INDEX);
        String[][] defs = {
            {"sites", "Streaming sites", "Sites by category and language, from FREE-MEDIA lists, updated every 12 hours", SITES,
                "https://raw.githubusercontent.com/AnantPlay/scraper/main/sites.json", ""},
            {"iptv-org", "Free TV channels", "Public channels from iptv-org, by category, country and language", PLAYLIST,
                "https://iptv-org.github.io/iptv/index.m3u", "https://iptv-org.github.io/iptv/index.language.m3u"},
            {"events", "Sports events", "Live and coming-up sports events, with the sites showing each one, updated every 30 minutes", EVENTS,
                "https://raw.githubusercontent.com/AnantPlay/scraper/main/events.json", ""},
            {"title-links", "Title links", "Opens a movie, series or episode on its own page on supported sites", DEEPLINKS,
                "https://raw.githubusercontent.com/AnantPlay/sources/main/deeplinks.json", ""}
        };
        for (String[] d : defs) {
            if (!isAdded(d[4])) {
                add(makeSource(d[0], d[1], d[2], d[3], d[4], d[5]));
            }
        }
        App.prefs.edit().putBoolean("defaultsSeeded", true).apply();
    }

    /**
     * Once per install. Seeds the three default non-adult sources from the index, migrates legacy custom lists if present,
     * downloads the index and source files, and marks sourcesVersion = 1.
     */
    static boolean migrate() {
        if (App.prefs.contains("sourcesVersion")) return true;
        seedDefaultSources();
        boolean hasLegacy = legacy();
        if (hasLegacy && !App.prefs.contains("sourcesNotice")) App.prefs.edit().putBoolean("sourcesNotice", true).apply();
        boolean indexOk = fetchIndex(INDEX);
        if (indexOk) {
            for (Source s : listed(INDEX)) if (s.isDefault && s.known()) add(s);
        }
        String own = App.prefs.getString("extrasUrl", "");
        if (!own.isEmpty() && !own.endsWith("/sources/main/sources.txt") && fetchIndex(own)) {   // their own list, not the old default
            addIndex(own);
            for (Source s : listed(own)) add(s);
        }
        refresh(null);
        if (hasLegacy) {
            for (String n : LEGACY) new File(App.app.getFilesDir(), n).delete();
            File[] files = App.app.getFilesDir().listFiles();
            if (files != null) for (File f : files) if (f.getName().matches("iptv-adult\\d+\\.m3u")) f.delete();
        }
        App.prefs.edit().remove("extrasUrl").putInt("sourcesVersion", 1).apply();
        return indexOk || !added().isEmpty();
    }
}
