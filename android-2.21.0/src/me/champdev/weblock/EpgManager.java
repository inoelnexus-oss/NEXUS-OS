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

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.zip.GZIPInputStream;

/**
 * Live IPTV XMLTV EPG Guide:
 * - Downloads & decompresses free public XMLTV (.xml / .xml.gz) guides (epg.pw, open-epg, or custom URL)
 * - Matches channels cleanly by tvg-id OR normalized channel name
 * - Provides Now / Next program lookup + full 24h interactive schedule + DVR recording scheduling
 */
final class EpgManager {
    private static final String PREF_EPG_URL = "iptv_epg_url";
    private static final String CACHE_FILE = "epg-cache.json";

    static final String[][] PRESETS = {
        {"Auto / España (epg.pw)", "https://epg.pw/xmltv/epg_ES.xml.gz"},
        {"México (epg.pw)", "https://epg.pw/xmltv/epg_MX.xml.gz"},
        {"USA (epg.pw)", "https://epg.pw/xmltv/epg_US.xml.gz"},
        {"Argentina (epg.pw)", "https://epg.pw/xmltv/epg_AR.xml.gz"},
        {"Colombia (epg.pw)", "https://epg.pw/xmltv/epg_CO.xml.gz"},
        {"Open-EPG España", "https://www.open-epg.com/files/spain.xml.gz"},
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

    static final class EpgIndex {
        final Map<String, String> idToName = new HashMap<>();
        final Map<String, String> normNameToId = new HashMap<>();
        final Map<String, List<Program>> programsByChannel = new HashMap<>();
    }

    interface DvrTrigger {
        void onSchedule(Iptv.Channel ch, Program prog);
    }

    private static volatile EpgIndex memoryCache;
    private static volatile boolean loading;

    static String currentUrl() {
        if (App.prefs != null) {
            String custom = App.prefs.getString(PREF_EPG_URL, "").trim();
            if (!custom.isEmpty()) return custom;
        }
        String r = App.region().toUpperCase(Locale.ROOT);
        if ("MX".equals(r)) return PRESETS[1][1];
        if ("US".equals(r)) return PRESETS[2][1];
        if ("AR".equals(r)) return PRESETS[3][1];
        if ("CO".equals(r)) return PRESETS[4][1];
        return PRESETS[0][1];
    }

    static void setCustomUrl(String url) {
        if (App.prefs != null) App.prefs.edit().putString(PREF_EPG_URL, url == null ? "" : url.trim()).apply();
        memoryCache = null;
    }

    static EpgIndex cached() {
        if (memoryCache != null) return memoryCache;
        File f = new File(App.app.getCacheDir(), CACHE_FILE);
        if (f.exists() && f.length() > 16 && (System.currentTimeMillis() - f.lastModified()) < 12L * 3600 * 1000) {
            try {
                byte[] bytes = new byte[(int) f.length()];
                try (FileInputStream fis = new FileInputStream(f)) {
                    int n = fis.read(bytes);
                    if (n > 0) {
                        memoryCache = fromJson(new String(bytes, 0, n, StandardCharsets.UTF_8));
                        return memoryCache;
                    }
                }
            } catch (Exception ignored) { }
        }
        return null;
    }

    static synchronized EpgIndex refreshNow() {
        if (loading && memoryCache != null) return memoryCache;
        loading = true;
        try {
            String url = currentUrl();
            try (InputStream raw = Warp.openPublic(url, 12000, 35000)) {
                EpgIndex idx = parseXmltvStream(raw, System.currentTimeMillis());
                if (!idx.programsByChannel.isEmpty()) {
                    memoryCache = idx;
                    saveCache(idx);
                }
                return idx;
            }
        } catch (Exception e) {
            return memoryCache != null ? memoryCache : new EpgIndex();
        } finally {
            loading = false;
        }
    }

    /** Parses XMLTV XML (plain or GZIP-compressed automatically detected via magic bytes). Deterministic for tests. */
    static EpgIndex parseXmltvStream(InputStream in, long nowMs) throws Exception {
        byte[] buf = new byte[4096];
        int firstRead = in.read(buf);
        if (firstRead <= 0) return new EpgIndex();
        InputStream combined = new java.io.SequenceInputStream(new ByteArrayInputStream(buf, 0, firstRead), in);
        boolean gzip = firstRead >= 2 && (buf[0] & 0xff) == 0x1f && (buf[1] & 0xff) == 0x8b;
        try (InputStream xmlStream = gzip ? new GZIPInputStream(combined) : combined) {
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

        int ev = p.getEventType();
        String curChannelId = "";
        Program curProg = null;
        boolean inChannel = false;
        String curTag = "";

        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                curTag = p.getName();
                if ("channel".equalsIgnoreCase(curTag)) {
                    inChannel = true;
                    curChannelId = nz(p.getAttributeValue(null, "id")).trim();
                } else if ("programme".equalsIgnoreCase(curTag)) {
                    long start = parseXmltvTime(p.getAttributeValue(null, "start"));
                    long stop = parseXmltvTime(p.getAttributeValue(null, "stop"));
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
            } else if (ev == XmlPullParser.TEXT) {
                String text = nz(p.getText()).trim();
                if (!text.isEmpty()) {
                    if (inChannel && "display-name".equalsIgnoreCase(curTag) && !curChannelId.isEmpty()) {
                        idx.idToName.putIfAbsent(curChannelId.toLowerCase(Locale.ROOT), text);
                        idx.normNameToId.putIfAbsent(norm(text), curChannelId.toLowerCase(Locale.ROOT));
                    } else if (curProg != null) {
                        if ("title".equalsIgnoreCase(curTag) && curProg.title.isEmpty()) curProg.title = text;
                        else if ("desc".equalsIgnoreCase(curTag) && curProg.desc.isEmpty()) curProg.desc = text;
                        else if ("category".equalsIgnoreCase(curTag) && curProg.category.isEmpty()) curProg.category = text;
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
        return idx;
    }

    static long parseXmltvTime(String s) {
        if (s == null || s.trim().isEmpty()) return 0L;
        String clean = s.trim();
        try {
            // Format: yyyyMMddHHmmss [+/-ZZZZ]
            String dt = clean.length() >= 14 ? clean.substring(0, 14) : clean;
            SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
            int sp = clean.indexOf(' ');
            if (sp > 0 && sp + 1 < clean.length()) {
                String tz = clean.substring(sp + 1).trim();
                if (tz.matches("[+-]\\d{4}")) sdf.setTimeZone(TimeZone.getTimeZone("GMT" + tz));
                else sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
            } else {
                sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
            }
            Date d = sdf.parse(dt);
            return d == null ? 0L : d.getTime();
        } catch (Exception e) {
            return 0L;
        }
    }

    static List<Program> programsFor(EpgIndex idx, Iptv.Channel c) {
        if (idx == null || c == null) return Collections.emptyList();
        if (c.tvgId != null && !c.tvgId.isEmpty()) {
            List<Program> exact = idx.programsByChannel.get(c.tvgId.toLowerCase(Locale.ROOT));
            if (exact != null && !exact.isEmpty()) return exact;
        }
        String mappedId = idx.normNameToId.get(norm(c.name));
        if (mappedId != null) {
            List<Program> byName = idx.programsByChannel.get(mappedId);
            if (byName != null && !byName.isEmpty()) return byName;
        }
        // Loose key fallback
        String nc = norm(c.name);
        if (nc.length() >= 4) {
            for (Map.Entry<String, List<Program>> e : idx.programsByChannel.entrySet()) {
                if (norm(e.getKey()).contains(nc)) return e.getValue();
            }
        }
        return Collections.emptyList();
    }

    /** Returns [now, next] for the given channel at timestamp nowMs. Either slot may be null. */
    static Program[] nowAndNext(EpgIndex idx, Iptv.Channel c, long nowMs) {
        Program now = null, next = null;
        for (Program p : programsFor(idx, c)) {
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
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT)
            .replaceAll("\\b(hd|fhd|uhd|4k|sd|tv|es|mx|latam)\\b", "")
            .replaceAll("[^a-z0-9]", "");
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static void saveCache(EpgIndex idx) {
        try {
            JSONObject root = new JSONObject();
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
            File f = new File(App.app.getCacheDir(), CACHE_FILE);
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) { }
    }

    private static EpgIndex fromJson(String raw) {
        EpgIndex idx = new EpgIndex();
        try {
            JSONObject root = new JSONObject(raw);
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

        Runnable render = () -> {
            EpgIndex idx = cached();
            listBox.removeAllViews();
            if (idx == null || idx.programsByChannel.isEmpty()) {
                status.setText("Sin programas en caché. Toca Actualizar EPG o cambia de país.");
                return;
            }
            long now = System.currentTimeMillis();
            if (focusChannel != null) {
                List<Program> progs = programsFor(idx, focusChannel);
                status.setText(focusChannel.name + " · " + progs.size() + " programas hoy");
                for (Program p : progs) {
                    if (p.stopMs < now) continue;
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
            } else {
                List<Iptv.Channel> chans = Iptv.all();
                status.setText("Guía TV en vivo (" + currentUrl() + ")");
                int shown = 0;
                for (Iptv.Channel ch : chans) {
                    Program[] nn = nowAndNext(idx, ch, now);
                    if (nn[0] == null && nn[1] == null) continue;
                    if (++shown > 80) break;
                    LinearLayout row = new LinearLayout(a);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(Home.dp(a, 12), Home.dp(a, 9), Home.dp(a, 12), Home.dp(a, 9));
                    row.setBackground(Home.roundedCard(Home.CARD, Home.BORDER, Home.dp(a, 10)));
                    row.setClickable(true);
                    row.setFocusable(true);
                    row.setOnClickListener(v -> Iptv.play(a, ch));

                    TextView cn = new TextView(a);
                    cn.setText("📺 " + ch.name);
                    cn.setTextColor(Home.ACCENT_LIGHT);
                    cn.setTextSize(13);
                    cn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    row.addView(cn);

                    if (nn[0] != null) {
                        TextView p0 = new TextView(a);
                        p0.setText("▶ Ahora (" + formatHour(nn[0].startMs) + "): " + nn[0].title);
                        p0.setTextColor(Home.TEXT);
                        p0.setTextSize(12);
                        row.addView(p0);
                    }
                    if (nn[1] != null) {
                        TextView p1 = new TextView(a);
                        p1.setText("⏭ Siguiente (" + formatHour(nn[1].startMs) + "): " + nn[1].title);
                        p1.setTextColor(Home.MUTED);
                        p1.setTextSize(11);
                        row.addView(p1);
                    }
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.bottomMargin = Home.dp(a, 6);
                    listBox.addView(row, lp);
                }
                if (shown == 0) status.setText("Ningún canal coincidió con el EPG actual. Prueba otra fuente XMLTV.");
            }
        };

        new AlertDialog.Builder(a)
            .setTitle(focusChannel != null ? "📡 Guía EPG · " + focusChannel.name : "📡 Guía TV En Vivo (EPG)")
            .setView(root)
            .setPositiveButton("Actualizar EPG", (d, w) -> App.io.execute(() -> {
                refreshNow();
                a.runOnUiThread(() -> Toast.makeText(a, "EPG XMLTV actualizado ✓", Toast.LENGTH_SHORT).show());
            }))
            .setNeutralButton("Fuente XMLTV", (d, w) -> showSourcePicker(a))
            .setNegativeButton(R.string.home_close, null)
            .show();

        if (cached() != null) render.run();
        else App.io.execute(() -> {
            refreshNow();
            a.runOnUiThread(() -> { if (!a.isFinishing()) render.run(); });
        });
    }

    static void showSourcePicker(Activity a) {
        showSourcePicker(a, null);
    }

    static void showSourcePicker(Activity a, Runnable onDone) {
        if (a == null || a.isFinishing()) return;
        String[] labels = new String[PRESETS.length + 1];
        for (int i = 0; i < PRESETS.length; i++) labels[i] = PRESETS[i][0];
        labels[PRESETS.length] = "✏ URL XMLTV personalizada (.xml / .xml.gz)";
        new AlertDialog.Builder(a)
            .setTitle("Fuente EPG XMLTV")
            .setItems(labels, (d, i) -> {
                if (i < PRESETS.length) {
                    setCustomUrl(PRESETS[i][1]);
                    Toast.makeText(a, "Descargando guía " + PRESETS[i][0] + "...", Toast.LENGTH_SHORT).show();
                    App.io.execute(() -> {
                        refreshNow();
                        if (onDone != null) a.runOnUiThread(onDone);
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
                                if (onDone != null) a.runOnUiThread(onDone);
                            });
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                }
            }).show();
    }
}
