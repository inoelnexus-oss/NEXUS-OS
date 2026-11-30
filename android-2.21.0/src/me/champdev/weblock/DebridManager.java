package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Locale;

/**
 * Multi-provider Debrid Engine (Real-Debrid + AllDebrid + TorBox):
 * - Saves per-provider API tokens securely in SharedPreferences
 * - Checks instant cache status by InfoHash (AllDebrid instant / TorBox checkcached)
 * - Resolves magnet / infoHash into direct high-speed HTTPS 4K stream URLs
 */
final class DebridManager {
    private static final String PREF_RD = "debrid_rd_token";
    private static final String PREF_AD = "debrid_ad_token";
    private static final String PREF_TB = "debrid_tb_token";
    private static final String PREF_PREF = "debrid_preferred";

    // Overridable base URLs for deterministic unit/MockWebServer tests
    static String RD_BASE = "https://api.real-debrid.com/rest/1.0";
    static String AD_BASE = "https://api.alldebrid.com/v4";
    static String TB_BASE = "https://api.torbox.app/v1/api";

    static final class ResolveResult {
        boolean ok;
        String directUrl = "";
        String filename = "";
        String provider = "";
        String error = "";
        boolean cached;
    }

    static String rdToken() { return App.prefs == null ? "" : App.prefs.getString(PREF_RD, "").trim(); }
    static String adToken() { return App.prefs == null ? "" : App.prefs.getString(PREF_AD, "").trim(); }
    static String tbToken() { return App.prefs == null ? "" : App.prefs.getString(PREF_TB, "").trim(); }

    static void setRdToken(String t) { if (App.prefs != null) App.prefs.edit().putString(PREF_RD, clean(t)).apply(); }
    static void setAdToken(String t) { if (App.prefs != null) App.prefs.edit().putString(PREF_AD, clean(t)).apply(); }
    static void setTbToken(String t) { if (App.prefs != null) App.prefs.edit().putString(PREF_TB, clean(t)).apply(); }

    static String preferred() { return App.prefs == null ? "auto" : App.prefs.getString(PREF_PREF, "auto"); }
    static void setPreferred(String p) { if (App.prefs != null) App.prefs.edit().putString(PREF_PREF, p == null ? "auto" : p).apply(); }

    private static String clean(String t) { return t == null ? "" : t.trim(); }

    static boolean hasAnyToken() {
        return !rdToken().isEmpty() || !adToken().isEmpty() || !tbToken().isEmpty();
    }

    static String activeSummary() {
        StringBuilder sb = new StringBuilder();
        if (!rdToken().isEmpty()) sb.append("RD ✓");
        if (!adToken().isEmpty()) { if (sb.length() > 0) sb.append(" · "); sb.append("AD ✓"); }
        if (!tbToken().isEmpty()) { if (sb.length() > 0) sb.append(" · "); sb.append("TB ✓"); }
        return sb.length() == 0 ? "Sin configurar" : sb.toString();
    }

    /** Checks instant cache availability on configured providers supporting fast hash lookup (TorBox & AllDebrid). */
    static boolean isInstantCached(String infoHash) {
        if (infoHash == null || infoHash.trim().isEmpty()) return false;
        String h = infoHash.trim().toLowerCase(Locale.ROOT);
        try {
            if (!tbToken().isEmpty() && checkTorBoxCached(h, tbToken())) return true;
        } catch (Exception ignored) { }
        try {
            if (!adToken().isEmpty() && checkAllDebridCached(h, adToken())) return true;
        } catch (Exception ignored) { }
        return false;
    }

    static boolean checkTorBoxCached(String infoHash, String token) throws Exception {
        if (token == null || token.isEmpty()) return false;
        String url = TB_BASE + "/torrents/checkcached?hash=" + Uri.encode(infoHash) + "&format=object&list_files=false";
        String raw = req("GET", url, null, "Bearer " + token, null);
        JSONObject j = new JSONObject(raw);
        if (!j.optBoolean("success", false)) return false;
        Object data = j.opt("data");
        if (data instanceof JSONObject) {
            JSONObject d = (JSONObject) data;
            return d.has(infoHash) || d.has(infoHash.toLowerCase(Locale.ROOT)) || d.length() > 0;
        }
        if (data instanceof JSONArray) return ((JSONArray) data).length() > 0;
        return false;
    }

    static boolean checkAllDebridCached(String infoHash, String apiKey) throws Exception {
        if (apiKey == null || apiKey.isEmpty()) return false;
        String url = AD_BASE + "/magnet/instant?agent=NexusOS&apikey=" + Uri.encode(apiKey)
            + "&magnets[]=" + Uri.encode("magnet:?xt=urn:btih:" + infoHash);
        String raw = req("GET", url, null, null, null);
        JSONObject j = new JSONObject(raw);
        if (!"success".equalsIgnoreCase(j.optString("status"))) return false;
        JSONObject data = j.optJSONObject("data");
        JSONArray magnets = data == null ? null : data.optJSONArray("magnets");
        return magnets != null && magnets.length() > 0 && magnets.getJSONObject(0).optBoolean("instant", false);
    }

    /** Resolves magnet/infoHash to a direct stream URL using the configured Debrid providers. Off main thread. */
    static ResolveResult resolveMagnet(String magnet, String infoHash) {
        String mag = magnet == null ? "" : magnet.trim();
        if (mag.isEmpty() && infoHash != null && !infoHash.trim().isEmpty()) {
            mag = "magnet:?xt=urn:btih:" + infoHash.trim().toLowerCase(Locale.ROOT);
        }
        ResolveResult fail = new ResolveResult();
        if (mag.isEmpty()) {
            fail.error = "Enlace magnet vacío";
            return fail;
        }
        String pref = preferred();
        String[] order;
        if ("rd".equals(pref)) order = new String[]{"rd", "ad", "tb"};
        else if ("ad".equals(pref)) order = new String[]{"ad", "rd", "tb"};
        else if ("tb".equals(pref)) order = new String[]{"tb", "rd", "ad"};
        else order = new String[]{"rd", "tb", "ad"};

        String lastErr = "No hay API Key Debrid configurada";
        for (String p : order) {
            if ("rd".equals(p) && !rdToken().isEmpty()) {
                ResolveResult r = resolveRealDebrid(mag, rdToken());
                if (r.ok) return r;
                lastErr = "Real-Debrid: " + r.error;
            } else if ("ad".equals(p) && !adToken().isEmpty()) {
                ResolveResult r = resolveAllDebrid(mag, adToken());
                if (r.ok) return r;
                lastErr = "AllDebrid: " + r.error;
            } else if ("tb".equals(p) && !tbToken().isEmpty()) {
                ResolveResult r = resolveTorBox(mag, tbToken());
                if (r.ok) return r;
                lastErr = "TorBox: " + r.error;
            }
        }
        fail.error = lastErr;
        return fail;
    }

    static ResolveResult resolveRealDebrid(String magnet, String token) {
        ResolveResult res = new ResolveResult();
        res.provider = "Real-Debrid";
        try {
            String addRaw = req("POST", RD_BASE + "/torrents/addMagnet",
                "magnet=" + Uri.encode(magnet), "Bearer " + token, "application/x-www-form-urlencoded");
            JSONObject addJson = new JSONObject(addRaw);
            String tid = addJson.optString("id");
            if (tid.isEmpty()) {
                res.error = addJson.optString("error", "No se pudo añadir el torrent");
                return res;
            }
            req("POST", RD_BASE + "/torrents/selectFiles/" + tid,
                "files=all", "Bearer " + token, "application/x-www-form-urlencoded");

            String chosenLink = "";
            for (int i = 0; i < 6; i++) {
                String infoRaw = req("GET", RD_BASE + "/torrents/info/" + tid, null, "Bearer " + token, null);
                JSONObject info = new JSONObject(infoRaw);
                String status = info.optString("status");
                JSONArray links = info.optJSONArray("links");
                if ("downloaded".equalsIgnoreCase(status) && links != null && links.length() > 0) {
                    chosenLink = pickBestLink(info.optJSONArray("files"), links);
                    res.cached = true;
                    break;
                }
                if ("magnet_error".equalsIgnoreCase(status) || "error".equalsIgnoreCase(status) || "dead".equalsIgnoreCase(status)) {
                    res.error = "Torrent sin semillas (" + status + ")";
                    return res;
                }
                if (i < 5) Thread.sleep(1000);
            }
            if (chosenLink.isEmpty()) {
                res.error = "Torrent aún descargándose en la nube Real-Debrid";
                return res;
            }
            String unRaw = req("POST", RD_BASE + "/unrestrict/link",
                "link=" + Uri.encode(chosenLink), "Bearer " + token, "application/x-www-form-urlencoded");
            JSONObject un = new JSONObject(unRaw);
            String dl = un.optString("download");
            if (dl.isEmpty()) {
                res.error = un.optString("error", "No se pudo desrestringir enlace");
                return res;
            }
            res.ok = true;
            res.directUrl = dl;
            res.filename = un.optString("filename", "DebridVideo.mkv");
            return res;
        } catch (Exception e) {
            res.error = e.getMessage() != null ? e.getMessage() : "Error de red RD";
            return res;
        }
    }

    static ResolveResult resolveAllDebrid(String magnet, String apiKey) {
        ResolveResult res = new ResolveResult();
        res.provider = "AllDebrid";
        try {
            String upRaw = req("GET", AD_BASE + "/magnet/upload?agent=NexusOS&apikey=" + Uri.encode(apiKey)
                + "&magnets[]=" + Uri.encode(magnet), null, null, null);
            JSONObject up = new JSONObject(upRaw);
            JSONObject data = up.optJSONObject("data");
            JSONArray mags = data == null ? null : data.optJSONArray("magnets");
            if (mags == null || mags.length() == 0) {
                res.error = "Error subiendo magnet a AllDebrid";
                return res;
            }
            JSONObject m0 = mags.getJSONObject(0);
            if (m0.has("error")) {
                res.error = m0.getJSONObject("error").optString("message", "Error magnet AllDebrid");
                return res;
            }
            String id = String.valueOf(m0.opt("id"));
            String rawLink = "";
            String fname = "";
            for (int i = 0; i < 6; i++) {
                String stRaw = req("GET", AD_BASE + "/magnet/status?agent=NexusOS&apikey=" + Uri.encode(apiKey)
                    + "&id=" + Uri.encode(id), null, null, null);
                JSONObject st = new JSONObject(stRaw);
                JSONObject stData = st.optJSONObject("data");
                JSONObject magObj = stData == null ? null : stData.optJSONObject("magnets");
                if (magObj == null && stData != null && stData.optJSONArray("magnets") != null && stData.optJSONArray("magnets").length() > 0) {
                    magObj = stData.optJSONArray("magnets").getJSONObject(0);
                }
                if (magObj != null) {
                    JSONArray links = magObj.optJSONArray("links");
                    if (links != null && links.length() > 0) {
                        JSONObject best = pickLargestAllDebridFile(links);
                        rawLink = best.optString("link");
                        fname = best.optString("filename");
                        res.cached = true;
                        break;
                    }
                    int sc = magObj.optInt("statusCode", 0);
                    if (sc >= 5) {
                        res.error = magObj.optString("status", "Torrent fallido");
                        return res;
                    }
                }
                if (i < 5) Thread.sleep(1000);
            }
            if (rawLink.isEmpty()) {
                res.error = "Torrent en cola en AllDebrid (aún no cacheado)";
                return res;
            }
            String unRaw = req("GET", AD_BASE + "/link/unlock?agent=NexusOS&apikey=" + Uri.encode(apiKey)
                + "&link=" + Uri.encode(rawLink), null, null, null);
            JSONObject un = new JSONObject(unRaw);
            JSONObject uData = un.optJSONObject("data");
            String direct = uData == null ? "" : uData.optString("link");
            if (direct.isEmpty()) {
                res.error = "AllDebrid no devolvió link directo";
                return res;
            }
            res.ok = true;
            res.directUrl = direct;
            res.filename = !fname.isEmpty() ? fname : (uData != null ? uData.optString("filename", "Video.mkv") : "Video.mkv");
            return res;
        } catch (Exception e) {
            res.error = e.getMessage() != null ? e.getMessage() : "Error de red AD";
            return res;
        }
    }

    static ResolveResult resolveTorBox(String magnet, String token) {
        ResolveResult res = new ResolveResult();
        res.provider = "TorBox";
        try {
            String createRaw = req("POST", TB_BASE + "/torrents/createtorrent",
                "magnet=" + Uri.encode(magnet) + "&seed=1&allow_zip=false",
                "Bearer " + token, "application/x-www-form-urlencoded");
            JSONObject cj = new JSONObject(createRaw);
            JSONObject cData = cj.optJSONObject("data");
            int tid = cData != null ? cData.optInt("torrent_id", 0) : 0;
            if (tid <= 0) {
                res.error = cj.optString("detail", "No se pudo crear torrent en TorBox");
                return res;
            }
            int fileId = 0;
            String fname = "Video.mkv";
            for (int i = 0; i < 6; i++) {
                String listRaw = req("GET", TB_BASE + "/torrents/mylist?id=" + tid + "&bypass_cache=true",
                    null, "Bearer " + token, null);
                JSONObject lj = new JSONObject(listRaw);
                Object dObj = lj.opt("data");
                JSONObject item = null;
                if (dObj instanceof JSONObject) item = (JSONObject) dObj;
                else if (dObj instanceof JSONArray && ((JSONArray) dObj).length() > 0) item = ((JSONArray) dObj).getJSONObject(0);
                if (item != null && (item.optBoolean("download_finished", false) || "cached".equalsIgnoreCase(item.optString("download_state")))) {
                    JSONArray files = item.optJSONArray("files");
                    if (files != null && files.length() > 0) {
                        JSONObject best = pickLargestTorBoxFile(files);
                        fileId = best.optInt("id", 0);
                        fname = best.optString("short_name", best.optString("name", fname));
                        res.cached = true;
                        break;
                    }
                }
                if (i < 5) Thread.sleep(1000);
            }
            if (!res.cached) {
                res.error = "TorBox descargando torrent en la nube";
                return res;
            }
            String dlRaw = req("GET", TB_BASE + "/torrents/requestdl?token=" + Uri.encode(token)
                + "&torrent_id=" + tid + "&file_id=" + fileId + "&zip_link=false",
                null, "Bearer " + token, null);
            JSONObject dj = new JSONObject(dlRaw);
            String direct = dj.optString("data");
            if (direct.isEmpty() || !direct.startsWith("http")) {
                res.error = dj.optString("detail", "TorBox no devolvió link");
                return res;
            }
            res.ok = true;
            res.directUrl = direct;
            res.filename = fname;
            return res;
        } catch (Exception e) {
            res.error = e.getMessage() != null ? e.getMessage() : "Error de red TorBox";
            return res;
        }
    }

    private static String pickBestLink(JSONArray files, JSONArray links) {
        if (links == null || links.length() == 0) return "";
        if (files == null || files.length() != links.length()) return links.optString(0);
        int bestIdx = 0;
        long bestBytes = -1;
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null || f.optInt("selected", 1) == 0) continue;
            long sz = f.optLong("bytes", 0);
            String path = f.optString("path", "").toLowerCase(Locale.ROOT);
            if (isVideoExt(path) && sz > bestBytes) {
                bestBytes = sz;
                bestIdx = i;
            }
        }
        return links.optString(Math.min(bestIdx, links.length() - 1));
    }

    private static JSONObject pickLargestAllDebridFile(JSONArray links) {
        JSONObject best = links.optJSONObject(0);
        long max = -1;
        for (int i = 0; i < links.length(); i++) {
            JSONObject o = links.optJSONObject(i);
            if (o == null) continue;
            long sz = o.optLong("size", 0);
            String fn = o.optString("filename", "").toLowerCase(Locale.ROOT);
            if ((isVideoExt(fn) || max < 0) && sz > max) {
                max = sz;
                best = o;
            }
        }
        return best != null ? best : new JSONObject();
    }

    private static JSONObject pickLargestTorBoxFile(JSONArray files) {
        JSONObject best = files.optJSONObject(0);
        long max = -1;
        for (int i = 0; i < files.length(); i++) {
            JSONObject o = files.optJSONObject(i);
            if (o == null) continue;
            long sz = o.optLong("size", 0);
            String fn = o.optString("name", "").toLowerCase(Locale.ROOT);
            if ((isVideoExt(fn) || max < 0) && sz > max) {
                max = sz;
                best = o;
            }
        }
        return best != null ? best : new JSONObject();
    }

    private static boolean isVideoExt(String p) {
        return p.endsWith(".mkv") || p.endsWith(".mp4") || p.endsWith(".avi")
            || p.endsWith(".mov") || p.endsWith(".m4v") || p.endsWith(".webm");
    }

    static String req(String method, String url, String body, String authHeader, String contentType) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "NexusOS/1.0");
        if (authHeader != null && !authHeader.isEmpty()) c.setRequestProperty("Authorization", authHeader);
        if (body != null) {
            c.setDoOutput(true);
            if (contentType != null) c.setRequestProperty("Content-Type", contentType);
            try (OutputStream os = c.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String raw = "";
        if (in != null) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            raw = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            in.close();
        }
        c.disconnect();
        if (code >= 400 && raw.isEmpty()) throw new IOException("HTTP " + code);
        return raw;
    }

    // ---- Setup UI Dialog ----

    static void showSetupDialog(Activity a, Runnable onSaved) {
        if (a == null || a.isFinishing()) return;
        ScrollView sv = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Home.BG);
        box.setPadding(Home.dp(a, 16), Home.dp(a, 14), Home.dp(a, 16), Home.dp(a, 14));
        sv.addView(box);

        TextView intro = new TextView(a);
        intro.setText("Conecta tus API Keys de Debrid para ver torrents 4K al instante sin buffering ni esperas P2P.");
        intro.setTextColor(Home.MUTED);
        intro.setTextSize(12);
        intro.setPadding(0, 0, 0, Home.dp(a, 12));
        box.addView(intro);

        EditText rdIn = tokenField(a, "Real-Debrid API Token (real-debrid.com/apitoken)", rdToken());
        EditText adIn = tokenField(a, "AllDebrid API Key (alldebrid.com/apikeys)", adToken());
        EditText tbIn = tokenField(a, "TorBox API Key (torbox.app/settings)", tbToken());

        addProviderBlock(a, box, "⚡ Real-Debrid", rdIn, "https://real-debrid.com/apitoken");
        addProviderBlock(a, box, "🔥 AllDebrid", adIn, "https://alldebrid.com/apikeys");
        addProviderBlock(a, box, "📦 TorBox (Free tier disponible)", tbIn, "https://torbox.app/settings");

        new AlertDialog.Builder(a)
            .setTitle("⚡ Motor Debrid (4K Instantáneo)")
            .setView(sv)
            .setPositiveButton(R.string.home_save, (d, w) -> {
                setRdToken(rdIn.getText().toString());
                setAdToken(adIn.getText().toString());
                setTbToken(tbIn.getText().toString());
                Toast.makeText(a, "Debrid guardado: " + activeSummary(), Toast.LENGTH_SHORT).show();
                if (onSaved != null) onSaved.run();
            })
            .setNeutralButton("Limpiar todo", (d, w) -> {
                setRdToken("");
                setAdToken("");
                setTbToken("");
                Toast.makeText(a, "Tokens Debrid eliminados", Toast.LENGTH_SHORT).show();
                if (onSaved != null) onSaved.run();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private static EditText tokenField(Activity a, String hint, String value) {
        EditText et = new EditText(a);
        et.setHint(hint);
        et.setText(value);
        et.setTextColor(Home.TEXT);
        et.setHintTextColor(Home.MUTED);
        et.setTextSize(13);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        et.setBackground(Home.roundedCard(Home.CARD, Home.BORDER, Home.dp(a, 10)));
        et.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        return et;
    }

    private static void addProviderBlock(Activity a, LinearLayout parent, String title, EditText field, String tokenPageUrl) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView lbl = new TextView(a);
        lbl.setText(title);
        lbl.setTextColor(Home.TEXT);
        lbl.setTextSize(13.5f);
        lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        row.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView paste = new TextView(a);
        paste.setText("Pegar");
        paste.setTextColor(Home.ACCENT_LIGHT);
        paste.setTextSize(12);
        paste.setMinHeight(Home.dp(a, 48));
        paste.setGravity(Gravity.CENTER);
        paste.setPadding(Home.dp(a, 10), 0, Home.dp(a, 10), 0);
        paste.setContentDescription("Pegar token para " + title);
        paste.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = cm == null ? null : cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                field.setText(clip.getItemAt(0).getText().toString().trim());
            }
        });
        row.addView(paste);

        TextView getKey = new TextView(a);
        getKey.setText("Obtener ↗");
        getKey.setTextColor(Color.WHITE);
        getKey.setTextSize(11);
        getKey.setMinHeight(Home.dp(a, 48));
        getKey.setGravity(Gravity.CENTER);
        getKey.setPadding(Home.dp(a, 10), Home.dp(a, 6), Home.dp(a, 10), Home.dp(a, 6));
        getKey.setBackground(Home.rounded(Home.CARD_HI, Home.dp(a, 10)));
        getKey.setContentDescription("Abrir web de token " + title);
        getKey.setOnClickListener(v -> a.startActivity(WebActivity.open(a, title, tokenPageUrl, tokenPageUrl).putExtra("showUrlBar", true)));
        row.addView(getKey);

        parent.addView(row);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
        flp.bottomMargin = Home.dp(a, 12);
        parent.addView(field, flp);
    }
}
