package me.champdev.weblock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full Seanime Extension Manager & Marketplace Client:
 * - Browses live Marketplace (`Bas1874/Seanime-Marketplace`) + custom marketplaces
 * - Installs `.js` and `.ts` extensions from manifest URL, pasted JSON, or raw script
 * - Compiles TypeScript once via bundled `typescript.js.gz` and caches JS on disk
 * - Manages `userConfig` preferences (`$getUserPreference`)
 * - Executes `onlinestream-provider`, `anime-torrent-provider`, `manga-provider`, and `custom-source`
 */
final class SeanimeExtensions {
    static final String PREF_KEY = "seanime_exts_v1";
    static final String PREF_USERCFG = "seanime_usercfg_v1";
    static final String MARKETPLACE_URL = "https://raw.githubusercontent.com/Bas1874/Seanime-Marketplace/main/Marketplace/Main.json";

    static final String TYPE_ONLINESTREAM = "onlinestream-provider";
    static final String TYPE_TORRENT = "anime-torrent-provider";
    static final String TYPE_MANGA = "manga-provider";
    static final String TYPE_CUSTOM = "custom-source";
    static final String TYPE_PLUGIN = "plugin";

    static final class ConfigOption {
        String value = "", label = "";
    }

    static final class ConfigField {
        String name = "", label = "", type = "text", defaultVal = "";
        final List<ConfigOption> options = new ArrayList<>();
    }

    static final class Extension {
        String id = "", name = "", description = "", version = "1.0.0", author = "";
        String type = TYPE_ONLINESTREAM, language = "javascript", lang = "en", icon = "";
        String manifestURI = "", payloadURI = "";
        boolean enabled = true;
        final List<ConfigField> configFields = new ArrayList<>();
        String rawManifest = "";

        String typeLabel() {
            switch (type) {
                case TYPE_ONLINESTREAM: return "OnlineStream";
                case TYPE_TORRENT: return "Torrents";
                case TYPE_MANGA: return "Manga";
                case TYPE_CUSTOM: return "CustomSource";
                case TYPE_PLUGIN: return "Plugin";
                default: return type;
            }
        }
    }

    // ---- Typed Execution Models ----

    static final class OnlineResult {
        String id = "", title = "", url = "", subOrDub = "";
    }

    static final class OnlineEpisode {
        String id = "", title = "", url = "";
        int number;
        boolean isFiller;
        String rawJson = "{}";
    }

    static final class SubTrack {
        String id = "", url = "", language = "";
        boolean isDefault;
    }

    static final class VideoSource {
        String url = "", type = "hls", quality = "", label = "";
        final List<SubTrack> subtitles = new ArrayList<>();
    }

    static final class EpisodeServerResult {
        String server = "";
        final Map<String, String> headers = new LinkedHashMap<>();
        final List<VideoSource> videoSources = new ArrayList<>();
    }

    static final class TorrentResult {
        String name = "", date = "", size = "", downloadUrl = "", magnetLink = "", infoHash = "", resolution = "", releaseGroup = "";
        int seeders, leechers, episodeNumber = -1;
        boolean isBatch;
        String rawJson = "{}";
    }

    static final class MangaResult {
        String id = "", title = "", image = "", year = "", synonyms = "";
    }

    static final class ChapterResult {
        String id = "", title = "", chapter = "", url = "";
        int index;
    }

    static final class PageResult {
        String url = "";
        int index;
        final Map<String, String> headers = new LinkedHashMap<>();
    }

    private static List<Extension> cache;
    private static final String PREF_SEEDED = "seanime_defaults_seeded_v9";
    private static final String PREF_MARKET_SEEDED = "seanime_market_synced_v5";
    private static volatile boolean builtinsReconciled;

    static synchronized void seedDefaultExtensions() {
        boolean firstRun = !App.prefs.getBoolean(PREF_SEEDED, false);
        if (!builtinsReconciled || firstRun) {
            builtinsReconciled = true;
            App.prefs.edit().putBoolean(PREF_SEEDED, true).apply();
            List<Extension> all = list();
            boolean changed = false;

            String[][] builtins = {
                {
                    "nexus-nyaa-tosho",
                    "Nyaa & Knaben Anime Torrents",
                    "anime-torrent-provider",
                    "Streams y torrents de anime ultrarrápidos desde Nyaa, AniDex y Knaben",
                    "class Provider {\n"
                    + "  getSettings() { return { canSearch: true, supportsAdult: false, smartSearchFilters: ['episodeNumber','resolution'] }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? opts.query : '';\n"
                    + "    var ep = (opts && opts.episodeNumber > 0) ? (' ' + String(opts.episodeNumber).padStart(2,'0')) : '';\n"
                    + "    var r = await fetch('https://api.knaben.org/v1', {\n"
                    + "      method: 'POST', timeout: 5500,\n"
                    + "      headers: { 'Content-Type': 'application/json' },\n"
                    + "      body: JSON.stringify({ query: (q + ep).trim(), order_by: 'seeders', order_direction: 'desc', hide_unsafe: true, size: 25 })\n"
                    + "    });\n"
                    + "    var j = await r.json();\n"
                    + "    var arr = (j && j.hits) || [];\n"
                    + "    return arr.map(function(x){\n"
                    + "      var t = x.title || 'Torrent';\n"
                    + "      var sz = Number(x.bytes || 0);\n"
                    + "      return {\n"
                    + "        name: t,\n"
                    + "        date: (x.date || '').slice(0,10),\n"
                    + "        size: sz,\n"
                    + "        formattedSize: sz > 0 ? (sz >= 1073741824 ? (sz/1073741824).toFixed(2)+' GB' : Math.round(sz/1048576)+' MB') : '',\n"
                    + "        seeders: Number(x.seeders || 0),\n"
                    + "        leechers: Number(x.peers || 0),\n"
                    + "        downloadUrl: '',\n"
                    + "        magnetLink: x.magnetUrl || ('magnet:?xt=urn:btih:' + (x.hash||'') + '&dn=' + encodeURIComponent(t)),\n"
                    + "        infoHash: (x.hash || '').toLowerCase(),\n"
                    + "        resolution: /2160p|4k/i.test(t) ? '2160p' : /1080p/i.test(t) ? '1080p' : '720p',\n"
                    + "        releaseGroup: x.tracker || 'Nyaa',\n"
                    + "        isBatch: /batch|complete/i.test(t)\n"
                    + "      };\n"
                    + "    });\n"
                    + "  }\n"
                    + "  async getLatest() { return await this.search({ query: '1080p' }); }\n"
                    + "  async getTorrentMagnetLink(t) { return (t && t.magnetLink) || ''; }\n"
                    + "  async getTorrentInfoHash(t) { return (t && t.infoHash) || ''; }\n"
                    + "}"
                },
                {
                    "nexus-yts-apibay",
                    "YTS & PirateBay Torrents",
                    "anime-torrent-provider",
                    "Torrents 1080p/4K para películas, series y animación desde YTS y Apibay",
                    "class Provider {\n"
                    + "  getSettings() { return { canSearch: true, supportsAdult: false }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? opts.query : '';\n"
                    + "    var out = [];\n"
                    + "    try {\n"
                    + "      var r1 = await fetch('https://movies-api.accel.li/api/v2/list_movies.json?query_term=' + encodeURIComponent(q) + '&limit=8&sort_by=seeds', { timeout: 5500 });\n"
                    + "      var j1 = await r1.json();\n"
                    + "      var movies = (j1 && j1.data && j1.data.movies) || [];\n"
                    + "      movies.forEach(function(m){\n"
                    + "        (m.torrents || []).forEach(function(t){\n"
                    + "          out.push({ name: m.title_long + ' [' + t.quality + ']', formattedSize: t.size || '', seeders: Number(t.seeds||0), leechers: Number(t.peers||0), infoHash: t.hash || '', magnetLink: 'magnet:?xt=urn:btih:' + (t.hash||'') + '&dn=' + encodeURIComponent(m.title_long), resolution: t.quality || '1080p', releaseGroup: 'YTS' });\n"
                    + "        });\n"
                    + "      });\n"
                    + "    } catch(e) {}\n"
                    + "    try {\n"
                    + "      var r2 = await fetch('https://apibay.org/q.php?q=' + encodeURIComponent(q), { timeout: 5500 });\n"
                    + "      var a2 = await r2.json();\n"
                    + "      if (Array.isArray(a2)) a2.slice(0, 12).forEach(function(x){\n"
                    + "        if (!x.info_hash || /^0+$/.test(x.info_hash)) return;\n"
                    + "        out.push({ name: x.name, formattedSize: x.size ? (Math.round(Number(x.size)/1048576)+' MB') : '', seeders: Number(x.seeders||0), leechers: Number(x.leechers||0), infoHash: x.info_hash, magnetLink: 'magnet:?xt=urn:btih:' + x.info_hash + '&dn=' + encodeURIComponent(x.name), resolution: /2160p|4k/i.test(x.name) ? '2160p' : /1080p/i.test(x.name) ? '1080p' : '720p', releaseGroup: 'Apibay' });\n"
                    + "      });\n"
                    + "    } catch(e) {}\n"
                    + "    return out;\n"
                    + "  }\n"
                    + "  async getLatest() { return await this.search({ query: '2025' }); }\n"
                    + "  async getTorrentMagnetLink(t) { return (t && t.magnetLink) || ''; }\n"
                    + "  async getTorrentInfoHash(t) { return (t && t.infoHash) || ''; }\n"
                    + "}"
                },
                {
                    "nexus-mangadex",
                    "MangaDex Global (ES/EN)",
                    "manga-provider",
                    "Catálogo y lector oficial de manga en vivo vía API de MangaDex (Español, Latino e Inglés)",
                    "class Provider {\n"
                    + "  getSettings() { return { supportsMultiLanguage: true }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? String(opts.query).trim() : '';\n"
                    + "    var url = 'https://api.mangadex.org/manga?limit=24&includes[]=cover_art&contentRating[]=safe&contentRating[]=suggestive';\n"
                    + "    if (q === '@cat:spanish') {\n"
                    + "      url += '&availableTranslatedLanguage[]=es&availableTranslatedLanguage[]=es-la&order[followedCount]=desc';\n"
                    + "    } else if (q === '@cat:latest') {\n"
                    + "      url += '&availableTranslatedLanguage[]=es&availableTranslatedLanguage[]=es-la&availableTranslatedLanguage[]=en&order[latestUploadedChapter]=desc';\n"
                    + "    } else if (q === '@cat:action') {\n"
                    + "      url += '&includedTags[]=391b0423-d847-456f-aff0-8b0cfc03066b&order[followedCount]=desc';\n"
                    + "    } else if (q === '@cat:manhwa') {\n"
                    + "      url += '&originalLanguage[]=ko&order[followedCount]=desc';\n"
                    + "    } else if (!q || q === '@cat:popular') {\n"
                    + "      url += '&order[followedCount]=desc';\n"
                    + "    } else {\n"
                    + "      url += '&title=' + encodeURIComponent(q) + '&order[relevance]=desc';\n"
                    + "    }\n"
                    + "    var r = await fetch(url, { timeout: 7000 });\n"
                    + "    var j = await r.json();\n"
                    + "    return ((j && j.data) || []).map(function(m){\n"
                    + "      var t = (m.attributes && m.attributes.title) || {};\n"
                    + "      var title = t.es || t['es-la'] || t.en || t['ja-ro'] || Object.values(t)[0] || m.id;\n"
                    + "      var rel = (m.relationships || []).find(function(x){ return x.type === 'cover_art'; });\n"
                    + "      var fn = rel && rel.attributes && rel.attributes.fileName;\n"
                    + "      return { id: m.id, title: title, image: fn ? ('https://uploads.mangadex.org/covers/' + m.id + '/' + fn + '.256.jpg') : '', year: (m.attributes && m.attributes.year) || 0 };\n"
                    + "    });\n"
                    + "  }\n"
                    + "  async findChapters(mangaId) {\n"
                    + "    async function pull(withLang) {\n"
                    + "      var all = [], offset = 0, limit = 500, total = 9999;\n"
                    + "      for (var p = 0; p < 6 && offset < total; p++) {\n"
                    + "        var u = 'https://api.mangadex.org/manga/' + mangaId + '/feed?limit=' + limit + '&offset=' + offset + '&includeExternalUrl=0&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&order[volume]=asc&order[chapter]=asc';\n"
                    + "        if (withLang) u += '&translatedLanguage[]=es&translatedLanguage[]=es-la&translatedLanguage[]=en';\n"
                    + "        var r = await fetch(u, { timeout: 9000 });\n"
                    + "        var j = await r.json();\n"
                    + "        total = Number((j && j.total) || 0);\n"
                    + "        var batch = ((j && j.data) || []);\n"
                    + "        if (!batch.length) break;\n"
                    + "        batch.forEach(function(c){\n"
                    + "          var a = c.attributes || {};\n"
                    + "          if (!a.externalUrl && Number(a.pages || 0) > 0) all.push(c);\n"
                    + "        });\n"
                    + "        offset += limit;\n"
                    + "        if (batch.length < limit) break;\n"
                    + "      }\n"
                    + "      return all;\n"
                    + "    }\n"
                    + "    var arr = await pull(true);\n"
                    + "    if (!arr.length) arr = await pull(false);\n"
                    + "    return arr.map(function(c, i){\n"
                    + "      var a = c.attributes || {};\n"
                    + "      var lang = (a.translatedLanguage || 'es').toUpperCase();\n"
                    + "      var ch = a.chapter ? String(a.chapter) : String(a.volume || (i+1));\n"
                    + "      return { id: c.id, title: (a.title ? a.title + ' [' + lang + ']' : '[' + lang + ']'), chapter: ch, index: i };\n"
                    + "    });\n"
                    + "  }\n"
                    + "  async findChapterPages(chId) {\n"
                    + "    var r = await fetch('https://api.mangadex.org/at-home/server/' + chId, { timeout: 8000 });\n"
                    + "    var j = await r.json();\n"
                    + "    var base = j.baseUrl || '', ch = j.chapter || {};\n"
                    + "    if (!base || !ch.hash) return [];\n"
                    + "    var dataArr = Array.isArray(ch.data) ? ch.data : [];\n"
                    + "    var saverArr = Array.isArray(ch.dataSaver) ? ch.dataSaver : [];\n"
                    + "    var saver = (!dataArr.length && saverArr.length > 0);\n"
                    + "    var arr = saver ? saverArr : dataArr;\n"
                    + "    var dir = saver ? 'data-saver' : 'data';\n"
                    + "    return arr.map(function(f, i){ return { url: base + '/' + dir + '/' + ch.hash + '/' + f, index: i }; });\n"
                    + "  }\n"
                    + "}"
                },
                {
                    "nexus-mangadex-es",
                    "MangaDex Español HD",
                    "manga-provider",
                    "Catálogo exclusivo de manga y manhwa traducidos al Español / Latino con capítulos HD",
                    "class Provider {\n"
                    + "  getSettings() { return { supportsMultiLanguage: false }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? String(opts.query).trim() : '';\n"
                    + "    var url = 'https://api.mangadex.org/manga?limit=20&includes[]=cover_art&availableTranslatedLanguage[]=es&availableTranslatedLanguage[]=es-la&contentRating[]=safe&contentRating[]=suggestive';\n"
                    + "    if (!q) url += '&order[followedCount]=desc'; else url += '&title=' + encodeURIComponent(q) + '&order[relevance]=desc';\n"
                    + "    var r = await fetch(url, { timeout: 7000 });\n"
                    + "    var j = await r.json();\n"
                    + "    return ((j && j.data) || []).map(function(m){\n"
                    + "      var t = (m.attributes && m.attributes.title) || {};\n"
                    + "      var title = t.es || t['es-la'] || t.en || Object.values(t)[0] || m.id;\n"
                    + "      var rel = (m.relationships || []).find(function(x){ return x.type === 'cover_art'; });\n"
                    + "      var fn = rel && rel.attributes && rel.attributes.fileName;\n"
                    + "      return { id: m.id, title: title, image: fn ? ('https://uploads.mangadex.org/covers/' + m.id + '/' + fn + '.256.jpg') : '', year: (m.attributes && m.attributes.year) || 0 };\n"
                    + "    });\n"
                    + "  }\n"
                    + "  async findChapters(mangaId) {\n"
                    + "    async function pull(esOnly) {\n"
                    + "      var all = [], offset = 0, limit = 500, total = 9999;\n"
                    + "      for (var p = 0; p < 6 && offset < total; p++) {\n"
                    + "        var u = 'https://api.mangadex.org/manga/' + mangaId + '/feed?limit=' + limit + '&offset=' + offset + '&includeExternalUrl=0&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&order[volume]=asc&order[chapter]=asc';\n"
                    + "        u += esOnly ? '&translatedLanguage[]=es&translatedLanguage[]=es-la' : '&translatedLanguage[]=en';\n"
                    + "        var r = await fetch(u, { timeout: 9000 });\n"
                    + "        var j = await r.json();\n"
                    + "        total = Number((j && j.total) || 0);\n"
                    + "        var batch = ((j && j.data) || []);\n"
                    + "        if (!batch.length) break;\n"
                    + "        batch.forEach(function(c){ var a = c.attributes || {}; if (!a.externalUrl && Number(a.pages || 0) > 0) all.push(c); });\n"
                    + "        offset += limit;\n"
                    + "        if (batch.length < limit) break;\n"
                    + "      }\n"
                    + "      return all;\n"
                    + "    }\n"
                    + "    var arr = await pull(true);\n"
                    + "    if (!arr.length) arr = await pull(false);\n"
                    + "    return arr.map(function(c, i){\n"
                    + "      var a = c.attributes || {};\n"
                    + "      return { id: c.id, title: a.title || ('Cap. ' + (a.chapter || (i+1)) + ' [ES]'), chapter: String(a.chapter || a.volume || (i+1)), index: i };\n"
                    + "    });\n"
                    + "  }\n"
                    + "  async findChapterPages(chId) {\n"
                    + "    var r = await fetch('https://api.mangadex.org/at-home/server/' + chId, { timeout: 8000 });\n"
                    + "    var j = await r.json();\n"
                    + "    var base = j.baseUrl || '', ch = j.chapter || {};\n"
                    + "    if (!base || !ch.hash) return [];\n"
                    + "    var dataArr = Array.isArray(ch.data) ? ch.data : [];\n"
                    + "    var saverArr = Array.isArray(ch.dataSaver) ? ch.dataSaver : [];\n"
                    + "    var arr = dataArr.length ? dataArr : saverArr;\n"
                    + "    var dir = dataArr.length ? 'data' : 'data-saver';\n"
                    + "    return arr.map(function(f, i){ return { url: base + '/' + dir + '/' + ch.hash + '/' + f, index: i }; });\n"
                    + "  }\n"
                    + "}"
                },
                {
                    "nexus-manga-jikan",
                    "Jikan MAL Manga & Manhwa",
                    "manga-provider",
                    "Catálogo Top Manga, Manhwa y Novelas desde MyAnimeList / Jikan con lectura en vivo",
                    "class Provider {\n"
                    + "  getSettings() { return { supportsMultiLanguage: true }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? String(opts.query).trim() : '';\n"
                    + "    var url = q ? ('https://api.jikan.moe/v4/manga?q=' + encodeURIComponent(q) + '&limit=18&sfw=true') : 'https://api.jikan.moe/v4/top/manga?limit=18&filter=bypopularity';\n"
                    + "    var r = await fetch(url, { timeout: 6500 });\n"
                    + "    var j = await r.json();\n"
                    + "    return ((j && j.data) || []).map(function(m){\n"
                    + "      var img = m.images && m.images.jpg ? (m.images.jpg.image_url || m.images.jpg.small_image_url || '') : '';\n"
                    + "      var title = m.title_english || m.title || '';\n"
                    + "      var yr = (m.published && m.published.prop && m.published.prop.from && m.published.prop.from.year) || 0;\n"
                    + "      return { id: 'q:' + title, title: title, image: img, year: yr };\n"
                    + "    });\n"
                    + "  }\n"
                    + "  async findChapters(mangaId) {\n"
                    + "    var name = String(mangaId || '').replace(/^q:/, '');\n"
                    + "    var sr = await fetch('https://api.mangadex.org/manga?limit=6&title=' + encodeURIComponent(name), { timeout: 7000 });\n"
                    + "    var sj = await sr.json();\n"
                    + "    var list = (sj && sj.data) || [];\n"
                    + "    for (var k = 0; k < list.length; k++) {\n"
                    + "      var mdId = list[k] && list[k].id; if (!mdId) continue;\n"
                    + "      var r = await fetch('https://api.mangadex.org/manga/' + mdId + '/feed?limit=120&includeExternalUrl=0&translatedLanguage[]=es&translatedLanguage[]=es-la&translatedLanguage[]=en&order[chapter]=asc', { timeout: 7500 });\n"
                    + "      var j = await r.json();\n"
                    + "      var arr = ((j && j.data) || []).filter(function(c){ var a = c.attributes || {}; return !a.externalUrl && Number(a.pages || 0) > 0; });\n"
                    + "      if (!arr.length) {\n"
                    + "        var rAll = await fetch('https://api.mangadex.org/manga/' + mdId + '/feed?limit=100&includeExternalUrl=0&order[chapter]=asc', { timeout: 7500 });\n"
                    + "        var jAll = await rAll.json();\n"
                    + "        arr = ((jAll && jAll.data) || []).filter(function(c){ var a = c.attributes || {}; return !a.externalUrl && Number(a.pages || 0) > 0; });\n"
                    + "      }\n"
                    + "      if (arr.length) return arr.map(function(c, i){ var a = c.attributes || {}; return { id: c.id, title: a.title || ('Cap. ' + (a.chapter || (i+1))), chapter: String(a.chapter || (i+1)), index: i }; });\n"
                    + "    }\n"
                    + "    return [];\n"
                    + "  }\n"
                    + "  async findChapterPages(chId) {\n"
                    + "    var r = await fetch('https://api.mangadex.org/at-home/server/' + chId, { timeout: 7500 });\n"
                    + "    var j = await r.json();\n"
                    + "    var base = j.baseUrl || '', ch = j.chapter || {};\n"
                    + "    if (!base || !ch.hash) return [];\n"
                    + "    var arr = (ch.dataSaver && ch.dataSaver.length) ? ch.dataSaver : (ch.data || []);\n"
                    + "    var dir = (ch.dataSaver && ch.dataSaver.length) ? 'data-saver' : 'data';\n"
                    + "    return arr.map(function(f, i){ return { url: base + '/' + dir + '/' + ch.hash + '/' + f, index: i }; });\n"
                    + "  }\n"
                    + "}"
                },
                {
                    "nexus-mangaread",
                    "MangaRead HD (Manhwa / Manga)",
                    "manga-provider",
                    "Catálogo y lector directo desde MangaRead (Solo Leveling, manhwa y manga en vivo)",
                    "class Provider {\n"
                    + "  getSettings() { return { supportsMultiLanguage: false }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? String(opts.query).trim() : 'Solo Leveling';\n"
                    + "    var r = await fetch('https://www.mangaread.org/?s=' + encodeURIComponent(q) + '&post_type=wp-manga', { timeout: 6500 });\n"
                    + "    var html = await r.text();\n"
                    + "    var out = [], seen = {};\n"
                    + "    var re = /<a[^>]+href=\"(https:\\/\\/www\\.mangaread\\.org\\/manga\\/[^\"/?#]+\\/)\"[^>]*title=\"([^\"]+)\"/gi;\n"
                    + "    var m;\n"
                    + "    while ((m = re.exec(html)) !== null && out.length < 18) {\n"
                    + "      if (seen[m[1]]) continue; seen[m[1]] = 1;\n"
                    + "      out.push({ id: 'mr:' + m[1], title: m[2], image: '', year: 0 });\n"
                    + "    }\n"
                    + "    return out;\n"
                    + "  }\n"
                    + "  async findChapters(mangaId) {\n"
                    + "    var url = String(mangaId || '').replace(/^mr:/, '');\n"
                    + "    if (!url.startsWith('http')) return [];\n"
                    + "    var r = await fetch(url, { timeout: 7500 });\n"
                    + "    var html = await r.text();\n"
                    + "    var out = [], seen = {};\n"
                    + "    var esc = url.replace(/[.*+?^${}()|[\\]\\\\]/g, '\\\\$&');\n"
                    + "    var re = new RegExp('href=\"(' + esc + 'chapter-[^\"]+/)\"', 'gi');\n"
                    + "    var m;\n"
                    + "    while ((m = re.exec(html)) !== null) {\n"
                    + "      if (seen[m[1]]) continue; seen[m[1]] = 1;\n"
                    + "      var nm = /chapter-([0-9]+(?:-[0-9]+)?)/i.exec(m[1]);\n"
                    + "      var ch = nm ? nm[1].replace('-', '.') : String(out.length + 1);\n"
                    + "      out.push({ id: 'mr:' + m[1], title: 'MangaRead [EN]', chapter: ch, index: out.length });\n"
                    + "    }\n"
                    + "    return out.reverse();\n"
                    + "  }\n"
                    + "  async findChapterPages(chId) {\n"
                    + "    var url = String(chId || '').replace(/^mr:/, '');\n"
                    + "    var r = await fetch(url, { timeout: 8000 });\n"
                    + "    var html = await r.text();\n"
                    + "    var out = [], seen = {};\n"
                    + "    var re = /(https?:\\/\\/[^\"'\\s<>]+WP-manga\\/data\\/[^\"'\\s<>]+\\.(?:jpg|jpeg|png|webp))/gi;\n"
                    + "    var m;\n"
                    + "    while ((m = re.exec(html)) !== null) {\n"
                    + "      if (seen[m[1]]) continue; seen[m[1]] = 1;\n"
                    + "      out.push({ url: m[1], index: out.length, headers: { Referer: 'https://www.mangaread.org/' } });\n"
                    + "    }\n"
                    + "    return out;\n"
                    + "  }\n"
                    + "}"
                },
                {
                    "nexus-mangapill",
                    "MangaPill (Rápido / Webtoon)",
                    "manga-provider",
                    "Proveedor ultrarrápido de Manga, Shonen y Webtoon sin bloqueos",
                    "class Provider {\n"
                    + "  getSettings() { return { supportsMultiLanguage: false }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? String(opts.query).trim() : 'One Piece';\n"
                    + "    var r = await fetch('https://mangapill.com/search?q=' + encodeURIComponent(q), { timeout: 6500 });\n"
                    + "    var html = await r.text();\n"
                    + "    var out = [], seen = {};\n"
                    + "    var re = /href=\"(\\/manga\\/[0-9]+\\/([^\"#?]+))\"/gi;\n"
                    + "    var m;\n"
                    + "    while ((m = re.exec(html)) !== null && out.length < 18) {\n"
                    + "      if (seen[m[1]] || /-novel$/i.test(m[2])) continue; seen[m[1]] = 1;\n"
                    + "      out.push({ id: 'mp:https://mangapill.com' + m[1], title: m[2].replace(/-/g, ' '), image: '', year: 0 });\n"
                    + "    }\n"
                    + "    return out;\n"
                    + "  }\n"
                    + "  async findChapters(mangaId) {\n"
                    + "    var url = String(mangaId || '').replace(/^mp:/, '');\n"
                    + "    if (!url.startsWith('http')) return [];\n"
                    + "    var r = await fetch(url, { timeout: 8000 });\n"
                    + "    var html = await r.text();\n"
                    + "    var out = [], seen = {};\n"
                    + "    var re = /href=\"(\\/chapters\\/[0-9-]+\\/([^\"#?]+))\"[^>]*>([\\s\\S]*?)<\\/a>/gi;\n"
                    + "    var m;\n"
                    + "    while ((m = re.exec(html)) !== null) {\n"
                    + "      if (seen[m[1]]) continue; seen[m[1]] = 1;\n"
                    + "      var lbl = (m[3] || '').replace(/<[^>]+>/g, ' ').trim();\n"
                    + "      var nm = /([0-9]+(?:\\.[0-9]+)?)/.exec(lbl) || /chapter-([0-9]+(?:-[0-9]+)?)/i.exec(m[2] || '');\n"
                    + "      var num = nm ? nm[1].replace('-', '.') : String(out.length + 1);\n"
                    + "      out.push({ id: 'mp:https://mangapill.com' + m[1], title: 'MangaPill [EN]', chapter: num, index: out.length });\n"
                    + "    }\n"
                    + "    return out.reverse();\n"
                    + "  }\n"
                    + "  async findChapterPages(chId) {\n"
                    + "    var url = String(chId || '').replace(/^mp:/, '');\n"
                    + "    var r = await fetch(url, { timeout: 8000 });\n"
                    + "    var html = await r.text();\n"
                    + "    var out = [], seen = {};\n"
                    + "    var re = /data-src=\"(https?:\\/\\/[^\"]+\\.(?:jpg|jpeg|png|webp)[^\"]*)\"/gi;\n"
                    + "    var m;\n"
                    + "    while ((m = re.exec(html)) !== null) {\n"
                    + "      if (seen[m[1]]) continue; seen[m[1]] = 1;\n"
                    + "      out.push({ url: m[1], index: out.length, headers: { Referer: 'https://mangapill.com/' } });\n"
                    + "    }\n"
                    + "    return out;\n"
                    + "  }\n"
                    + "}"
                },
                {
                    "nexus-weebcentral",
                    "WeebCentral Completo (Cap. 1 al último)",
                    "manga-provider",
                    "Catálogo completo desde el Capítulo 1 hasta el último (One Piece, Solo Leveling, Manhwa y Manga HD)",
                    "class Provider {\n"
                    + "  getSettings() { return { supportsMultiLanguage: false }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? String(opts.query).trim() : 'Solo Leveling';\n"
                    + "    var r = await fetch('https://weebcentral.com/search/data?text=' + encodeURIComponent(q) + '&display_mode=Full+Display', { timeout: 7500 });\n"
                    + "    var html = await r.text();\n"
                    + "    var out = [], seen = {};\n"
                    + "    var re = /href=\"(https:\\/\\/weebcentral\\.com\\/series\\/([A-Z0-9]+)\\/([^\"#?]+))\"/gi;\n"
                    + "    var m;\n"
                    + "    while ((m = re.exec(html)) !== null && out.length < 20) {\n"
                    + "      if (seen[m[1]]) continue; seen[m[1]] = 1;\n"
                    + "      out.push({ id: 'wc:' + m[1], title: m[3].replace(/-/g, ' '), image: 'https://temp.compsci88.com/cover/normal/' + m[2] + '.webp', year: 0 });\n"
                    + "    }\n"
                    + "    return out;\n"
                    + "  }\n"
                    + "  async findChapters(mangaId) {\n"
                    + "    var url = String(mangaId || '').replace(/^wc:/, '');\n"
                    + "    var idm = /\\/series\\/([A-Z0-9]+)/.exec(url);\n"
                    + "    if (!idm) return [];\n"
                    + "    var r = await fetch('https://weebcentral.com/series/' + idm[1] + '/full-chapter-list', { timeout: 10000 });\n"
                    + "    var html = await r.text();\n"
                    + "    var out = [], seen = {};\n"
                    + "    var re = /href=\"(\\/chapters\\/[A-Z0-9]+)\"[^>]*>([\\s\\S]*?)<\\/a>/gi;\n"
                    + "    var m;\n"
                    + "    while ((m = re.exec(html)) !== null) {\n"
                    + "      if (seen[m[1]]) continue; seen[m[1]] = 1;\n"
                    + "      var lbl = (m[2] || '').replace(/<[^>]+>/g, ' ').trim();\n"
                    + "      var nm = /(?:chapter|cap|ep)\\s*([0-9]+(?:\\.[0-9]+)?)/i.exec(lbl) || /([0-9]+(?:\\.[0-9]+)?)/.exec(lbl);\n"
                    + "      out.push({ id: 'wc:https://weebcentral.com' + m[1], title: 'WeebCentral [EN]', chapter: nm ? nm[1] : String(out.length + 1), index: out.length });\n"
                    + "    }\n"
                    + "    return out.reverse();\n"
                    + "  }\n"
                    + "  async findChapterPages(chId) {\n"
                    + "    var url = String(chId || '').replace(/^wc:/, '');\n"
                    + "    var r = await fetch(url + '/images?is_prev=False&current_page=1&reading_style=long_strip', { timeout: 9000 });\n"
                    + "    var html = await r.text();\n"
                    + "    var out = [], seen = {};\n"
                    + "    var re = /src=\"(https?:\\/\\/[^\"]+\\.(?:jpg|jpeg|png|webp)[^\"]*)\"/gi;\n"
                    + "    var m;\n"
                    + "    while ((m = re.exec(html)) !== null) {\n"
                    + "      if (seen[m[1]] || /chapter-badge/i.test(m[1])) continue; seen[m[1]] = 1;\n"
                    + "      out.push({ url: m[1], index: out.length, headers: { Referer: 'https://weebcentral.com/' } });\n"
                    + "    }\n"
                    + "    return out;\n"
                    + "  }\n"
                    + "}"
                },
                {
                    "nexus-anilist-manga",
                    "AniList Manga Catálogo",
                    "custom-source",
                    "Catálogo oficial de Manga y Manhwa en tendencia desde AniList fijado en Mangas",
                    "class Provider {\n"
                    + "  async listManga(search, page, perPage) {\n"
                    + "    var gql = 'query($p:Int,$pp:Int,$s:String){Page(page:$p,perPage:$pp){media(type:MANGA,sort:TRENDING_DESC,search:$s,isAdult:false){id title{userPreferred romaji english} synonyms coverImage{large medium} bannerImage description startDate{year}}}}';\n"
                    + "    var vars = { p: page || 1, pp: perPage || 18 };\n"
                    + "    if (search && String(search).trim()) vars.s = String(search).trim();\n"
                    + "    var r = await fetch('https://graphql.anilist.co', { method: 'POST', timeout: 6500, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ query: gql, variables: vars }) });\n"
                    + "    var j = await r.json();\n"
                    + "    var list = (j && j.data && j.data.Page && j.data.Page.media) || [];\n"
                    + "    return { media: list, total: list.length, page: page || 1 };\n"
                    + "  }\n"
                    + "  async listAnime(search, page, perPage) { return await this.listManga(search, page, perPage); }\n"
                    + "}"
                },
                {
                    "nexus-dorama-torrents",
                    "Doramas & Asian Drama Torrents",
                    "anime-torrent-provider",
                    "Buscador especializado en torrents de K-Dramas, C-Dramas, J-Dramas y T-Dramas (1080p/720p/Batch)",
                    "class Provider {\n"
                    + "  getSettings() { return { canSearch: true, supportsAdult: false, smartSearchFilters: ['episodeNumber','resolution'] }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? String(opts.query).trim() : 'Korean Drama';\n"
                    + "    var epNum = (opts && opts.episodeNumber > 0) ? opts.episodeNumber : 0;\n"
                    + "    var epTag = epNum > 0 ? (' E' + String(epNum).padStart(2, '0')) : '';\n"
                    + "    var searchQ = (q + epTag).trim();\n"
                    + "    var out = [], seen = {};\n"
                    + "    function pushItem(t, sz, seeds, leech, hash, mag, grp) {\n"
                    + "      var ih = String(hash || '').toLowerCase();\n"
                    + "      if (!ih || /^0+$/.test(ih) || seen[ih]) return;\n"
                    + "      seen[ih] = 1;\n"
                    + "      var b = Number(sz || 0);\n"
                    + "      out.push({\n"
                    + "        name: t || 'Dorama Torrent',\n"
                    + "        date: '',\n"
                    + "        size: b,\n"
                    + "        formattedSize: b > 0 ? (b >= 1073741824 ? (b/1073741824).toFixed(2)+' GB' : Math.round(b/1048576)+' MB') : '',\n"
                    + "        seeders: Number(seeds || 0),\n"
                    + "        leechers: Number(leech || 0),\n"
                    + "        downloadUrl: '',\n"
                    + "        magnetLink: mag || ('magnet:?xt=urn:btih:' + ih + '&dn=' + encodeURIComponent(t || 'dorama')),\n"
                    + "        infoHash: ih,\n"
                    + "        resolution: /2160p|4k/i.test(t) ? '2160p' : /1080p/i.test(t) ? '1080p' : '720p',\n"
                    + "        releaseGroup: grp || 'DoramaP2P',\n"
                    + "        isBatch: /batch|complete|season/i.test(t)\n"
                    + "      });\n"
                    + "    }\n"
                    + "    try {\n"
                    + "      var rk = await fetch('https://api.knaben.org/v1', {\n"
                    + "        method: 'POST', timeout: 5500,\n"
                    + "        headers: { 'Content-Type': 'application/json' },\n"
                    + "        body: JSON.stringify({ query: searchQ, order_by: 'seeders', order_direction: 'desc', hide_unsafe: true, size: 20 })\n"
                    + "      });\n"
                    + "      var jk = await rk.json();\n"
                    + "      ((jk && jk.hits) || []).forEach(function(x){ pushItem(x.title, x.bytes, x.seeders, x.peers, x.hash, x.magnetUrl, x.tracker || 'Knaben'); });\n"
                    + "    } catch(e) {}\n"
                    + "    try {\n"
                    + "      var rc = await fetch('https://torrents-csv.com/service/search?q=' + encodeURIComponent(searchQ) + '&size=18', { timeout: 5000 });\n"
                    + "      var jc = await rc.json();\n"
                    + "      ((jc && jc.torrents) || []).forEach(function(x){ pushItem(x.name, x.size_bytes, x.seeders, x.leechers, x.infohash, '', 'TorrentsCSV'); });\n"
                    + "    } catch(e) {}\n"
                    + "    if (out.length < 4 && epNum > 0) {\n"
                    + "      try {\n"
                    + "        var ra = await fetch('https://apibay.org/q.php?q=' + encodeURIComponent(q), { timeout: 5000 });\n"
                    + "        var aa = await ra.json();\n"
                    + "        if (Array.isArray(aa)) aa.slice(0, 12).forEach(function(x){ pushItem(x.name, x.size, x.seeders, x.leechers, x.info_hash, '', 'Apibay'); });\n"
                    + "      } catch(e) {}\n"
                    + "    }\n"
                    + "    return out;\n"
                    + "  }\n"
                    + "  async getLatest() { return await this.search({ query: 'Korean Drama 1080p' }); }\n"
                    + "  async getTorrentMagnetLink(t) { return (t && t.magnetLink) || ''; }\n"
                    + "  async getTorrentInfoHash(t) { return (t && t.infoHash) || ''; }\n"
                    + "}"
                },
                {
                    "nexus-youtube-adfree",
                    "YouTube Sin Anuncios (Piped / Invidious)",
                    "onlinestream-provider",
                    "Busca y reproduce videos, música y canales de YouTube sin anuncios vía Piped e Invidious con subtítulos VTT",
                    "class Provider {\n"
                    + "  getSettings() { return { episodeServers: ['Piped HD', 'Invidious HD'], supportsDub: false }; }\n"
                    + "  async search(opts) {\n"
                    + "    var q = (opts && opts.query) ? String(opts.query).trim() : 'trending';\n"
                    + "    var piped = ['https://pipedapi.kavin.rocks', 'https://pipedapi.leptons.xyz', 'https://api.piped.private.coffee'];\n"
                    + "    for (var i = 0; i < piped.length; i++) {\n"
                    + "      try {\n"
                    + "        var r = await fetch(piped[i] + '/search?q=' + encodeURIComponent(q) + '&filter=videos', { timeout: 5500 });\n"
                    + "        var j = await r.json();\n"
                    + "        var arr = (j && j.items) || [];\n"
                    + "        if (arr.length) return arr.slice(0, 20).map(function(x){\n"
                    + "          var u = String(x.url || '');\n"
                    + "          var vid = u.indexOf('v=') >= 0 ? u.split('v=')[1].split('&')[0] : u.replace(/.*\\//, '');\n"
                    + "          return { id: 'yt:' + vid, title: x.title || 'YouTube Video', url: 'https://www.youtube.com/watch?v=' + vid, subOrDub: 'sub' };\n"
                    + "        });\n"
                    + "      } catch(e) {}\n"
                    + "    }\n"
                    + "    var inv = ['https://inv.nadeko.net', 'https://yewtu.be', 'https://invidious.privacydev.net'];\n"
                    + "    for (var k = 0; k < inv.length; k++) {\n"
                    + "      try {\n"
                    + "        var r2 = await fetch(inv[k] + '/api/v1/search?q=' + encodeURIComponent(q) + '&type=video', { timeout: 5500 });\n"
                    + "        var a2 = await r2.json();\n"
                    + "        if (Array.isArray(a2) && a2.length) return a2.slice(0, 20).map(function(x){\n"
                    + "          return { id: 'yt:' + (x.videoId || ''), title: x.title || 'YouTube Video', url: 'https://www.youtube.com/watch?v=' + (x.videoId || ''), subOrDub: 'sub' };\n"
                    + "        });\n"
                    + "      } catch(e) {}\n"
                    + "    }\n"
                    + "    return [];\n"
                    + "  }\n"
                    + "  async findEpisodes(id) {\n"
                    + "    var vid = String(id || '').replace(/^yt:/, '');\n"
                    + "    return [{ id: vid, title: 'Reproducir Video Sin Anuncios', url: 'https://www.youtube.com/watch?v=' + vid, number: 1 }];\n"
                    + "  }\n"
                    + "  async findEpisodeServer(ep, server) {\n"
                    + "    var vid = String((ep && ep.id) || ep || '').replace(/^yt:/, '');\n"
                    + "    var piped = ['https://pipedapi.kavin.rocks', 'https://pipedapi.leptons.xyz', 'https://api.piped.private.coffee'];\n"
                    + "    for (var i = 0; i < piped.length; i++) {\n"
                    + "      try {\n"
                    + "        var r = await fetch(piped[i] + '/streams/' + encodeURIComponent(vid), { timeout: 6500 });\n"
                    + "        var j = await r.json();\n"
                    + "        var vs = [];\n"
                    + "        var subs = ((j && j.subtitles) || []).slice(0, 6).map(function(s, idx){ return { id: String(idx), url: s.url || '', language: s.code || s.name || 'sub', isDefault: idx === 0 }; }).filter(function(s){ return !!s.url; });\n"
                    + "        if (j && j.hls) vs.push({ url: j.hls, type: 'hls', quality: 'Auto HD', subtitles: subs });\n"
                    + "        var streams = (j && j.videoStreams) || [];\n"
                    + "        streams.forEach(function(st){ if (!st.videoOnly && st.url) vs.push({ url: st.url, type: 'mp4', quality: st.quality || '720p', subtitles: subs }); });\n"
                    + "        if (vs.length) return { server: server || 'Piped HD', headers: {}, videoSources: vs };\n"
                    + "      } catch(e) {}\n"
                    + "    }\n"
                    + "    var inv = ['https://inv.nadeko.net', 'https://yewtu.be', 'https://invidious.privacydev.net'];\n"
                    + "    for (var k = 0; k < inv.length; k++) {\n"
                    + "      try {\n"
                    + "        var r2 = await fetch(inv[k] + '/api/v1/videos/' + encodeURIComponent(vid), { timeout: 6500 });\n"
                    + "        var j2 = await r2.json();\n"
                    + "        var vs2 = [];\n"
                    + "        if (j2 && j2.hlsUrl) vs2.push({ url: j2.hlsUrl, type: 'hls', quality: 'Auto HD', subtitles: [] });\n"
                    + "        var fmts = (j2 && j2.formatStreams) || [];\n"
                    + "        fmts.forEach(function(f){ if (f.url) vs2.push({ url: f.url, type: 'mp4', quality: f.qualityLabel || '720p', subtitles: [] }); });\n"
                    + "        if (vs2.length) return { server: 'Invidious HD', headers: {}, videoSources: vs2 };\n"
                    + "      } catch(e) {}\n"
                    + "    }\n"
                    + "    return { server: server || 'Piped HD', headers: {}, videoSources: [] };\n"
                    + "  }\n"
                    + "}"
                }
            };

            for (String[] b : builtins) {
                int existingIdx = -1;
                for (int i = 0; i < all.size(); i++) {
                    if (all.get(i).id.equals(b[0])) {
                        existingIdx = i;
                        break;
                    }
                }
                if (existingIdx < 0 || b[0].startsWith("nexus-")) {
                    try {
                        JSONObject man = new JSONObject()
                            .put("id", b[0])
                            .put("name", b[1])
                            .put("version", "1.3.0")
                            .put("author", "NEXUS OS")
                            .put("type", b[2])
                            .put("language", "javascript")
                            .put("lang", "es")
                            .put("description", b[3])
                            .put("payload", b[4]);
                        Extension ext = parseManifest(man.toString(), "");
                        if (ext != null) {
                            ext.enabled = true;
                            try (FileOutputStream fos = new FileOutputStream(compiledFile(ext.id))) {
                                fos.write(b[4].getBytes(StandardCharsets.UTF_8));
                            }
                            if (existingIdx >= 0) all.set(existingIdx, ext);
                            else all.add(ext);
                            changed = true;
                        }
                    } catch (Exception ignored) { }
                }
            }
            if (firstRun) {
                for (Extension ext : all) {
                    if (!ext.enabled) {
                        ext.enabled = true;
                        changed = true;
                    }
                }
            }
            if (changed) save(all);
            // Auto-pin pre-configured AniList Manga catalog inside Mangas
            for (Extension ext : all) {
                if ("nexus-anilist-manga".equals(ext.id)) {
                    StremioAddons.pinSeanimeCatalog(ext, "manga");
                }
            }
        }

        if (!App.prefs.getBoolean(PREF_MARKET_SEEDED, false)) {
            Warp.whenSettled(() -> App.io.execute(() -> {
                try {
                    List<Extension> market = fetchMarketplace(MARKETPLACE_URL);
                    if (market.isEmpty()) return;
                    App.prefs.edit().putBoolean(PREF_MARKET_SEEDED, true).apply();
                    List<Extension> batch = new ArrayList<>();
                    // Install Manga providers first, then OnlineStream/Torrent/CustomSource up to 220 active extensions
                    for (int pass = 0; pass < 2; pass++) {
                        for (Extension ext : market) {
                            if (batch.size() >= 220) break;
                            if (TYPE_PLUGIN.equals(ext.type) || isInstalled(ext.id)) continue;
                            String low = (ext.id + " " + ext.name + " " + ext.description).toLowerCase(Locale.ROOT);
                            if (low.contains("nsfw") || low.contains("hentai") || low.contains("18+")) continue;
                            boolean isMangaExt = TYPE_MANGA.equals(ext.type) || (TYPE_CUSTOM.equals(ext.type) && ext.id.toLowerCase(Locale.ROOT).contains("manga"));
                            if (pass == 0 && !isMangaExt) continue;
                            if (pass == 1 && !TYPE_ONLINESTREAM.equals(ext.type) && !TYPE_TORRENT.equals(ext.type) && !TYPE_CUSTOM.equals(ext.type)) continue;
                            try {
                                Extension loaded = ext;
                                String rawJson = ext.rawManifest;
                                if (!ext.manifestURI.isEmpty()) {
                                    rawJson = StremioAddons.httpGet(ext.manifestURI, 10000, 16000);
                                    Extension parsed = parseManifest(rawJson, ext.manifestURI);
                                    if (parsed != null && !parsed.id.isEmpty()) loaded = parsed;
                                }
                                JSONObject obj = new JSONObject(rawJson);
                                String payload = obj.optString("payload");
                                if (payload.isEmpty() && !loaded.payloadURI.isEmpty()) {
                                    payload = StremioAddons.httpGet(loaded.payloadURI, 10000, 16000);
                                }
                                if (payload.isEmpty()) continue;
                                compileAndSave(loaded, payload, false);
                                loaded.enabled = true;
                                batch.add(loaded);
                            } catch (Exception ignored) { }
                        }
                    }
                    if (!batch.isEmpty()) mergeBatch(batch);
                } catch (Exception ignored) { }
            }));
        }
    }

    static synchronized List<Extension> list() {
        if (cache != null) return new ArrayList<>(cache);
        List<Extension> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(App.prefs.getString(PREF_KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Extension e = parseManifest(o.optString("rawManifest"), o.optString("manifestURI"));
                if (e != null) {
                    e.enabled = o.optBoolean("enabled", true);
                    out.add(e);
                }
            }
        } catch (Exception ignored) { }
        cache = out;
        return new ArrayList<>(out);
    }

    private static synchronized void save(List<Extension> exts) {
        cache = new ArrayList<>(exts);
        JSONArray a = new JSONArray();
        for (Extension e : exts) {
            try {
                a.put(new JSONObject()
                    .put("manifestURI", e.manifestURI)
                    .put("enabled", e.enabled)
                    .put("rawManifest", e.rawManifest));
            } catch (JSONException ignored) { }
        }
        App.prefs.edit().putString(PREF_KEY, a.toString()).apply();
    }

    static List<Extension> byType(String type) {
        List<Extension> out = new ArrayList<>();
        for (Extension e : list()) if (e.enabled && type.equals(e.type)) out.add(e);
        return out;
    }

    static int activeCount() {
        int n = 0;
        for (Extension e : list()) if (e.enabled) n++;
        return n;
    }

    static boolean isInstalled(String id) {
        if (id == null || id.isEmpty()) return false;
        for (Extension e : list()) if (id.equals(e.id)) return true;
        return false;
    }

    static File compiledFile(String extId) {
        File dir = new File(App.app.getFilesDir(), "seanime");
        dir.mkdirs();
        return new File(dir, extId.replaceAll("[^a-zA-Z0-9._-]", "_") + ".compiled.js");
    }

    static String compiledJs(Extension ext) {
        File f = compiledFile(ext.id);
        if (f.exists()) {
            try { return Sites.readAll(new FileInputStream(f)); } catch (IOException ignored) { }
        }
        // Fallback: compile inline payload if manifest carries it
        try {
            JSONObject o = new JSONObject(ext.rawManifest);
            String payload = o.optString("payload");
            if (!payload.isEmpty()) return compileAndSave(ext, payload);
        } catch (Exception ignored) { }
        return "";
    }

    private static String compileAndSave(Extension ext, String source) throws Exception {
        return compileAndSave(ext, source, true);
    }

    static String compileAndSave(Extension ext, String source, boolean eagerLoad) throws Exception {
        boolean isTs = "typescript".equalsIgnoreCase(ext.language)
            || ext.payloadURI.toLowerCase(Locale.ROOT).endsWith(".ts");
        String compiled = isTs ? SeanimeRuntime.transpileTypeScript(source) : source;
        try (FileOutputStream fos = new FileOutputStream(compiledFile(ext.id))) {
            fos.write(compiled.getBytes(StandardCharsets.UTF_8));
        }
        if (eagerLoad) SeanimeRuntime.loadExtension(ext.id, compiled);
        return compiled;
    }

    static synchronized void mergeBatch(List<Extension> batch) {
        if (batch == null || batch.isEmpty()) return;
        List<Extension> all = list();
        for (Extension ext : batch) {
            if (ext == null || ext.id.isEmpty()) continue;
            boolean replaced = false;
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id.equals(ext.id)) {
                    ext.enabled = all.get(i).enabled;
                    all.set(i, ext);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) all.add(ext);
        }
        save(all);
    }

    /** Installs or updates a Seanime extension from a manifest URL (`https://.../manifest.json`). Off main thread. */
    static Extension installFromManifestUrl(String url) throws Exception {
        String u = url == null ? "" : url.trim();
        if (u.isEmpty()) throw new IOException("URL vacía");
        if (!u.matches("(?i)^https?://.*")) u = "https://" + u;
        String raw = StremioAddons.httpGet(u, 12000, 20000);
        return installFromManifestJson(raw, u);
    }

    /** Installs or updates a Seanime extension from its JSON manifest (fetching `payloadURI` if needed). Off main thread. */
    static Extension installFromManifestJson(String rawJson, String fallbackManifestUri) throws Exception {
        Extension ext = parseManifest(rawJson, fallbackManifestUri);
        if (ext == null || ext.id.isEmpty() || ext.name.isEmpty()) throw new JSONException("Manifest de Seanime inválido");
        JSONObject obj = new JSONObject(rawJson);
        String payload = obj.optString("payload");
        if (payload.isEmpty() && !ext.payloadURI.isEmpty()) {
            payload = StremioAddons.httpGet(ext.payloadURI, 12000, 20000);
        }
        if (payload.isEmpty()) throw new IOException("La extensión no contiene código (payload / payloadURI)");
        compileAndSave(ext, payload, true);
        List<Extension> all = list();
        boolean replaced = false;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id.equals(ext.id)) {
                ext.enabled = all.get(i).enabled;
                all.set(i, ext);
                replaced = true;
                break;
            }
        }
        if (!replaced) all.add(0, ext);
        save(all);
        return ext;
    }

    /** Installs a user-pasted raw JS/TS provider script by wrapping it in a generated manifest. Off main thread. */
    static Extension installRawScript(String name, String type, String language, String code) throws Exception {
        return installRawScriptWithId(null, name, type, language, code, true);
    }

    static Extension installRawScriptWithId(String explicitId, String name, String type, String language, String code, boolean persistNow) throws Exception {
        String cleanName = name == null || name.trim().isEmpty() ? "Custom Provider" : name.trim();
        String id = (explicitId != null && !explicitId.trim().isEmpty())
            ? explicitId.trim()
            : ("custom-" + cleanName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-"));
        JSONObject manifest = new JSONObject()
            .put("id", id)
            .put("name", cleanName)
            .put("version", "1.0.0")
            .put("author", "Usuario")
            .put("type", type)
            .put("language", language)
            .put("lang", "es")
            .put("payload", code);
        if (persistNow) return installFromManifestJson(manifest.toString(), "");
        Extension ext = parseManifest(manifest.toString(), "");
        if (ext == null || ext.id.isEmpty()) throw new JSONException("Manifest inválido");
        compileAndSave(ext, code, false);
        ext.enabled = true;
        return ext;
    }

    static void setEnabled(String id, boolean enabled) {
        List<Extension> all = list();
        for (Extension e : all) if (e.id.equals(id)) e.enabled = enabled;
        save(all);
    }

    static void remove(String id) {
        List<Extension> all = list();
        for (Iterator<Extension> it = all.iterator(); it.hasNext(); ) if (it.next().id.equals(id)) it.remove();
        save(all);
        compiledFile(id).delete();
    }

    static String getPref(String extId, String key) {
        try {
            JSONObject all = new JSONObject(App.prefs.getString(PREF_USERCFG, "{}"));
            JSONObject per = all.optJSONObject(extId);
            if (per != null && per.has(key)) return per.optString(key);
        } catch (Exception ignored) { }
        for (Extension e : list()) {
            if (!e.id.equals(extId)) continue;
            for (ConfigField f : e.configFields) if (f.name.equals(key)) return f.defaultVal;
        }
        return "";
    }

    static void setPref(String extId, String key, String value) {
        try {
            JSONObject all = new JSONObject(App.prefs.getString(PREF_USERCFG, "{}"));
            JSONObject per = all.optJSONObject(extId);
            if (per == null) per = new JSONObject();
            per.put(key, value == null ? "" : value);
            all.put(extId, per);
            App.prefs.edit().putString(PREF_USERCFG, all.toString()).apply();
        } catch (Exception ignored) { }
    }

    static Extension parseManifest(String raw, String fallbackManifestUri) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(raw);
            Extension e = new Extension();
            e.rawManifest = raw;
            e.id = o.optString("id");
            e.name = o.optString("name", e.id);
            e.description = o.optString("description");
            e.version = o.optString("version", "1.0.0");
            e.author = o.optString("author", "");
            e.type = o.optString("type", TYPE_ONLINESTREAM);
            e.language = o.optString("language", "javascript");
            e.lang = o.optString("lang", "en");
            e.icon = o.optString("icon");
            e.manifestURI = o.optString("manifestURI", fallbackManifestUri == null ? "" : fallbackManifestUri);
            e.payloadURI = o.optString("payloadURI");
            JSONObject uc = o.optJSONObject("userConfig");
            if (uc != null) {
                JSONArray fields = uc.optJSONArray("fields");
                for (int i = 0; fields != null && i < fields.length(); i++) {
                    JSONObject fo = fields.getJSONObject(i);
                    ConfigField f = new ConfigField();
                    f.name = fo.optString("name");
                    f.label = fo.optString("label", f.name);
                    f.type = fo.optString("type", "text");
                    f.defaultVal = fo.optString("default");
                    JSONArray opts = fo.optJSONArray("options");
                    for (int j = 0; opts != null && j < opts.length(); j++) {
                        JSONObject oo = opts.getJSONObject(j);
                        ConfigOption opt = new ConfigOption();
                        opt.value = oo.optString("value");
                        opt.label = oo.optString("label", opt.value);
                        f.options.add(opt);
                    }
                    if (!f.name.isEmpty()) e.configFields.add(f);
                }
            }
            return e;
        } catch (Exception ex) {
            return null;
        }
    }

    /** Fetches the official Seanime Marketplace JSON (`Main.json`). Off main thread. */
    static List<Extension> fetchMarketplace(String url) throws Exception {
        String u = url == null || url.trim().isEmpty() ? MARKETPLACE_URL : url.trim();
        String raw = StremioAddons.httpGet(u, 10000, 20000);
        JSONArray arr = new JSONArray(raw);
        List<Extension> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Extension e = parseManifest(o.toString(), o.optString("manifestURI"));
            if (e != null && !e.id.isEmpty()) out.add(e);
        }
        return out;
    }

    // ---- Provider Execution APIs (all safe off main thread) ----

    static JSONObject getSettings(Extension ext) throws Exception {
        String raw = SeanimeRuntime.callProvider(ext, "getSettings", new JSONArray(), 10000);
        return new JSONObject(raw);
    }

    static List<OnlineResult> searchOnline(Extension ext, String query, boolean dub, int year) throws Exception {
        JSONObject media = new JSONObject()
            .put("id", 0)
            .put("romajiTitle", query)
            .put("englishTitle", query)
            .put("format", "TV")
            .put("synonyms", new JSONArray())
            .put("isAdult", false);
        if (year > 0) media.put("startDate", new JSONObject().put("year", year));
        JSONObject opts = new JSONObject()
            .put("media", media)
            .put("query", query)
            .put("dub", dub)
            .put("year", year > 0 ? year : 0);
        String raw = SeanimeRuntime.callProvider(ext, "search", new JSONArray().put(opts), 25000);
        JSONArray arr = raw != null && raw.trim().startsWith("[") ? new JSONArray(raw) : new JSONArray();
        List<OnlineResult> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            OnlineResult r = new OnlineResult();
            r.id = o.optString("id");
            r.title = o.optString("title");
            r.url = o.optString("url");
            r.subOrDub = o.optString("subOrDub", "sub");
            if (!r.id.isEmpty()) out.add(r);
        }
        return out;
    }

    static List<OnlineEpisode> findEpisodes(Extension ext, String mediaId) throws Exception {
        String raw = SeanimeRuntime.callProvider(ext, "findEpisodes", new JSONArray().put(mediaId), 25000);
        JSONArray arr = raw != null && raw.trim().startsWith("[") ? new JSONArray(raw) : new JSONArray();
        List<OnlineEpisode> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            OnlineEpisode ep = new OnlineEpisode();
            ep.id = o.optString("id");
            ep.title = o.optString("title");
            ep.url = o.optString("url");
            ep.number = o.optInt("number", i + 1);
            ep.isFiller = o.optBoolean("isFiller", false);
            ep.rawJson = o.toString();
            out.add(ep);
        }
        return out;
    }

    static EpisodeServerResult findEpisodeServer(Extension ext, OnlineEpisode ep, String server) throws Exception {
        JSONObject epObj = new JSONObject(ep.rawJson);
        String raw = SeanimeRuntime.callProvider(ext, "findEpisodeServer", new JSONArray().put(epObj).put(server == null ? "" : server), 25000);
        JSONObject o = new JSONObject(raw);
        EpisodeServerResult res = new EpisodeServerResult();
        res.server = o.optString("server", server);
        JSONObject hdrs = o.optJSONObject("headers");
        if (hdrs != null) {
            for (Iterator<String> it = hdrs.keys(); it.hasNext(); ) {
                String k = it.next();
                res.headers.put(k, hdrs.optString(k));
            }
        }
        JSONArray vs = o.optJSONArray("videoSources");
        for (int i = 0; vs != null && i < vs.length(); i++) {
            JSONObject vo = vs.getJSONObject(i);
            VideoSource s = new VideoSource();
            s.url = vo.optString("url");
            s.type = vo.optString("type", s.url.contains(".mpd") ? "dash" : "hls");
            s.quality = vo.optString("quality");
            s.label = vo.optString("label", s.quality.isEmpty() ? "Stream #" + (i + 1) : s.quality);
            JSONArray subs = vo.optJSONArray("subtitles");
            for (int j = 0; subs != null && j < subs.length(); j++) {
                JSONObject so = subs.getJSONObject(j);
                SubTrack st = new SubTrack();
                st.id = so.optString("id");
                st.url = so.optString("url");
                st.language = so.optString("language", so.optString("lang"));
                st.isDefault = so.optBoolean("isDefault", false);
                if (!st.url.isEmpty()) s.subtitles.add(st);
            }
            if (!s.url.isEmpty()) res.videoSources.add(s);
        }
        return res;
    }

    static List<TorrentResult> searchTorrents(Extension ext, String query, int episodeNumber, String resolution) throws Exception {
        JSONObject media = new JSONObject()
            .put("id", 0)
            .put("romajiTitle", query)
            .put("englishTitle", query)
            .put("format", "TV")
            .put("synonyms", new JSONArray());
        JSONObject opts = new JSONObject()
            .put("media", media)
            .put("query", query);
        if (episodeNumber > 0) opts.put("episodeNumber", episodeNumber);
        if (resolution != null && !resolution.isEmpty()) opts.put("resolution", resolution);
        String raw = SeanimeRuntime.callProvider(ext, "search", new JSONArray().put(opts), 8000);
        return parseTorrents(raw);
    }

    static List<TorrentResult> getLatestTorrents(Extension ext) throws Exception {
        String raw = SeanimeRuntime.callProvider(ext, "getLatest", new JSONArray(), 25000);
        return parseTorrents(raw);
    }

    static String resolveTorrentMagnet(Extension ext, TorrentResult t) {
        if (t.magnetLink != null && !t.magnetLink.isEmpty()) return t.magnetLink;
        try {
            String raw = SeanimeRuntime.callProvider(ext, "getTorrentMagnetLink", new JSONArray().put(new JSONObject(t.rawJson)), 15000);
            String m = raw == null ? "" : new org.json.JSONTokener(raw).nextValue().toString();
            if (m.startsWith("magnet:")) return m;
        } catch (Exception ignored) { }
        String hash = t.infoHash;
        if (hash == null || hash.isEmpty()) {
            try {
                String raw = SeanimeRuntime.callProvider(ext, "getTorrentInfoHash", new JSONArray().put(new JSONObject(t.rawJson)), 15000);
                hash = raw == null ? "" : new org.json.JSONTokener(raw).nextValue().toString();
            } catch (Exception ignored) { }
        }
        if (hash != null && !hash.isEmpty() && !"null".equals(hash)) {
            return "magnet:?xt=urn:btih:" + hash + "&dn=" + android.net.Uri.encode(t.name);
        }
        return t.downloadUrl;
    }

    private static List<TorrentResult> parseTorrents(String raw) throws JSONException {
        JSONArray arr = raw != null && raw.trim().startsWith("[") ? new JSONArray(raw) : new JSONArray();
        List<TorrentResult> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            TorrentResult t = new TorrentResult();
            t.name = o.optString("name");
            t.date = o.optString("date");
            t.size = o.optString("formattedSize", o.optLong("size") > 0 ? (o.optLong("size") / (1024 * 1024)) + " MB" : "");
            t.seeders = o.optInt("seeders");
            t.leechers = o.optInt("leechers");
            t.downloadUrl = o.optString("downloadUrl");
            t.magnetLink = o.optString("magnetLink");
            t.infoHash = o.optString("infoHash");
            t.resolution = o.optString("resolution");
            t.releaseGroup = o.optString("releaseGroup");
            t.episodeNumber = o.optInt("episodeNumber", -1);
            t.isBatch = o.optBoolean("isBatch", false);
            t.rawJson = o.toString();
            if (!t.name.isEmpty()) out.add(t);
        }
        return out;
    }

    static List<MangaResult> searchManga(Extension ext, String query) throws Exception {
        JSONObject opts = new JSONObject().put("query", query);
        String raw = SeanimeRuntime.callProvider(ext, "search", new JSONArray().put(opts), 25000);
        JSONArray arr = raw != null && raw.trim().startsWith("[") ? new JSONArray(raw) : new JSONArray();
        List<MangaResult> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            MangaResult m = new MangaResult();
            m.id = o.optString("id");
            m.title = o.optString("title");
            m.image = o.optString("image");
            m.synonyms = o.optString("synonyms");
            m.year = o.optInt("year") > 0 ? String.valueOf(o.optInt("year")) : "";
            if (!m.id.isEmpty()) out.add(m);
        }
        return out;
    }

    static List<ChapterResult> findChapters(Extension ext, String mangaId) throws Exception {
        String raw = SeanimeRuntime.callProvider(ext, "findChapters", new JSONArray().put(mangaId), 25000);
        JSONArray arr = raw != null && raw.trim().startsWith("[") ? new JSONArray(raw) : new JSONArray();
        List<ChapterResult> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            ChapterResult c = new ChapterResult();
            c.id = o.optString("id");
            c.title = o.optString("title");
            c.chapter = o.optString("chapter", String.valueOf(i + 1));
            c.url = o.optString("url");
            c.index = o.optInt("index", i);
            if (!c.id.isEmpty()) out.add(c);
        }
        return out;
    }

    static List<PageResult> findChapterPages(Extension ext, String chapterId) throws Exception {
        String raw = SeanimeRuntime.callProvider(ext, "findChapterPages", new JSONArray().put(chapterId), 25000);
        JSONArray arr = raw != null && raw.trim().startsWith("[") ? new JSONArray(raw) : new JSONArray();
        List<PageResult> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            PageResult p = new PageResult();
            p.url = o.optString("url");
            p.index = o.optInt("index", i);
            JSONObject hdrs = o.optJSONObject("headers");
            if (hdrs != null) {
                for (Iterator<String> it = hdrs.keys(); it.hasNext(); ) { String k = it.next(); p.headers.put(k, hdrs.optString(k)); }
            }
            if (!p.url.isEmpty()) out.add(p);
        }
        return out;
    }

    static List<Catalog.Title> listCustomSource(Extension ext, boolean manga, String search, int page) throws Exception {
        String method = manga ? "listManga" : "listAnime";
        String raw = SeanimeRuntime.callProvider(ext, method, new JSONArray().put(search == null ? "" : search).put(page).put(20), 25000);
        JSONObject obj = new JSONObject(raw);
        JSONArray arr = obj.optJSONArray("media");
        List<Catalog.Title> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject m = arr.getJSONObject(i);
            Catalog.Title t = new Catalog.Title();
            t.id = (manga ? "manga:" : "seanime:") + ext.id + ":" + m.optInt("id");
            t.type = manga ? "manga" : "series";
            t.anime = !manga;
            JSONObject title = m.optJSONObject("title");
            t.name = title != null ? title.optString("userPreferred", title.optString("romaji", title.optString("english"))) : m.optString("name");
            List<String> alts = new ArrayList<>();
            if (title != null) {
                String eng = title.optString("english", ""), rom = title.optString("romaji", ""), pref = title.optString("userPreferred", "");
                if (!eng.isEmpty() && !"null".equals(eng)) alts.add(eng);
                if (!rom.isEmpty() && !"null".equals(rom)) alts.add(rom);
                if (!pref.isEmpty() && !"null".equals(pref)) alts.add(pref);
            }
            JSONArray syn = m.optJSONArray("synonyms");
            for (int k = 0; syn != null && k < Math.min(4, syn.length()); k++) {
                String sv = syn.optString(k);
                if (!sv.isEmpty() && !"null".equals(sv)) alts.add(sv);
            }
            t.altTitles = String.join("|", alts);
            JSONObject cover = m.optJSONObject("coverImage");
            t.poster = cover != null ? cover.optString("large", cover.optString("medium")) : "";
            t.background = m.optString("bannerImage");
            t.overview = m.optString("description", "").replaceAll("<[^>]+>", " ").trim();
            JSONObject sd = m.optJSONObject("startDate");
            if (sd != null && sd.optInt("year") > 0) t.year = String.valueOf(sd.optInt("year"));
            if (!t.name.isEmpty()) out.add(t);
        }
        return out;
    }
}
