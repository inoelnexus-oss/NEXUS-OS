package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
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
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bidirectional Multi-Tracker Scrobbling Hub:
 * Combines Trakt.tv (Device Code OAuth + Scrobble), AniList (GraphQL Anime & Manga),
 * MyAnimeList v2 (Anime & Manga), alongside existing Simkl and PunchPlay.
 */
final class Trackers {
    private static final String PREF_TRAKT_TOKEN = "trakt_access_token";
    private static final String PREF_TRAKT_CID = "trakt_client_id";
    private static final String PREF_TRAKT_SECRET = "trakt_client_secret";
    private static final String PREF_AL_TOKEN = "anilist_access_token";
    private static final String PREF_AL_USER = "anilist_user_name";
    private static final String PREF_MAL_TOKEN = "mal_access_token";

    // Overridable endpoints for unit tests
    static String TRAKT_API = "https://api.trakt.tv";
    static String ANILIST_GQL = "https://graphql.anilist.co";
    static String MAL_API = "https://api.myanimelist.net/v2";

    static final String DEFAULT_TRAKT_CLIENT_ID = "0183a05ad97098d87287fe46da4ae286f434f32e8e951caad4cc147c947d79a3";

    private static final ExecutorService QUEUE = Executors.newSingleThreadExecutor();

    static String traktToken() { return App.prefs == null ? "" : App.prefs.getString(PREF_TRAKT_TOKEN, "").trim(); }
    static String traktClientId() {
        String custom = App.prefs == null ? "" : App.prefs.getString(PREF_TRAKT_CID, "").trim();
        return custom.isEmpty() ? DEFAULT_TRAKT_CLIENT_ID : custom;
    }
    static String anilistToken() { return App.prefs == null ? "" : App.prefs.getString(PREF_AL_TOKEN, "").trim(); }
    static String anilistUser() { return App.prefs == null ? "" : App.prefs.getString(PREF_AL_USER, "").trim(); }
    static String malToken() { return App.prefs == null ? "" : App.prefs.getString(PREF_MAL_TOKEN, "").trim(); }

    static boolean traktSignedIn() { return !traktToken().isEmpty(); }
    static boolean anilistSignedIn() { return !anilistToken().isEmpty(); }
    static boolean malSignedIn() { return !malToken().isEmpty(); }

    static int connectedCount() {
        int c = 0;
        if (Simkl.signedIn()) c++;
        if (PunchPlay.signedIn()) c++;
        if (traktSignedIn()) c++;
        if (anilistSignedIn()) c++;
        if (malSignedIn()) c++;
        return c;
    }

    static String summaryLabel() {
        int n = connectedCount();
        return n == 0 ? "Conectar Trakt / AniList / MAL" : n + " tracker(s) activos";
    }

    /** Builds a Trakt /scrobble/{action} JSON payload cleanly. */
    static JSONObject buildTraktPayload(String imdb, String title, int[] episode, double progress) {
        try {
            JSONObject body = new JSONObject().put("progress", Math.max(0.0, Math.min(100.0, progress)));
            JSONObject ids = new JSONObject();
            if (imdb != null && imdb.startsWith("tt")) ids.put("imdb", imdb);
            if (episode != null && episode.length >= 2) {
                JSONObject show = new JSONObject();
                if (title != null && !title.isEmpty()) show.put("title", title);
                if (ids.length() > 0) show.put("ids", ids);
                body.put("show", show);
                body.put("episode", new JSONObject().put("season", episode[0]).put("number", episode[1]));
            } else {
                JSONObject movie = new JSONObject();
                if (title != null && !title.isEmpty()) movie.put("title", title);
                if (ids.length() > 0) movie.put("ids", ids);
                body.put("movie", movie);
            }
            return body;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Builds AniList SaveMediaListEntry GraphQL query body. */
    static JSONObject buildAniListSavePayload(int mediaId, int progress, boolean completed) {
        try {
            String query = "mutation ($id: Int, $prog: Int, $status: MediaListStatus) { "
                + "SaveMediaListEntry(mediaId: $id, progress: $prog, status: $status) { id status progress } }";
            JSONObject vars = new JSONObject()
                .put("id", mediaId)
                .put("prog", Math.max(0, progress))
                .put("status", completed ? "COMPLETED" : "CURRENT");
            return new JSONObject().put("query", query).put("variables", vars);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Dispatches video playback progress across all signed-in trackers asynchronously. */
    static void scrobbleVideoAll(String action, String imdb, String title, int[] episode,
                                 long posMs, long durMs, boolean isAnime, String session) {
        double pct = durMs > 0 ? (posMs * 100.0 / durMs) : 0;
        // Simkl & PunchPlay preserve their own single-thread guards
        Simkl.scrobble(action, imdb, episode, pct);
        PunchPlay.scrobble(action, imdb, title, episode, posMs, durMs, session);

        if (!traktSignedIn() && !(isAnime && (anilistSignedIn() || malSignedIn()))) return;
        final String cleanTitle = title == null ? "" : title.replaceAll("\\s*·\\s*T\\d+\\s*E\\d+.*$", "").trim();

        QUEUE.execute(() -> {
            if (traktSignedIn()) {
                try {
                    String tAct = "start".equals(action) ? "start" : "pause".equals(action) ? "pause" : "stop";
                    JSONObject payload = buildTraktPayload(imdb, cleanTitle, episode, pct);
                    traktCall("POST", "/scrobble/" + tAct, payload.toString(), traktToken());
                } catch (Exception ignored) { }
            }
            if (isAnime && ("stop".equals(action) || pct >= 85.0)) {
                int epNum = episode != null && episode.length >= 2 ? episode[1] : 1;
                if (anilistSignedIn()) updateAniListProgress(cleanTitle, "ANIME", epNum);
                if (malSignedIn()) updateMalProgress(cleanTitle, "anime", epNum);
            }
        });
    }

    /** Updates AniList and MyAnimeList manga chapter progress when reading a manga chapter. */
    static void scrobbleMangaChapter(String mangaTitle, String chapterNumStr) {
        if (!anilistSignedIn() && !malSignedIn()) return;
        int chNum = parseChapterInt(chapterNumStr);
        if (chNum <= 0 || mangaTitle == null || mangaTitle.trim().isEmpty()) return;
        QUEUE.execute(() -> {
            if (anilistSignedIn()) updateAniListProgress(mangaTitle.trim(), "MANGA", chNum);
            if (malSignedIn()) updateMalProgress(mangaTitle.trim(), "manga", chNum);
        });
    }

    private static int parseChapterInt(String s) {
        if (s == null) return 0;
        String d = s.replaceAll("[^0-9.]", "");
        if (d.isEmpty()) return 0;
        try { return (int) Math.floor(Double.parseDouble(d)); } catch (Exception e) { return 0; }
    }

    private static void updateAniListProgress(String title, String mediaType, int progress) {
        try {
            String searchQ = "query ($q: String, $t: MediaType) { Media(search: $q, type: $t) { id episodes chapters } }";
            JSONObject searchReq = new JSONObject()
                .put("query", searchQ)
                .put("variables", new JSONObject().put("q", title).put("t", mediaType));
            String raw = postJson(ANILIST_GQL, searchReq.toString(), anilistToken());
            JSONObject media = new JSONObject(raw).optJSONObject("data");
            media = media == null ? null : media.optJSONObject("Media");
            if (media == null) return;
            int id = media.optInt("id", 0);
            int total = "ANIME".equals(mediaType) ? media.optInt("episodes", 0) : media.optInt("chapters", 0);
            if (id <= 0) return;
            boolean done = total > 0 && progress >= total;
            JSONObject saveReq = buildAniListSavePayload(id, progress, done);
            postJson(ANILIST_GQL, saveReq.toString(), anilistToken());
        } catch (Exception ignored) { }
    }

    private static void updateMalProgress(String title, String kind, int progress) {
        try {
            String sRaw = httpReq("GET", MAL_API + "/" + kind + "?q=" + Uri.encode(title) + "&limit=1", null, "Bearer " + malToken(), null);
            JSONArray data = new JSONObject(sRaw).optJSONArray("data");
            if (data == null || data.length() == 0) return;
            JSONObject node = data.getJSONObject(0).optJSONObject("node");
            if (node == null) return;
            int id = node.optInt("id", 0);
            if (id <= 0) return;
            String field = "anime".equals(kind) ? "num_watched_episodes=" : "num_chapters_read=";
            String body = "status=" + ("anime".equals(kind) ? "watching" : "reading") + "&" + field + progress;
            httpReq("PATCH", MAL_API + "/" + kind + "/" + id + "/my_list_status", body,
                "Bearer " + malToken(), "application/x-www-form-urlencoded");
        } catch (Exception ignored) { }
    }

    static String traktCall(String method, String path, String jsonBody, String token) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(TRAKT_API + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("trakt-api-version", "2");
        c.setRequestProperty("trakt-api-key", traktClientId());
        if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        if (jsonBody != null) {
            c.setDoOutput(true);
            try (OutputStream os = c.getOutputStream()) { os.write(jsonBody.getBytes(StandardCharsets.UTF_8)); }
        }
        try (InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream()) {
            return readAll(in);
        } finally {
            c.disconnect();
        }
    }

    static String postJson(String url, String body, String bearerToken) throws IOException {
        return httpReq("POST", url, body, "Bearer " + bearerToken, "application/json");
    }

    static String httpReq(String method, String url, String body, String authHeader, String contentType) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setRequestProperty("Accept", "application/json");
        if (authHeader != null && !authHeader.isEmpty()) c.setRequestProperty("Authorization", authHeader);
        if (body != null) {
            c.setDoOutput(true);
            if (contentType != null) c.setRequestProperty("Content-Type", contentType);
            try (OutputStream os = c.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        try (InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream()) {
            return readAll(in);
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    // ---- Hub & Connect Dialogs ----

    static void showHubDialog(Activity a, Runnable onChanged) {
        if (a == null || a.isFinishing()) return;
        ScrollView sv = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Home.BG);
        box.setPadding(Home.dp(a, 16), Home.dp(a, 14), Home.dp(a, 16), Home.dp(a, 14));
        sv.addView(box);

        AlertDialog[] holder = new AlertDialog[1];
        addTrackerRow(a, box, "Trakt.tv", traktSignedIn() ? "Conectado ✓" : "Desconectado", traktSignedIn(), () -> {
            if (holder[0] != null) holder[0].dismiss();
            if (traktSignedIn()) {
                App.prefs.edit().remove(PREF_TRAKT_TOKEN).apply();
                Toast.makeText(a, "Trakt desconectado", Toast.LENGTH_SHORT).show();
                if (onChanged != null) onChanged.run();
            } else showTraktDialog(a, onChanged);
        });
        addTrackerRow(a, box, "AniList (Anime + Manga)", anilistSignedIn() ? ("✓ " + (anilistUser().isEmpty() ? "Conectado" : anilistUser())) : "Desconectado", anilistSignedIn(), () -> {
            if (holder[0] != null) holder[0].dismiss();
            if (anilistSignedIn()) {
                App.prefs.edit().remove(PREF_AL_TOKEN).remove(PREF_AL_USER).apply();
                Toast.makeText(a, "AniList desconectado", Toast.LENGTH_SHORT).show();
                if (onChanged != null) onChanged.run();
            } else showTokenDialog(a, "AniList Token (anilist.co/settings/developer)", PREF_AL_TOKEN, true, onChanged);
        });
        addTrackerRow(a, box, "MyAnimeList v2", malSignedIn() ? "Conectado ✓" : "Desconectado", malSignedIn(), () -> {
            if (holder[0] != null) holder[0].dismiss();
            if (malSignedIn()) {
                App.prefs.edit().remove(PREF_MAL_TOKEN).apply();
                Toast.makeText(a, "MyAnimeList desconectado", Toast.LENGTH_SHORT).show();
                if (onChanged != null) onChanged.run();
            } else showTokenDialog(a, "MyAnimeList OAuth2 Bearer Token", PREF_MAL_TOKEN, false, onChanged);
        });
        addTrackerRow(a, box, "Simkl", Simkl.signedIn() ? "Conectado ✓" : "Desconectado", Simkl.signedIn(), () -> {
            if (holder[0] != null) holder[0].dismiss();
            if (a instanceof Home) {
                if (Simkl.signedIn()) { Simkl.signOut(); if (onChanged != null) onChanged.run(); }
                else ((Home) a).simklDialog();
            }
        });
        addTrackerRow(a, box, "PunchPlay", PunchPlay.signedIn() ? "Conectado ✓" : "Desconectado", PunchPlay.signedIn(), () -> {
            if (holder[0] != null) holder[0].dismiss();
            if (a instanceof Home) {
                if (PunchPlay.signedIn()) { PunchPlay.signOut(); if (onChanged != null) onChanged.run(); }
                else ((Home) a).punchPlayDialog();
            }
        });

        holder[0] = new AlertDialog.Builder(a)
            .setTitle("🔄 Trackers & Scrobbling Bidireccional")
            .setView(sv)
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private static void addTrackerRow(Activity a, LinearLayout box, String name, String status, boolean active, Runnable click) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));
        row.setMinimumHeight(Home.dp(a, 52));
        row.setBackground(Home.roundedCard(Home.CARD, active ? Home.GREEN : Home.BORDER, Home.dp(a, 12)));
        row.setFocusable(true);
        row.setClickable(true);
        row.setContentDescription(name + " " + status);
        row.setOnClickListener(v -> click.run());

        TextView tv = new TextView(a);
        tv.setText(name);
        tv.setTextColor(Home.TEXT);
        tv.setTextSize(14);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView st = new TextView(a);
        st.setText(status);
        st.setTextColor(active ? Home.GREEN : Home.ACCENT_LIGHT);
        st.setTextSize(12);
        row.addView(st);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Home.dp(a, 8);
        box.addView(row, lp);
    }

    private static void showTraktDialog(Activity a, Runnable onSaved) {
        EditText cidIn = new EditText(a);
        cidIn.setHint("Trakt Client ID (opcional, hay uno incluido)");
        cidIn.setText(App.prefs.getString(PREF_TRAKT_CID, ""));
        cidIn.setTextColor(Home.TEXT);
        cidIn.setHintTextColor(Home.MUTED);

        EditText tokIn = new EditText(a);
        tokIn.setHint("Pega tu Trakt Access Token o genera código abajo");
        tokIn.setTextColor(Home.TEXT);
        tokIn.setHintTextColor(Home.MUTED);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Home.dp(a, 16), Home.dp(a, 12), Home.dp(a, 16), Home.dp(a, 12));
        box.addView(cidIn);
        box.addView(tokIn);

        TextView codeTv = new TextView(a);
        codeTv.setTextColor(Home.ACCENT_LIGHT);
        codeTv.setTextSize(15);
        codeTv.setPadding(0, Home.dp(a, 8), 0, Home.dp(a, 4));
        box.addView(codeTv);

        new AlertDialog.Builder(a)
            .setTitle("Conectar Trakt.tv")
            .setView(box)
            .setPositiveButton(R.string.home_save, (d, w) -> {
                String cid = cidIn.getText().toString().trim();
                String tok = tokIn.getText().toString().trim();
                if (!cid.isEmpty()) App.prefs.edit().putString(PREF_TRAKT_CID, cid).apply();
                if (!tok.isEmpty()) {
                    App.prefs.edit().putString(PREF_TRAKT_TOKEN, tok).apply();
                    Toast.makeText(a, "Trakt conectado ✓", Toast.LENGTH_SHORT).show();
                    if (onSaved != null) onSaved.run();
                }
            })
            .setNeutralButton("Código Device PIN", (d, w) -> {
                String cid = cidIn.getText().toString().trim();
                if (!cid.isEmpty()) App.prefs.edit().putString(PREF_TRAKT_CID, cid).apply();
                startTraktDeviceFlow(a, onSaved);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private static void startTraktDeviceFlow(Activity a, Runnable onSaved) {
        TextView msg = new TextView(a);
        msg.setText("Solicitando código de vinculación en trakt.tv/activate...");
        msg.setTextColor(Home.TEXT);
        msg.setPadding(Home.dp(a, 18), Home.dp(a, 14), Home.dp(a, 18), Home.dp(a, 14));
        boolean[] open = {true};
        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle("Trakt.tv PIN")
            .setView(msg)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        dlg.setOnDismissListener(d -> open[0] = false);
        dlg.show();

        App.io.execute(() -> {
            try {
                String raw = traktCall("POST", "/oauth/device/code",
                    new JSONObject().put("client_id", traktClientId()).toString(), null);
                JSONObject j = new JSONObject(raw);
                String devCode = j.optString("device_code");
                String userCode = j.optString("user_code");
                String verify = j.optString("verification_url", "https://trakt.tv/activate");
                int interval = Math.max(3, j.optInt("interval", 5));
                if (devCode.isEmpty()) {
                    a.runOnUiThread(() -> msg.setText("Trakt rechazó el Client ID. Configura tu Client ID o pega el Token manual."));
                    return;
                }
                a.runOnUiThread(() -> msg.setText("1) Abre " + verify + "\n2) Introduce el código:\n\n" + userCode));
                for (int i = 0; i < 40 && open[0]; i++) {
                    Thread.sleep(interval * 1000L);
                    if (!open[0]) return;
                    String pollRaw = traktCall("POST", "/oauth/device/token",
                        new JSONObject().put("code", devCode).put("client_id", traktClientId())
                            .put("client_secret", App.prefs.getString(PREF_TRAKT_SECRET, "")).toString(), null);
                    JSONObject pj = new JSONObject(pollRaw);
                    String acc = pj.optString("access_token");
                    if (!acc.isEmpty()) {
                        App.prefs.edit().putString(PREF_TRAKT_TOKEN, acc).apply();
                        a.runOnUiThread(() -> {
                            dlg.dismiss();
                            Toast.makeText(a, "Trakt conectado ✓", Toast.LENGTH_SHORT).show();
                            if (onSaved != null) onSaved.run();
                        });
                        return;
                    }
                }
            } catch (Exception e) {
                a.runOnUiThread(() -> msg.setText("Error: " + e.getMessage()));
            }
        });
    }

    private static void showTokenDialog(Activity a, String title, String prefKey, boolean verifyAniList, Runnable onSaved) {
        EditText et = new EditText(a);
        et.setHint("Pega tu Access Token aquí");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        et.setText(App.prefs.getString(prefKey, ""));
        new AlertDialog.Builder(a)
            .setTitle(title)
            .setView(WebActivity.box(a, et))
            .setPositiveButton(R.string.home_save, (d, w) -> {
                String tok = et.getText().toString().trim();
                App.prefs.edit().putString(prefKey, tok).apply();
                if (verifyAniList && !tok.isEmpty()) {
                    App.io.execute(() -> {
                        try {
                            String raw = postJson(ANILIST_GQL, new JSONObject().put("query", "{ Viewer { name } }").toString(), tok);
                            JSONObject viewer = new JSONObject(raw).optJSONObject("data");
                            viewer = viewer == null ? null : viewer.optJSONObject("Viewer");
                            String uname = viewer == null ? "" : viewer.optString("name");
                            if (!uname.isEmpty()) App.prefs.edit().putString(PREF_AL_USER, uname).apply();
                        } catch (Exception ignored) { }
                        a.runOnUiThread(() -> {
                            Toast.makeText(a, "Guardado ✓", Toast.LENGTH_SHORT).show();
                            if (onSaved != null) onSaved.run();
                        });
                    });
                } else {
                    if (onSaved != null) onSaved.run();
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }
}
