package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Shared execution & playback bridge for Stremio Addons and Seanime Extensions:
 * - Queries all active Stremio stream addons & Seanime providers for a Title/Episode
 * - Resolves Seanime OnlineStream episodes, servers, headers & subtitles into PlayerActivity
 * - Handles Magnet/InfoHash streams cleanly (external torrent/VLC intent or clipboard copy)
 * - Runs interactive Stremio Catalogs, Seanime Torrent Search, Manga Reader, Custom Sources, and UserConfig
 */
final class AddonPlayHelper {

    private static final long CACHE_TTL = 5 * 60_000L;

    private static final class CachedStreams {
        final long ts;
        final List<StremioAddons.StreamItem> stremio;
        final List<OnlineMatch> online;
        final List<TorrentMatch> torrents;
        final List<TitleTorrent> p2p;
        CachedStreams(long ts, List<StremioAddons.StreamItem> s,
                      List<OnlineMatch> on, List<TorrentMatch> tr, List<TitleTorrent> p2p) {
            this.ts = ts; this.stremio = s; this.online = on; this.torrents = tr; this.p2p = p2p;
        }
    }

    private static final class CachedTorrents {
        final long ts;
        final List<TitleTorrent> list;
        CachedTorrents(long ts, List<TitleTorrent> list) { this.ts = ts; this.list = list; }
    }

    private static final int MAX_MEM_CACHE = 30;
    private static final java.util.regex.Pattern CLEAN_SEP_PAT = java.util.regex.Pattern.compile("[:/\\|]+");
    private static final java.util.regex.Pattern MULTI_SPACE_PAT = java.util.regex.Pattern.compile("\\s+");
    private static final java.util.regex.Pattern SIZE_PAT = java.util.regex.Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(GB|GiB|MB|MiB)", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern SEEDERS_PAT = java.util.regex.Pattern.compile("(?:👤|seeds?:?|seeders?:?)\\s*(\\d+)", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final java.util.concurrent.ConcurrentHashMap<String, CachedStreams> STREAM_CACHE =
        new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, CachedTorrents> TORRENT_CACHE =
        new java.util.concurrent.ConcurrentHashMap<>();

    private static void putStreamCache(String key, CachedStreams val) {
        long now = System.currentTimeMillis();
        STREAM_CACHE.entrySet().removeIf(e -> now - e.getValue().ts >= CACHE_TTL);
        while (STREAM_CACHE.size() >= MAX_MEM_CACHE) {
            String oldestKey = null;
            long oldestTs = Long.MAX_VALUE;
            for (Map.Entry<String, CachedStreams> e : STREAM_CACHE.entrySet()) {
                if (e.getValue().ts < oldestTs) {
                    oldestTs = e.getValue().ts;
                    oldestKey = e.getKey();
                }
            }
            if (oldestKey == null) break;
            STREAM_CACHE.remove(oldestKey);
        }
        STREAM_CACHE.put(key, val);
    }

    private static void putTorrentCache(String key, CachedTorrents val) {
        long now = System.currentTimeMillis();
        TORRENT_CACHE.entrySet().removeIf(e -> now - e.getValue().ts >= CACHE_TTL);
        while (TORRENT_CACHE.size() >= MAX_MEM_CACHE) {
            String oldestKey = null;
            long oldestTs = Long.MAX_VALUE;
            for (Map.Entry<String, CachedTorrents> e : TORRENT_CACHE.entrySet()) {
                if (e.getValue().ts < oldestTs) {
                    oldestTs = e.getValue().ts;
                    oldestKey = e.getKey();
                }
            }
            if (oldestKey == null) break;
            TORRENT_CACHE.remove(oldestKey);
        }
        TORRENT_CACHE.put(key, val);
    }

    private static String headersToJson(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) return "{}";
        try {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) obj.put(e.getKey(), e.getValue());
            }
            return obj.toString();
        } catch (Exception ignored) {
            return "{}";
        }
    }

    static void showStreamsForTitle(Activity a, Catalog.Title t, int season, int episode) {
        if (t == null) return;
        final boolean isAnime = t.anime || "anime".equals(t.type) || StremioAddons.isAnimeCustomId(t.id);
        final boolean isDorama = t.dorama || "dorama".equals(t.type) || StremioAddons.isDoramaCustomId(t.id);
        String videoId = StremioAddons.videoIdFor(t, season, episode);
        String cacheKey = (t.id == null ? t.name : t.id) + ":" + Math.max(1, season) + ":" + episode;
        String displayTitle = t.name + (t.series() && episode > 0 ? " · T" + Math.max(1, season) + " E" + episode : "");

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Home.dp(a, 18), Home.dp(a, 14), Home.dp(a, 18), Home.dp(a, 14));
        root.setBackgroundColor(Home.BG);

        // Horizontal selectable filter chips for Stremio, Nuvio JS, P2P Trackers, Kodi/CloudStream & Seanime + Addons shortcut
        android.widget.HorizontalScrollView filterScroll = new android.widget.HorizontalScrollView(a);
        filterScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout filterBar = new LinearLayout(a);
        filterBar.setGravity(Gravity.CENTER_VERTICAL);
        filterScroll.addView(filterBar);
        LinearLayout.LayoutParams fsp = new LinearLayout.LayoutParams(-1, -2);
        fsp.bottomMargin = Home.dp(a, 8);
        root.addView(filterScroll, fsp);

        LinearLayout statusRow = new LinearLayout(a);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        ProgressBar spin = new ProgressBar(a);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Home.ACCENT_LIGHT));
        statusRow.addView(spin, new LinearLayout.LayoutParams(Home.dp(a, 24), Home.dp(a, 24)));
        TextView status = new TextView(a);
        status.setText(App.t(R.string.addons_streams_loading));
        status.setTextColor(Home.MUTED);
        status.setTextSize(13);
        status.setPadding(Home.dp(a, 12), 0, Home.dp(a, 8), 0);
        statusRow.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        TextView cancelPill = pillBtn(a, "✕ Cancelar", 0xFFDC2626, null);
        statusRow.addView(cancelPill);
        TextView retryPill = pillBtn(a, "↻ " + App.t(R.string.torrent_retry), Home.CARD_HI, null);
        retryPill.setVisibility(View.GONE);
        statusRow.addView(retryPill);
        root.addView(statusRow);

        ScrollView sc = new ScrollView(a);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Home.dp(a, 10), 0, 0);
        sc.addView(list);
        root.addView(sc, new LinearLayout.LayoutParams(-1, Home.dp(a, 370)));

        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(App.t(R.string.addons_streams_title, displayTitle))
            .setView(root)
            .setNeutralButton("⚙ Addons", (d, w) -> a.startActivity(new Intent(a, AddonsActivity.class)))
            .setNegativeButton(App.t(R.string.home_close), null)
            .create();
        final Runnable[] timeoutTask = {null};
        dlg.setOnDismissListener(d -> {
            if (timeoutTask[0] != null) App.main.removeCallbacks(timeoutTask[0]);
        });
        dlg.show();

        final String[] selectedAddon = {"ALL"};
        final List<StremioAddons.StreamItem> loadedStreams = Collections.synchronizedList(new ArrayList<>());
        final List<OnlineMatch> loadedOnline = Collections.synchronizedList(new ArrayList<>());
        final List<TorrentMatch> loadedTorrents = Collections.synchronizedList(new ArrayList<>());
        final List<TitleTorrent> loadedP2p = Collections.synchronizedList(new ArrayList<>());
        final List<AddonRepos.PlatformItem> kodiCloudList = new ArrayList<>();
        for (AddonRepos.PlatformItem bk : AddonRepos.savedExternalBookmarks()) {
            if (AddonRepos.PLAT_KODI.equals(bk.platform) || AddonRepos.PLAT_CLOUDSTREAM.equals(bk.platform)) {
                kodiCloudList.add(bk);
            }
        }
        final int[] runGen = {0};
        final boolean[] searchCanceled = {false};
        cancelPill.setOnClickListener(v -> {
            runGen[0]++;
            searchCanceled[0] = true;
            if (timeoutTask[0] != null) {
                App.main.removeCallbacks(timeoutTask[0]);
                timeoutTask[0] = null;
            }
            spin.setVisibility(View.GONE);
            cancelPill.setVisibility(View.GONE);
            retryPill.setVisibility(View.VISIBLE);
            status.setText("⏹ Búsqueda cancelada (resultados parciales listos)");
        });

        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            if (a.isFinishing() || a.isDestroyed() || !dlg.isShowing()) return;
            list.removeAllViews();
            filterBar.removeAllViews();

            List<StremioAddons.StreamItem> stremioSnap;
            synchronized (loadedStreams) { stremioSnap = new ArrayList<>(loadedStreams); }
            final String userLang = NexusVipEntitlements.detectedUserLanguageCode();
            stremioSnap.sort((s1, s2) -> {
                String d1 = (s1.addonName == null ? "" : s1.addonName) + " " + (s1.name == null ? "" : s1.name) + " " + s1.displayTitle();
                String d2 = (s2.addonName == null ? "" : s2.addonName) + " " + (s2.name == null ? "" : s2.name) + " " + s2.displayTitle();
                int l1 = NexusVipEntitlements.languageMatchScore(d1, userLang);
                int l2 = NexusVipEntitlements.languageMatchScore(d2, userLang);
                return Integer.compare(l2, l1);
            });
            List<OnlineMatch> onlineSnap;
            synchronized (loadedOnline) { onlineSnap = new ArrayList<>(loadedOnline); }
            List<TorrentMatch> torSnap;
            synchronized (loadedTorrents) { torSnap = new ArrayList<>(loadedTorrents); }

            // Priority-ordered filter chips: Anime/Dorama = Nuvio+Seanime+P2P; Movies/Series = Stremio+Nuvio+P2P+Kodi/CS
            List<String[]> chipSpecs = new ArrayList<>();
            java.util.Set<String> seenChips = new java.util.LinkedHashSet<>();
            chipSpecs.add(new String[]{"ALL", "Todos"});
            seenChips.add("ALL");

            boolean hasNuvioStreams = false;
            for (StremioAddons.StreamItem s : stremioSnap) {
                if (s.addonId != null && s.addonId.startsWith("nuvio-")) { hasNuvioStreams = true; break; }
            }
            if ((isAnime || isDorama) && hasNuvioStreams && seenChips.add("nuvio")) {
                chipSpecs.add(new String[]{"nuvio", "Nuvio JS"});
            }
            if (isAnime) {
                for (OnlineMatch om : onlineSnap) {
                    if (!om.results.isEmpty() && seenChips.add("seanime:" + om.ext.id)) {
                        chipSpecs.add(new String[]{"seanime:" + om.ext.id, om.ext.name});
                    }
                }
            }
            for (StremioAddons.Addon ad : StremioAddons.list()) {
                if (ad.enabled && ad.hasResource("stream") && seenChips.add("stremio:" + ad.id)) {
                    chipSpecs.add(new String[]{"stremio:" + ad.id, ad.name});
                }
            }
            if (!isAnime && !isDorama && hasNuvioStreams && seenChips.add("nuvio")) {
                chipSpecs.add(new String[]{"nuvio", "Nuvio JS"});
            }
            chipSpecs.add(new String[]{"p2p", App.t(R.string.addons_p2p_sources)});
            if (!kodiCloudList.isEmpty()) chipSpecs.add(new String[]{"kodi_cs", App.t(R.string.addons_kodi_cloud)});
            if (!isAnime) {
                for (OnlineMatch om : onlineSnap) {
                    if (!om.results.isEmpty() && seenChips.add("seanime:" + om.ext.id)) {
                        chipSpecs.add(new String[]{"seanime:" + om.ext.id, om.ext.name});
                    }
                }
            }
            for (TorrentMatch tm : torSnap) {
                if (!tm.results.isEmpty() && seenChips.add("seanime:" + tm.ext.id)) {
                    chipSpecs.add(new String[]{"seanime:" + tm.ext.id, tm.ext.name});
                }
            }

            for (String[] sp : chipSpecs) {
                boolean on = sp[0].equals(selectedAddon[0]);
                TextView chip = pillBtn(a, sp[1], on ? Home.ACCENT : Home.CARD_HI, v -> {
                    selectedAddon[0] = sp[0];
                    render[0].run();
                });
                chip.setTextColor(on ? 0xFFFFFFFF : Home.TEXT);
                filterBar.addView(chip);
            }

            final int[] shownCount = {0};

            Runnable addStremioSection = () -> {
                List<StremioAddons.StreamItem> filteredStremio = new ArrayList<>();
                for (StremioAddons.StreamItem s : stremioSnap) {
                    boolean matchNuvio = "nuvio".equals(selectedAddon[0]) && s.addonId != null && s.addonId.startsWith("nuvio-");
                    if ("ALL".equals(selectedAddon[0]) || matchNuvio || ("stremio:" + s.addonId).equals(selectedAddon[0])) {
                        filteredStremio.add(s);
                    }
                }
                if (!filteredStremio.isEmpty()) {
                    shownCount[0] += filteredStremio.size();
                    list.addView(sectionHeader(a, "Stremio / Nuvio Streams (" + filteredStremio.size() + ")"));
                    boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(a);
                    for (StremioAddons.StreamItem s : filteredStremio) {
                        String sName = s.name == null ? "" : s.name;
                        String sAddon = s.addonName == null ? "" : s.addonName;
                        String rawDisp = s.displayTitle();
                        String disp = rawDisp == null ? "" : rawDisp.replace('\n', ' ');
                        String sub = sAddon + (sName.isEmpty() ? "" : " · " + sName.replace('\n', ' '));
                        boolean is4kLocked = !vipUnlocked && NexusVipEntitlements.isQualityBlockedForPlan(false, 0, disp + " " + sub);
                        String badge = is4kLocked
                            ? "👑 4K VIP"
                            : (s.isDirectPlayable() ? "▶ VER" : s.isTorrent() ? "⬇ TORRENT" : s.isYoutube() ? "YOUTUBE" : "ENLACE");
                        int badgeColor = is4kLocked
                            ? Home.AMBER
                            : (s.isDirectPlayable() ? Home.GREEN : s.isTorrent() ? Home.ACCENT_LIGHT : Home.AMBER);
                        View.OnClickListener dlAct = s.isDirectPlayable() ? v -> {
                            if (is4kLocked) {
                                NexusVipEntitlements.showVipUpgradeDialog(
                                    a,
                                    "Descargar contenido en 4K / UHD requiere Nexus VIP (10 USDT/mes). En plan gratis el máximo es HD 1080p."
                                );
                                return;
                            }
                            dlg.dismiss();
                            downloadDirectStream(a, displayTitle, s.url, s.isDash(), s.headers);
                        } : null;
                        list.addView(resultRowWithDownload(a, disp, sub, badge, badgeColor,
                            v -> {
                                if (is4kLocked) {
                                    NexusVipEntitlements.showVipUpgradeDialog(
                                        a,
                                        "Los streams y torrents en 4K / UHD / 1440p+ son exclusivos de Nexus VIP (10 USDT/mes). En plan Free puedes reproducir hasta HD 1080p."
                                    );
                                    return;
                                }
                                dlg.dismiss();
                                openStremioStream(a, t, season, episode, s, stremioSnap);
                            }, dlAct));
                    }
                }
            };

            Runnable addP2pSection = () -> {
                if (!"ALL".equals(selectedAddon[0]) && !"p2p".equals(selectedAddon[0])) return;
                List<TitleTorrent> p2pSnap = mergeAndSortTorrents(loadedP2p, isAnime);
                if (!p2pSnap.isEmpty()) {
                    shownCount[0] += p2pSnap.size();
                    list.addView(sectionHeader(a, App.t(R.string.addons_p2p_sources) + " (" + p2pSnap.size() + ")"));
                    int lim = Math.min(20, p2pSnap.size());
                    boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(a);
                    for (int i = 0; i < lim; i++) {
                        TitleTorrent tt = p2pSnap.get(i);
                        boolean is4kLocked = !vipUnlocked && NexusVipEntitlements.isQualityBlockedForPlan(false, 0, tt.quality + " " + tt.title);
                        String meta = tt.source + " · " + tt.quality
                            + (tt.size.isEmpty() ? "" : " · " + tt.size)
                            + (tt.seeders > 0 ? " · S:" + tt.seeders : "");
                        list.addView(resultRow(a, tt.title, meta,
                            is4kLocked ? "👑 4K VIP" : "⬇ TORRENT",
                            is4kLocked ? Home.AMBER : Home.ACCENT_LIGHT, v -> {
                                if (is4kLocked) {
                                    NexusVipEntitlements.showVipUpgradeDialog(
                                        a,
                                        "Este torrent en " + tt.quality + " requiere Nexus VIP (10 USDT/mes). Los usuarios gratis pueden usar torrents hasta HD 1080p."
                                    );
                                    return;
                                }
                                String dlName = t.name + (t.series() && episode > 0 ? " T" + Math.max(1, season) + " E" + episode : "") + " [" + tt.quality + "]";
                                showTorrentChoiceDialog(a, dlName, tt.magnet, tt.infoHash, episode, () -> { });
                            }));
                    }
                }
            };

            Runnable addKodiCloudSection = () -> {
                if (!"ALL".equals(selectedAddon[0]) && !"kodi_cs".equals(selectedAddon[0])) return;
                if (kodiCloudList.isEmpty()) return;
                shownCount[0] += kodiCloudList.size();
                list.addView(sectionHeader(a, App.t(R.string.addons_kodi_cloud) + " (" + kodiCloudList.size() + ")"));
                for (AddonRepos.PlatformItem bk : kodiCloudList) {
                    String platLabel = AddonRepos.PLAT_KODI.equals(bk.platform) ? "Kodi" : "CloudStream";
                    String q = cleanQueryTitle(t.name) + (t.series() && episode > 0 ? " S" + String.format(Locale.ROOT, "%02dE%02d", Math.max(1, season), episode) : "");
                    list.addView(resultRow(a, bk.name, platLabel + " · Buscar \"" + q + "\"", "▶ BUSCAR", Home.GREEN, v -> {
                        dlg.dismiss();
                        String url = "https://duckduckgo.com/?q=" + Uri.encode(q + " " + (bk.searchQuery.isEmpty() ? bk.name : bk.searchQuery) + " watch online");
                        a.startActivity(WebActivity.open(a, bk.name, url, url));
                    }));
                }
            };

            Runnable addSeanimeSection = () -> {
                for (OnlineMatch om : onlineSnap) {
                    if (om.results.isEmpty()) continue;
                    if (!"ALL".equals(selectedAddon[0]) && !("seanime:" + om.ext.id).equals(selectedAddon[0])) continue;
                    shownCount[0] += om.results.size();
                    list.addView(sectionHeader(a, "Seanime · " + om.ext.name));
                    for (SeanimeExtensions.OnlineResult r : om.results) {
                        list.addView(resultRow(a, r.title, om.ext.name + " · " + r.subOrDub.toUpperCase(Locale.ROOT), "EJECUTAR", Home.ACCENT_LIGHT, v -> {
                            dlg.dismiss();
                            openSeanimeOnlineResult(a, om.ext, r, t, season, episode);
                        }));
                    }
                }

                for (TorrentMatch tm : torSnap) {
                    if (tm.results.isEmpty()) continue;
                    if (!"ALL".equals(selectedAddon[0]) && !("seanime:" + tm.ext.id).equals(selectedAddon[0])) continue;
                    shownCount[0] += tm.results.size();
                    list.addView(sectionHeader(a, "Torrents Seanime · " + tm.ext.name));
                    int limit = Math.min(20, tm.results.size());
                    boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(a);
                    for (int i = 0; i < limit; i++) {
                        SeanimeExtensions.TorrentResult tr = tm.results.get(i);
                        boolean is4kLocked = !vipUnlocked && NexusVipEntitlements.isQualityBlockedForPlan(false, 0, tr.resolution + " " + tr.name);
                        String meta = tm.ext.name + (tr.resolution.isEmpty() ? "" : " · " + tr.resolution)
                            + (tr.size.isEmpty() ? "" : " · " + tr.size)
                            + " · S:" + tr.seeders;
                        list.addView(resultRow(a, tr.name, meta,
                            is4kLocked ? "👑 4K VIP" : "⬇ TORRENT",
                            is4kLocked ? Home.AMBER : Home.ACCENT_LIGHT, v -> {
                                if (is4kLocked) {
                                    NexusVipEntitlements.showVipUpgradeDialog(
                                        a,
                                        "Los torrents en calidad 4K/UHD requieren Nexus VIP (10 USDT/mes)."
                                    );
                                    return;
                                }
                                Toast.makeText(a, "Preparando torrent…", Toast.LENGTH_SHORT).show();
                                App.io.execute(() -> {
                                    String mag = SeanimeExtensions.resolveTorrentMagnet(tm.ext, tr);
                                    a.runOnUiThread(() -> showMagnetActions(a, tr.name, mag, tr.infoHash, episode));
                                });
                            }));
                    }
                }
            };

            if (isAnime) {
                addSeanimeSection.run();
                addStremioSection.run();
                addP2pSection.run();
                addKodiCloudSection.run();
            } else {
                addStremioSection.run();
                addP2pSection.run();
                addKodiCloudSection.run();
                addSeanimeSection.run();
            }

            if (spin.getVisibility() == View.GONE) {
                cancelPill.setVisibility(View.GONE);
                retryPill.setVisibility(View.VISIBLE);
                if (!searchCanceled[0]) {
                    if (shownCount[0] == 0) {
                        status.setText(App.t(R.string.addons_streams_none));
                        list.addView(sectionHeader(a, App.t(R.string.addons_try_other_chip)));
                    } else {
                        status.setText(shownCount[0] + " streams / torrents listos (idioma " + userLang.toUpperCase(Locale.ROOT) + ")");
                    }
                }
            } else if (shownCount[0] > 0) {
                status.setText(shownCount[0] + " encontrados (" + userLang.toUpperCase(Locale.ROOT) + ") · cargando…");
            }
        };

        final boolean[] bypassCache = {false};
        Runnable[] startLoad = new Runnable[1];
        startLoad[0] = () -> {
            final int gen = ++runGen[0];
            searchCanceled[0] = false;
            if (timeoutTask[0] != null) {
                App.main.removeCallbacks(timeoutTask[0]);
                timeoutTask[0] = null;
            }
            loadedStreams.clear();
            loadedOnline.clear();
            loadedTorrents.clear();
            loadedP2p.clear();

            if (!bypassCache[0]) {
                CachedStreams cached = STREAM_CACHE.get(cacheKey);
                if (cached != null && System.currentTimeMillis() - cached.ts < CACHE_TTL) {
                    loadedStreams.addAll(cached.stremio);
                    loadedOnline.addAll(cached.online);
                    loadedTorrents.addAll(cached.torrents);
                    if (cached.p2p != null) loadedP2p.addAll(cached.p2p);
                    spin.setVisibility(View.GONE);
                    cancelPill.setVisibility(View.GONE);
                    retryPill.setVisibility(View.VISIBLE);
                    render[0].run();
                    return;
                }
            }
            final java.util.concurrent.atomic.AtomicBoolean liveAdded = new java.util.concurrent.atomic.AtomicBoolean(false);
            final java.util.concurrent.atomic.AtomicBoolean savedOnce = new java.util.concurrent.atomic.AtomicBoolean(false);
            if (!bypassCache[0]) {
                String stType = t.series() ? "series" : t.type;
                List<StremioAddons.StreamItem> diskStremio = OfflineCache.loadStremioStreams(stType + ":" + videoId);
                if (diskStremio.isEmpty() && isAnime) diskStremio = OfflineCache.loadStremioStreams("anime:" + videoId);
                List<AddonPlayHelper.TitleTorrent> diskP2p = OfflineCache.loadTorrents(cacheKey);
                if (!diskStremio.isEmpty()) loadedStreams.addAll(diskStremio);
                if (!diskP2p.isEmpty()) loadedP2p.addAll(diskP2p);
            }
            bypassCache[0] = false;
            spin.setVisibility(View.VISIBLE);
            cancelPill.setVisibility(View.VISIBLE);
            retryPill.setVisibility(View.GONE);
            status.setText(!loadedStreams.isEmpty() || !loadedP2p.isEmpty()
                ? "📦 Caché offline lista · actualizando en red…"
                : App.t(R.string.addons_streams_loading));
            render[0].run();

            String baseTitle = cleanQueryTitle(t.name);
            int effSeason = Math.max(1, season);
            boolean isSeriesEp = t.series() && episode > 0;
            String sEp = String.format(Locale.ROOT, "S%02dE%02d", effSeason, episode);
            String dEp = String.format(Locale.ROOT, "E%02d", episode);
            String p2pQ = isSeriesEp ? (isDorama ? baseTitle + " " + dEp : baseTitle + " " + sEp) : baseTitle;

            List<SeanimeExtensions.Extension> allOnline = SeanimeExtensions.byType(SeanimeExtensions.TYPE_ONLINESTREAM);
            List<SeanimeExtensions.Extension> nuvioExts = pickRelevantNuvioExts(allOnline, isAnime, isDorama);
            List<SeanimeExtensions.Extension> onlineExts = pickRelevantOnlineExts(allOnline, isAnime);
            List<SeanimeExtensions.Extension> torrentExts = pickRelevantTorrentExts(SeanimeExtensions.byType(SeanimeExtensions.TYPE_TORRENT), isAnime, isDorama);
            final boolean queryNodes = (isAnime || isDorama || StremioAddons.isAnimeOrDoramaId(t.id)) && baseTitle.length() >= 2;
            int totalJobs = 5 + (nuvioExts.isEmpty() ? 0 : 1) + (queryNodes ? 1 : 0) + onlineExts.size() + torrentExts.size();
            java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger(totalJobs);

            Runnable maybeSaveCache = () -> {
                if (!liveAdded.get() || !savedOnce.compareAndSet(false, true)) return;
                final List<StremioAddons.StreamItem> stSnap;
                synchronized (loadedStreams) { stSnap = new ArrayList<>(loadedStreams); }
                final List<OnlineMatch> onSnap;
                synchronized (loadedOnline) { onSnap = new ArrayList<>(loadedOnline); }
                final List<TorrentMatch> torSnap;
                synchronized (loadedTorrents) { torSnap = new ArrayList<>(loadedTorrents); }
                final List<TitleTorrent> p2pSnap = mergeAndSortTorrents(loadedP2p, isAnime || isDorama);
                if (!stSnap.isEmpty() || !onSnap.isEmpty() || !torSnap.isEmpty() || !p2pSnap.isEmpty()) {
                    putStreamCache(cacheKey, new CachedStreams(System.currentTimeMillis(), stSnap, onSnap, torSnap, p2pSnap));
                    final String stType = t.series() ? "series" : t.type;
                    App.io.execute(() -> {
                        if (!stSnap.isEmpty()) OfflineCache.saveStremioStreams(stType + ":" + videoId, stSnap);
                        if (!p2pSnap.isEmpty()) OfflineCache.saveTorrents(cacheKey, p2pSnap);
                    });
                }
            };

            Runnable uiRefresh = () -> a.runOnUiThread(() -> {
                if (gen != runGen[0] || a.isFinishing() || a.isDestroyed() || !dlg.isShowing()) return;
                render[0].run();
            });

            Runnable onStepDone = () -> {
                boolean allDone = pending.decrementAndGet() <= 0;
                if (allDone) maybeSaveCache.run();
                a.runOnUiThread(() -> {
                    if (gen != runGen[0] || a.isFinishing() || a.isDestroyed() || !dlg.isShowing()) return;
                    if (allDone) {
                        if (timeoutTask[0] != null) {
                            App.main.removeCallbacks(timeoutTask[0]);
                            timeoutTask[0] = null;
                        }
                        spin.setVisibility(View.GONE);
                    }
                    render[0].run();
                });
            };

            // 1) Stremio addons progressively per addon
            App.io.execute(() -> {
                try {
                    String primaryType = t.series() ? "series" : t.type;
                    StremioAddons.fetchStreamsProgressive(primaryType, videoId, (ad, items) -> {
                        if (items != null && !items.isEmpty()) {
                            synchronized (loadedStreams) {
                                for (StremioAddons.StreamItem si : items) {
                                    boolean dup = false;
                                    for (StremioAddons.StreamItem ex : loadedStreams) {
                                        if ((!si.infoHash.isEmpty() && si.infoHash.equalsIgnoreCase(ex.infoHash))
                                            || (!si.url.isEmpty() && si.url.equals(ex.url))) { dup = true; break; }
                                    }
                                    if (!dup) loadedStreams.add(si);
                                }
                            }
                            if (!"offline_cache".equals(ad.id)) liveAdded.set(true);
                            uiRefresh.run();
                        }
                    }, null);
                    if (isAnime && !"anime".equals(primaryType)) {
                        StremioAddons.fetchStreamsProgressive("anime", videoId, (ad, items) -> {
                            if (items != null && !items.isEmpty()) {
                                synchronized (loadedStreams) {
                                    for (StremioAddons.StreamItem si : items) {
                                        boolean dup = false;
                                        for (StremioAddons.StreamItem ex : loadedStreams) {
                                            if ((!si.infoHash.isEmpty() && si.infoHash.equalsIgnoreCase(ex.infoHash))
                                                || (!si.url.isEmpty() && si.url.equals(ex.url))) { dup = true; break; }
                                        }
                                        if (!dup) loadedStreams.add(si);
                                    }
                                }
                                if (!"offline_cache".equals(ad.id)) liveAdded.set(true);
                                uiRefresh.run();
                            }
                        }, null);
                    }
                    if (isDorama && !"dorama".equals(primaryType)) {
                        StremioAddons.fetchStreamsProgressive("dorama", videoId, (ad, items) -> {
                            if (items != null && !items.isEmpty()) {
                                synchronized (loadedStreams) {
                                    for (StremioAddons.StreamItem si : items) {
                                        boolean dup = false;
                                        for (StremioAddons.StreamItem ex : loadedStreams) {
                                            if ((!si.infoHash.isEmpty() && si.infoHash.equalsIgnoreCase(ex.infoHash))
                                                || (!si.url.isEmpty() && si.url.equals(ex.url))) { dup = true; break; }
                                        }
                                        if (!dup) loadedStreams.add(si);
                                    }
                                }
                                if (!"offline_cache".equals(ad.id)) liveAdded.set(true);
                                uiRefresh.run();
                            }
                        }, null);
                    }
                    if (isDorama && t.id != null && t.id.startsWith("mdl:") && !t.imdbId().isEmpty()) {
                        String mdlNativeId = t.series() && episode > 0 ? t.id + ":" + effSeason + ":" + episode : t.id;
                        if (!mdlNativeId.equals(videoId)) {
                            StremioAddons.fetchStreamsProgressive("series", mdlNativeId, (ad, items) -> {
                                if (items != null && !items.isEmpty()) {
                                    synchronized (loadedStreams) { loadedStreams.addAll(items); }
                                    if (!"offline_cache".equals(ad.id)) liveAdded.set(true);
                                    uiRefresh.run();
                                }
                            }, null);
                        }
                    }
                    if (isAnime && t.id != null && t.id.startsWith("tt") && episode > 0 && loadedStreams.size() < 4) {
                        Map<String, String> ae = Catalog.animeEntry(t, effSeason, episode);
                        String kId = ae.get("kitsu");
                        String kEp = ae.get("episode");
                        if (kId != null && !kId.isEmpty() && kEp != null && !kEp.isEmpty()) {
                            String kv = "kitsu:" + kId + ":" + kEp;
                            StremioAddons.fetchStreamsProgressive("series", kv, (ad, items) -> {
                                if (items != null && !items.isEmpty()) {
                                    synchronized (loadedStreams) { loadedStreams.addAll(items); }
                                    liveAdded.set(true);
                                    uiRefresh.run();
                                }
                            }, null);
                            StremioAddons.fetchStreamsProgressive("anime", kv, (ad, items) -> {
                                if (items != null && !items.isEmpty()) {
                                    synchronized (loadedStreams) { loadedStreams.addAll(items); }
                                    liveAdded.set(true);
                                    uiRefresh.run();
                                }
                            }, null);
                        }
                    }
                    if (t.id != null && t.id.startsWith("ia:")) {
                        List<StremioAddons.StreamItem> iaStreams = ApiDeposuProviders.resolveArchiveStreams(t.id, t.name);
                        if (!iaStreams.isEmpty()) {
                            synchronized (loadedStreams) { loadedStreams.addAll(iaStreams); }
                            liveAdded.set(true);
                            uiRefresh.run();
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    onStepDone.run();
                }
            });

            // 1a) Native NodeProviders (anime & dorama HTML/API parsers)
            if (queryNodes) {
                App.io.execute(() -> {
                    try {
                        List<NodeMediaItem> nodeHits = NodeProviders.searchAll(baseTitle, 3);
                        List<StremioAddons.StreamItem> mapped = new ArrayList<>();
                        for (NodeMediaItem item : nodeHits) {
                            if (item == null || item.url == null || item.url.isEmpty()) continue;
                            String u = item.url.trim();
                            if (!u.startsWith("http://") && !u.startsWith("https://")) continue;
                            if (isDorama && !item.providerId.equals("doramasyt") && !item.providerId.equals("index_sites") && !item.providerId.equals("cuevana")) {
                                continue;
                            }
                            StremioAddons.StreamItem si = new StremioAddons.StreamItem();
                            si.addonId = "node-" + item.providerId;
                            si.addonName = "Nodo · " + item.providerName;
                            si.name = item.providerName;
                            si.title = item.title + (item.year.isEmpty() ? "" : " (" + item.year + ")");
                            si.externalUrl = u;
                            mapped.add(si);
                        }
                        if (!mapped.isEmpty()) {
                            synchronized (loadedStreams) {
                                for (StremioAddons.StreamItem si : mapped) {
                                    boolean dup = false;
                                    for (StremioAddons.StreamItem ex : loadedStreams) {
                                        if (!si.externalUrl.isEmpty() && si.externalUrl.equals(ex.externalUrl)) { dup = true; break; }
                                    }
                                    if (!dup) loadedStreams.add(si);
                                }
                            }
                            liveAdded.set(true);
                            uiRefresh.run();
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        onStepDone.run();
                    }
                });
            }

            // 1b) Nuvio JS scrapers (TMDB ID direct stream execution: OnlyKDrama, KissKH, HiAnime, 4KHDHub, Showbox, etc.)
            if (!nuvioExts.isEmpty()) {
                App.io.execute(() -> {
                    try {
                        String tmdbId = resolveTmdbIdForNuvio(t);
                        if (!tmdbId.isEmpty()) {
                            String mType = t.series() ? "tv" : "movie";
                            List<CompletableFuture<Void>> nJobs = new ArrayList<>();
                            for (SeanimeExtensions.Extension ext : nuvioExts) {
                                nJobs.add(CompletableFuture.runAsync(() -> {
                                    try {
                                        String raw = SeanimeRuntime.callNuvioStreams(ext, tmdbId, mType, effSeason, Math.max(1, episode), 7500);
                                        if (raw == null || !raw.trim().startsWith("[")) return;
                                        JSONArray arr = new JSONArray(raw);
                                        List<StremioAddons.StreamItem> found = new ArrayList<>();
                                        for (int i = 0; i < arr.length(); i++) {
                                            JSONObject so = arr.optJSONObject(i);
                                            if (so == null) continue;
                                            String u = so.optString("url");
                                            if (u.isEmpty()) continue;
                                            StremioAddons.StreamItem si = new StremioAddons.StreamItem();
                                            si.addonId = ext.id;
                                            si.addonName = ext.name;
                                            si.name = so.optString("name", ext.name);
                                            String qual = so.optString("quality", "");
                                            String sz = so.optString("size", "");
                                            String ttl = so.optString("title", "");
                                            si.title = (!ttl.isEmpty() ? ttl : si.name)
                                                + (qual.isEmpty() ? "" : " · " + qual)
                                                + (sz.isEmpty() ? "" : " · " + sz);
                                            si.url = u;
                                            JSONObject hdrs = so.optJSONObject("headers");
                                            if (hdrs != null) {
                                                for (java.util.Iterator<String> it = hdrs.keys(); it.hasNext(); ) {
                                                    String k = it.next();
                                                    si.headers.put(k, hdrs.optString(k));
                                                }
                                            }
                                            found.add(si);
                                        }
                                        if (!found.isEmpty()) {
                                            synchronized (loadedStreams) { loadedStreams.addAll(found); }
                                            liveAdded.set(true);
                                            uiRefresh.run();
                                        }
                                    } catch (Exception ignored) { }
                                }, App.io));
                            }
                            long nd = System.currentTimeMillis() + 7500L;
                            for (CompletableFuture<Void> nj : nJobs) {
                                try { nj.get(Math.max(100L, nd - System.currentTimeMillis()), TimeUnit.MILLISECONDS); } catch (Exception ignored) { }
                            }
                        }
                    } catch (Exception ignored) {
                    } finally {
                        onStepDone.run();
                    }
                });
            }

            // 2) Knaben P2P tracker search
            App.io.execute(() -> {
                try {
                    List<SeanimeExtensions.TorrentResult> hits = new ArrayList<>(searchKnabenTorrents(p2pQ));
                    if (isSeriesEp && isDorama && hits.size() < 4) hits.addAll(searchKnabenTorrents(baseTitle + " " + sEp));
                    if (hits.size() < 3) hits.addAll(searchKnabenTorrents(baseTitle));
                    for (SeanimeExtensions.TorrentResult tr : hits) {
                        TitleTorrent tt = new TitleTorrent();
                        tt.title = tr.name;
                        tt.source = tr.releaseGroup.isEmpty() ? "Knaben" : tr.releaseGroup;
                        tt.infoHash = tr.infoHash.toLowerCase(Locale.ROOT);
                        tt.magnet = withTrackers(tr.magnetLink, tr.name);
                        tt.quality = parseQuality(tr.name);
                        tt.codec = parseCodec(tr.name);
                        tt.size = tr.size;
                        tt.seeders = tr.seeders;
                        tt.epScore = episodeMatchScore(tr.name, effSeason, episode);
                        tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
                        loadedP2p.add(tt);
                    }
                    if (!hits.isEmpty()) liveAdded.set(true);
                } catch (Exception ignored) {
                } finally {
                    onStepDone.run();
                }
            });

            // 3) Torrents-CSV global indexer
            App.io.execute(() -> {
                try {
                    List<TitleTorrent> csv = searchTorrentsCsv(p2pQ);
                    if (csv.isEmpty() && isSeriesEp) csv = searchTorrentsCsv(baseTitle + (isDorama ? " Complete" : ""));
                    if (csv.isEmpty() && isDorama) csv = searchTorrentsCsv(baseTitle);
                    for (TitleTorrent tt : csv) {
                        tt.epScore = episodeMatchScore(tt.title, effSeason, episode);
                        tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
                    }
                    if (!csv.isEmpty()) { loadedP2p.addAll(csv); liveAdded.set(true); }
                } catch (Exception ignored) {
                } finally {
                    onStepDone.run();
                }
            });

            // 4) Apibay multi-category search
            App.io.execute(() -> {
                try {
                    List<TitleTorrent> api = searchApibayTorrents(p2pQ);
                    if (api.isEmpty() && isSeriesEp) api = searchApibayTorrents(baseTitle);
                    for (TitleTorrent tt : api) {
                        tt.epScore = episodeMatchScore(tt.title, effSeason, episode);
                        tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
                    }
                    if (!api.isEmpty()) { loadedP2p.addAll(api); liveAdded.set(true); }
                } catch (Exception ignored) {
                } finally {
                    onStepDone.run();
                }
            });

            // 5) YTS (Movies) / Nyaa (Anime/Series/Doramas)
            App.io.execute(() -> {
                try {
                    if (!t.series() && !isAnime && !isDorama) {
                        List<TitleTorrent> yts = searchYtsTorrents(t.id != null && t.id.startsWith("tt") ? t.id : baseTitle, t.name);
                        if (!yts.isEmpty()) { loadedP2p.addAll(yts); liveAdded.set(true); }
                    } else {
                        List<SeanimeExtensions.TorrentResult> ny = new ArrayList<>(searchPublicTorrents(baseTitle + (episode > 0 ? " " + String.format(Locale.ROOT, "%02d", episode) : "")));
                        if (isDorama && ny.size() < 3) ny.addAll(searchPublicTorrents(baseTitle));
                        for (SeanimeExtensions.TorrentResult tr : ny) {
                            TitleTorrent tt = new TitleTorrent();
                            tt.title = tr.name;
                            tt.source = "Nyaa";
                            tt.infoHash = tr.infoHash.toLowerCase(Locale.ROOT);
                            tt.magnet = withTrackers(tr.magnetLink, tr.name);
                            tt.quality = parseQuality(tr.name);
                            tt.codec = parseCodec(tr.name);
                            tt.size = tr.size;
                            tt.seeders = tr.seeders;
                            tt.epScore = episodeMatchScore(tr.name, effSeason, episode);
                            tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
                            loadedP2p.add(tt);
                        }
                        if (!ny.isEmpty()) liveAdded.set(true);
                    }
                } catch (Exception ignored) {
                } finally {
                    onStepDone.run();
                }
            });

            // 6) Seanime OnlineStream
            int yr = Catalog.startYear(t.year);
            for (SeanimeExtensions.Extension ext : onlineExts) {
                CompletableFuture.supplyAsync(() -> {
                    OnlineMatch om = new OnlineMatch();
                    om.ext = ext;
                    try { om.results = SeanimeExtensions.searchOnline(ext, t.name, false, yr); }
                    catch (Exception e) { om.error = e.getMessage(); }
                    return om;
                }, App.io).whenComplete((om, err) -> {
                    if (om != null && !om.results.isEmpty()) { loadedOnline.add(om); liveAdded.set(true); }
                    onStepDone.run();
                });
            }

            // 7) Seanime Torrents
            for (SeanimeExtensions.Extension ext : torrentExts) {
                CompletableFuture.supplyAsync(() -> {
                    TorrentMatch tm = new TorrentMatch();
                    tm.ext = ext;
                    try {
                        String q = isAnime ? baseTitle : (episode > 0 ? p2pQ : baseTitle);
                        int epArg = (isAnime || isDorama) ? episode : 0;
                        tm.results = SeanimeExtensions.searchTorrents(ext, q, epArg, "");
                        if (tm.results.isEmpty() && episode > 0) {
                            tm.results = SeanimeExtensions.searchTorrents(ext, baseTitle, episode, "");
                        }
                    } catch (Exception e) { tm.error = e.getMessage(); }
                    return tm;
                }, App.io).whenComplete((tm, err) -> {
                    if (tm != null && !tm.results.isEmpty()) { loadedTorrents.add(tm); liveAdded.set(true); }
                    onStepDone.run();
                });
            }

            timeoutTask[0] = () -> {
                if (gen != runGen[0] || a.isFinishing() || a.isDestroyed() || !dlg.isShowing()) return;
                if (spin.getVisibility() == View.VISIBLE) {
                    maybeSaveCache.run();
                    spin.setVisibility(View.GONE);
                    render[0].run();
                }
            };
            App.main.postDelayed(timeoutTask[0], 9000L);
        };

        retryPill.setOnClickListener(v -> {
            STREAM_CACHE.remove(cacheKey);
            bypassCache[0] = true;
            startLoad[0].run();
        });

        startLoad[0].run();
    }

    private static List<SeanimeExtensions.Extension> pickRelevantNuvioExts(List<SeanimeExtensions.Extension> all, boolean isAnime, boolean isDorama) {
        List<SeanimeExtensions.Extension> prio = new ArrayList<>(), rest = new ArrayList<>();
        for (SeanimeExtensions.Extension ext : all) {
            if (!ext.id.startsWith("nuvio-")) continue;
            String low = (ext.id + " " + ext.name).toLowerCase(Locale.ROOT);
            boolean hit = isDorama
                ? (low.contains("kdrama") || low.contains("kisskh") || low.contains("dramacool") || low.contains("showbox") || low.contains("moviebox") || low.contains("vidlink"))
                : isAnime
                ? (low.contains("hianime") || low.contains("animekai") || low.contains("animepahe") || low.contains("allwish") || low.contains("animesalt") || low.contains("vidlink"))
                : (low.contains("4khdhub") || low.contains("uhdmovies") || low.contains("showbox") || low.contains("moviebox") || low.contains("vidlink") || low.contains("vidsrc") || low.contains("vixsrc") || low.contains("netmirror") || low.contains("streamflix") || low.contains("yflix"));
            if (hit) prio.add(ext);
            else rest.add(ext);
        }
        List<SeanimeExtensions.Extension> out = new ArrayList<>(prio);
        for (SeanimeExtensions.Extension ext : rest) {
            if (out.size() >= 12) break;
            out.add(ext);
        }
        return out.size() > 12 ? new ArrayList<>(out.subList(0, 12)) : out;
    }

    private static List<SeanimeExtensions.Extension> pickRelevantOnlineExts(List<SeanimeExtensions.Extension> all, boolean isAnime) {
        List<SeanimeExtensions.Extension> builtins = new ArrayList<>(), rest = new ArrayList<>();
        for (SeanimeExtensions.Extension ext : all) {
            if (ext.id.startsWith("nuvio-")) continue;
            if (!isAnime && ext.id.contains("mangayomi") && ext.name.toLowerCase(Locale.ROOT).contains("manga")) continue;
            if (ext.id.startsWith("nexus-")) builtins.add(ext);
            else rest.add(ext);
        }
        List<SeanimeExtensions.Extension> out = new ArrayList<>(builtins);
        for (SeanimeExtensions.Extension ext : rest) {
            if (out.size() >= 12) break;
            out.add(ext);
        }
        return out;
    }

    private static List<SeanimeExtensions.Extension> pickRelevantTorrentExts(List<SeanimeExtensions.Extension> all, boolean isAnime, boolean isDorama) {
        List<SeanimeExtensions.Extension> prio = new ArrayList<>(), rest = new ArrayList<>();
        for (SeanimeExtensions.Extension ext : all) {
            if (isDorama && "nexus-dorama-torrents".equals(ext.id)) { prio.add(0, ext); continue; }
            if (isAnime && "nexus-nyaa-tosho".equals(ext.id)) { prio.add(0, ext); continue; }
            if (ext.id.startsWith("nexus-")) prio.add(ext);
            else rest.add(ext);
        }
        List<SeanimeExtensions.Extension> out = new ArrayList<>(prio);
        for (SeanimeExtensions.Extension ext : rest) {
            if (out.size() >= 10) break;
            out.add(ext);
        }
        return out;
    }

    private static String resolveTmdbIdForNuvio(Catalog.Title t) {
        if (t == null) return "";
        if (t.tmdb != null && t.tmdb.matches("\\d+")) return t.tmdb;
        if (t.tmdb != null && t.tmdb.startsWith("tmdb:")) {
            String digits = t.tmdb.substring(5).replaceAll("\\D+", "");
            if (!digits.isEmpty()) return digits;
        }
        String imdb = t.imdbId();
        if (!imdb.startsWith("tt")) return "";
        try {
            String tp = t.series() ? "series" : "movie";
            String body = StremioAddons.httpGet(Catalog.BASE + "/meta/" + tp + "/" + imdb + ".json", 3000, 4500);
            JSONObject meta = new JSONObject(body).optJSONObject("meta");
            if (meta != null) {
                int mid = meta.optInt("moviedb_id", 0);
                if (mid > 0) {
                    t.tmdb = String.valueOf(mid);
                    return t.tmdb;
                }
            }
        } catch (Exception ignored) { }
        return "";
    }

    private static final class OnlineMatch {
        SeanimeExtensions.Extension ext;
        List<SeanimeExtensions.OnlineResult> results = Collections.emptyList();
        String error = "";
    }

    private static final class TorrentMatch {
        SeanimeExtensions.Extension ext;
        List<SeanimeExtensions.TorrentResult> results = Collections.emptyList();
        String error = "";
    }

    static void openStremioStream(Activity a, Catalog.Title t, int season, int episode, StremioAddons.StreamItem s) {
        openStremioStream(a, t, season, episode, s, null);
    }

    static void openStremioStream(Activity a, Catalog.Title t, int season, int episode, StremioAddons.StreamItem s, List<StremioAddons.StreamItem> alternatives) {
        if (s != null && NexusVipEntitlements.isQualityRequiresVip(a, 0, (s.displayTitle() == null ? "" : s.displayTitle()) + " " + (s.name == null ? "" : s.name))) {
            NexusVipEntitlements.showVipUpgradeDialog(
                a,
                "El contenido en 4K / UHD / >1080p es exclusivo de Nexus VIP (10 USDT/mes). En plan gratis solo está disponible hasta HD (1080p)."
            );
            return;
        }
        if (s.isDirectPlayable()) {
            List<String> subUrls = new ArrayList<>();
            for (StremioAddons.SubEntry se : s.subtitles) subUrls.add(se.url);
            String title = t != null ? t.name + (t.series() && episode > 0 ? " · T" + Math.max(1, season) + " E" + episode : "") : s.displayTitle();
            List<PlaybackFailoverManager.SourceCandidate> cands = new ArrayList<>();
            PlaybackFailoverManager.SourceCandidate primary = PlaybackFailoverManager.candidateFromStremio(s);
            if (primary != null) cands.add(primary);
            if (alternatives != null) {
                for (StremioAddons.StreamItem alt : alternatives) {
                    PlaybackFailoverManager.SourceCandidate ac = PlaybackFailoverManager.candidateFromStremio(alt);
                    if (ac != null) cands.add(ac);
                }
            }
            PlaybackFailoverManager.FailoverSession fs = PlaybackFailoverManager.registerSession(
                title,
                t != null ? t.id : "",
                t != null ? t.tmdb : "",
                t != null && t.series(),
                season,
                episode,
                t != null && t.anime,
                t != null && t.dorama,
                "",
                cands
            );
            Intent in = PlayerActivity.open(a, s.url, s.isDash(), s.headers, subUrls, title)
                .putExtra("pageTitle", title)
                .putExtra("site", s.addonName)
                .putExtra("failoverId", fs.id);
            if (t != null) {
                in.putExtra("imdb", t.id).putExtra("series", t.series()).putExtra("season", season).putExtra("episode", episode)
                    .putExtra("image", t.poster).putExtra("tmdb", t.tmdb).putExtra("anime", t.anime).putExtra("dorama", t.dorama);
            }
            a.startActivity(in);
        } else if (s.isTorrent()) {
            String title = t != null ? t.name + (t.series() && episode > 0 ? " E" + String.format(Locale.ROOT, "%02d", episode) : "") + " - " + s.displayTitle() : s.displayTitle();
            String mag = s.magnetUri(title);
            showMagnetActions(a, title, mag, s.infoHash, episode);
        } else if (s.isYoutube()) {
            String link = "https://www.youtube.com/watch?v=" + s.ytId;
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
            } catch (Exception e) {
                a.startActivity(WebActivity.open(a, "YouTube", "https://www.youtube.com", link));
            }
        } else if (s.isExternal()) {
            a.startActivity(WebActivity.open(a, s.addonName, s.externalUrl, s.externalUrl));
        }
    }

    static void showMagnetActions(Activity a, String title, String magnet, String infoHash) {
        showMagnetActions(a, title, magnet, infoHash, 0);
    }

    static void showMagnetActions(Activity a, String title, String magnet, String infoHash, int episodeHint) {
        if ((magnet == null || magnet.isEmpty()) && (infoHash == null || infoHash.isEmpty())) {
            Toast.makeText(a, "No se encontró enlace Magnet/Torrent", Toast.LENGTH_SHORT).show();
            return;
        }
        Downloads.Item existing = Downloads.findTorrent(magnet, infoHash);
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        if (DebridManager.hasAnyToken()) {
            labels.add("⚡ Ver instantáneo (Debrid · " + DebridManager.activeSummary() + ")");
            actions.add(() -> streamWithDebrid(a, title, magnet, infoHash));
        } else {
            labels.add("⚡ Configurar Debrid (Real-Debrid / AllDebrid / TorBox)");
            actions.add(() -> DebridManager.showSetupDialog(a, null));
        }

        if (existing != null && "done".equals(existing.status) && !existing.out.isEmpty()) {
            labels.add("▶ " + App.t(R.string.torrent_play_downloaded));
            actions.add(() -> playDownloadedItem(a, existing));
        } else {
            labels.add("▶⬇ " + App.t(R.string.torrent_watch_and_dl));
            actions.add(() -> streamAndDownloadTorrent(a, title, magnet, infoHash, episodeHint));
            if (existing != null && existing.active()) {
                labels.add("⏳ " + App.t(R.string.torrent_open_downloads, existing.percent()));
                actions.add(() -> a.startActivity(new Intent(a, DownloadsActivity.class)));
            } else {
                labels.add("⬇ " + App.t(R.string.torrent_download_in_app));
                actions.add(() -> startTorrentDownload(a, title, magnet, infoHash, episodeHint));
            }
        }

        if (magnet != null && !magnet.isEmpty()) {
            labels.add(App.t(R.string.addons_open_torrent));
            actions.add(() -> {
                try {
                    a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(magnet)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) {
                    copyClip(a, "Magnet", magnet);
                    Toast.makeText(a, App.t(R.string.addons_no_torrent_app), Toast.LENGTH_LONG).show();
                }
            });
            labels.add(App.t(R.string.addons_copy_magnet));
            actions.add(() -> { copyClip(a, "Magnet", magnet); Toast.makeText(a, App.t(R.string.addons_copied), Toast.LENGTH_SHORT).show(); });
        }
        if (infoHash != null && !infoHash.isEmpty()) {
            labels.add(App.t(R.string.addons_copy_hash));
            actions.add(() -> { copyClip(a, "InfoHash", infoHash); Toast.makeText(a, App.t(R.string.addons_copied), Toast.LENGTH_SHORT).show(); });
        }
        new AlertDialog.Builder(a)
            .setTitle(title == null || title.isEmpty() ? App.t(R.string.addons_magnet_title) : title)
            .setItems(labels.toArray(new String[0]), (d, i) -> actions.get(i).run())
            .show();
    }

    static void streamWithDebrid(Activity a, String title, String magnet, String infoHash) {
        if (a == null || a.isFinishing()) return;
        Toast.makeText(a, "⚡ Resolviendo enlace Debrid…", Toast.LENGTH_SHORT).show();
        App.io.execute(() -> {
            DebridManager.ResolveResult r = DebridManager.resolveMagnet(magnet, infoHash);
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                if (!r.ok || r.directUrl.isEmpty()) {
                    Toast.makeText(a, "Debrid: " + r.error, Toast.LENGTH_LONG).show();
                    return;
                }
                Toast.makeText(a, "⚡ " + r.provider + " listo", Toast.LENGTH_SHORT).show();
                PlaybackFailoverManager.SourceCandidate dc = new PlaybackFailoverManager.SourceCandidate();
                dc.url = r.directUrl;
                dc.providerName = r.provider;
                PlaybackFailoverManager.FailoverSession fs = PlaybackFailoverManager.registerSession(
                    title == null || title.isEmpty() ? r.filename : title, "", "", false, 0, 0, false, false, "",
                    Collections.singletonList(dc));
                Intent in = PlayerActivity.open(a, r.directUrl, false, new java.util.HashMap<>(), new ArrayList<>(),
                    title == null || title.isEmpty() ? r.filename : title);
                in.putExtra("pageTitle", title == null || title.isEmpty() ? r.filename : title);
                in.putExtra("site", r.provider);
                in.putExtra("failoverId", fs.id);
                a.startActivity(in);
            });
        });
    }

    /** Clean two-option modal asking: watch while downloading OR download in background for later. */
    static void showTorrentChoiceDialog(Activity a, String title, String magnet, String infoHash, int episodeHint, Runnable onStarted) {
        if (a == null || a.isFinishing()) return;
        if (NexusVipEntitlements.isQualityRequiresVip(a, 0, title)) {
            NexusVipEntitlements.showVipUpgradeDialog(
                a,
                "Los torrents en 4K / UHD / >1080p están desbloqueados solo en Nexus VIP (10 USDT/mes). Sin suscripción el límite es HD (1080p)."
            );
            return;
        }
        Downloads.Item existing = Downloads.findTorrent(magnet, infoHash);
        if (existing != null && "done".equals(existing.status) && !existing.out.isEmpty()) {
            playDownloadedItem(a, existing);
            return;
        }
        if (existing != null && existing.active()) {
            new AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(App.t(R.string.torrent_open_downloads, existing.percent()))
                .setPositiveButton(App.t(R.string.torrent_stream_btn), (d, w) -> {
                    streamAndDownloadTorrent(a, title, magnet, infoHash, episodeHint);
                    if (onStarted != null) onStarted.run();
                })
                .setNeutralButton(App.t(R.string.player_downloads), (d, w) -> a.startActivity(new Intent(a, DownloadsActivity.class)))
                .setNegativeButton(App.t(R.string.home_close), null)
                .show();
            return;
        }

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Home.dp(a, 18), Home.dp(a, 14), Home.dp(a, 18), Home.dp(a, 14));
        box.setBackgroundColor(Home.BG);

        TextView head = new TextView(a);
        head.setText(title == null ? "" : title);
        head.setTextColor(Home.TEXT);
        head.setTextSize(14);
        head.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        head.setMaxLines(2);
        head.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(head);

        TextView sub = new TextView(a);
        sub.setText(App.t(R.string.torrent_choice_sub));
        sub.setTextColor(Home.MUTED);
        sub.setTextSize(12);
        sub.setPadding(0, Home.dp(a, 6), 0, Home.dp(a, 14));
        box.addView(sub);

        AlertDialog[] holder = new AlertDialog[1];

        TextView btnStream = new TextView(a);
        btnStream.setText(App.t(R.string.torrent_stream_btn));
        btnStream.setTextColor(0xFFFFFFFF);
        btnStream.setTextSize(14);
        btnStream.setGravity(Gravity.CENTER);
        btnStream.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        btnStream.setPadding(Home.dp(a, 14), Home.dp(a, 13), Home.dp(a, 14), Home.dp(a, 13));
        btnStream.setBackground(Home.rounded(Home.ACCENT, Home.dp(a, 12)));
        btnStream.setFocusable(true);
        btnStream.setClickable(true);
        btnStream.setOnClickListener(v -> {
            if (holder[0] != null) holder[0].dismiss();
            streamAndDownloadTorrent(a, title, magnet, infoHash, episodeHint);
            if (onStarted != null) onStarted.run();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.bottomMargin = Home.dp(a, 10);
        box.addView(btnStream, slp);

        TextView btnDl = new TextView(a);
        btnDl.setText(App.t(R.string.torrent_dl_later_btn));
        btnDl.setTextColor(Home.TEXT);
        btnDl.setTextSize(14);
        btnDl.setGravity(Gravity.CENTER);
        btnDl.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        btnDl.setPadding(Home.dp(a, 14), Home.dp(a, 13), Home.dp(a, 14), Home.dp(a, 13));
        android.graphics.drawable.GradientDrawable dlBg = new android.graphics.drawable.GradientDrawable();
        dlBg.setColor(Home.CARD_HI);
        dlBg.setCornerRadius(Home.dp(a, 12));
        dlBg.setStroke(Home.dp(a, 1), Home.ACCENT_LIGHT);
        btnDl.setBackground(dlBg);
        btnDl.setFocusable(true);
        btnDl.setClickable(true);
        btnDl.setOnClickListener(v -> {
            if (holder[0] != null) holder[0].dismiss();
            startTorrentDownload(a, title, magnet, infoHash, episodeHint);
            if (onStarted != null) onStarted.run();
        });
        box.addView(btnDl, new LinearLayout.LayoutParams(-1, -2));

        if (DebridManager.hasAnyToken()) {
            TextView btnDebrid = new TextView(a);
            btnDebrid.setText("⚡ Ver instantáneo vía Debrid (" + DebridManager.activeSummary() + ")");
            btnDebrid.setTextColor(0xFF042F2E);
            btnDebrid.setTextSize(13.5f);
            btnDebrid.setGravity(Gravity.CENTER);
            btnDebrid.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
            btnDebrid.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));
            btnDebrid.setBackground(Home.rounded(Home.GREEN, Home.dp(a, 12)));
            btnDebrid.setFocusable(true);
            btnDebrid.setClickable(true);
            btnDebrid.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                streamWithDebrid(a, title, magnet, infoHash);
            });
            LinearLayout.LayoutParams dblp = new LinearLayout.LayoutParams(-1, -2);
            dblp.topMargin = Home.dp(a, 10);
            box.addView(btnDebrid, dblp);
        }

        AlertDialog d = new AlertDialog.Builder(a)
            .setTitle(App.t(R.string.torrent_choice_title))
            .setView(box)
            .setNeutralButton("⚙ Magnet", (di, w) -> showMagnetActions(a, title, magnet, infoHash, episodeHint))
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        holder[0] = d;
        d.show();
    }

    static Downloads.Item startTorrentDownload(Activity a, String name, String magnetOrUrl, String infoHash, int episodeHint) {
        if (NexusVipEntitlements.isQualityRequiresVip(a, 0, name)) {
            NexusVipEntitlements.showVipUpgradeDialog(
                a,
                "Descargar torrents en 4K / UHD / >1080p requiere Nexus VIP (10 USDT/mes)."
            );
            return null;
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 && !App.tv
            && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 77);
        }
        Downloads.Item it = Downloads.enqueueTorrent(name, magnetOrUrl, infoHash, episodeHint);
        Toast.makeText(a, App.t(R.string.dl_added, it.name), Toast.LENGTH_SHORT).show();
        return it;
    }

    static void playDownloadedItem(Activity a, Downloads.Item it) {
        if (it == null || it.out.isEmpty()) return;
        String uri = it.out.startsWith("content://") ? it.out : Uri.fromFile(new java.io.File(it.out)).toString();
        a.startActivity(PlayerActivity.open(a, uri, false, new java.util.HashMap<>(), new ArrayList<>(), it.name)
            .putExtra("mime", Downloads.mimeOf(it.ext))
            .putExtra("localFile", true));
    }

    /** Starts or reuses a P2P torrent download and simultaneously streams it live inside PlayerActivity via TorrentStreamServer. */
    static Downloads.Item streamAndDownloadTorrent(Activity a, String name, String magnetOrUrl, String infoHash, int episodeHint) {
        if (a == null || a.isFinishing()) return null;
        if (NexusVipEntitlements.isQualityRequiresVip(a, 0, name)) {
            NexusVipEntitlements.showVipUpgradeDialog(
                a,
                "Reproducir torrents en 4K / UHD / >1080p requiere Nexus VIP (10 USDT/mes)."
            );
            return null;
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 && !App.tv
            && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 77);
        }
        Downloads.Item it = Downloads.enqueueTorrent(name, magnetOrUrl, infoHash, episodeHint);
        if ("done".equals(it.status) && !it.out.isEmpty()) {
            playDownloadedItem(a, it);
            return it;
        }
        try {
            String streamUrl = TorrentStreamServer.streamUrl(it);
            Toast.makeText(a, "▶⬇ " + App.t(R.string.torrent_watch_now) + "…", Toast.LENGTH_SHORT).show();
            a.startActivity(PlayerActivity.open(a, streamUrl, false, new java.util.HashMap<>(), new ArrayList<>(), it.name)
                .putExtra("mime", "")
                .putExtra("torrentItemId", it.id));
        } catch (Exception e) {
            Toast.makeText(a, App.t(R.string.dl_added, it.name), Toast.LENGTH_SHORT).show();
            a.startActivity(new Intent(a, DownloadsActivity.class));
        }
        return it;
    }

    static void openSeanimeOnlineResult(Activity a, SeanimeExtensions.Extension ext, SeanimeExtensions.OnlineResult r, Catalog.Title t, int targetSeason, int targetEpisode) {
        Toast.makeText(a, "Cargando episodios de " + ext.name + "…", Toast.LENGTH_SHORT).show();
        App.io.execute(() -> {
            try {
                JSONObject settings = SeanimeExtensions.getSettings(ext);
                JSONArray srvArr = settings.optJSONArray("episodeServers");
                List<String> servers = new ArrayList<>();
                for (int i = 0; srvArr != null && i < srvArr.length(); i++) servers.add(srvArr.optString(i));
                if (servers.isEmpty()) servers.add("default");

                List<SeanimeExtensions.OnlineEpisode> eps = SeanimeExtensions.findEpisodes(ext, r.id);
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    if (eps.isEmpty()) {
                        Toast.makeText(a, "Sin episodios disponibles en " + ext.name, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    // If user already tapped a specific episode in TitleActivity, match it automatically
                    if (targetEpisode > 0) {
                        for (SeanimeExtensions.OnlineEpisode ep : eps) {
                            if (ep.number == targetEpisode) {
                                pickSeanimeServerAndPlay(a, ext, r.title, ep, servers, t, targetSeason);
                                return;
                            }
                        }
                    }
                    if (eps.size() == 1) {
                        pickSeanimeServerAndPlay(a, ext, r.title, eps.get(0), servers, t, targetSeason);
                        return;
                    }
                    String[] labels = new String[eps.size()];
                    for (int i = 0; i < eps.size(); i++) {
                        SeanimeExtensions.OnlineEpisode ep = eps.get(i);
                        labels[i] = "Ep. " + ep.number + (ep.title.isEmpty() ? "" : " · " + ep.title);
                    }
                    new AlertDialog.Builder(a)
                        .setTitle(r.title + " (" + eps.size() + " eps)")
                        .setItems(labels, (d, i) -> pickSeanimeServerAndPlay(a, ext, r.title, eps.get(i), servers, t, targetSeason))
                        .show();
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> Toast.makeText(a, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    static void pickSeanimeServerAndPlay(Activity a, SeanimeExtensions.Extension ext, String showTitle, SeanimeExtensions.OnlineEpisode ep, List<String> servers, Catalog.Title t, int season) {
        if (servers.size() == 1) {
            resolveAndLaunchSeanimeServer(a, ext, showTitle, ep, servers.get(0), t, season);
            return;
        }
        new AlertDialog.Builder(a)
            .setTitle("Servidor · Ep. " + ep.number)
            .setItems(servers.toArray(new String[0]), (d, i) -> resolveAndLaunchSeanimeServer(a, ext, showTitle, ep, servers.get(i), t, season))
            .show();
    }

    static void resolveAndLaunchSeanimeServer(Activity a, SeanimeExtensions.Extension ext, String showTitle, SeanimeExtensions.OnlineEpisode ep, String server, Catalog.Title t, int season) {
        Toast.makeText(a, "Extrayendo video de " + server + "…", Toast.LENGTH_SHORT).show();
        App.io.execute(() -> {
            try {
                SeanimeExtensions.EpisodeServerResult res = SeanimeExtensions.findEpisodeServer(ext, ep, server);
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    if (res.videoSources.isEmpty()) {
                        Toast.makeText(a, "No se encontraron fuentes de video en " + server, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String epName = showTitle + (ep.number > 0 ? " - E" + String.format(Locale.ROOT, "%02d", ep.number) : "");
                    LinearLayout box = new LinearLayout(a);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setBackgroundColor(Home.BG);
                    box.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));
                    ScrollView sc = new ScrollView(a);
                    LinearLayout list = new LinearLayout(a);
                    list.setOrientation(LinearLayout.VERTICAL);
                    sc.addView(list);
                    box.addView(sc, new LinearLayout.LayoutParams(-1, Home.dp(a, 280)));
                    AlertDialog srcDlg = new AlertDialog.Builder(a)
                        .setTitle(res.videoSources.size() == 1 ? epName : "Calidad / Fuente · " + epName)
                        .setView(box)
                        .setNegativeButton(App.t(R.string.home_close), null)
                        .create();
                    for (SeanimeExtensions.VideoSource vs : res.videoSources) {
                        String lbl = vs.label + (vs.quality.isEmpty() ? "" : " (" + vs.quality + ")");
                        String sub = ext.name + " · " + server + " · " + vs.type.toUpperCase(Locale.ROOT);
                        boolean dash = "dash".equalsIgnoreCase(vs.type) || vs.url.toLowerCase(Locale.ROOT).contains(".mpd");
                        list.addView(resultRowWithDownload(a, lbl, sub, "▶ VER", Home.GREEN, v -> {
                            srcDlg.dismiss();
                            playSeanimeSource(a, ext, showTitle, ep, res.headers, vs, res.videoSources, t, season);
                        }, v -> {
                            srcDlg.dismiss();
                            downloadDirectStream(a, epName + (vs.quality.isEmpty() ? "" : " " + vs.quality), vs.url, dash, res.headers);
                        }));
                    }
                    srcDlg.show();
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> Toast.makeText(a, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    static void playSeanimeSource(Activity a, SeanimeExtensions.Extension ext, String showTitle, SeanimeExtensions.OnlineEpisode ep,
                                      Map<String, String> headers, SeanimeExtensions.VideoSource vs,
                                      Catalog.Title t, int season) {
        playSeanimeSource(a, ext, showTitle, ep, headers, vs, null, t, season);
    }

    static void playSeanimeSource(Activity a, SeanimeExtensions.Extension ext, String showTitle, SeanimeExtensions.OnlineEpisode ep,
                                      Map<String, String> headers, SeanimeExtensions.VideoSource vs,
                                      List<SeanimeExtensions.VideoSource> allSources, Catalog.Title t, int season) {
        List<String> subUrls = new ArrayList<>();
        for (SeanimeExtensions.SubTrack st : vs.subtitles) subUrls.add(st.url);
        String title = showTitle + " · Ep. " + ep.number;
        boolean dash = "dash".equalsIgnoreCase(vs.type) || vs.url.toLowerCase(Locale.ROOT).contains(".mpd");
        List<PlaybackFailoverManager.SourceCandidate> cands = new ArrayList<>();
        String hJson = headersToJson(headers);
        PlaybackFailoverManager.SourceCandidate pCand = new PlaybackFailoverManager.SourceCandidate();
        pCand.url = vs.url;
        pCand.isDash = dash;
        pCand.headersJson = hJson;
        pCand.providerName = ext.name;
        pCand.addonId = ext.id;
        pCand.subs.addAll(subUrls);
        cands.add(pCand);
        if (allSources != null) {
            for (SeanimeExtensions.VideoSource alt : allSources) {
                if (alt == null || alt.url.isEmpty() || alt.url.equals(vs.url)) continue;
                PlaybackFailoverManager.SourceCandidate ac = new PlaybackFailoverManager.SourceCandidate();
                ac.url = alt.url;
                ac.isDash = "dash".equalsIgnoreCase(alt.type) || alt.url.toLowerCase(Locale.ROOT).contains(".mpd");
                ac.headersJson = hJson;
                ac.providerName = ext.name + " · " + alt.label;
                ac.addonId = ext.id;
                for (SeanimeExtensions.SubTrack st : alt.subtitles) ac.subs.add(st.url);
                cands.add(ac);
            }
        }
        PlaybackFailoverManager.FailoverSession fs = PlaybackFailoverManager.registerSession(
            showTitle,
            t != null ? t.id : "",
            t != null ? t.tmdb : "",
            true,
            Math.max(1, season),
            ep.number,
            t != null && t.anime,
            t != null && t.dorama,
            "",
            cands
        );
        Intent in = PlayerActivity.open(a, vs.url, dash, headers, subUrls, title)
            .putExtra("pageTitle", showTitle)
            .putExtra("site", ext.name)
            .putExtra("season", Math.max(1, season))
            .putExtra("episode", ep.number)
            .putExtra("series", true)
            .putExtra("failoverId", fs.id);
        if (t != null) {
            in.putExtra("imdb", t.id).putExtra("image", t.poster).putExtra("tmdb", t.tmdb).putExtra("anime", t.anime).putExtra("dorama", t.dorama);
        }
        a.startActivity(in);
    }

    // ---- Interactive Standalone Explorers (launched from AddonsActivity) ----

    static void exploreStremioAddon(Activity a, StremioAddons.Addon addon) {
        if (addon.catalogs.isEmpty()) {
            if (addon.configurable) {
                configureStremioAddon(a, addon);
            } else {
                Toast.makeText(a, addon.name + " funciona automáticamente en películas, series y subtítulos.", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (addon.catalogs.size() == 1) {
            browseStremioCatalog(a, addon, addon.catalogs.get(0));
            return;
        }
        String[] labels = new String[addon.catalogs.size()];
        for (int i = 0; i < addon.catalogs.size(); i++) {
            StremioAddons.CatalogDef c = addon.catalogs.get(i);
            labels[i] = c.name + " (" + c.type + ")";
        }
        new AlertDialog.Builder(a)
            .setTitle(addon.name + " · Catálogos")
            .setItems(labels, (d, i) -> browseStremioCatalog(a, addon, addon.catalogs.get(i)))
            .show();
    }

    static void browseStremioCatalog(Activity a, StremioAddons.Addon addon, StremioAddons.CatalogDef cat) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Home.BG);
        box.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));

        final String[] curGenre = {""};
        final String[] curSearch = {""};
        final int[] curSkip = {0};

        EditText searchBox = WebActivity.field(a, "Buscar en " + cat.name + "…", InputType.TYPE_CLASS_TEXT);
        searchBox.setTextColor(Home.TEXT);
        searchBox.setHintTextColor(Home.MUTED);
        searchBox.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));
        searchBox.setPadding(Home.dp(a, 12), Home.dp(a, 8), Home.dp(a, 12), Home.dp(a, 8));

        LinearLayout topControls = new LinearLayout(a);
        topControls.setGravity(Gravity.CENTER_VERTICAL);
        if (cat.searchable()) {
            topControls.addView(searchBox, new LinearLayout.LayoutParams(0, -2, 1));
            TextView go = pillBtn(a, "Buscar", Home.ACCENT, null);
            topControls.addView(go);
            box.addView(topControls);
        }

        List<String> genres = cat.genres();
        Spinner genreSpin = new Spinner(a);
        if (!genres.isEmpty()) {
            List<String> items = new ArrayList<>();
            items.add("Todos los géneros");
            items.addAll(genres);
            ArrayAdapter<String> adp = new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, items);
            genreSpin.setAdapter(adp);
            box.addView(genreSpin);
        }

        ProgressBar spin = new ProgressBar(a);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Home.ACCENT));
        box.addView(spin, new LinearLayout.LayoutParams(-2, -2));

        ScrollView sc = new ScrollView(a);
        LinearLayout results = new LinearLayout(a);
        results.setOrientation(LinearLayout.VERTICAL);
        sc.addView(results);
        box.addView(sc, new LinearLayout.LayoutParams(-1, Home.dp(a, 380)));

        LinearLayout pager = new LinearLayout(a);
        pager.setGravity(Gravity.CENTER);
        TextView prevBtn = pillBtn(a, "← Anterior", Home.CARD_HI, null);
        TextView nextBtn = pillBtn(a, "Siguiente →", Home.CARD_HI, null);
        pager.addView(prevBtn);
        pager.addView(nextBtn);
        box.addView(pager);

        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(addon.name + " · " + cat.name)
            .setView(box)
            .setNeutralButton("📌 " + App.t(R.string.addons_pin_catalog),
                (d, w) -> showPinTargetPicker(a, addon, cat, a instanceof AddonsActivity ? ((AddonsActivity) a)::build : null))
            .setNegativeButton(App.t(R.string.home_close), null)
            .create();
        dlg.show();

        Runnable load = () -> {
            spin.setVisibility(View.VISIBLE);
            results.removeAllViews();
            App.io.execute(() -> {
                try {
                    List<Catalog.Title> items = StremioAddons.fetchCatalog(addon, cat, curGenre[0], curSearch[0], curSkip[0]);
                    if (items.isEmpty() && curGenre[0].isEmpty() && curSearch[0].isEmpty() && !genres.isEmpty()) {
                        items = StremioAddons.fetchCatalog(addon, cat, genres.get(0), "", curSkip[0]);
                    }
                    final List<Catalog.Title> resolved = items;
                    a.runOnUiThread(() -> {
                        if (a.isFinishing() || !dlg.isShowing()) return;
                        spin.setVisibility(View.GONE);
                        if (resolved.isEmpty()) {
                            results.addView(sectionHeader(a, cat.searchRequired() && curSearch[0].isEmpty()
                                ? "Escribe un término y pulsa Buscar"
                                : "Sin resultados"));
                            return;
                        }
                        for (Catalog.Title t : resolved) {
                            String meta = (t.year.isEmpty() ? t.type : t.year + " · " + t.type)
                                + (t.rating.isEmpty() ? "" : " · ★ " + t.rating);
                            results.addView(resultRow(a, t.name, meta, "ABRIR", Home.ACCENT_LIGHT, v -> {
                                dlg.dismiss();
                                a.startActivity(new Intent(a, TitleActivity.class)
                                    .putExtra("id", t.id).putExtra("type", t.type).putExtra("name", t.name)
                                    .putExtra("year", t.year).putExtra("poster", t.poster).putExtra("anime", t.anime)
                                    .putExtra("tmdb", t.tmdb).putExtra("addonUrl", t.addonUrl));
                            }));
                        }
                    });
                } catch (Exception e) {
                    a.runOnUiThread(() -> {
                        if (!dlg.isShowing()) return;
                        spin.setVisibility(View.GONE);
                        results.addView(sectionHeader(a, "Error: " + e.getMessage()));
                    });
                }
            });
        };

        if (cat.searchable() && topControls.getChildCount() > 1) {
            topControls.getChildAt(1).setOnClickListener(v -> {
                curSearch[0] = searchBox.getText().toString().trim();
                curSkip[0] = 0;
                load.run();
            });
        }
        if (!genres.isEmpty()) {
            genreSpin.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                boolean init = true;
                @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                    if (init) { init = false; return; }
                    curGenre[0] = pos == 0 ? "" : genres.get(pos - 1);
                    curSkip[0] = 0;
                    load.run();
                }
                @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
            });
        }
        prevBtn.setOnClickListener(v -> { if (curSkip[0] >= 20) { curSkip[0] -= 20; load.run(); } });
        nextBtn.setOnClickListener(v -> { curSkip[0] += 20; load.run(); });

        if (!cat.searchRequired()) load.run();
        else spin.setVisibility(View.GONE);
    }

    static void configureStremioAddon(Activity a, StremioAddons.Addon addon) {
        if (!addon.configureUrl().isEmpty()) {
            a.startActivity(WebActivity.open(a, addon.name + " · Config", addon.baseUrl, addon.configureUrl()));
        } else {
            Toast.makeText(a, "Este addon no requiere configuración adicional", Toast.LENGTH_SHORT).show();
        }
    }

    static void configureSeanimeExtension(Activity a, SeanimeExtensions.Extension ext) {
        if (ext.configFields.isEmpty()) {
            Toast.makeText(a, ext.name + " no define campos de configuración.", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout form = new LinearLayout(a);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(Home.dp(a, 18), Home.dp(a, 12), Home.dp(a, 18), Home.dp(a, 8));
        Map<String, View> inputs = new LinkedHashMap<>();

        for (SeanimeExtensions.ConfigField f : ext.configFields) {
            TextView lbl = new TextView(a);
            lbl.setText(f.label);
            lbl.setTextSize(13);
            lbl.setPadding(0, Home.dp(a, 8), 0, Home.dp(a, 4));
            form.addView(lbl);
            String cur = SeanimeExtensions.getPref(ext.id, f.name);
            if ("switch".equalsIgnoreCase(f.type) || "checkbox".equalsIgnoreCase(f.type)) {
                CheckBox cb = new CheckBox(a);
                cb.setChecked("true".equalsIgnoreCase(cur));
                form.addView(cb);
                inputs.put(f.name, cb);
            } else if ("select".equalsIgnoreCase(f.type) && !f.options.isEmpty()) {
                Spinner sp = new Spinner(a);
                List<String> labs = new ArrayList<>();
                int sel = 0;
                for (int i = 0; i < f.options.size(); i++) {
                    labs.add(f.options.get(i).label);
                    if (f.options.get(i).value.equals(cur)) sel = i;
                }
                sp.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, labs));
                sp.setSelection(sel);
                sp.setTag(f);
                form.addView(sp);
                inputs.put(f.name, sp);
            } else {
                EditText et = WebActivity.field(a, f.defaultVal, InputType.TYPE_CLASS_TEXT);
                et.setText(cur);
                form.addView(et);
                inputs.put(f.name, et);
            }
        }
        ScrollView sc = new ScrollView(a);
        sc.addView(form);
        new AlertDialog.Builder(a)
            .setTitle("Configurar · " + ext.name)
            .setView(sc)
            .setPositiveButton(App.t(R.string.home_save), (d, w) -> {
                for (Map.Entry<String, View> en : inputs.entrySet()) {
                    View v = en.getValue();
                    if (v instanceof CheckBox) {
                        SeanimeExtensions.setPref(ext.id, en.getKey(), ((CheckBox) v).isChecked() ? "true" : "false");
                    } else if (v instanceof Spinner) {
                        SeanimeExtensions.ConfigField cf = (SeanimeExtensions.ConfigField) v.getTag();
                        int pos = ((Spinner) v).getSelectedItemPosition();
                        if (pos >= 0 && pos < cf.options.size()) {
                            SeanimeExtensions.setPref(ext.id, en.getKey(), cf.options.get(pos).value);
                        }
                    } else if (v instanceof EditText) {
                        SeanimeExtensions.setPref(ext.id, en.getKey(), ((EditText) v).getText().toString());
                    }
                }
                Toast.makeText(a, "Configuración guardada", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    static void exploreSeanimeExtension(Activity a, SeanimeExtensions.Extension ext) {
        if (SeanimeExtensions.TYPE_PLUGIN.equals(ext.type)) {
            Toast.makeText(a, ext.name + " cargado en el sandbox Seanime", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Home.BG);
        box.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));

        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        EditText query = WebActivity.field(a, App.t(R.string.addons_run_search_hint), InputType.TYPE_CLASS_TEXT);
        query.setTextColor(Home.TEXT);
        query.setHintTextColor(Home.MUTED);
        query.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));
        query.setPadding(Home.dp(a, 12), Home.dp(a, 8), Home.dp(a, 12), Home.dp(a, 8));
        TextView runBtn = pillBtn(a, "Buscar", Home.ACCENT, null);
        bar.addView(query, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(runBtn);
        box.addView(bar);

        final TextView latestBtn;
        if (SeanimeExtensions.TYPE_TORRENT.equals(ext.type)) {
            latestBtn = pillBtn(a, "Ver últimos Torrents (getLatest)", Home.CARD_HI, null);
            box.addView(latestBtn);
        } else {
            latestBtn = null;
        }

        ProgressBar spin = new ProgressBar(a);
        spin.setVisibility(View.GONE);
        box.addView(spin, new LinearLayout.LayoutParams(-2, -2));

        ScrollView sc = new ScrollView(a);
        LinearLayout results = new LinearLayout(a);
        results.setOrientation(LinearLayout.VERTICAL);
        sc.addView(results);
        box.addView(sc, new LinearLayout.LayoutParams(-1, Home.dp(a, 380)));

        if (a.isFinishing() || a.isDestroyed()) return;
        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(ext.name + " · " + ext.typeLabel())
            .setView(box)
            .setNegativeButton(App.t(R.string.home_close), null)
            .create();
        dlg.show();

        java.util.function.Consumer<Boolean> execute = useLatest -> {
            String q = query.getText().toString().trim();
            if (!useLatest && q.isEmpty() && !SeanimeExtensions.TYPE_CUSTOM.equals(ext.type)) {
                Toast.makeText(a, "Escribe algo para buscar", Toast.LENGTH_SHORT).show();
                return;
            }
            spin.setVisibility(View.VISIBLE);
            results.removeAllViews();
            App.io.execute(() -> {
                try {
                    switch (ext.type) {
                        case SeanimeExtensions.TYPE_ONLINESTREAM: {
                            List<SeanimeExtensions.OnlineResult> hits = SeanimeExtensions.searchOnline(ext, q, false, 0);
                            a.runOnUiThread(() -> {
                                if (a.isFinishing() || a.isDestroyed() || !dlg.isShowing()) return;
                                spin.setVisibility(View.GONE);
                                if (hits.isEmpty()) { results.addView(sectionHeader(a, "Sin resultados")); return; }
                                for (SeanimeExtensions.OnlineResult r : hits) {
                                    results.addView(resultRow(a, r.title, r.subOrDub.toUpperCase(Locale.ROOT), "VER", Home.ACCENT_LIGHT, v -> {
                                        dlg.dismiss();
                                        openSeanimeOnlineResult(a, ext, r, null, 1, 0);
                                    }));
                                }
                            });
                            break;
                        }
                        case SeanimeExtensions.TYPE_TORRENT: {
                            List<SeanimeExtensions.TorrentResult> hits = useLatest
                                ? SeanimeExtensions.getLatestTorrents(ext)
                                : SeanimeExtensions.searchTorrents(ext, q, -1, "");
                            a.runOnUiThread(() -> {
                                if (a.isFinishing() || a.isDestroyed() || !dlg.isShowing()) return;
                                spin.setVisibility(View.GONE);
                                if (hits.isEmpty()) { results.addView(sectionHeader(a, "Sin torrents")); return; }
                                for (SeanimeExtensions.TorrentResult tr : hits) {
                                    String meta = (tr.resolution.isEmpty() ? "" : tr.resolution + " · ") + tr.size + " · Seeders: " + tr.seeders;
                                    results.addView(resultRow(a, tr.name, meta, "MAGNET", Home.AMBER, v -> {
                                        Toast.makeText(a, "Resolviendo magnet…", Toast.LENGTH_SHORT).show();
                                        App.io.execute(() -> {
                                            String mag = SeanimeExtensions.resolveTorrentMagnet(ext, tr);
                                            a.runOnUiThread(() -> {
                                                if (!a.isFinishing() && !a.isDestroyed()) showMagnetActions(a, tr.name, mag, tr.infoHash);
                                            });
                                        });
                                    }));
                                }
                            });
                            break;
                        }
                        case SeanimeExtensions.TYPE_MANGA: {
                            List<SeanimeExtensions.MangaResult> hits = SeanimeExtensions.searchManga(ext, q);
                            a.runOnUiThread(() -> {
                                if (a.isFinishing() || a.isDestroyed() || !dlg.isShowing()) return;
                                spin.setVisibility(View.GONE);
                                if (hits.isEmpty()) { results.addView(sectionHeader(a, "Sin resultados de manga")); return; }
                                for (SeanimeExtensions.MangaResult m : hits) {
                                    results.addView(resultRow(a, m.title, m.year.isEmpty() ? ext.name : m.year, "LEER", Home.GREEN, v -> {
                                        dlg.dismiss();
                                        openMangaChapters(a, ext, m);
                                    }));
                                }
                            });
                            break;
                        }
                        case SeanimeExtensions.TYPE_CUSTOM: {
                            boolean isMangaExt = ext.id.toLowerCase(Locale.ROOT).contains("manga");
                            List<Catalog.Title> hits = SeanimeExtensions.listCustomSource(ext, isMangaExt, q, 1);
                            a.runOnUiThread(() -> {
                                if (a.isFinishing() || a.isDestroyed() || !dlg.isShowing()) return;
                                spin.setVisibility(View.GONE);
                                if (hits.isEmpty()) { results.addView(sectionHeader(a, "Sin resultados")); return; }
                                for (Catalog.Title t : hits) {
                                    results.addView(resultRow(a, t.name, t.year, isMangaExt ? "LEER" : "ABRIR", isMangaExt ? Home.GREEN : Home.ACCENT_LIGHT, v -> {
                                        dlg.dismiss();
                                        if (isMangaExt || "manga".equals(t.type)) {
                                            openMangaFromCatalogTitle(a, t);
                                        } else {
                                            a.startActivity(new Intent(a, TitleActivity.class)
                                                .putExtra("id", t.id).putExtra("type", t.type).putExtra("name", t.name)
                                                .putExtra("year", t.year).putExtra("poster", t.poster).putExtra("anime", true));
                                        }
                                    }));
                                }
                            });
                            break;
                        }
                    }
                } catch (Exception e) {
                    a.runOnUiThread(() -> {
                        if (a.isFinishing() || a.isDestroyed() || !dlg.isShowing()) return;
                        spin.setVisibility(View.GONE);
                        results.addView(sectionHeader(a, "Error: " + e.getMessage()));
                    });
                }
            });
        };

        runBtn.setOnClickListener(v -> execute.accept(false));
        if (latestBtn != null) latestBtn.setOnClickListener(v -> execute.accept(true));
        if (SeanimeExtensions.TYPE_CUSTOM.equals(ext.type)) execute.accept(false);
    }

    private static void openMangaChapters(Activity a, SeanimeExtensions.Extension ext, SeanimeExtensions.MangaResult manga) {
        MangaManager.MangaEntry entry = new MangaManager.MangaEntry();
        entry.id = manga.id;
        entry.extId = ext != null ? ext.id : "nexus-mangadex";
        entry.title = manga.title;
        entry.altTitles = manga.synonyms != null ? manga.synonyms : "";
        entry.coverUrl = manga.image;
        entry.year = manga.year;
        entry.sourceName = ext != null ? ext.name : "MangaDex";
        openMangaDetailsAndChapters(a, entry);
    }

    static void openMangaFromCatalogTitle(Activity a, Catalog.Title t) {
        if (t == null) return;
        MangaManager.MangaEntry entry = new MangaManager.MangaEntry();
        entry.id = t.id != null && !t.id.isEmpty() ? t.id : ("anilist:" + t.name);
        entry.extId = "nexus-mangadex";
        entry.title = t.name;
        entry.altTitles = t.altTitles != null ? t.altTitles : "";
        entry.coverUrl = t.poster;
        entry.description = t.overview;
        entry.year = t.year;
        entry.sourceName = "AniList / MangaDex";
        openMangaDetailsAndChapters(a, entry);
    }

    static void openMangaDetailsAndChapters(Activity a, MangaManager.MangaEntry manga) {
        if (a == null || a.isFinishing() || manga == null) return;
        App.recordInteraction();
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 10));

        // Top info bar: Cover + Description + Resume / Batch Download actions
        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView cov = new ImageView(a);
        cov.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cov.setBackground(Home.rounded(Home.CARD_HI, Home.dp(a, 8)));
        cov.setClipToOutline(true);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(Home.dp(a, 72), Home.dp(a, 102));
        clp.rightMargin = Home.dp(a, 12);
        top.addView(cov, clp);
        if (manga.coverUrl != null && !manga.coverUrl.isEmpty() && a instanceof Home) {
            ((Home) a).loadImageNow(cov, manga.coverUrl, null, Home.dp(a, 96));
        }
        LinearLayout meta = new LinearLayout(a);
        meta.setOrientation(LinearLayout.VERTICAL);
        TextView srcTv = new TextView(a);
        srcTv.setText(manga.sourceName + (manga.year.isEmpty() ? "" : " · " + manga.year));
        srcTv.setTextColor(Home.ACCENT_LIGHT);
        srcTv.setTextSize(12);
        srcTv.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        meta.addView(srcTv);
        if (!manga.description.isEmpty()) {
            TextView descTv = new TextView(a);
            descTv.setText(manga.description);
            descTv.setTextColor(Home.MUTED);
            descTv.setTextSize(11);
            descTv.setMaxLines(4);
            descTv.setEllipsize(TextUtils.TruncateAt.END);
            descTv.setPadding(0, Home.dp(a, 4), 0, 0);
            meta.addView(descTv);
        }
        top.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top);

        LinearLayout quickBtns = new LinearLayout(a);
        quickBtns.setPadding(0, Home.dp(a, 8), 0, Home.dp(a, 6));
        TextView batchBtn = pillBtn(a, App.t(R.string.manga_dl_all), Home.CARD_HI, null);
        batchBtn.setVisibility(View.GONE);
        quickBtns.addView(batchBtn);
        root.addView(quickBtns);

        LinearLayout spinRow = new LinearLayout(a);
        spinRow.setGravity(Gravity.CENTER_VERTICAL);
        ProgressBar spin = new ProgressBar(a);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Home.ACCENT_LIGHT));
        spinRow.addView(spin, new LinearLayout.LayoutParams(Home.dp(a, 22), Home.dp(a, 22)));
        TextView st = new TextView(a);
        st.setText("Cargando capítulos…");
        st.setTextColor(Home.MUTED);
        st.setTextSize(12);
        st.setPadding(Home.dp(a, 10), 0, 0, 0);
        spinRow.addView(st);
        root.addView(spinRow);

        ScrollView sc = new ScrollView(a);
        LinearLayout chList = new LinearLayout(a);
        chList.setOrientation(LinearLayout.VERTICAL);
        sc.addView(chList);
        root.addView(sc, new LinearLayout.LayoutParams(-1, Home.dp(a, 340)));

        final List<MangaManager.ChapterEntry> loaded = new ArrayList<>();
        final boolean[] sortAsc = {true};
        final Runnable[] renderRows = new Runnable[1];
        Runnable dlListener = () -> { if (renderRows[0] != null) renderRows[0].run(); };

        TextView sortBtn = pillBtn(a, "↑ Desde Cap. 1", Home.CARD_HI, null);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-2, -2);
        sblp.leftMargin = Home.dp(a, 8);
        quickBtns.addView(sortBtn, sblp);

        TextView mdAuthBtn = pillBtn(a, MangaDexApi.isSignedIn() ? "✓ MangaDex" : "🔑 MangaDex", Home.CARD_HI, null);
        LinearLayout.LayoutParams mdlp = new LinearLayout.LayoutParams(-2, -2);
        mdlp.leftMargin = Home.dp(a, 8);
        quickBtns.addView(mdAuthBtn, mdlp);

        boolean initFav = MangaManager.isFavorite(manga.id);
        TextView favBtn = pillBtn(a, initFav ? App.t(R.string.manga_fav_in) : App.t(R.string.manga_fav_add), initFav ? 0xFFF43F5E : Home.CARD_HI, null);
        LinearLayout.LayoutParams fvlp = new LinearLayout.LayoutParams(-2, -2);
        fvlp.leftMargin = Home.dp(a, 8);
        quickBtns.addView(favBtn, fvlp);
        favBtn.setOnClickListener(v -> {
            boolean now = MangaManager.toggleFavorite(manga);
            favBtn.setText(now ? App.t(R.string.manga_fav_in) : App.t(R.string.manga_fav_add));
            favBtn.setBackground(Home.rounded(now ? 0xFFF43F5E : Home.CARD_HI, Home.dp(a, 16)));
            Toast.makeText(a, now ? R.string.home_added_fav_manga : R.string.home_removed_fav_manga, Toast.LENGTH_SHORT).show();
        });

        if (a.isFinishing() || a.isDestroyed()) return;
        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(manga.title)
            .setView(root)
            .setNegativeButton(App.t(R.string.home_close), null)
            .create();
        dlg.setOnDismissListener(d -> MangaManager.removeDlListener(dlListener));
        MangaManager.addDlListener(dlListener);
        try {
            dlg.show();
        } catch (Throwable err) {
            MangaManager.removeDlListener(dlListener);
            return;
        }

        final Runnable[] retryAction = new Runnable[1];
        renderRows[0] = () -> {
            if (a.isFinishing() || !dlg.isShowing()) return;
            chList.removeAllViews();
            if (loaded.isEmpty()) {
                chList.addView(sectionHeader(a, "No se encontraron capítulos disponibles ahora"));
                TextView retryChap = pillBtn(a, "↻ " + App.t(R.string.torrent_retry), Home.ACCENT, v -> {
                    if (retryAction[0] != null) retryAction[0].run();
                });
                chList.addView(retryChap);
                return;
            }
            MangaManager.normalizeAndSortChapters(loaded);
            MangaManager.ReadProgress rp = MangaManager.getReadProgress(manga.id);
            MangaManager.ChapterEntry firstCh = loaded.get(0);
            if (rp != null && !rp.chapterId.isEmpty()) {
                for (MangaManager.ChapterEntry ce : loaded) {
                    if (ce.id.equals(rp.chapterId)) {
                        chList.addView(resultRow(a, "▶ Continuar: Cap. " + ce.chapterNum, "Página " + (rp.pageIndex + 1), "SEGUIR", Home.GREEN, v -> {
                            dlg.dismiss();
                            a.startActivity(MangaReaderActivity.open(a, manga, ce, loaded));
                        }));
                        break;
                    }
                }
            } else {
                chList.addView(resultRow(a, "▶ Empezar desde Cap. " + firstCh.chapterNum, "Primer capítulo · " + manga.sourceName, "INICIAR", Home.GREEN, v -> {
                    dlg.dismiss();
                    a.startActivity(MangaReaderActivity.open(a, manga, firstCh, loaded));
                }));
            }
            List<MangaManager.ChapterEntry> viewList = new ArrayList<>(loaded);
            if (!sortAsc[0]) Collections.reverse(viewList);
            for (MangaManager.ChapterEntry c : viewList) {
                boolean offline = MangaManager.isChapterDownloaded(manga.id, c.id);
                MangaManager.ActiveDl ad = MangaManager.activeDownloads.get(c.id);
                String badge;
                int badgeCol;
                if (offline) {
                    badge = "✓ OFFLINE";
                    badgeCol = Home.GREEN;
                } else if (ad != null && "running".equals(ad.status)) {
                    badge = ad.total > 0 ? ad.done + "/" + ad.total : "⏳";
                    badgeCol = Home.AMBER;
                } else {
                    badge = "⬇ OFFLINE";
                    badgeCol = Home.ACCENT_LIGHT;
                }
                String lbl = "Cap. " + c.chapterNum;
                String sub = c.title.isEmpty() ? manga.sourceName : c.title;
                chList.addView(resultRowWithDownload(a, lbl, sub, App.t(R.string.manga_read_now), Home.ACCENT,
                    v -> {
                        dlg.dismiss();
                        a.startActivity(MangaReaderActivity.open(a, manga, c, loaded));
                    },
                    v -> {
                        if (offline) {
                            new AlertDialog.Builder(a)
                                .setTitle("Cap. " + c.chapterNum)
                                .setItems(new String[]{"📖 Leer offline", "🗑 Borrar descarga offline"}, (dd, ii) -> {
                                    if (ii == 0) {
                                        dlg.dismiss();
                                        a.startActivity(MangaReaderActivity.open(a, manga, c, loaded));
                                    } else {
                                        MangaManager.deleteChapter(manga.id, c.id);
                                        renderRows[0].run();
                                    }
                                }).show();
                        } else {
                            MangaManager.downloadChapter(manga, c);
                            Toast.makeText(a, "Descargando Cap. " + c.chapterNum + " offline…", Toast.LENGTH_SHORT).show();
                            renderRows[0].run();
                        }
                    }));
                if (chList.getChildCount() > 0) {
                    View lastRow = chList.getChildAt(chList.getChildCount() - 1);
                    if (lastRow instanceof LinearLayout && ((LinearLayout) lastRow).getChildCount() >= 3) {
                        View dlv = ((LinearLayout) lastRow).getChildAt(2);
                        if (dlv instanceof TextView) {
                            ((TextView) dlv).setText(offline ? "✓" : (ad != null && "running".equals(ad.status) ? "⏳" : "⬇"));
                            dlv.setBackground(Home.rounded(badgeCol == Home.GREEN ? Home.GREEN : (badgeCol == Home.AMBER ? Home.AMBER : Home.CARD_HI), Home.dp(a, 8)));
                            ((TextView) dlv).setTextColor(offline || (ad != null && "running".equals(ad.status)) ? 0xFF042F2E : 0xFFFFFFFF);
                        }
                    }
                }
            }
        };

        sortBtn.setOnClickListener(v -> {
            sortAsc[0] = !sortAsc[0];
            sortBtn.setText(sortAsc[0] ? "↑ Desde Cap. 1" : "↓ Más recientes");
            renderRows[0].run();
        });

        batchBtn.setOnClickListener(v -> {
            if (loaded.isEmpty()) return;
            MangaManager.normalizeAndSortChapters(loaded);
            String[] choices = {
                "Primeros 5 capítulos",
                "Primeros 10 capítulos",
                "Últimos 5 capítulos",
                "Todos (" + Math.min(40, loaded.size()) + " máx. en cola)"
            };
            new AlertDialog.Builder(a)
                .setTitle(App.t(R.string.manga_dl_all))
                .setItems(choices, (d, which) -> {
                    List<MangaManager.ChapterEntry> slice;
                    int sz = loaded.size();
                    if (which == 0) slice = new ArrayList<>(loaded.subList(0, Math.min(5, sz)));
                    else if (which == 1) slice = new ArrayList<>(loaded.subList(0, Math.min(10, sz)));
                    else if (which == 2) slice = new ArrayList<>(loaded.subList(Math.max(0, sz - 5), sz));
                    else slice = new ArrayList<>(loaded.subList(0, Math.min(40, sz)));
                    MangaManager.downloadChaptersBatch(manga, slice);
                    Toast.makeText(a, "Descargando " + slice.size() + " capítulos offline…", Toast.LENGTH_SHORT).show();
                    renderRows[0].run();
                }).show();
        });

        // Preload cached chapter list immediately at 0ms while refreshing from providers in background
        List<MangaManager.ChapterEntry> diskCachedChaps = OfflineCache.loadMangaChapters(manga.id);
        if (diskCachedChaps.isEmpty() && !manga.title.isEmpty()) {
            diskCachedChaps = OfflineCache.loadMangaChapters("title:" + manga.title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", ""));
        }
        if (!diskCachedChaps.isEmpty()) {
            MangaManager.normalizeAndSortChapters(diskCachedChaps);
            loaded.addAll(diskCachedChaps);
            batchBtn.setVisibility(View.VISIBLE);
            st.setText("📦 Caché offline lista · comprobando nuevos capítulos…");
            renderRows[0].run();
        }

        mdAuthBtn.setOnClickListener(v -> MangaDexApi.showAuthDialog(a, () -> {
            mdAuthBtn.setText(MangaDexApi.isSignedIn() ? "✓ MangaDex" : "🔑 MangaDex");
            if (retryAction[0] != null) retryAction[0].run();
        }));

        retryAction[0] = () -> {
            spinRow.setVisibility(View.VISIBLE);
            st.setText("Cargando todos los capítulos desde Cap. 1…");
            if (loaded.isEmpty()) chList.removeAllViews();
            App.io.execute(() -> {
                if ((manga.coverUrl == null || manga.coverUrl.isEmpty()) && a instanceof Home) {
                    String resolvedCover = MangaManager.resolveCoverFallback(manga);
                    if (resolvedCover != null && !resolvedCover.isEmpty()) {
                        manga.coverUrl = resolvedCover;
                        a.runOnUiThread(() -> {
                            if (!a.isFinishing() && dlg.isShowing()) {
                                ((Home) a).loadImageNow(cov, resolvedCover, null, Home.dp(a, 96));
                            }
                        });
                    }
                }
                List<MangaManager.ChapterEntry> chaps = MangaManager.fetchChapters(manga);
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || !dlg.isShowing()) return;
                    spinRow.setVisibility(View.GONE);
                    if (!chaps.isEmpty()) {
                        loaded.clear();
                        loaded.addAll(chaps);
                    }
                    if (!loaded.isEmpty()) {
                        batchBtn.setVisibility(View.VISIBLE);
                        srcTv.setText((manga.sourceName.isEmpty() ? "Manga" : manga.sourceName)
                            + (manga.year.isEmpty() ? "" : " · " + manga.year)
                            + " · " + loaded.size() + " caps (desde Cap. " + loaded.get(0).chapterNum + ")");
                    }
                    renderRows[0].run();
                });
            });
        };
        retryAction[0].run();
    }

    // ---- Pin Catalog Addons to Main Category Tabs (Inicio, Películas, Series, Anime, Mangas) ----

    static String tabDisplayName(String tabKey) {
        if ("movies".equals(tabKey)) return App.t(R.string.home_tab_movies);
        if ("tv".equals(tabKey)) return App.t(R.string.home_tab_tv);
        if ("anime".equals(tabKey)) return App.t(R.string.home_tab_anime);
        if ("manga".equals(tabKey)) return App.t(R.string.home_tab_mangas);
        return App.t(R.string.home_tab_home);
    }

    static void showPinCatalogDialog(Activity a, StremioAddons.Addon addon, Runnable onChanged) {
        if (a == null || a.isFinishing() || addon == null) return;
        if (addon.catalogs.isEmpty()) {
            if (!addon.hasResource("catalog") && addon.types.isEmpty()) {
                Toast.makeText(a, addon.name + " solo provee streams o subtítulos (sin catálogo).", Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(a, "Cargando catálogos de " + addon.name + "…", Toast.LENGTH_SHORT).show();
            App.io.execute(() -> {
                StremioAddons.Addon refreshed = addon;
                try { refreshed = StremioAddons.install(addon.manifestUrl); } catch (Exception ignored) { }
                final StremioAddons.Addon finalAd = refreshed;
                if (finalAd.catalogs.isEmpty()) {
                    List<String> ts = finalAd.types.isEmpty() ? java.util.Arrays.asList("movie", "series") : finalAd.types;
                    for (String tp : ts) {
                        StremioAddons.CatalogDef fallback = new StremioAddons.CatalogDef();
                        fallback.type = tp;
                        fallback.id = "top";
                        fallback.name = finalAd.name + " (" + tp + ")";
                        finalAd.catalogs.add(fallback);
                    }
                }
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    if (finalAd.catalogs.isEmpty()) {
                        Toast.makeText(a, addon.name + " no publicó catálogos.", Toast.LENGTH_SHORT).show();
                    } else {
                        showPinCatalogDialogLoaded(a, finalAd, onChanged);
                    }
                });
            });
            return;
        }
        showPinCatalogDialogLoaded(a, addon, onChanged);
    }

    private static void showPinCatalogDialogLoaded(Activity a, StremioAddons.Addon addon, Runnable onChanged) {
        if (addon.catalogs.size() == 1) {
            showPinTargetPicker(a, addon, addon.catalogs.get(0), onChanged);
            return;
        }
        String[] labels = new String[addon.catalogs.size()];
        for (int i = 0; i < addon.catalogs.size(); i++) {
            StremioAddons.CatalogDef c = addon.catalogs.get(i);
            labels[i] = c.name + " (" + c.type + ")";
        }
        new AlertDialog.Builder(a)
            .setTitle(addon.name + " · " + App.t(R.string.addons_pin_catalog))
            .setItems(labels, (d, i) -> showPinTargetPicker(a, addon, addon.catalogs.get(i), onChanged))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    static void showPinTargetPicker(Activity a, StremioAddons.Addon addon, StremioAddons.CatalogDef cat, Runnable onChanged) {
        if (a == null || a.isFinishing() || addon == null || cat == null) return;
        final String[] tabKeys = {"home", "movies", "tv", "anime", "manga"};
        final boolean[] checked = new boolean[tabKeys.length];
        String[] labels = new String[tabKeys.length];
        for (int i = 0; i < tabKeys.length; i++) {
            checked[i] = StremioAddons.isCatalogPinned(addon.manifestUrl, cat.type, cat.id, tabKeys[i]);
            labels[i] = tabDisplayName(tabKeys[i]);
        }
        new AlertDialog.Builder(a)
            .setTitle(App.t(R.string.addons_pin_choose_tab, cat.name))
            .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
            .setPositiveButton(App.t(R.string.home_save), (d, w) -> {
                List<String> added = new ArrayList<>();
                for (int i = 0; i < tabKeys.length; i++) {
                    if (checked[i]) {
                        StremioAddons.pinCatalog(addon, cat, tabKeys[i]);
                        added.add(tabDisplayName(tabKeys[i]));
                    } else {
                        StremioAddons.unpinCatalog(addon.manifestUrl, cat.type, cat.id, tabKeys[i]);
                    }
                }
                Toast.makeText(a, added.isEmpty()
                    ? App.t(R.string.addons_unpin_ok, cat.name, addon.name)
                    : App.t(R.string.addons_pin_ok, cat.name, String.join(", ", added)), Toast.LENGTH_SHORT).show();
                if (onChanged != null) onChanged.run();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    static void showPinSeanimeDialog(Activity a, SeanimeExtensions.Extension ext, Runnable onChanged) {
        if (a == null || a.isFinishing() || ext == null) return;
        final String key = "seanime:" + ext.id;
        final String catType = (ext.id.contains("manga") || SeanimeExtensions.TYPE_MANGA.equals(ext.type)) ? "manga" : "anime";
        final String[] tabKeys = {"manga", "anime", "home", "movies", "tv"};
        final boolean[] checked = new boolean[tabKeys.length];
        String[] labels = new String[tabKeys.length];
        for (int i = 0; i < tabKeys.length; i++) {
            checked[i] = StremioAddons.isCatalogPinned(key, catType, ext.id, tabKeys[i]);
            labels[i] = tabDisplayName(tabKeys[i]);
        }
        new AlertDialog.Builder(a)
            .setTitle(App.t(R.string.addons_pin_choose_tab, ext.name))
            .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
            .setPositiveButton(App.t(R.string.home_save), (d, w) -> {
                List<String> added = new ArrayList<>();
                for (int i = 0; i < tabKeys.length; i++) {
                    if (checked[i]) {
                        StremioAddons.pinSeanimeCatalog(ext, tabKeys[i]);
                        added.add(tabDisplayName(tabKeys[i]));
                    } else {
                        StremioAddons.unpinCatalog(key, catType, ext.id, tabKeys[i]);
                    }
                }
                Toast.makeText(a, added.isEmpty()
                    ? App.t(R.string.addons_unpin_ok, ext.name, ext.name)
                    : App.t(R.string.addons_pin_ok, ext.name, String.join(", ", added)), Toast.LENGTH_SHORT).show();
                if (onChanged != null) onChanged.run();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    // ---- Shared Small Styled Views ----

    static TextView sectionHeader(Context c, String text) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(Home.ACCENT_LIGHT);
        tv.setTextSize(13);
        tv.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        tv.setPadding(Home.dp(c, 4), Home.dp(c, 10), Home.dp(c, 4), Home.dp(c, 6));
        return tv;
    }

    static LinearLayout resultRow(Context c, String title, String sub, String badgeText, int badgeColor, View.OnClickListener click) {
        return resultRowWithDownload(c, title, sub, badgeText, badgeColor, click, null);
    }

    static LinearLayout resultRowWithDownload(Context c, String title, String sub, String badgeText, int badgeColor,
                                              View.OnClickListener click, View.OnClickListener downloadClick) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Home.dp(c, 12), Home.dp(c, 10), Home.dp(c, 12), Home.dp(c, 10));
        row.setBackground(Home.rounded(Home.CARD, Home.dp(c, 12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Home.dp(c, 6);
        row.setLayoutParams(lp);
        row.setFocusable(true);
        row.setClickable(true);
        row.setOnClickListener(click);

        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(Home.TEXT);
        t.setTextSize(14);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(c);
            s.setText(sub);
            s.setTextColor(Home.MUTED);
            s.setTextSize(11);
            s.setMaxLines(1);
            s.setEllipsize(TextUtils.TruncateAt.END);
            s.setPadding(0, Home.dp(c, 2), 0, 0);
            left.addView(s);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));

        TextView badge = new TextView(c);
        badge.setText(badgeText);
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(11);
        badge.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        badge.setPadding(Home.dp(c, 10), Home.dp(c, 5), Home.dp(c, 10), Home.dp(c, 5));
        badge.setBackground(Home.rounded(badgeColor == Home.ACCENT_LIGHT ? Home.ACCENT : badgeColor, Home.dp(c, 8)));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.leftMargin = Home.dp(c, 8);
        row.addView(badge, bp);

        if (downloadClick != null) {
            TextView dlBtn = new TextView(c);
            dlBtn.setText("⬇");
            dlBtn.setTextColor(0xFFFFFFFF);
            dlBtn.setTextSize(13);
            dlBtn.setGravity(Gravity.CENTER);
            dlBtn.setContentDescription(App.t(R.string.player_download));
            dlBtn.setPadding(Home.dp(c, 10), Home.dp(c, 4), Home.dp(c, 10), Home.dp(c, 4));
            dlBtn.setBackground(Home.rounded(Home.CARD_HI, Home.dp(c, 8)));
            dlBtn.setFocusable(true);
            dlBtn.setClickable(true);
            dlBtn.setOnClickListener(downloadClick);
            LinearLayout.LayoutParams dpLp = new LinearLayout.LayoutParams(-2, -2);
            dpLp.leftMargin = Home.dp(c, 6);
            row.addView(dlBtn, dpLp);
        }
        return row;
    }

    /** Universal stream downloader from any addon/provider URL with format probe, rename, folder picker, and 3x speed queue. */
    static void downloadDirectStream(Activity a, String title, String url, boolean dash, Map<String, String> headers) {
        if (url == null || !url.toLowerCase(Locale.ROOT).startsWith("http")) {
            Toast.makeText(a, "Solo se pueden descargar enlaces HTTP/HTTPS directos", Toast.LENGTH_SHORT).show();
            return;
        }
        String headersJson = headersToJson(headers);
        Toast.makeText(a, App.t(R.string.dl_checking), Toast.LENGTH_SHORT).show();
        App.io.execute(() -> {
            Downloads.Plan plan = Downloads.plan(url, headersJson, dash);
            a.runOnUiThread(() -> {
                if (!a.isFinishing() && !a.isDestroyed()) {
                    showAddonDownloadConfirm(a, title, url, headersJson, dash, plan, null);
                }
            });
        });
    }

    private static void showAddonDownloadConfirm(Activity a, String baseTitle, String url, String headersJson, boolean dash,
                                                 Downloads.Plan plan, String custom) {
        if (a.isFinishing()) return;
        String name = custom != null ? custom : Downloads.fileBase(baseTitle, plan.height);
        Runnable startQueue = () -> {
            if (android.os.Build.VERSION.SDK_INT >= 33 && !App.tv
                && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 77);
            }
            Downloads.Item it = Downloads.enqueue(url, headersJson, name, dash, plan);
            Toast.makeText(a, App.t(R.string.dl_added, it.name + "." + it.ext), Toast.LENGTH_SHORT).show();
        };
        if (plan.qualities.size() > 1) {
            boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(a);
            Downloads.Plan.QualityOption curQ = plan.qualities.get(Math.max(0, Math.min(plan.selectedQuality, plan.qualities.size() - 1)));
            long qBytes = curQ.sizeBytes > 0L ? curQ.sizeBytes : plan.total;
            String qSizeNote = qBytes > 0L ? "  (" + Downloads.formatSize(qBytes) + ")" : "";
            Runnable[] edits = {
                () -> Subs.pickName(a, name, n -> showAddonDownloadConfirm(a, baseTitle, url, headersJson, dash, plan, n)),
                () -> {
                    String[] qLabels = new String[plan.qualities.size()];
                    for (int i = 0; i < plan.qualities.size(); i++) {
                        Downloads.Plan.QualityOption qo = plan.qualities.get(i);
                        boolean qVip = !vipUnlocked && NexusVipEntitlements.isQualityBlockedForPlan(false, qo.height, qo.label);
                        qLabels[i] = qo.label + (qVip ? "  👑 4K VIP" : "");
                    }
                    new AlertDialog.Builder(a)
                        .setTitle(App.t(R.string.dl_quality))
                        .setItems(qLabels, (d, i) -> {
                            Downloads.Plan.QualityOption chosen = plan.qualities.get(i);
                            if (NexusVipEntitlements.isQualityRequiresVip(a, chosen.height, chosen.label)) {
                                NexusVipEntitlements.showVipUpgradeDialog(
                                    a,
                                    "Descargar en calidad " + chosen.label + " requiere Nexus VIP (10 USDT/mes). En plan Free puedes elegir hasta HD 1080p."
                                );
                                return;
                            }
                            plan.selectedQuality = i;
                            if (chosen.height > 0) plan.height = chosen.height;
                            if (!chosen.ext.isEmpty()) plan.ext = chosen.ext;
                            if (chosen.sizeBytes > 0L) plan.total = chosen.sizeBytes;
                            showAddonDownloadConfirm(a, baseTitle, url, headersJson, dash, plan, custom);
                        })
                        .setNegativeButton(android.R.string.cancel, (d, w) -> showAddonDownloadConfirm(a, baseTitle, url, headersJson, dash, plan, custom))
                        .setOnCancelListener(d -> showAddonDownloadConfirm(a, baseTitle, url, headersJson, dash, plan, custom))
                        .show();
                },
                () -> Subs.pickFolder(a, () -> showAddonDownloadConfirm(a, baseTitle, url, headersJson, dash, plan, custom))
            };
            Subs.ask(a, App.t(R.string.dl_confirm_title),
                new int[]{R.drawable.ic_movie, R.drawable.ic_p_quality, R.drawable.ic_folder},
                new String[]{name + "." + plan.ext + qSizeNote, App.t(R.string.dl_quality) + ": " + curQ.label, Downloads.folderPath()},
                R.drawable.ic_download, App.t(R.string.player_download), startQueue,
                edits, new String[]{App.t(R.string.dl_name_change), App.t(R.string.dl_quality_change), App.t(R.string.dl_folder_change)});
            return;
        }
        if (NexusVipEntitlements.isQualityRequiresVip(a, plan.height, baseTitle)) {
            NexusVipEntitlements.showVipUpgradeDialog(
                a,
                "La descarga en calidad superior a HD 1080p requiere Nexus VIP (10 USDT/mes)."
            );
            return;
        }
        String singleSz = plan.total > 0L ? "  (" + Downloads.formatSize(plan.total) + ")" : "";
        Runnable[] edits = {
            () -> Subs.pickName(a, name, n -> showAddonDownloadConfirm(a, baseTitle, url, headersJson, dash, plan, n)),
            () -> Subs.pickFolder(a, () -> showAddonDownloadConfirm(a, baseTitle, url, headersJson, dash, plan, custom))
        };
        Subs.ask(a, App.t(R.string.dl_confirm_title), new int[]{R.drawable.ic_movie, R.drawable.ic_folder},
            new String[]{name + "." + plan.ext + singleSz, Downloads.folderPath()},
            R.drawable.ic_download, App.t(R.string.player_download), startQueue,
            edits, new String[]{App.t(R.string.dl_name_change), App.t(R.string.dl_folder_change)});
    }

    /** Rich torrent descriptor shown on TitleActivity cards below episodes & episode torrent dialog. */
    static final class TitleTorrent {
        String title = "", source = "", quality = "HD", size = "", magnet = "", infoHash = "", codec = "MKV / H264";
        int seeders, leechers, epScore;
        boolean exactEpisode;
    }

    private static final String[] FAST_TRACKERS = {
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "http://nyaa.tracker.wf:7777/announce"
    };

    static String withTrackers(String magnet, String name) {
        if (magnet == null || magnet.isEmpty()) return "";
        if (magnet.contains("&tr=")) return magnet;
        StringBuilder sb = new StringBuilder(magnet);
        if (!magnet.contains("&dn=") && name != null && !name.isEmpty()) sb.append("&dn=").append(Uri.encode(name));
        for (String tr : FAST_TRACKERS) sb.append("&tr=").append(Uri.encode(tr));
        return sb.toString();
    }

    private static String cleanQueryTitle(String raw) {
        if (raw == null) return "";
        String clean = CLEAN_SEP_PAT.matcher(raw).replaceAll(" ");
        return MULTI_SPACE_PAT.matcher(clean).replaceAll(" ").trim();
    }

    private static int episodeMatchScore(String name, int season, int episode) {
        if (episode <= 0 || name == null || name.isEmpty()) return 0;
        String up = name.toUpperCase(Locale.ROOT);
        int s = Math.max(1, season);
        String s2 = String.format(Locale.ROOT, "%02d", s);
        String e2 = String.format(Locale.ROOT, "%02d", episode);
        String s1 = String.valueOf(s);
        String e1 = String.valueOf(episode);

        // Exact SxxEyy / 1x05 / E05 / Cap. 105 / Episode 5 / - 05 patterns
        if (java.util.regex.Pattern.compile("(?:^|[^A-Z0-9])S0?" + s1 + "[ ._-]?E0?" + e1 + "(?:[^0-9]|$)").matcher(up).find()) return 3;
        if (java.util.regex.Pattern.compile("(?:^|[^0-9])" + s1 + "X0?" + e1 + "(?:[^0-9]|$)").matcher(up).find()) return 3;
        if (up.contains("CAP. " + s1 + e2) || up.contains("CAP " + s1 + e2)) return 3;
        if (java.util.regex.Pattern.compile("(?:EPISODE|EP|CAPITULO|CAP\\.?)\\s*0?" + e1 + "(?:[^0-9]|$)").matcher(up).find()) return 2;
        if (java.util.regex.Pattern.compile("(?:[-\\[_\\s])" + e2 + "(?:[vV]\\d)?(?:[\\s.\\]_]|$)").matcher(up).find()) {
            // Avoid mistaking "1080p" or year "2024" or "x265" as episode number 20/24/5
            if (!java.util.regex.Pattern.compile("(?:19|20)\\d{2}|" + e2 + "0P").matcher(up).find() || up.contains(" - " + e2)) {
                return 2;
            }
        }
        if (up.contains("S" + s2) || up.contains("SEASON " + s1) || up.contains("TEMPORADA " + s1) || up.contains("COMPLETE") || up.contains("BATCH")) {
            return 1;
        }
        return 0;
    }

    private static boolean isAnimeSource(String src) {
        String low = src == null ? "" : src.toLowerCase(Locale.ROOT);
        return low.contains("seanime") || low.contains("nyaa") || low.contains("anidex") || low.contains("subsplease") || low.contains("tosho");
    }

    private static List<TitleTorrent> mergeAndSortTorrents(List<TitleTorrent> rawList, boolean preferAnimeSources) {
        List<TitleTorrent> snap;
        synchronized (rawList) { snap = new ArrayList<>(rawList); }
        Map<String, TitleTorrent> dedup = new LinkedHashMap<>();
        for (TitleTorrent tt : snap) {
            String key = !tt.infoHash.isEmpty() ? tt.infoHash : tt.magnet;
            if (key.isEmpty()) continue;
            TitleTorrent prev = dedup.get(key);
            if (prev == null || tt.epScore > prev.epScore || (tt.epScore == prev.epScore && tt.seeders > prev.seeders)) {
                dedup.put(key, tt);
            }
        }
        List<TitleTorrent> out = new ArrayList<>(dedup.values());
        final String userLang = NexusVipEntitlements.detectedUserLanguageCode();
        out.sort((a, b) -> {
            int epCmp = Integer.compare(b.epScore, a.epScore);
            if (epCmp != 0) return epCmp;
            int langA = NexusVipEntitlements.languageMatchScore(a.title + " " + a.source, userLang);
            int langB = NexusVipEntitlements.languageMatchScore(b.title + " " + b.source, userLang);
            int langCmp = Integer.compare(langB, langA);
            if (langCmp != 0) return langCmp;
            int tierA = isAnimeSource(a.source) ? (preferAnimeSources ? 0 : 1) : (preferAnimeSources ? 1 : 0);
            int tierB = isAnimeSource(b.source) ? (preferAnimeSources ? 0 : 1) : (preferAnimeSources ? 1 : 0);
            int tierCmp = Integer.compare(tierA, tierB);
            if (tierCmp != 0) return tierCmp;
            return Integer.compare(b.seeders, a.seeders);
        });
        return out.size() > 36 ? new ArrayList<>(out.subList(0, 36)) : out;
    }

    static List<TitleTorrent> searchTitleTorrents(Catalog.Title t, int season, int episode) {
        return searchTitleTorrents(t, season, episode, false, null);
    }

    /**
     * Queries Stremio torrent streams (Torrentio/Peerflix/Comet/MediaFusion), Knaben multi-tracker API,
     * Torrents-CSV, YTS, Apibay, Nyaa RSS, and Seanime extensions in parallel, strictly ranking Stremio/Knaben/YTS/Torrents-CSV/Apibay
     * FIRST for movies & TV series (and Seanime/Nyaa FIRST only for Anime), calling `onPartial` incrementally.
     */
    static List<TitleTorrent> searchTitleTorrents(Catalog.Title t, int season, int episode, boolean bypassCache,
                                                  java.util.function.Consumer<List<TitleTorrent>> onPartial) {
        if (t == null || t.name.isEmpty()) return Collections.emptyList();
        final boolean isAnime = t.anime || "anime".equals(t.type);
        final boolean isDorama = t.dorama || (t.id != null && t.id.startsWith("mdl:"));
        int effSeason = Math.max(1, season);
        String cacheKey = (t.id == null ? t.name : t.id) + ":" + effSeason + ":" + episode;
        List<TitleTorrent> diskTorrents = Collections.emptyList();
        if (!bypassCache) {
            CachedTorrents cached = TORRENT_CACHE.get(cacheKey);
            if (cached != null && System.currentTimeMillis() - cached.ts < CACHE_TTL) {
                if (onPartial != null) onPartial.accept(cached.list);
                return cached.list;
            }
            diskTorrents = OfflineCache.loadTorrents(cacheKey);
            long diskTs = diskTorrents.isEmpty() ? 0L : OfflineCache.torrentsTimestamp(cacheKey);
            if (!diskTorrents.isEmpty()) {
                if (onPartial != null) onPartial.accept(diskTorrents);
                if (System.currentTimeMillis() - diskTs < CACHE_TTL) {
                    putTorrentCache(cacheKey, new CachedTorrents(diskTs, diskTorrents));
                    return diskTorrents;
                }
            }
        } else {
            TORRENT_CACHE.remove(cacheKey);
        }

        String videoId = StremioAddons.videoIdFor(t, effSeason, episode);
        String baseTitle = cleanQueryTitle(t.name);
        String sEp = String.format(Locale.ROOT, "S%02dE%02d", effSeason, episode);
        String dEp = String.format(Locale.ROOT, "E%02d", episode);
        String numEp = String.format(Locale.ROOT, "%02d", episode);
        boolean isSeriesEp = t.series() && episode > 0;
        String qPrimary = isSeriesEp
            ? (isDorama ? baseTitle + " " + dEp : (isAnime && effSeason == 1 ? baseTitle + " " + numEp : baseTitle + " " + sEp))
            : baseTitle;
        String qAlt = isSeriesEp
            ? (isDorama ? baseTitle + " " + sEp : (isAnime && effSeason == 1 ? baseTitle + " " + sEp : baseTitle + " " + numEp))
            : "";

        CompletableFuture<List<TitleTorrent>> stremioFut = CompletableFuture.supplyAsync(() -> {
            List<TitleTorrent> out = new ArrayList<>();
            String primaryType = t.series() ? "series" : t.type;
            List<StremioAddons.StreamItem> items = new ArrayList<>(StremioAddons.fetchStreams(primaryType, videoId));
            if (isAnime && !"anime".equals(primaryType)) {
                items.addAll(StremioAddons.fetchStreams("anime", videoId));
            }
            if (isSeriesEp && isAnime && t.id != null && t.id.startsWith("tt") && items.size() < 4) {
                Map<String, String> ae = Catalog.animeEntry(t, effSeason, episode);
                String kId = ae.get("kitsu");
                String kEp = ae.get("episode");
                if (kId != null && !kId.isEmpty() && kEp != null && !kEp.isEmpty()) {
                    String kv = "kitsu:" + kId + ":" + kEp;
                    items.addAll(StremioAddons.fetchStreams("series", kv));
                    items.addAll(StremioAddons.fetchStreams("anime", kv));
                }
            }
            for (StremioAddons.StreamItem s : items) {
                if (!s.isTorrent()) continue;
                TitleTorrent tt = new TitleTorrent();
                String raw = (s.name + " " + s.displayTitle()).replace('\n', ' ').trim();
                tt.title = !s.filename.isEmpty() ? s.filename : s.displayTitle().replace('\n', ' ').trim();
                tt.source = s.addonName.isEmpty() ? "Stremio" : s.addonName;
                tt.infoHash = s.infoHash.toLowerCase(Locale.ROOT);
                tt.magnet = withTrackers(s.magnetUri(baseTitle + (isSeriesEp ? " " + sEp : "") + " " + tt.title), tt.title);
                tt.quality = parseQuality(raw);
                tt.codec = parseCodec(raw);
                tt.size = parseSize(raw);
                tt.seeders = parseSeeders(raw);
                tt.epScore = Math.max(episodeMatchScore(tt.title + " " + raw, effSeason, episode), isSeriesEp ? 2 : 0);
                tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
                out.add(tt);
            }
            return out;
        }, App.io);

        CompletableFuture<List<TitleTorrent>> knabenFut = CompletableFuture.supplyAsync(() -> {
            List<TitleTorrent> out = new ArrayList<>();
            List<SeanimeExtensions.TorrentResult> hits = new ArrayList<>(searchKnabenTorrents(qPrimary));
            if (isSeriesEp && !qAlt.isEmpty() && (hits.size() < 6 || isAnime || isDorama)) {
                hits.addAll(searchKnabenTorrents(qAlt));
            }
            if (isSeriesEp && hits.size() < 3) {
                hits.addAll(searchKnabenTorrents(baseTitle + " S" + String.format(Locale.ROOT, "%02d", effSeason)));
            }
            if (hits.size() < 2) {
                hits.addAll(searchKnabenTorrents(baseTitle));
            }
            for (SeanimeExtensions.TorrentResult tr : hits) {
                TitleTorrent tt = new TitleTorrent();
                tt.title = tr.name;
                tt.source = tr.releaseGroup.isEmpty() ? "Knaben" : tr.releaseGroup;
                tt.infoHash = tr.infoHash.toLowerCase(Locale.ROOT);
                tt.magnet = withTrackers(tr.magnetLink, tr.name);
                tt.quality = parseQuality(tr.name);
                tt.codec = parseCodec(tr.name);
                tt.size = tr.size;
                tt.seeders = tr.seeders;
                tt.leechers = tr.leechers;
                tt.epScore = episodeMatchScore(tr.name, effSeason, episode);
                tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
                out.add(tt);
            }
            return out;
        }, App.io);

        CompletableFuture<List<TitleTorrent>> torrentsCsvFut = CompletableFuture.supplyAsync(() -> {
            List<TitleTorrent> hits = searchTorrentsCsv(qPrimary);
            if (hits.size() < 2 && isSeriesEp) hits.addAll(searchTorrentsCsv(baseTitle + (isDorama ? " Complete" : "")));
            if (hits.isEmpty() && isDorama) hits.addAll(searchTorrentsCsv(baseTitle));
            for (TitleTorrent tt : hits) {
                tt.epScore = episodeMatchScore(tt.title, effSeason, episode);
                tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
            }
            return hits;
        }, App.io);

        CompletableFuture<List<TitleTorrent>> seanimeFut = CompletableFuture.supplyAsync(() -> {
            List<TitleTorrent> out = new ArrayList<>();
            for (SeanimeExtensions.Extension ext : pickRelevantTorrentExts(SeanimeExtensions.byType(SeanimeExtensions.TYPE_TORRENT), isAnime, isDorama)) {
                try {
                    String sq = isSeriesEp && !isAnime ? (baseTitle + " " + (isDorama ? dEp : sEp)) : baseTitle;
                    int epArg = (isSeriesEp && (isAnime || isDorama)) ? episode : 0;
                    List<SeanimeExtensions.TorrentResult> sHits = SeanimeExtensions.searchTorrents(ext, sq, epArg, "");
                    if (sHits.isEmpty() && isSeriesEp) {
                        sHits = SeanimeExtensions.searchTorrents(ext, baseTitle, episode, "");
                    }
                    for (SeanimeExtensions.TorrentResult tr : sHits) {
                        TitleTorrent tt = new TitleTorrent();
                        tt.title = tr.name;
                        tt.source = ext.name;
                        tt.infoHash = tr.infoHash.toLowerCase(Locale.ROOT);
                        tt.magnet = tr.magnetLink;
                        if (tt.magnet.isEmpty() && !tt.infoHash.isEmpty()) {
                            tt.magnet = "magnet:?xt=urn:btih:" + tt.infoHash + "&dn=" + Uri.encode(tr.name);
                        }
                        tt.magnet = withTrackers(tt.magnet, tr.name);
                        tt.quality = !tr.resolution.isEmpty() ? tr.resolution : parseQuality(tr.name);
                        tt.codec = parseCodec(tr.name);
                        tt.size = tr.size;
                        tt.seeders = tr.seeders;
                        tt.leechers = tr.leechers;
                        tt.epScore = episodeMatchScore(tr.name, effSeason, episode);
                        tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
                        if (!tt.magnet.isEmpty() || !tt.infoHash.isEmpty()) out.add(tt);
                    }
                } catch (Exception ignored) { }
            }
            return out;
        }, App.io);

        CompletableFuture<List<TitleTorrent>> nyaaFut = CompletableFuture.supplyAsync(() -> {
            List<TitleTorrent> out = new ArrayList<>();
            if (!isAnime && !t.series() && !isDorama) return out;
            List<SeanimeExtensions.TorrentResult> hits = new ArrayList<>(searchPublicTorrents(qPrimary));
            if (isSeriesEp && hits.size() < 4 && !qAlt.isEmpty()) hits.addAll(searchPublicTorrents(qAlt));
            if (hits.size() < 2) hits.addAll(searchPublicTorrents(baseTitle));
            for (SeanimeExtensions.TorrentResult tr : hits) {
                TitleTorrent tt = new TitleTorrent();
                tt.title = tr.name;
                tt.source = "Nyaa";
                tt.infoHash = tr.infoHash.toLowerCase(Locale.ROOT);
                tt.magnet = withTrackers(tr.magnetLink, tr.name);
                tt.quality = parseQuality(tr.name);
                tt.codec = parseCodec(tr.name);
                tt.size = tr.size;
                tt.seeders = tr.seeders;
                tt.leechers = tr.leechers;
                tt.epScore = episodeMatchScore(tr.name, effSeason, episode);
                tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
                out.add(tt);
            }
            return out;
        }, App.io);

        CompletableFuture<List<TitleTorrent>> ytsApibayFut = CompletableFuture.supplyAsync(() -> {
            List<TitleTorrent> out = new ArrayList<>();
            if (!t.series() && !isAnime) {
                out.addAll(searchYtsTorrents(t.id != null && t.id.startsWith("tt") ? t.id : baseTitle, t.name));
            }
            List<TitleTorrent> api = searchApibayTorrents(isSeriesEp ? baseTitle + " " + sEp : baseTitle);
            if (api.isEmpty() && isSeriesEp) api = searchApibayTorrents(baseTitle);
            for (TitleTorrent tt : api) {
                tt.epScore = episodeMatchScore(tt.title, effSeason, episode);
                tt.exactEpisode = isSeriesEp && tt.epScore >= 2;
                out.add(tt);
            }
            return out;
        }, App.io);

        final List<TitleTorrent> combined = Collections.synchronizedList(new ArrayList<>());
        final java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean(false);
        @SuppressWarnings("unchecked")
        CompletableFuture<List<TitleTorrent>>[] futs = new CompletableFuture[]{stremioFut, knabenFut, torrentsCsvFut, ytsApibayFut, nyaaFut, seanimeFut};
        for (CompletableFuture<List<TitleTorrent>> fut : futs) {
            fut.whenComplete((hits, err) -> {
                if (hits != null && !hits.isEmpty()) {
                    synchronized (combined) { combined.addAll(hits); }
                    if (onPartial != null && !finished.get()) {
                        onPartial.accept(mergeAndSortTorrents(combined, isAnime));
                    }
                }
            });
        }

        long deadline = System.currentTimeMillis() + 6500L;
        for (CompletableFuture<List<TitleTorrent>> fut : futs) {
            long rem = Math.max(100L, deadline - System.currentTimeMillis());
            try { fut.get(rem, TimeUnit.MILLISECONDS); } catch (Exception ignored) { }
        }
        finished.set(true);
        List<TitleTorrent> out = mergeAndSortTorrents(combined, isAnime || isDorama);
        if (!out.isEmpty()) {
            putTorrentCache(cacheKey, new CachedTorrents(System.currentTimeMillis(), out));
            OfflineCache.saveTorrents(cacheKey, out);
            if (!isSeriesEp) OfflineCache.saveTorrents("q:" + baseTitle.toLowerCase(Locale.ROOT), out);
        } else if (!diskTorrents.isEmpty()) {
            return diskTorrents;
        }
        return out;
    }

    /** Interactive dialog launched when tapping Torrents on any specific episode row (with live P2P progress & Play). */
    static void showEpisodeTorrentsDialog(Activity a, Catalog.Title t, int season, int episode) {
        if (t == null || a.isFinishing()) return;
        int effSeason = Math.max(1, season);
        int effEp = Math.max(1, episode);
        String epTitle = "";
        for (Catalog.Episode e : t.episodes) {
            if (e.season == effSeason && e.number == effEp) { epTitle = e.title; break; }
        }
        String heading = t.name + " · T" + effSeason + " E" + effEp + (epTitle.isEmpty() ? "" : " · " + epTitle);

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Home.dp(a, 16), Home.dp(a, 14), Home.dp(a, 16), Home.dp(a, 10));
        root.setBackgroundColor(Home.BG);

        LinearLayout statusRow = new LinearLayout(a);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        ProgressBar spin = new ProgressBar(a);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Home.ACCENT_LIGHT));
        statusRow.addView(spin, new LinearLayout.LayoutParams(Home.dp(a, 24), Home.dp(a, 24)));
        TextView status = new TextView(a);
        status.setText(App.t(R.string.torrent_ep_searching, effSeason, effEp));
        status.setTextColor(Home.MUTED);
        status.setTextSize(13);
        status.setPadding(Home.dp(a, 10), 0, 0, 0);
        statusRow.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(statusRow);

        ScrollView sc = new ScrollView(a);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Home.dp(a, 10), 0, 0);
        sc.addView(list);
        root.addView(sc, new LinearLayout.LayoutParams(-1, Home.dp(a, 390)));

        final List<Runnable> liveRefreshes = new ArrayList<>();
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable[] ticker = new Runnable[1];
        ticker[0] = () -> {
            for (Runnable r : liveRefreshes) r.run();
            h.postDelayed(ticker[0], 1000);
        };

        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(App.t(R.string.torrent_ep_dialog_title, heading))
            .setView(root)
            .setNeutralButton(App.t(R.string.player_downloads), (d, w) -> a.startActivity(new Intent(a, DownloadsActivity.class)))
            .setPositiveButton(App.t(R.string.torrent_retry), null)
            .setNegativeButton(App.t(R.string.home_close), null)
            .create();
        dlg.setOnDismissListener(d -> h.removeCallbacks(ticker[0]));
        dlg.show();

        final int[] dlgGen = {0};
        java.util.function.BiConsumer<List<TitleTorrent>, Boolean> populateList = (found, isFinal) -> {
            if (a.isFinishing() || !dlg.isShowing()) return;
            if (isFinal) spin.setVisibility(View.GONE);
            list.removeAllViews();
            liveRefreshes.clear();
            if (found == null || found.isEmpty()) {
                if (isFinal) {
                    status.setText(App.t(R.string.torrent_none_found));
                    list.addView(sectionHeader(a, App.t(R.string.torrent_none_found)));
                }
                return;
            }
            status.setText(isFinal
                ? App.t(R.string.torrent_ep_found, found.size(), effSeason, effEp)
                : found.size() + " torrents encontrados · buscando más…");
            for (int i = 0; i < found.size(); i++) {
                TitleTorrent tt = found.get(i);
                LinearLayout card = new LinearLayout(a);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
                boolean featured = tt.exactEpisode && i == 0;
                card.setBackground(Home.rounded(featured ? 0xFF13203B : Home.CARD, Home.dp(a, 12)));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
                clp.bottomMargin = Home.dp(a, 8);
                card.setLayoutParams(clp);
                card.setClickable(true);
                card.setFocusable(true);
                card.setOnClickListener(v -> showMagnetActions(a, tt.title, tt.magnet, tt.infoHash, effEp));

                LinearLayout top = new LinearLayout(a);
                top.setGravity(Gravity.CENTER_VERTICAL);
                if (tt.exactEpisode) {
                    TextView epTag = new TextView(a);
                    epTag.setText(App.t(R.string.torrent_ep_exact));
                    epTag.setTextColor(0xFFFFFFFF);
                    epTag.setTextSize(10);
                    epTag.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
                    epTag.setPadding(Home.dp(a, 8), Home.dp(a, 3), Home.dp(a, 8), Home.dp(a, 3));
                    epTag.setBackground(Home.rounded(Home.ACCENT, Home.dp(a, 8)));
                    LinearLayout.LayoutParams eplp = new LinearLayout.LayoutParams(-2, -2);
                    eplp.rightMargin = Home.dp(a, 6);
                    top.addView(epTag, eplp);
                }
                TextView qTag = new TextView(a);
                qTag.setText(tt.quality);
                qTag.setTextColor(Home.ACCENT_LIGHT);
                qTag.setTextSize(11);
                qTag.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
                top.addView(qTag, new LinearLayout.LayoutParams(0, -2, 1));

                TextView metaRight = new TextView(a);
                String info = (tt.size.isEmpty() ? "" : tt.size + " · ") + (tt.seeders > 0 ? "👤 " + tt.seeders + " · " : "") + tt.source;
                metaRight.setText(info);
                metaRight.setTextColor(Home.MUTED);
                metaRight.setTextSize(11);
                top.addView(metaRight);
                card.addView(top);

                TextView titleTv = new TextView(a);
                titleTv.setText(tt.title);
                titleTv.setTextColor(Home.TEXT);
                titleTv.setTextSize(13);
                titleTv.setMaxLines(2);
                titleTv.setEllipsize(TextUtils.TruncateAt.END);
                titleTv.setPadding(0, Home.dp(a, 4), 0, Home.dp(a, 8));
                card.addView(titleTv);

                TextView btn = new TextView(a);
                btn.setTextSize(12);
                btn.setGravity(Gravity.CENTER);
                btn.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
                btn.setPadding(Home.dp(a, 10), Home.dp(a, 8), Home.dp(a, 10), Home.dp(a, 8));
                card.addView(btn, new LinearLayout.LayoutParams(-1, -2));

                Runnable refreshRow = () -> {
                    Downloads.Item dl = Downloads.findTorrent(tt.magnet, tt.infoHash);
                    if (dl == null) {
                        btn.setText(App.t(R.string.torrent_cta_watch_dl) + " (" + tt.codec + ")");
                        btn.setTextColor(0xFFFFFFFF);
                        btn.setBackground(Home.rounded(Home.ACCENT, Home.dp(a, 8)));
                        btn.setOnClickListener(v -> {
                            String dlName = t.name + " T" + effSeason + " E" + effEp + " [" + tt.quality + "]";
                            showTorrentChoiceDialog(a, dlName, tt.magnet, tt.infoHash, effEp, () -> h.post(ticker[0]));
                        });
                    } else if ("done".equals(dl.status)) {
                        btn.setText("▶  " + App.t(R.string.torrent_cta_play));
                        btn.setTextColor(0xFFFFFFFF);
                        btn.setBackground(Home.rounded(Home.GREEN, Home.dp(a, 8)));
                        btn.setOnClickListener(v -> {
                            dlg.dismiss();
                            playDownloadedItem(a, dl);
                        });
                    } else if (dl.active()) {
                        int pct = dl.percent();
                        String spd = android.text.format.Formatter.formatFileSize(a, dl.speed) + "/s";
                        btn.setText(App.t(R.string.torrent_cta_watch_live, pct, spd));
                        btn.setTextColor(0xFFFFFFFF);
                        btn.setBackground(Home.rounded(Home.GREEN, Home.dp(a, 8)));
                        btn.setOnClickListener(v -> {
                            String dlName = t.name + " T" + effSeason + " E" + effEp + " [" + tt.quality + "]";
                            streamAndDownloadTorrent(a, dlName, tt.magnet, tt.infoHash, effEp);
                        });
                    } else {
                        btn.setText(App.t(R.string.torrent_cta_watch_dl) + " (" + dl.percent() + "%)");
                        btn.setTextColor(0xFFFFFFFF);
                        btn.setBackground(Home.rounded(Home.AMBER, Home.dp(a, 8)));
                        btn.setOnClickListener(v -> {
                            String dlName = t.name + " T" + effSeason + " E" + effEp + " [" + tt.quality + "]";
                            streamAndDownloadTorrent(a, dlName, tt.magnet, tt.infoHash, effEp);
                            h.post(ticker[0]);
                        });
                    }
                };
                refreshRow.run();
                liveRefreshes.add(refreshRow);
                list.addView(card);
            }
            h.removeCallbacks(ticker[0]);
            h.postDelayed(ticker[0], 1000);
        };

        final boolean[] bypassFlag = {false};
        Runnable runSearch = () -> {
            final int gen = ++dlgGen[0];
            final boolean bypass = bypassFlag[0];
            bypassFlag[0] = false;
            spin.setVisibility(View.VISIBLE);
            status.setText(App.t(R.string.torrent_ep_searching, effSeason, effEp));
            list.removeAllViews();
            liveRefreshes.clear();
            App.io.execute(() -> {
                List<TitleTorrent> found = searchTitleTorrents(t, effSeason, effEp, bypass, partial ->
                    a.runOnUiThread(() -> {
                        if (gen == dlgGen[0]) populateList.accept(partial, false);
                    })
                );
                a.runOnUiThread(() -> {
                    if (gen == dlgGen[0]) populateList.accept(found, true);
                });
            });
        };

        android.widget.Button retryBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
        if (retryBtn != null) retryBtn.setOnClickListener(v -> {
            bypassFlag[0] = true;
            runSearch.run();
        });
        runSearch.run();
    }

    static List<TitleTorrent> searchYtsTorrents(String term, String fallbackTitle) {
        List<TitleTorrent> out = new ArrayList<>();
        String[] endpoints = {
            "https://movies-api.accel.li/api/v2/list_movies.json?limit=5&sort_by=seeds&query_term=" + Uri.encode(term),
            "https://yts.lt/api/v2/list_movies.json?limit=5&sort_by=seeds&query_term=" + Uri.encode(term)
        };
        for (String u : endpoints) {
            try {
                String json = StremioAddons.httpGet(u, 3000, 5000);
                JSONObject data = new JSONObject(json).optJSONObject("data");
                JSONArray movies = data != null ? data.optJSONArray("movies") : null;
                if (movies == null) continue;
                for (int m = 0; m < Math.min(3, movies.length()); m++) {
                    JSONObject mv = movies.getJSONObject(m);
                    String mName = mv.optString("title_long", fallbackTitle);
                    JSONArray tors = mv.optJSONArray("torrents");
                    for (int i = 0; tors != null && i < tors.length(); i++) {
                        JSONObject to = tors.getJSONObject(i);
                        String hash = to.optString("hash").toLowerCase(Locale.ROOT);
                        if (hash.isEmpty()) continue;
                        TitleTorrent tt = new TitleTorrent();
                        tt.quality = to.optString("quality", "1080p");
                        tt.codec = to.optString("video_codec", "x264").toUpperCase(Locale.ROOT) + " · MP4";
                        tt.size = to.optString("size");
                        tt.seeders = to.optInt("seeds");
                        tt.leechers = to.optInt("peers");
                        tt.source = "YTS";
                        tt.infoHash = hash;
                        tt.title = mName + " (" + tt.quality + ")";
                        tt.magnet = withTrackers("magnet:?xt=urn:btih:" + hash + "&dn=" + Uri.encode(tt.title), tt.title);
                        out.add(tt);
                    }
                }
                if (!out.isEmpty()) break;
            } catch (Exception ignored) { }
        }
        return out;
    }

    static List<TitleTorrent> searchTorrentsCsv(String query) {
        List<TitleTorrent> out = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return out;
        try {
            String json = StremioAddons.httpGet("https://torrents-csv.com/service/search?size=20&q=" + Uri.encode(query.trim()), 2800, 4800);
            JSONArray arr = new JSONObject(json).optJSONArray("torrents");
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String hash = o.optString("infohash").toLowerCase(Locale.ROOT);
                String nm = o.optString("name");
                if (hash.length() != 40 || nm.isEmpty()) continue;
                int seeds = o.optInt("seeders", 0);
                if (seeds <= 0) continue;
                long sz = o.optLong("size_bytes", 0L);
                TitleTorrent tt = new TitleTorrent();
                tt.title = nm;
                tt.source = "Torrents-CSV";
                tt.infoHash = hash;
                tt.magnet = withTrackers("magnet:?xt=urn:btih:" + hash + "&dn=" + Uri.encode(nm), nm);
                tt.quality = parseQuality(nm);
                tt.codec = parseCodec(nm);
                tt.size = sz > 0 ? android.text.format.Formatter.formatFileSize(App.app, sz) : "";
                tt.seeders = seeds;
                tt.leechers = o.optInt("leechers", 0);
                out.add(tt);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static List<TitleTorrent> searchApibayTorrents(String query) {
        List<TitleTorrent> out = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return out;
        try {
            String json = StremioAddons.httpGet("https://apibay.org/q.php?q=" + Uri.encode(query.trim()), 2800, 4500);
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < Math.min(16, arr.length()); i++) {
                JSONObject o = arr.getJSONObject(i);
                String hash = o.optString("info_hash").toLowerCase(Locale.ROOT);
                String nm = o.optString("name");
                if (hash.length() != 40 || hash.equals("0000000000000000000000000000000000000000")) continue;
                int seeds = 0, leech = 0;
                long sz = 0;
                try { seeds = Integer.parseInt(o.optString("seeders")); } catch (Exception ignored) { }
                try { leech = Integer.parseInt(o.optString("leechers")); } catch (Exception ignored) { }
                try { sz = Long.parseLong(o.optString("size")); } catch (Exception ignored) { }
                if (seeds <= 0) continue;
                TitleTorrent tt = new TitleTorrent();
                tt.title = nm;
                tt.source = "Apibay";
                tt.infoHash = hash;
                tt.magnet = withTrackers("magnet:?xt=urn:btih:" + hash + "&dn=" + Uri.encode(nm), nm);
                tt.quality = parseQuality(nm);
                tt.codec = parseCodec(nm);
                tt.size = sz > 0 ? android.text.format.Formatter.formatFileSize(App.app, sz) : "";
                tt.seeders = seeds;
                tt.leechers = leech;
                out.add(tt);
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** Ultra-fast (~75ms) multi-tracker torrent JSON search via Knaben API (Nyaa, TPB, 1337x, EZTV, YTS). */
    static List<SeanimeExtensions.TorrentResult> searchKnabenTorrents(String query) {
        List<SeanimeExtensions.TorrentResult> out = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return out;
        java.net.HttpURLConnection c = null;
        try {
            String body = new JSONObject()
                .put("query", query.trim())
                .put("order_by", "seeders")
                .put("order_direction", "desc")
                .put("hide_unsafe", true)
                .put("size", 25)
                .toString();
            c = Warp.connect("https://api.knaben.org/v1", Warp.proxyFor("api.knaben.org"), 3000, 5000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", "NEXUS-OS/1.0");
            try (java.io.OutputStream os = c.getOutputStream()) {
                os.write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            if (c.getResponseCode() == 200) {
                String raw = Sites.readAll(c.getInputStream());
                JSONArray hits = new JSONObject(raw).optJSONArray("hits");
                for (int i = 0; hits != null && i < hits.length(); i++) {
                    JSONObject o = hits.getJSONObject(i);
                    SeanimeExtensions.TorrentResult tr = new SeanimeExtensions.TorrentResult();
                    tr.name = o.optString("title");
                    tr.infoHash = o.optString("hash").toLowerCase(Locale.ROOT);
                    tr.magnetLink = o.optString("magnetUrl");
                    if (tr.magnetLink.isEmpty() && !tr.infoHash.isEmpty()) {
                        tr.magnetLink = withTrackers("magnet:?xt=urn:btih:" + tr.infoHash + "&dn=" + Uri.encode(tr.name), tr.name);
                    }
                    tr.seeders = o.optInt("seeders");
                    tr.leechers = o.optInt("peers");
                    long bytes = o.optLong("bytes");
                    tr.size = bytes > 0 ? android.text.format.Formatter.formatFileSize(App.app, bytes) : "";
                    tr.releaseGroup = o.optString("tracker", "Knaben");
                    tr.resolution = parseQuality(tr.name);
                    if (!tr.name.isEmpty() && (!tr.magnetLink.isEmpty() || !tr.infoHash.isEmpty())) out.add(tr);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return out;
    }

    private static String parseQuality(String raw) {
        String low = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        if (low.contains("2160p") || low.contains("4k") || low.contains("uhd")) return "4K UHD";
        if (low.contains("1080p") || low.contains("fhd")) return "1080p FHD";
        if (low.contains("720p")) return "720p HD";
        if (low.contains("480p") || low.contains("dvdrip")) return "480p SD";
        if (low.contains("360p")) return "360p SD";
        if (low.contains("hdrip") || low.contains("web-dl") || low.contains("webdl") || low.contains("webrip") || low.contains("bluray") || low.contains("bdrip")) return "HD / WEB";
        if (low.contains("cam") || low.contains("tsrip") || low.contains("hdts") || low.contains("screener")) return "CAM / TS";
        return "HD P2P";
    }

    private static String parseCodec(String raw) {
        String low = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        String c = (low.contains("x265") || low.contains("hevc") || low.contains("h265")) ? "HEVC"
            : low.contains("av1") ? "AV1" : "H264";
        String cont = low.contains(".mp4") || low.contains("mp4") ? "MP4" : "MKV";
        return cont + " · " + c;
    }

    private static String parseSize(String raw) {
        if (raw == null) return "";
        java.util.regex.Matcher m = SIZE_PAT.matcher(raw);
        return m.find() ? m.group(1).replace(',', '.') + " " + m.group(2).toUpperCase(Locale.ROOT).replace("GIB", "GB").replace("MIB", "MB") : "";
    }

    private static int parseSeeders(String raw) {
        if (raw == null) return 0;
        java.util.regex.Matcher m = SEEDERS_PAT.matcher(raw);
        if (m.find()) try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) { }
        return 0;
    }

    /** Public Anime Torrent RSS search (Nyaa) used alongside Knaben & Seanime extensions so Search works fast out of the box. */
    static List<SeanimeExtensions.TorrentResult> searchPublicTorrents(String query) {
        List<SeanimeExtensions.TorrentResult> out = new ArrayList<>();
        try {
            String url = "https://nyaa.si/?page=rss&c=1_0&f=0&q=" + Uri.encode(query);
            String xml = StremioAddons.httpGet(url, 3000, 5000);
            javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            org.w3c.dom.Document doc = f.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            org.w3c.dom.NodeList nl = doc.getElementsByTagName("item");
            for (int i = 0; i < Math.min(25, nl.getLength()); i++) {
                org.w3c.dom.Element el = (org.w3c.dom.Element) nl.item(i);
                SeanimeExtensions.TorrentResult tr = new SeanimeExtensions.TorrentResult();
                tr.name = tagText(el, "title");
                tr.downloadUrl = tagText(el, "link");
                tr.infoHash = tagText(el, "infoHash").toLowerCase(Locale.ROOT);
                tr.size = tagText(el, "size");
                try { tr.seeders = Integer.parseInt(tagText(el, "seeders")); } catch (Exception ignored) { }
                try { tr.leechers = Integer.parseInt(tagText(el, "leechers")); } catch (Exception ignored) { }
                if (!tr.infoHash.isEmpty()) {
                    tr.magnetLink = withTrackers("magnet:?xt=urn:btih:" + tr.infoHash + "&dn=" + Uri.encode(tr.name), tr.name);
                } else if (tr.downloadUrl.startsWith("magnet:")) {
                    tr.magnetLink = withTrackers(tr.downloadUrl, tr.name);
                }
                if (!tr.name.isEmpty() && (!tr.magnetLink.isEmpty() || !tr.infoHash.isEmpty())) out.add(tr);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static String tagText(org.w3c.dom.Element parent, String localName) {
        org.w3c.dom.NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            org.w3c.dom.Node n = nl.item(i);
            if (n instanceof org.w3c.dom.Element) {
                String nm = n.getLocalName() != null ? n.getLocalName() : n.getNodeName();
                if (localName.equals(nm) || nm.endsWith(":" + localName)) {
                    return n.getTextContent() == null ? "" : n.getTextContent().trim();
                }
            }
        }
        return "";
    }

    static TextView pillBtn(Context c, String label, int bg, View.OnClickListener click) {
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextColor(Home.TEXT);
        b.setTextSize(12);
        b.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        b.setPadding(Home.dp(c, 12), Home.dp(c, 7), Home.dp(c, 12), Home.dp(c, 7));
        b.setBackground(Home.rounded(bg, Home.dp(c, 16)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(Home.dp(c, 6), Home.dp(c, 4), 0, Home.dp(c, 4));
        b.setLayoutParams(lp);
        b.setFocusable(true);
        b.setClickable(true);
        if (click != null) b.setOnClickListener(click);
        return b;
    }

    private static void copyClip(Context c, String label, String text) {
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }
}
