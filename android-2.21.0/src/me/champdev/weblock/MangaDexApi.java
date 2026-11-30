package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Compliant MangaDex API v5 Client for NEXUS OS:
 * - Strict descriptive User-Agent (never spoofed browser UA on api/auth.mangadex.org)
 * - Global client-side rate limiter (<= 4.3 req/s per IP, safely under MangaDex's 5 req/s cap)
 * - Automatic HTTP 429 retry respecting Retry-After / X-RateLimit-Retry-After headers
 * - Full /manga/{id}/feed pagination (limit=500, offset += 500) ordered asc by volume & chapter
 * - Personal Client OAuth2 flow (auth.mangadex.org) with Bearer token restricted strictly
 *   to {api,auth}.mangadex.org (never attached to uploads.mangadex.org or *.mangadex.network CDNs)
 */
final class MangaDexApi {

    static final String USER_AGENT = "NEXUS-OS/1.0 (+https://youtube.com/@InoelNexus)";
    private static final String TOKEN_URL = "https://auth.mangadex.org/realms/mangadex/protocol/openid-connect/token";
    private static final String PREF_FILE = "nexus_mangadex_auth";
    private static final long MIN_INTERVAL_MS = 235L; // ~4.25 req/s < 5 req/s limit

    private static final Object RATE_LOCK = new Object();
    private static long lastReqAtMs;

    private MangaDexApi() { }

    private static SharedPreferences prefs() {
        return App.app.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
    }

    static boolean isSignedIn() {
        SharedPreferences p = prefs();
        String rt = p.getString("refresh_token", "");
        String at = p.getString("access_token", "");
        return !rt.isEmpty() || !at.isEmpty();
    }

    static String signedInUser() {
        return prefs().getString("username", "");
    }

    static synchronized void signOut() {
        prefs().edit().clear().apply();
    }

    /** Returns true ONLY for MangaDex API & Auth endpoints — never CDN or image hosts. */
    static boolean isAuthAllowedHost(String urlStr) {
        if (urlStr == null) return false;
        try {
            URL u = new URL(urlStr);
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            return "api.mangadex.org".equals(host) || "auth.mangadex.org".equals(host);
        } catch (Exception e) {
            return false;
        }
    }

    /** Enforces <= 4.3 req/s across all threads talking to MangaDex. */
    static void throttle() {
        long sleepMs = 0L;
        synchronized (RATE_LOCK) {
            long now = System.currentTimeMillis();
            long elapsed = now - lastReqAtMs;
            if (elapsed < MIN_INTERVAL_MS) {
                sleepMs = MIN_INTERVAL_MS - elapsed;
                lastReqAtMs = now + sleepMs;
            } else {
                lastReqAtMs = now;
            }
        }
        if (sleepMs > 0L) {
            try { Thread.sleep(sleepMs); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
    }

    private static synchronized String validAccessToken() {
        SharedPreferences p = prefs();
        String access = p.getString("access_token", "");
        long expiresAt = p.getLong("expires_at", 0L);
        if (!access.isEmpty() && System.currentTimeMillis() + 45_000L < expiresAt) {
            return access;
        }
        String refresh = p.getString("refresh_token", "");
        String clientId = p.getString("client_id", "");
        String clientSecret = p.getString("client_secret", "");
        if (refresh.isEmpty() || clientId.isEmpty() || clientSecret.isEmpty()) {
            return access;
        }
        try {
            if (refreshTokenLocked(refresh, clientId, clientSecret)) {
                return prefs().getString("access_token", "");
            }
        } catch (Exception ignored) { }
        return "";
    }

    private static boolean refreshTokenLocked(String refreshToken, String clientId, String clientSecret) throws IOException {
        throttle();
        String form = "grant_type=refresh_token"
            + "&refresh_token=" + Uri.encode(refreshToken)
            + "&client_id=" + Uri.encode(clientId)
            + "&client_secret=" + Uri.encode(clientSecret);
        HttpURLConnection c = openMdConn(TOKEN_URL, 8000, 12000, false);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream os = c.getOutputStream()) {
            os.write(form.getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = in == null ? "" : Sites.readAll(in);
        c.disconnect();
        if (code < 200 || code >= 300) return false;
        try {
            JSONObject j = new JSONObject(body);
            String newAt = j.optString("access_token");
            String newRt = j.optString("refresh_token", refreshToken);
            long expSec = j.optLong("expires_in", 900L);
            if (newAt.isEmpty()) return false;
            prefs().edit()
                .putString("access_token", newAt)
                .putString("refresh_token", newRt)
                .putLong("expires_at", System.currentTimeMillis() + expSec * 1000L)
                .apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Connects using MangaDex Personal Client OAuth2 credentials supplied by the user. */
    static String signInPersonalClient(String username, String password, String clientId, String clientSecret) throws Exception {
        String u = username == null ? "" : username.trim();
        String pw = password == null ? "" : password;
        String cid = clientId == null ? "" : clientId.trim();
        String csec = clientSecret == null ? "" : clientSecret.trim();
        if (u.isEmpty() || pw.isEmpty() || cid.isEmpty() || csec.isEmpty()) {
            throw new IOException("Completa usuario, contraseña, Client ID y Client Secret.");
        }
        throttle();
        String form = "grant_type=password"
            + "&username=" + Uri.encode(u)
            + "&password=" + Uri.encode(pw)
            + "&client_id=" + Uri.encode(cid)
            + "&client_secret=" + Uri.encode(csec);
        HttpURLConnection c = openMdConn(TOKEN_URL, 9000, 15000, false);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream os = c.getOutputStream()) {
            os.write(form.getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = in == null ? "" : Sites.readAll(in);
        c.disconnect();
        if (code < 200 || code >= 300) {
            String msg = "HTTP " + code;
            try {
                JSONObject err = new JSONObject(body);
                msg = err.optString("error_description", err.optString("error", msg));
            } catch (Exception ignored) { }
            throw new IOException(msg);
        }
        JSONObject j = new JSONObject(body);
        String at = j.optString("access_token");
        String rt = j.optString("refresh_token");
        long expSec = j.optLong("expires_in", 900L);
        if (at.isEmpty()) throw new IOException("Respuesta sin access_token");
        prefs().edit()
            .putString("username", u)
            .putString("client_id", cid)
            .putString("client_secret", csec)
            .putString("access_token", at)
            .putString("refresh_token", rt)
            .putLong("expires_at", System.currentTimeMillis() + expSec * 1000L)
            .apply();
        return u;
    }

    private static HttpURLConnection openMdConn(String url, int connectMs, int readMs, boolean withAuth) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(Warp.proxyFor("api.mangadex.org"));
        c.setConnectTimeout(NetSpeedGuard.connectTimeoutMs(connectMs));
        c.setReadTimeout(NetSpeedGuard.readTimeoutMs(readMs));
        c.setRequestProperty("User-Agent", USER_AGENT);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Accept-Encoding", "gzip, deflate");
        if (withAuth && isAuthAllowedHost(url)) {
            String tok = validAccessToken();
            if (!tok.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + tok);
        }
        return c;
    }

    /** Rate-limited HTTP GET for MangaDex endpoints with automatic 429 retry and WARP fallback. */
    static String get(String url, int connectMs, int readMs) throws IOException {
        if (!isAuthAllowedHost(url)) {
            return StremioAddons.httpGet(url, connectMs, readMs);
        }
        IOException lastErr = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            throttle();
            HttpURLConnection c = null;
            try {
                c = openMdConn(url, connectMs, readMs, true);
                int code = c.getResponseCode();
                if (code == 429) {
                    long waitMs = parseRetryAfterMs(c);
                    c.disconnect();
                    try { Thread.sleep(waitMs); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                    continue;
                }
                if (code == 401 && attempt == 0 && isSignedIn()) {
                    c.disconnect();
                    prefs().edit().putLong("expires_at", 0L).apply();
                    validAccessToken();
                    continue;
                }
                String body;
                if (code >= 400) {
                    InputStream err = c.getErrorStream();
                    body = err == null ? "" : Sites.readAll(err);
                } else {
                    body = Sites.readAll(NetSpeedGuard.openDecodedStream(c));
                }
                if (code >= 200 && code < 300) return body;
                lastErr = new IOException("HTTP " + code);
                if (code >= 500) {
                    try { Thread.sleep(350L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                    continue;
                }
                break;
            } catch (IOException e) {
                lastErr = e;
                // Retry once via direct Proxy.NO_PROXY or WARP if proxy failed
                try {
                    HttpURLConnection c2 = (HttpURLConnection) new URL(url).openConnection(
                        Warp.state == Warp.State.ON && Warp.port > 0 ? Warp.proxyFor("api.mangadex.org") : java.net.Proxy.NO_PROXY
                    );
                    c2.setConnectTimeout(NetSpeedGuard.connectTimeoutMs(connectMs));
                    c2.setReadTimeout(NetSpeedGuard.readTimeoutMs(readMs));
                    c2.setRequestProperty("User-Agent", USER_AGENT);
                    c2.setRequestProperty("Accept", "application/json");
                    c2.setRequestProperty("Accept-Encoding", "gzip, deflate");
                    if (isAuthAllowedHost(url)) {
                        String tok = validAccessToken();
                        if (!tok.isEmpty()) c2.setRequestProperty("Authorization", "Bearer " + tok);
                    }
                    int code2 = c2.getResponseCode();
                    if (code2 >= 200 && code2 < 300) {
                        String body = Sites.readAll(NetSpeedGuard.openDecodedStream(c2));
                        c2.disconnect();
                        return body;
                    }
                    c2.disconnect();
                } catch (Exception ignored) { }
            } finally {
                if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
            }
        }
        throw lastErr != null ? lastErr : new IOException("MangaDex error");
    }

    private static long parseRetryAfterMs(HttpURLConnection c) {
        try {
            String xrl = c.getHeaderField("X-RateLimit-Retry-After");
            if (xrl != null && !xrl.trim().isEmpty()) {
                long v = Long.parseLong(xrl.trim());
                long nowSec = System.currentTimeMillis() / 1000L;
                long waitSec = v > 1_000_000_000L ? Math.max(1L, v - nowSec) : Math.max(1L, v);
                return Math.min(waitSec * 1000L, 5000L);
            }
            String ra = c.getHeaderField("Retry-After");
            if (ra != null && !ra.trim().isEmpty()) {
                long sec = Long.parseLong(ra.trim());
                return Math.min(Math.max(400L, sec * 1000L), 5000L);
            }
        } catch (Exception ignored) { }
        return 1200L;
    }

    /**
     * Resolves the best matching MangaDex UUID by exact normalized title similarity
     * AND checking chapter availability (avoiding sequels/spinoffs like Ragnarok for Solo Leveling).
     */
    static String findBestMangaDexId(List<String> titles) {
        if (titles == null || titles.isEmpty()) return "";
        String bestAnyWithChapters = "";
        for (String rawTitle : titles) {
            if (rawTitle == null || rawTitle.trim().isEmpty()) continue;
            String wantNorm = norm(rawTitle);
            if (wantNorm.isEmpty()) continue;
            try {
                String url = "https://api.mangadex.org/manga?limit=8&title=" + Uri.encode(rawTitle.trim())
                    + "&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&order[relevance]=desc";
                String raw = get(url, 6000, 9000);
                JSONArray data = new JSONObject(raw).optJSONArray("data");
                if (data == null || data.length() == 0) continue;

                List<String> orderedIds = new ArrayList<>();
                // Pass 1: Exact normalized title match on title or altTitles
                for (int i = 0; i < data.length(); i++) {
                    JSONObject mo = data.getJSONObject(i);
                    if (hasExactTitleMatch(mo, wantNorm)) orderedIds.add(mo.optString("id"));
                }
                // Pass 2: Close match without sequels if not already queued
                for (int i = 0; i < data.length(); i++) {
                    JSONObject mo = data.getJSONObject(i);
                    String id = mo.optString("id");
                    if (!id.isEmpty() && !orderedIds.contains(id)) orderedIds.add(id);
                }

                for (String cand : orderedIds) {
                    if (cand.isEmpty()) continue;
                    try {
                        String probe = get("https://api.mangadex.org/manga/" + cand
                            + "/feed?limit=25&includeExternalUrl=0&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&order[volume]=asc&order[chapter]=asc", 5500, 8000);
                        JSONObject pj = new JSONObject(probe);
                        JSONArray pArr = pj.optJSONArray("data");
                        int validCount = 0;
                        float minCh = Float.MAX_VALUE;
                        for (int k = 0; pArr != null && k < pArr.length(); k++) {
                            JSONObject attr = pArr.getJSONObject(k).optJSONObject("attributes");
                            if (attr != null && attr.optInt("pages", 0) > 0 && attr.isNull("externalUrl")) {
                                validCount++;
                                float num = MangaManager.parseChapterFloat(attr.optString("chapter", ""));
                                if (num < minCh) minCh = num;
                            }
                        }
                        if (validCount > 0) {
                            if (minCh <= 1.5f) return cand;
                            if (bestAnyWithChapters.isEmpty()) bestAnyWithChapters = cand;
                        }
                    } catch (Exception ignored) { }
                }
            } catch (Exception ignored) { }
        }
        return bestAnyWithChapters;
    }

    private static boolean hasExactTitleMatch(JSONObject mo, String wantNorm) {
        JSONObject attr = mo.optJSONObject("attributes");
        if (attr == null) return false;
        JSONObject t = attr.optJSONObject("title");
        if (t != null) {
            for (java.util.Iterator<String> it = t.keys(); it.hasNext(); ) {
                if (wantNorm.equals(norm(t.optString(it.next())))) return true;
            }
        }
        JSONArray alts = attr.optJSONArray("altTitles");
        for (int i = 0; alts != null && i < alts.length(); i++) {
            JSONObject ao = alts.optJSONObject(i);
            if (ao == null) continue;
            for (java.util.Iterator<String> it = ao.keys(); it.hasNext(); ) {
                if (wantNorm.equals(norm(ao.optString(it.next())))) return true;
            }
        }
        return false;
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }

    /**
     * Fetches ALL chapters of a MangaDex title by paginating limit=500 with offset += 500
     * until total is reached (or up to 3000 items), sorted ascending from Volume/Chapter 1.
     */
    static List<MangaManager.ChapterEntry> fetchAllFeedChapters(String mdId, String displayMangaId) {
        if (mdId == null || !mdId.matches("[0-9a-fA-F-]{32,36}")) return Collections.emptyList();
        List<MangaManager.ChapterEntry> out = pullFeedPaginated(mdId, displayMangaId, true);
        MangaManager.normalizeAndSortChapters(out);
        boolean missingEarly = out.isEmpty() || MangaManager.parseChapterFloat(out.get(0).chapterNum) > 1.5f;
        if (missingEarly) {
            List<MangaManager.ChapterEntry> allLangs = pullFeedPaginated(mdId, displayMangaId, false);
            MangaManager.mergeMissingChapters(out, allLangs);
        }
        return out;
    }

    private static List<MangaManager.ChapterEntry> pullFeedPaginated(String mdId, String displayMangaId, boolean filterEsEn) {
        List<MangaManager.ChapterEntry> out = new ArrayList<>();
        int offset = 0;
        final int limit = 500;
        int total = Integer.MAX_VALUE;
        for (int page = 0; page < 6 && offset < total; page++) {
            try {
                String url = "https://api.mangadex.org/manga/" + mdId + "/feed?limit=" + limit
                    + "&offset=" + offset
                    + "&includeExternalUrl=0"
                    + "&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica"
                    + "&order[volume]=asc&order[chapter]=asc"
                    + (filterEsEn ? "&translatedLanguage[]=es&translatedLanguage[]=es-la&translatedLanguage[]=en" : "");
                String raw = get(url, 7000, 12000);
                JSONObject obj = new JSONObject(raw);
                total = obj.optInt("total", 0);
                JSONArray data = obj.optJSONArray("data");
                if (data == null || data.length() == 0) break;
                for (int i = 0; i < data.length(); i++) {
                    JSONObject c = data.getJSONObject(i);
                    JSONObject a = c.optJSONObject("attributes");
                    if (a == null) continue;
                    if (!a.isNull("externalUrl") && !a.optString("externalUrl").isEmpty()) continue;
                    if (a.optInt("pages", 0) <= 0) continue;
                    MangaManager.ChapterEntry ce = new MangaManager.ChapterEntry();
                    ce.id = c.optString("id");
                    ce.extId = "nexus-mangadex";
                    ce.mangaId = displayMangaId;
                    String rawCh = a.optString("chapter", "");
                    if ("null".equalsIgnoreCase(rawCh) || rawCh.trim().isEmpty()) {
                        String vol = a.optString("volume", "");
                        ce.chapterNum = (!vol.isEmpty() && !"null".equalsIgnoreCase(vol)) ? vol : "0";
                    } else {
                        ce.chapterNum = rawCh.trim();
                    }
                    String lang = a.optString("translatedLanguage", "es").toUpperCase(Locale.ROOT);
                    String ct = a.optString("title", "");
                    if ("null".equals(ct)) ct = "";
                    ce.title = ct.isEmpty() ? "[" + lang + "]" : ct + " [" + lang + "]";
                    ce.index = out.size();
                    if (!ce.id.isEmpty()) out.add(ce);
                }
                offset += limit;
                if (data.length() < limit) break;
            } catch (Exception e) {
                break;
            }
        }
        return out;
    }

    /** Resolves MangaDex at-home image CDN URLs cleanly (data-saver on slow connections). */
    static List<MangaManager.PageEntry> fetchAtHomePages(String chapterId, boolean preferDataSaver) throws Exception {
        if (chapterId == null || !chapterId.matches("[0-9a-fA-F-]{32,36}")) return Collections.emptyList();
        String raw = get("https://api.mangadex.org/at-home/server/" + chapterId, 7000, 12000);
        JSONObject j = new JSONObject(raw);
        String base = j.optString("baseUrl").replaceAll("/+$", "");
        JSONObject ch = j.optJSONObject("chapter");
        if (ch == null || base.isEmpty()) return Collections.emptyList();
        JSONArray dataArr = ch.optJSONArray("data");
        JSONArray saverArr = ch.optJSONArray("dataSaver");
        boolean useSaver = (preferDataSaver && saverArr != null && saverArr.length() > 0) || dataArr == null || dataArr.length() == 0;
        JSONArray arr = useSaver ? saverArr : dataArr;
        String dir = useSaver ? "data-saver" : "data";
        String hash = ch.optString("hash");
        if (arr == null || hash.isEmpty()) return Collections.emptyList();
        List<MangaManager.PageEntry> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            String fn = arr.optString(i);
            if (fn.isEmpty()) continue;
            MangaManager.PageEntry pe = new MangaManager.PageEntry();
            pe.url = base + "/" + dir + "/" + hash + "/" + fn;
            out.add(pe);
        }
        return out;
    }

    // ---- OAuth2 Personal Client Sign-In Dialog ----

    static void showAuthDialog(Activity a, Runnable onChanged) {
        if (a == null || a.isFinishing()) return;
        ScrollView sc = new ScrollView(a);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 18), Home.dp(a, 14), Home.dp(a, 18), Home.dp(a, 14));
        sc.addView(root);

        boolean connected = isSignedIn();
        TextView statusTv = new TextView(a);
        statusTv.setText(connected
            ? App.t(R.string.mangadex_status_connected, signedInUser().isEmpty() ? "Personal Client" : signedInUser())
            : App.t(R.string.mangadex_status_guest));
        statusTv.setTextColor(connected ? Home.GREEN : Home.AMBER);
        statusTv.setTextSize(13);
        statusTv.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        statusTv.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        statusTv.setBackground(cardBg(Home.CARD, connected ? 0x5534D399 : 0x55FBBF24, Home.dp(a, 12)));
        root.addView(statusTv);

        TextView helpTv = new TextView(a);
        helpTv.setText(App.t(R.string.mangadex_auth_help));
        helpTv.setTextColor(Home.MUTED);
        helpTv.setTextSize(12);
        helpTv.setPadding(0, Home.dp(a, 10), 0, Home.dp(a, 10));
        root.addView(helpTv);

        TextView openPortal = AddonPlayHelper.pillBtn(a, App.t(R.string.mangadex_open_portal), Home.CARD_HI, v -> {
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://mangadex.org/settings")));
            } catch (Exception ignored) { }
        });
        root.addView(openPortal);

        EditText userEt = styledInput(a, App.t(R.string.mangadex_user_hint), signedInUser(), false);
        EditText passEt = styledInput(a, App.t(R.string.mangadex_pass_hint), "", true);
        EditText cidEt = styledInput(a, "Client ID (Personal Client)", prefs().getString("client_id", ""), false);
        EditText csecEt = styledInput(a, "Client Secret (Personal Client)", "", true);

        root.addView(userEt);
        root.addView(passEt);
        root.addView(cidEt);
        root.addView(csecEt);

        AlertDialog.Builder b = new AlertDialog.Builder(a)
            .setTitle(App.t(R.string.mangadex_auth_title))
            .setView(sc)
            .setNegativeButton(App.t(R.string.home_close), null);

        if (connected) {
            b.setNeutralButton(App.t(R.string.mangadex_logout_btn), (d, w) -> {
                signOut();
                Toast.makeText(a, App.t(R.string.mangadex_logout_done), Toast.LENGTH_SHORT).show();
                if (onChanged != null) onChanged.run();
            });
        }

        b.setPositiveButton(App.t(R.string.mangadex_login_btn), null);
        AlertDialog dlg = b.create();
        dlg.show();

        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String u = userEt.getText().toString().trim();
            String pw = passEt.getText().toString();
            String cid = cidEt.getText().toString().trim();
            String csec = csecEt.getText().toString().trim();
            v.setEnabled(false);
            Toast.makeText(a, App.t(R.string.mangadex_connecting), Toast.LENGTH_SHORT).show();
            App.io.execute(() -> {
                try {
                    String logged = signInPersonalClient(u, pw, cid, csec);
                    a.runOnUiThread(() -> {
                        if (dlg.isShowing()) dlg.dismiss();
                        Toast.makeText(a, App.t(R.string.mangadex_login_ok, logged), Toast.LENGTH_LONG).show();
                        if (onChanged != null) onChanged.run();
                    });
                } catch (Exception ex) {
                    a.runOnUiThread(() -> {
                        v.setEnabled(true);
                        Toast.makeText(a, "MangaDex Auth: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            });
        });
    }

    private static EditText styledInput(Activity a, String hint, String val, boolean secret) {
        EditText et = new EditText(a);
        et.setHint(hint);
        et.setHintTextColor(Home.MUTED);
        et.setTextColor(Home.TEXT);
        et.setTextSize(13);
        et.setSingleLine();
        if (val != null && !val.isEmpty()) et.setText(val);
        if (secret) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setBackground(cardBg(Home.CARD, Home.BORDER, Home.dp(a, 10)));
        et.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Home.dp(a, 8);
        et.setLayoutParams(lp);
        return et;
    }

    private static android.graphics.drawable.GradientDrawable cardBg(int fill, int stroke, int radiusPx) {
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(fill);
        gd.setStroke(Math.max(1, radiusPx / 10), stroke);
        gd.setCornerRadius(radiusPx);
        return gd;
    }
}
