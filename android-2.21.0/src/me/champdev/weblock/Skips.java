package me.champdev.weblock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Where an episode's (or movie's) intro, recap, credits and next-episode preview are: TheIntroDB by TMDB id, else AniSkip by
 * MyAnimeList id for anime. Both are free and need no key. Times are in the release those sites timed; a site's copy may
 * be a few seconds off.
 */
final class Skips {
    static final class Part {
        final String kind;      // intro, recap, credits, preview
        final long start, end;  // ms; end -1 = to the end of the video

        Part(String kind, long start, long end) {
            this.kind = kind;
            this.start = start;
            this.end = end;
        }

        boolean closing() {
            return kind.equals("credits") || kind.equals("preview");
        }

        /** Credits come near the end. TheIntroDB also lists opening titles as "credits" (Death Note: 0:00 to 2:03). */
        boolean usable(long duration) {
            return !closing() || start >= duration * 2 / 3;
        }

        boolean has(long pos, long duration) {
            return usable(duration) && pos >= start && pos < (end < 0 ? duration : end);
        }
    }

    private static final String PREF_USER_SKIPS = "user_custom_skips_v1";

    static void saveUserSkip(String titleId, int season, int episode, Part part) {
        if (titleId == null || titleId.isEmpty() || part == null || App.prefs == null) return;
        try {
            String epKey = titleId + ":" + Math.max(0, season) + ":" + Math.max(0, episode);
            JSONObject all = new JSONObject(App.prefs.getString(PREF_USER_SKIPS, "{}"));
            JSONArray arr = all.optJSONArray(epKey);
            if (arr == null) arr = new JSONArray();
            arr.put(new JSONObject().put("k", part.kind).put("s", part.start).put("e", part.end));
            all.put(epKey, arr);
            App.prefs.edit().putString(PREF_USER_SKIPS, all.toString()).apply();
        } catch (Exception ignored) { }
    }

    static List<Part> userSkips(String titleId, int season, int episode) {
        List<Part> out = new ArrayList<>();
        if (titleId == null || titleId.isEmpty() || App.prefs == null) return out;
        try {
            String epKey = titleId + ":" + Math.max(0, season) + ":" + Math.max(0, episode);
            JSONObject all = new JSONObject(App.prefs.getString(PREF_USER_SKIPS, "{}"));
            JSONArray arr = all.optJSONArray(epKey);
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Part(o.optString("k", "intro"), o.optLong("s"), o.optLong("e", -1)));
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** Off the main thread. season and episode 0 for a movie. Combines TheIntroDB, AniSkip & user-submitted skips. */
    static List<Part> find(Catalog.Title t, int season, int episode) {
        List<Part> out = new ArrayList<>();
        if (t == null) return out;
        out.addAll(userSkips(t.id, season, episode));
        if ((t.tmdb == null || t.tmdb.isEmpty()) && t.id != null && t.id.startsWith("tt")) {
            Catalog.fill(t);
        }
        if (!t.tmdb.isEmpty())
            out.addAll(introDb(Catalog.get("https://api.theintrodb.org/v2/media?tmdb_id=" + t.tmdb + (episode > 0 ? "&season=" + Math.max(1, season) + "&episode=" + episode : ""), true)));
        if (out.isEmpty() && t.anime && episode > 0) {
            Map<String, String> ids = Catalog.animeEntry(t, season, episode);
            if (ids.containsKey("mal"))
                out.addAll(aniSkip(Catalog.get("https://api.aniskip.com/v2/skip-times/" + ids.get("mal") + "/" + ids.get("episode")
                    + "?types=op&types=ed&types=mixed-op&types=mixed-ed&types=recap&episodeLength=0", true)));
        }
        return out;
    }

    /** {"intro":[{"start_ms":null,"end_ms":112303}],"credits":[{"start_ms":3084906,"end_ms":null}], "recap": ..., "preview": ...} */
    static List<Part> introDb(String json) {
        List<Part> out = new ArrayList<>();
        if (json == null) return out;
        try {
            JSONObject o = new JSONObject(json);
            for (String kind : new String[]{"recap", "intro", "credits", "preview"}) {
                JSONArray a = o.optJSONArray(kind);
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject p = a.getJSONObject(i);
                    long start = p.isNull("start_ms") ? 0 : p.getLong("start_ms"), end = p.isNull("end_ms") ? -1 : p.getLong("end_ms");
                    if (end < 0 || end > start) out.add(new Part(kind, start, end));
                }
            }
        } catch (JSONException ignored) { }
        return out;
    }

    /** {"found":true,"results":[{"interval":{"startTime":1.35,"endTime":91.35},"skipType":"op"}, ...]} (seconds) */
    static List<Part> aniSkip(String json) {
        List<Part> out = new ArrayList<>();
        if (json == null) return out;
        try {
            JSONArray a = new JSONObject(json).optJSONArray("results");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject r = a.getJSONObject(i), in = r.getJSONObject("interval");
                String type = r.optString("skipType");
                String kind = type.endsWith("op") ? "intro" : type.endsWith("ed") ? "credits" : type.equals("recap") ? "recap" : null;
                if (kind != null) out.add(new Part(kind, Math.round(in.getDouble("startTime") * 1000), Math.round(in.getDouble("endTime") * 1000)));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    /** SponsorBlock segments for YouTube videos (sponsors, self-promo, intros, outros) with zero ads. */
    static List<Part> sponsorBlock(String ytId) {
        List<Part> out = new ArrayList<>();
        if (ytId == null || ytId.trim().isEmpty()) return out;
        try {
            String url = "https://sponsor.ajay.app/api/skipSegments?videoID=" + android.net.Uri.encode(ytId.trim())
                + "&categories=" + android.net.Uri.encode("[\"sponsor\",\"selfpromo\",\"interaction\",\"intro\",\"outro\",\"music_offtopic\"]");
            String raw = Catalog.get(url, true);
            if (raw == null || !raw.trim().startsWith("[")) return out;
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                JSONArray seg = o.optJSONArray("segment");
                if (seg == null || seg.length() < 2) continue;
                long s = Math.round(seg.optDouble(0) * 1000);
                long e = Math.round(seg.optDouble(1) * 1000);
                if (e <= s) continue;
                String cat = o.optString("category", "sponsor");
                String kind = "intro".equals(cat) ? "intro"
                    : "outro".equals(cat) ? "credits"
                    : "sponsor";
                out.add(new Part(kind, s, e));
            }
        } catch (Exception ignored) { }
        return out;
    }
}
