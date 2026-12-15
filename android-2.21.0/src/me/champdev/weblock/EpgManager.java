package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Xml;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Live IPTV XMLTV EPG Guide:
 * - Downloads & decompresses free public XMLTV (.xml / .xml.gz) guides (epg.pw, open-epg, or custom URL)
 * - Matches channels cleanly by tvg-id OR normalized channel name in O(1) via pre-indexed keys
 * - Never blocks the UI thread: XML parsing, cache deserialization, and channel matching run off-thread
 */
final class EpgManager {
    private static final String PREF_EPG_URL = "iptv_epg_url";
    private static final String CACHE_FILE = "epg-cache.json";
    private static final TimeZone UTC_TZ = TimeZone.getTimeZone("UTC");

    static final String IPTV_ORG_ES = "https://iptv-org.github.io/epg/guides/es.xml";

    static final String[][] PRESETS = {
        {"IPTV-org España (es.xml)", IPTV_ORG_ES},
        {"TDTChannels España (en vivo)", "https://www.tdtchannels.com/epg/TV.xml.gz"},
        {"EPGShare01 España", "https://epgshare01.online/epgshare01/epg_ripper_ES1.xml.gz"},
        {"Open-EPG España", "https://www.open-epg.com/files/spain.xml.gz"},
        {"EPGShare01 México", "https://epgshare01.online/epgshare01/epg_ripper_MX1.xml.gz"},
        {"EPGShare01 USA", "https://epgshare01.online/epgshare01/epg_ripper_US1.xml.gz"},
        {"EPGShare01 Argentina", "https://epgshare01.online/epgshare01/epg_ripper_AR1.xml.gz"},
        {"EPGShare01 Colombia", "https://epgshare01.online/epgshare01/epg_ripper_CO1.xml.gz"},
        {"Open-EPG México", "https://www.open-epg.com/files/mexico.xml.gz"}
    };

    static final class Program {
        String channelId = "";
        String title = "";
        String desc = "";
        String category = "";
        long startMs;
        long stopMs;
    }

    private static final Pattern DIACRITICS_PAT = Pattern.compile("\\p{M}+");
    private static final Pattern QUALITY_WORDS_PAT = Pattern.compile("\\b(hd|fhd|uhd|4k|sd|tv|es|mx|latam|1080p|720p)\\b");
    private static final Pattern NON_ALNUM_PAT = Pattern.compile("[^a-z0-9]");
    private static final int MAX_PARSED_PROGRAMS = 120_000;

    static final class EpgIndex {
        final Map<String, String> idToName = new HashMap<>();
        final Map<String, String> normNameToId = new HashMap<>();
        final Map<String, String> normKeyToId = new HashMap<>();
        final Map<String, List<Program>> programsByChannel = new HashMap<>();
        String sourceUrl = "";
        volatile boolean keysIndexed;

        synchronized void ensureKeysIndexed() {
            if (keysIndexed) return;
            for (String cid : programsByChannel.keySet()) {
                if (cid == null || cid.isEmpty()) continue;
                String rawAlpha = NON_ALNUM_PAT.matcher(cid.toLowerCase(Locale.ROOT)).replaceAll("");
                if (!rawAlpha.isEmpty()) normKeyToId.putIfAbsent(rawAlpha, cid);
                String nk = norm(cid);
                if (!nk.isEmpty()) normKeyToId.putIfAbsent(nk, cid);
                int dot = cid.indexOf('.');
                int at = cid.indexOf('@');
                int cut = (dot > 0 && at > 0) ? Math.min(dot, at) : Math.max(dot, at);
                if (cut > 0) {
                    String stem = norm(cid.substring(0, cut));
                    if (!stem.isEmpty()) normKeyToId.putIfAbsent(stem, cid);
                }
            }
            keysIndexed = true;
        }
    }

    private static final class GuideChannelRow {
        final Iptv.Channel channel;
        final Program now;
        final Program next;

        GuideChannelRow(Iptv.Channel channel, Program now, Program next) {
            this.channel = channel;
            this.now = now;
            this.next = next;
        }
    }

    interface DvrTrigger {
        void onSchedule(Iptv.Channel ch, Program prog);
    }

    private static final Object CACHE_LOCK = new Object();
    private static final Object REFRESH_LOCK = new Object();
    private static volatile EpgIndex memoryCache;
    private static volatile boolean loading;
    private static volatile String activeLoadedUrl = "";

    static String currentUrl() {
        if (App.prefs != null) {
            String custom = App.prefs.getString(PREF_EPG_URL, "").trim();
            if (!custom.isEmpty()) return custom;
        }
        String r = App.region().toUpperCase(Locale.ROOT);
        if ("MX".equals(r)) return PRESETS[4][1];
        if ("US".equals(r)) return PRESETS[5][1];
        if ("AR".equals(r)) return PRESETS[6][1];
        if ("CO".equals(r)) return PRESETS[7][1];
        return PRESETS[0][1];
    }

    static String activeGuideUrl() {
        if (!activeLoadedUrl.isEmpty()) return activeLoadedUrl;
        return currentUrl();
    }

    static void setCustomUrl(String url) {
        if (App.prefs != null) App.prefs.edit().putString(PREF_EPG_URL, url == null ? "" : url.trim()).apply();
        synchronized (CACHE_LOCK) {
            memoryCache = null;
            activeLoadedUrl = "";
        }
    }

    /** Loads cached EPG index from RAM or disk without waiting on slow network refreshes. Call off main thread. */
    static EpgIndex cached() {
        EpgIndex mem = memoryCache;
        if (mem != null) return mem;
        synchronized (CACHE_LOCK) {
            if (memoryCache != null) return memoryCache;
            if (App.app == null) return null;
            File f = new File(App.app.getCacheDir(), CACHE_FILE);
            if (f.exists() && f.length() > 16 && f.length() < (20L << 20)
                && (System.currentTimeMillis() - f.lastModified()) < 12L * 3600 * 1000) {
                try (InputStream fis = new BufferedInputStream(new FileInputStream(f), 32768)) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(f.length(), 1 << 20));
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
                    EpgIndex parsed = fromJson(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                    parsed.ensureKeysIndexed();
                    memoryCache = parsed;
                    if (!memoryCache.sourceUrl.isEmpty()) activeLoadedUrl = memoryCache.sourceUrl;
                    return memoryCache;
                } catch (Exception ignored) { }
            }
            return null;
        }
    }

    private static List<String> candidateUrls(String primary) {
        List<String> urls = new ArrayList<>();
        if (primary != null && !primary.trim().isEmpty()) urls.add(primary.trim());
        String r = App.region().toUpperCase(Locale.ROOT);
        boolean isSpain = "ES".equals(r) || IPTV_ORG_ES.equals(primary) || (primary != null && primary.contains("spain"));
        if (isSpain) {
            for (int i = 1; i <= 3; i++) {
                if (!urls.contains(PRESETS[i][1])) urls.add(PRESETS[i][1]);
            }
        } else {
            for (String[] p : PRESETS) {
                if (!urls.contains(p[1]) && (p[1].contains("_" + r) || p[1].contains("TDTChannels") || p[1].contains("TV.xml.gz"))) {
                    urls.add(p[1]);
                }
            }
        }
        return urls;
    }

    static EpgIndex refreshNow() {
        synchronized (REFRESH_LOCK) {
            loading = true;
            try {
                String primary = currentUrl();
                for (String url : candidateUrls(primary)) {
                    try (InputStream raw = Warp.openPublic(url, 7000, 20000)) {
                        EpgIndex idx = parseXmltvStream(raw, System.currentTimeMillis());
                        if (!idx.programsByChannel.isEmpty()) {
                            idx.sourceUrl = url;
                            idx.ensureKeysIndexed();
                            synchronized (CACHE_LOCK) {
                                activeLoadedUrl = url;
                                memoryCache = idx;
                            }
                            saveCache(idx);
                            return idx;
                        }
                    } catch (Exception ignored) { }
                }
                return memoryCache != null ? memoryCache : new EpgIndex();
            } finally {
                loading = false;
            }
        }
    }

    /** Parses XMLTV XML (plain or GZIP-compressed automatically detected via magic bytes). Deterministic for tests. */
    static EpgIndex parseXmltvStream(InputStream in, long nowMs) throws Exception {
        byte[] buf = new byte[4096];
        int firstRead = in.read(buf);
        if (firstRead <= 0) return new EpgIndex();
        InputStream combined = new java.io.SequenceInputStream(new ByteArrayInputStream(buf, 0, firstRead), in);
        boolean gzip = firstRead >= 2 && (buf[0] & 0xff) == 0x1f && (buf[1] & 0xff) == 0x8b;
        try (InputStream xmlStream = gzip ? new GZIPInputStream(combined, 16384) : new BufferedInputStream(combined, 32768)) {
            return parseXmltvXml(xmlStream, nowMs);
        }
    }

    static EpgIndex parseXmltvXml(InputStream xmlIn, long nowMs) throws Exception {
        EpgIndex idx = new EpgIndex();
        long minMs = nowMs - 3L * 3600 * 1000;
        long maxMs = nowMs + 36L * 3600 * 1000;
        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        p.setInput(xmlIn, "UTF-8");

        GregorianCalendar cal = new GregorianCalendar(UTC_TZ);
        cal.setLenient(false);
        int ev = p.getEventType();
        String curChannelId = "";
        Program curProg = null;
        boolean inChannel = false;
        String curTag = "";
        int totalPrograms = 0;

        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                curTag = p.getName();
                if ("channel".equalsIgnoreCase(curTag)) {
                    inChannel = true;
                    curChannelId = nz(p.getAttributeValue(null, "id")).trim();
                } else if ("programme".equalsIgnoreCase(curTag)) {
                    if (totalPrograms >= MAX_PARSED_PROGRAMS) {
                        curProg = null;
                    } else {
                        long start = parseXmltvTime(p.getAttributeValue(null, "start"), cal);
                        long stop = parseXmltvTime(p.getAttributeValue(null, "stop"), cal);
                        String cid = nz(p.getAttributeValue(null, "channel")).trim();
                        if (!cid.isEmpty() && stop > minMs && start < maxMs) {
                            curProg = new Program();
                            curProg.channelId = cid;
                            curProg.startMs = start;
                            curProg.stopMs = stop > start ? stop : start + 3600_000L;
                        } else {
                            curProg = null;
                        }
                    }
                }
            } else if (ev == XmlPullParser.TEXT) {
                if (inChannel || curProg != null) {
                    String text = nz(p.getText()).trim();
                    if (!text.isEmpty()) {
                        if (inChannel && "display-name".equalsIgnoreCase(curTag) && !curChannelId.isEmpty()) {
                            String lowCid = curChannelId.toLowerCase(Locale.ROOT);
                            idx.idToName.putIfAbsent(lowCid, text);
                            idx.normNameToId.putIfAbsent(norm(text), lowCid);
                        } else if (curProg != null) {
                            if ("title".equalsIgnoreCase(curTag) && curProg.title.isEmpty()) curProg.title = text;
                            else if ("desc".equalsIgnoreCase(curTag) && curProg.desc.isEmpty()) curProg.desc = text;
                            else if ("category".equalsIgnoreCase(curTag) && curProg.category.isEmpty()) curProg.category = text;
                        }
                    }
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String endName = p.getName();
                if ("channel".equalsIgnoreCase(endName)) {
                    inChannel = false;
                    curChannelId = "";
                } else if ("programme".equalsIgnoreCase(endName)) {
                    if (curProg != null && !curProg.title.isEmpty()) {
                        String key = curProg.channelId.toLowerCase(Locale.ROOT);
                        idx.programsByChannel.computeIfAbsent(key, k -> new ArrayList<>()).add(curProg);
                        totalPrograms++;
                    }
                    curProg = null;
                }
                curTag = "";
            }
            ev = p.next();
        }
        for (List<Program> list : idx.programsByChannel.values()) {
            Collections.sort(list, Comparator.comparingLong(a -> a.startMs));
        }
        idx.ensureKeysIndexed();
        return idx;
    }

    static long parseXmltvTime(String s) {
        GregorianCalendar cal = new GregorianCalendar(UTC_TZ);
        cal.setLenient(false);
        return parseXmltvTime(s, cal);
    }

    /** Zero-allocation XMLTV timestamp parser for `yyyyMMddHHmm[ss] [+/-ZZZZ]`. */
    private static long parseXmltvTime(String s, GregorianCalendar cal) {
        if (s == null) return 0L;
        String clean = s.trim();
        int len = clean.length();
        if (len < 12) return 0L;
        try {
            int year = digits4(clean, 0);
            int month = digits2(clean, 4);
            int day = digits2(clean, 6);
            int hour = digits2(clean, 8);
            int min = digits2(clean, 10);
            int sec = (len >= 14 && Character.isDigit(clean.charAt(12)) && Character.isDigit(clean.charAt(13)))
                ? digits2(clean, 12) : 0;
            cal.clear();
            cal.set(year, month - 1, day, hour, min, sec);
            long utcMs = cal.getTimeInMillis();
            int sp = clean.indexOf(' ');
            if (sp > 0 && sp + 5 < len) {
                char sign = clean.charAt(sp + 1);
                if ((sign == '+' || sign == '-')
                    && Character.isDigit(clean.charAt(sp + 2))
                    && Character.isDigit(clean.charAt(sp + 3))
                    && Character.isDigit(clean.charAt(sp + 4))
                    && Character.isDigit(clean.charAt(sp + 5))) {
                    int tzH = digits2(clean, sp + 2);
                    int tzM = digits2(clean, sp + 4);
                    long offMs = (tzH * 60L + tzM) * 60_000L;
                    utcMs += (sign == '+') ? -offMs : offMs;
                }
            }
            return utcMs;
        } catch (Exception e) {
            return 0L;
        }
    }

    private static int digits2(String s, int off) {
        int a = s.charAt(off) - '0';
        int b = s.charAt(off + 1) - '0';
        if (a < 0 || a > 9 || b < 0 || b > 9) throw new IllegalArgumentException();
        return a * 10 + b;
    }

    private static int digits4(String s, int off) {
        return digits2(s, off) * 100 + digits2(s, off + 2);
    }

    static List<Program> programsFor(EpgIndex idx, Iptv.Channel c) {
        return programsFor(idx, c, true);
    }

    static List<Program> programsFor(EpgIndex idx, Iptv.Channel c, boolean allowSubstring) {
        if (idx == null || c == null) return Collections.emptyList();
        idx.ensureKeysIndexed();
        if (c.tvgId != null && !c.tvgId.isEmpty()) {
            String lowId = c.tvgId.toLowerCase(Locale.ROOT).trim();
            List<Program> exact = idx.programsByChannel.get(lowId);
            if (exact != null && !exact.isEmpty()) return exact;
            String normId = idx.normKeyToId.get(norm(lowId));
            if (normId != null) {
                List<Program> byNormId = idx.programsByChannel.get(normId);
                if (byNormId != null && !byNormId.isEmpty()) return byNormId;
            }
            int dot = lowId.indexOf('.');
            int at = lowId.indexOf('@');
            int cut = (dot > 0 && at > 0) ? Math.min(dot, at) : Math.max(dot, at);
            if (cut > 0) {
                String stem = norm(lowId.substring(0, cut));
                String mappedStem = idx.normNameToId.get(stem);
                if (mappedStem == null) mappedStem = idx.normKeyToId.get(stem);
                if (mappedStem != null) {
                    List<Program> byStem = idx.programsByChannel.get(mappedStem);
                    if (byStem != null && !byStem.isEmpty()) return byStem;
                }
            }
        }
        String nc = norm(c.name);
        if (nc.isEmpty()) return Collections.emptyList();

        String mappedId = idx.normNameToId.get(nc);
        if (mappedId == null) mappedId = idx.normKeyToId.get(nc);
        if (mappedId != null) {
            List<Program> byName = idx.programsByChannel.get(mappedId);
            if (byName != null && !byName.isEmpty()) return byName;
        }
        if (allowSubstring && nc.length() >= 3) {
            for (Map.Entry<String, String> e : idx.normKeyToId.entrySet()) {
                if (e.getKey().contains(nc)) {
                    List<Program> hit = idx.programsByChannel.get(e.getValue());
                    if (hit != null && !hit.isEmpty()) return hit;
                }
            }
            for (Map.Entry<String, String> e : idx.normNameToId.entrySet()) {
                if (e.getKey().contains(nc)) {
                    List<Program> hit = idx.programsByChannel.get(e.getValue());
                    if (hit != null && !hit.isEmpty()) return hit;
                }
            }
        }
        return Collections.emptyList();
    }

    /** Returns [now, next] for the given channel at timestamp nowMs. Either slot may be null. */
    static Program[] nowAndNext(EpgIndex idx, Iptv.Channel c, long nowMs) {
        return nowAndNext(idx, c, nowMs, true);
    }

    static Program[] nowAndNext(EpgIndex idx, Iptv.Channel c, long nowMs, boolean allowSubstring) {
        Program now = null, next = null;
        for (Program p : programsFor(idx, c, allowSubstring)) {
            if (p.startMs <= nowMs && p.stopMs > nowMs) {
                now = p;
            } else if (p.startMs > nowMs) {
                next = p;
                break;
            }
        }
        return new Program[]{now, next};
    }

    static String formatHour(long ms) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(ms));
    }

    private static String norm(String s) {
        if (s == null || s.isEmpty()) return "";
        String nfd = DIACRITICS_PAT.matcher(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)).replaceAll("");
        String noWords = QUALITY_WORDS_PAT.matcher(nfd.toLowerCase(Locale.ROOT)).replaceAll("");
        return NON_ALNUM_PAT.matcher(noWords).replaceAll("");
    }

    private static String nz(String s) { return s == null ? "" : s; }

    static void saveCache(EpgIndex idx) {
        if (App.app == null || idx == null) return;
        File dir = App.app.getCacheDir();
        File f = new File(dir, CACHE_FILE);
        File tmp = new File(dir, CACHE_FILE + ".tmp");
        try {
            JSONObject root = new JSONObject();
            root.put("sourceUrl", nz(idx.sourceUrl));
            JSONObject map = new JSONObject();
            for (Map.Entry<String, String> e : idx.normNameToId.entrySet()) map.put(e.getKey(), e.getValue());
            root.put("names", map);
            JSONObject progs = new JSONObject();
            int count = 0;
            for (Map.Entry<String, List<Program>> e : idx.programsByChannel.entrySet()) {
                if (count++ > 1200) break;
                JSONArray arr = new JSONArray();
                for (Program p : e.getValue()) {
                    arr.put(new JSONObject().put("t", p.title).put("d", p.desc).put("c", p.category).put("s", p.startMs).put("e", p.stopMs));
                }
                progs.put(e.getKey(), arr);
            }
            root.put("progs", progs);
            synchronized (CACHE_LOCK) {
                try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(tmp), 32768)) {
                    bos.write(root.toString().getBytes(StandardCharsets.UTF_8));
                }
                try {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (Exception atomicUnsupported) {
                    try {
                        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    } catch (Exception fallback) {
                        if (!tmp.renameTo(f) && tmp.exists()) tmp.delete();
                    }
                }
            }
        } catch (Exception ignored) {
            if (tmp.exists()) tmp.delete();
        }
    }

    private static EpgIndex fromJson(String raw) {
        EpgIndex idx = new EpgIndex();
        try {
            JSONObject root = new JSONObject(raw);
            idx.sourceUrl = root.optString("sourceUrl", "");
            JSONObject names = root.optJSONObject("names");
            if (names != null) {
                java.util.Iterator<String> it = names.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    idx.normNameToId.put(k, names.optString(k));
                }
            }
            JSONObject progs = root.optJSONObject("progs");
            if (progs != null) {
                java.util.Iterator<String> it = progs.keys();
                while (it.hasNext()) {
                    String cid = it.next();
                    JSONArray arr = progs.optJSONArray(cid);
                    if (arr == null) continue;
                    List<Program> list = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        Program p = new Program();
                        p.channelId = cid;
                        p.title = o.optString("t");
                        p.desc = o.optString("d");
                        p.category = o.optString("c");
                        p.startMs = o.optLong("s");
                        p.stopMs = o.optLong("e");
                        list.add(p);
                    }
                    idx.programsByChannel.put(cid, list);
                }
            }
            idx.ensureKeysIndexed();
        } catch (Exception ignored) { }
        return idx;
    }

    // ---- Interactive 24h Guía TV Dialog ----

    static void showGuideDialog(Activity a, Iptv.Channel focusChannel, DvrTrigger onRecord) {
        if (a == null || a.isFinishing()) return;
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));

        TextView status = new TextView(a);
        status.setText("Cargando guía XMLTV...");
        status.setTextColor(Home.MUTED);
        status.setTextSize(12);
        root.addView(status);

        ScrollView sv = new ScrollView(a);
        LinearLayout listBox = new LinearLayout(a);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        root.addView(sv, new LinearLayout.LayoutParams(-1, Home.dp(a, 360)));

        final boolean[] dismissed = {false};
        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(focusChannel != null ? "📡 Guía EPG · " + focusChannel.name : "📡 Guía TV En Vivo (EPG)")
            .setView(root)
            .setPositiveButton("Actualizar EPG", (d, w) -> App.io.execute(() -> {
                refreshNow();
                a.runOnUiThread(() -> {
                    if (!a.isFinishing() && !a.isDestroyed()) {
                        Toast.makeText(a, "EPG XMLTV actualizado ✓", Toast.LENGTH_SHORT).show();
                        showGuideDialog(a, focusChannel, onRecord);
                    }
                });
            }))
            .setNeutralButton("Fuente XMLTV", (d, w) -> showSourcePicker(a, () -> showGuideDialog(a, focusChannel, onRecord)))
            .setNegativeButton(R.string.home_close, null)
            .setOnDismissListener(d -> dismissed[0] = true)
            .create();
        dlg.show();

        // Do ALL disk I/O, JSON/XML parsing, and channel-EPG matching strictly off the main UI thread!
        App.io.execute(() -> {
            EpgIndex idx = cached();
            if (idx == null || idx.programsByChannel.isEmpty()) {
                idx = refreshNow();
            }
            if (idx == null || idx.programsByChannel.isEmpty()) {
                a.runOnUiThread(() -> {
                    if (dismissed[0] || a.isFinishing() || a.isDestroyed()) return;
                    listBox.removeAllViews();
                    status.setText("Sin programas en caché. Toca Actualizar EPG o cambia de país.");
                });
                return;
            }
            final long now = System.currentTimeMillis();
            if (focusChannel != null) {
                final List<Program> allProgs = programsFor(idx, focusChannel);
                final List<Program> upcoming = new ArrayList<>();
                for (Program p : allProgs) {
                    if (p.stopMs >= now) {
                        upcoming.add(p);
                        if (upcoming.size() >= 120) break;
                    }
                }
                a.runOnUiThread(() -> {
                    if (dismissed[0] || a.isFinishing() || a.isDestroyed()) return;
                    listBox.removeAllViews();
                    status.setText(focusChannel.name + " · " + upcoming.size() + " programas hoy");
                    for (Program p : upcoming) {
                        boolean live = p.startMs <= now && p.stopMs > now;
                        LinearLayout row = new LinearLayout(a);
                        row.setOrientation(LinearLayout.VERTICAL);
                        row.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
                        row.setBackground(Home.roundedCard(live ? Home.CARD_HI : Home.CARD, live ? Home.GREEN : Home.BORDER, Home.dp(a, 10)));
                        row.setMinimumHeight(Home.dp(a, 48));

                        TextView head = new TextView(a);
                        head.setText((live ? "🔴 EN VIVO · " : "") + formatHour(p.startMs) + "–" + formatHour(p.stopMs) + "  " + p.title);
                        head.setTextColor(Home.TEXT);
                        head.setTextSize(13.5f);
                        head.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                        row.addView(head);
                        if (!p.desc.isEmpty()) {
                            TextView d = new TextView(a);
                            d.setText(p.desc);
                            d.setTextColor(Home.MUTED);
                            d.setTextSize(11.5f);
                            d.setMaxLines(2);
                            d.setEllipsize(TextUtils.TruncateAt.END);
                            row.addView(d);
                        }
                        if (onRecord != null) {
                            row.setClickable(true);
                            row.setFocusable(true);
                            row.setOnClickListener(v -> {
                                onRecord.onSchedule(focusChannel, p);
                                Toast.makeText(a, (live ? "⏺ Grabando " : "⏰ Programado DVR: ") + p.title, Toast.LENGTH_SHORT).show();
                            });
                        }
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                        lp.bottomMargin = Home.dp(a, 6);
                        listBox.addView(row, lp);
                    }
                });
            } else {
                List<Iptv.Channel> chans = Iptv.all();
                final List<GuideChannelRow> rows = new ArrayList<>();
                java.util.HashSet<String> matchedUrls = new java.util.HashSet<>();
                // Pass 1: fast O(1) indexed matching across all channels (no O(N*M) substring loops)
                for (Iptv.Channel ch : chans) {
                    if (dismissed[0] || a.isFinishing() || a.isDestroyed()) return;
                    Program[] nn = nowAndNext(idx, ch, now, false);
                    if (nn[0] == null && nn[1] == null) continue;
                    if (matchedUrls.add(ch.url)) {
                        rows.add(new GuideChannelRow(ch, nn[0], nn[1]));
                    }
                    if (rows.size() >= 80) break;
                }
                // Pass 2: bounded substring fallback only if needed, capped strictly in count & wall time
                if (rows.size() < 80) {
                    long budgetUntil = System.currentTimeMillis() + 1800L;
                    int checked = 0;
                    for (Iptv.Channel ch : chans) {
                        if (dismissed[0] || a.isFinishing() || a.isDestroyed()) return;
                        if (rows.size() >= 80 || checked >= 400 || System.currentTimeMillis() > budgetUntil) break;
                        if (matchedUrls.contains(ch.url)) continue;
                        checked++;
                        Program[] nn = nowAndNext(idx, ch, now, true);
                        if (nn[0] == null && nn[1] == null) continue;
                        if (matchedUrls.add(ch.url)) {
                            rows.add(new GuideChannelRow(ch, nn[0], nn[1]));
                        }
                    }
                }
                final String guideLabel = !idx.sourceUrl.isEmpty() ? idx.sourceUrl : activeGuideUrl();
                a.runOnUiThread(() -> {
                    if (dismissed[0] || a.isFinishing() || a.isDestroyed()) return;
                    listBox.removeAllViews();
                    if (rows.isEmpty()) {
                        status.setText("Ningún canal coincidió con el EPG actual. Prueba otra fuente XMLTV.");
                        return;
                    }
                    status.setText("Guía TV en vivo (" + guideLabel + ")");
                    for (GuideChannelRow gr : rows) {
                        LinearLayout row = new LinearLayout(a);
                        row.setOrientation(LinearLayout.VERTICAL);
                        row.setPadding(Home.dp(a, 12), Home.dp(a, 9), Home.dp(a, 12), Home.dp(a, 9));
                        row.setBackground(Home.roundedCard(Home.CARD, Home.BORDER, Home.dp(a, 10)));
                        row.setClickable(true);
                        row.setFocusable(true);
                        row.setOnClickListener(v -> Iptv.play(a, gr.channel));

                        TextView cn = new TextView(a);
                        cn.setText("📺 " + gr.channel.name);
                        cn.setTextColor(Home.ACCENT_LIGHT);
                        cn.setTextSize(13);
                        cn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                        row.addView(cn);

                        if (gr.now != null) {
                            TextView p0 = new TextView(a);
                            p0.setText("▶ Ahora (" + formatHour(gr.now.startMs) + "): " + gr.now.title);
                            p0.setTextColor(Home.TEXT);
                            p0.setTextSize(12);
                            row.addView(p0);
                        }
                        if (gr.next != null) {
                            TextView p1 = new TextView(a);
                            p1.setText("⏭ Siguiente (" + formatHour(gr.next.startMs) + "): " + gr.next.title);
                            p1.setTextColor(Home.MUTED);
                            p1.setTextSize(11);
                            row.addView(p1);
                        }
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                        lp.bottomMargin = Home.dp(a, 6);
                        listBox.addView(row, lp);
                    }
                });
            }
        });
    }

    static void showSourcePicker(Activity a) {
        showSourcePicker(a, null);
    }

    static void showSourcePicker(Activity a, Runnable onDone) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        String[] labels = new String[PRESETS.length + 1];
        for (int i = 0; i < PRESETS.length; i++) labels[i] = PRESETS[i][0];
        labels[PRESETS.length] = "✏ URL XMLTV personalizada (.xml / .xml.gz)";
        new AlertDialog.Builder(a)
            .setTitle("Fuente EPG XMLTV")
            .setItems(labels, (d, i) -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (i < PRESETS.length) {
                    setCustomUrl(PRESETS[i][1]);
                    Toast.makeText(a, "Descargando guía " + PRESETS[i][0] + "...", Toast.LENGTH_SHORT).show();
                    App.io.execute(() -> {
                        refreshNow();
                        if (onDone != null) {
                            a.runOnUiThread(() -> {
                                if (!a.isFinishing() && !a.isDestroyed()) onDone.run();
                            });
                        }
                    });
                } else {
                    EditText et = new EditText(a);
                    et.setHint("https://.../guide.xml.gz");
                    et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
                    et.setText(currentUrl());
                    new AlertDialog.Builder(a)
                        .setTitle("URL XMLTV personalizada")
                        .setView(WebActivity.box(a, et))
                        .setPositiveButton(R.string.home_save, (d2, w2) -> {
                            setCustomUrl(et.getText().toString());
                            App.io.execute(() -> {
                                refreshNow();
                                if (onDone != null) {
                                    a.runOnUiThread(() -> {
                                        if (!a.isFinishing() && !a.isDestroyed()) onDone.run();
                                    });
                                }
                            });
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                }
            }).show();
    }
}
