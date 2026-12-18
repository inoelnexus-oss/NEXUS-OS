package me.champdev.weblock;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Unified Search across:
 * 1) Movies, Series, Anime & Doramas catalogs (Cinemeta, Kitsu, MyDramaList, Stremio catalogs, TVMaze, Archive, Shikimori)
 * 2) Direct Streaming Providers (Seanime OnlineStream + Custom Sources + YouTube Sin Anuncios)
 * 3) Torrents & Magnets (Knaben, Nyaa, YTS, Torrents-CSV, Apibay, Seanime Torrent extensions, Stremio Torrent addons)
 * 4) Mangas & Manhwas (MangaDex, WeebCentral, MangaRead, Seanime Manga)
 * 5) Watch History, IPTV Channels, and Sites
 */
public class SearchActivity extends Home {
    static final int MAX_SITES = 120, DEBOUNCE = 400;
    static final ExecutorService lane = Executors.newFixedThreadPool(10);

    private static final class TorrentHit {
        SeanimeExtensions.Extension ext;
        SeanimeExtensions.TorrentResult torrent;
        StremioAddons.StreamItem stremio;
        String title, meta, magnet, infoHash;
        int seeders;
    }

    private static final class StreamHit {
        SeanimeExtensions.Extension ext;
        SeanimeExtensions.OnlineResult online;
        Catalog.Title customTitle;
        YouTubeEngine.VideoItem ytVideo;
        String title, sub, badge;
    }

    EditText box;
    LinearLayout results;
    String query = "";
    boolean keyboardShown;
    boolean searchCanceled;
    final Runnable render = this::showResults;
    final Runnable fetchAll = this::searchAllRemote;
    final AtomicInteger searchGen = new AtomicInteger(0);

    private static final class RepoAddonHit {
        String name, sub, badge, url, extId, platform;
        boolean enabled;
    }

    List<Catalog.Title> titles = new ArrayList<>();
    List<TorrentHit> torrentHits = new ArrayList<>();
    List<StreamHit> streamHits = new ArrayList<>();
    List<MangaManager.MangaEntry> mangaHits = new ArrayList<>();
    List<RepoAddonHit> addonHits = new ArrayList<>();
    String titlesFor = "", extraFor = "", mangaFor = "";
    boolean titlesFailed, titlesLoading, extraLoading, mangaLoading;

    @Override boolean tabs() { return false; }

    @Override boolean kindBadges() { return true; }

    @Override protected void onCreate(Bundle savedInstanceState) {
        String initQ = getIntent() != null ? getIntent().getStringExtra("q") : null;
        if (initQ != null && !initQ.trim().isEmpty()) {
            query = initQ.trim();
        }
        super.onCreate(savedInstanceState);
        if (query.length() >= 2) {
            App.main.post(this::searchAllRemote);
        }
    }

    @Override protected void onDestroy() {
        searchGen.incrementAndGet();
        App.main.removeCallbacks(render);
        App.main.removeCallbacks(fetchAll);
        super.onDestroy();
    }

    @Override void build() {
        col.removeAllViews();
        firstCard = null;
        box = WebActivity.field(this, App.t(R.string.search_hint), InputType.TYPE_CLASS_TEXT);
        box.setSingleLine(true);
        box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        box.setTextColor(TEXT);
        box.setHintTextColor(MUTED);
        box.setTextSize(sp(20, 17));
        box.setBackground(null);
        box.setPadding(u(16, 12), u(12, 10), dp(4), u(12, 10));
        iconize(box, R.drawable.ic_search, MUTED);
        box.setTextColor(TEXT);
        box.setText(query);
        box.setSelection(query.length());
        box.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) {
                String next = e.toString();
                if (next.equals(query)) return;
                query = next;
                App.main.removeCallbacks(render);
                App.main.removeCallbacks(fetchAll);
                if (query.trim().length() < 2) {
                    resetRemoteState();
                    showResults();
                    return;
                }
                App.main.postDelayed(render, 180);
                App.main.postDelayed(fetchAll, DEBOUNCE);
            }
        });
        box.setOnEditorActionListener((v, action, ev) -> {
            App.main.removeCallbacks(render);
            App.main.removeCallbacks(fetchAll);
            showResults();
            searchAllRemote();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(box.getWindowToken(), 0);
            if (firstCard != null) firstCard.requestFocus();
            return true;
        });

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(roundedCard(CARD, BORDER, dp(14)));
        bar.setPadding(0, 0, dp(6), 0);
        bar.addView(box, new LinearLayout.LayoutParams(0, -2, 1));

        ImageView clearBtn = iconButton(R.drawable.ic_p_close, App.t(R.string.home_clear), v -> {
            box.setText("");
            query = "";
            resetRemoteState();
            showResults();
        });
        clearBtn.setAlpha(0.75f);
        bar.addView(clearBtn);

        ImageView mic = iconButton(R.drawable.ic_mic, App.t(R.string.search_voice), v -> listen(said -> {
            box.setText(said);
            box.setSelection(box.getText().length());
            App.main.removeCallbacks(render);
            App.main.removeCallbacks(fetchAll);
            showResults();
            searchAllRemote();
        }));
        mic.setColorFilter(ACCENT_LIGHT);
        mic.setBackground(rounded(CARD_HI, dp(20)));
        ((LinearLayout.LayoutParams) mic.getLayoutParams()).setMargins(dp(4), 0, 0, 0);
        bar.addView(mic);
        col.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        col.addView(results, new LinearLayout.LayoutParams(-1, -2));
        showResults();

        if (!keyboardShown && query.isEmpty()) {
            keyboardShown = true;
            box.requestFocus();
            if (!App.tv) getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
    }

    private void resetRemoteState() {
        searchGen.incrementAndGet();
        searchCanceled = false;
        titles = new ArrayList<>();
        torrentHits = new ArrayList<>();
        streamHits = new ArrayList<>();
        mangaHits = new ArrayList<>();
        addonHits = new ArrayList<>();
        titlesFor = "";
        extraFor = "";
        mangaFor = "";
        titlesFailed = false;
        titlesLoading = false;
        extraLoading = false;
        mangaLoading = false;
    }

    void cancelActiveSearch() {
        searchGen.incrementAndGet();
        App.main.removeCallbacks(render);
        App.main.removeCallbacks(fetchAll);
        titlesLoading = false;
        extraLoading = false;
        mangaLoading = false;
        searchCanceled = true;
        showResults();
    }

    void showResults() {
        if (results == null) return;
        results.removeAllViews();
        firstCard = null;
        String q = query.trim();
        String[] words = q.toLowerCase(Locale.ROOT).split("\\s+");
        if (q.isEmpty()) {
            TextView tip = text(App.t(R.string.search_try), sp(14, 13), MUTED, false);
            tip.setPadding(dp(4), dp(16), 0, 0);
            results.addView(tip);
            return;
        }

        boolean kid = Profiles.isKidActive();
        if (kid && !Profiles.isSafeQuery(q)) {
            TextView tip = text("🔒 Modo Infantil activo: esta búsqueda está restringida para este perfil.", sp(14, 13), AMBER, true);
            tip.setPadding(dp(4), dp(16), 0, 0);
            results.addView(tip);
            return;
        }

        List<History.Entry> seen = new ArrayList<>();
        for (History.Entry e : History.list()) {
            if (kid && !Profiles.isSafeQuery(e.title + " " + e.site)) continue;
            if (matches(e.title + " " + e.site + " " + e.episode, words)) seen.add(e);
        }

        List<Sites.Site> found = new ArrayList<>();
        for (Sites.Site s : Sites.all()) {
            if (kid && !Profiles.isSafeQuery(s.name + " " + s.tags + " " + s.group)) continue;
            String hay = s.name + " " + s.tags + " " + s.group + " " + Uri.parse(s.url).getHost();
            if (matches(hay, words)) found.add(s);
        }
        final String first = words[0];
        found.sort((a, b) -> Integer.compare(rank(a, first), rank(b, first)));

        boolean haveTitles = titlesFor.equals(q) && !titles.isEmpty();
        boolean pendingTitles = q.length() >= 2 && (titlesLoading || (!titlesFor.equals(q) && !titlesFailed));
        boolean failed = titlesFor.equals(q) && titlesFailed && titles.isEmpty();

        boolean haveStreams = (extraFor.equals(q) || extraLoading) && !streamHits.isEmpty();
        boolean haveTorrents = (extraFor.equals(q) || extraLoading) && !torrentHits.isEmpty();
        boolean pendingExtra = q.length() >= 2 && extraLoading;

        boolean haveMangas = (mangaFor.equals(q) || mangaLoading) && !mangaHits.isEmpty();
        boolean isAnyLoading = titlesLoading || extraLoading || mangaLoading;
        String userLang = NexusVipEntitlements.detectedUserLanguageCode().toUpperCase(Locale.ROOT);

        if (isAnyLoading) {
            LinearLayout activeBar = new LinearLayout(this);
            activeBar.setGravity(Gravity.CENTER_VERTICAL);
            activeBar.setPadding(dp(10), dp(8), dp(10), dp(8));
            activeBar.setBackground(roundedCard(CARD_HI, 0x4438BDF8, dp(12)));
            LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(-1, -2);
            ablp.topMargin = dp(8);
            ablp.bottomMargin = dp(4);
            activeBar.setLayoutParams(ablp);
            ImageView mascot = new ImageView(this);
            mascot.setImageResource(R.drawable.mascot_inoel_loading);
            mascot.setScaleType(ImageView.ScaleType.FIT_CENTER);
            mascot.setContentDescription("Inoel Nexus");
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(34), dp(34));
            mlp.rightMargin = dp(8);
            activeBar.addView(mascot, mlp);
            android.widget.ProgressBar sp = new android.widget.ProgressBar(this);
            sp.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT_LIGHT));
            activeBar.addView(sp, new LinearLayout.LayoutParams(dp(18), dp(18)));
            TextView stMsg = text("🌐 Idioma " + userLang + " · Buscando torrents, catálogo, mangas y canales…", 12f, TEXT, true);
            stMsg.setPadding(dp(8), 0, dp(8), 0);
            activeBar.addView(stMsg, new LinearLayout.LayoutParams(0, -2, 1));
            TextView cancelBtn = AddonPlayHelper.pillBtn(this, "✕ Cancelar", 0xFFDC2626, v -> cancelActiveSearch());
            cancelBtn.setTag("cancel_auto_search");
            focusable(cancelBtn, dp(14));
            activeBar.addView(cancelBtn);
            results.addView(activeBar);
        } else if (searchCanceled) {
            LinearLayout canceledBar = new LinearLayout(this);
            canceledBar.setGravity(Gravity.CENTER_VERTICAL);
            canceledBar.setPadding(dp(12), dp(8), dp(10), dp(8));
            canceledBar.setBackground(roundedCard(CARD, BORDER, dp(12)));
            LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(-1, -2);
            cblp.topMargin = dp(8);
            cblp.bottomMargin = dp(4);
            canceledBar.setLayoutParams(cblp);
            canceledBar.addView(text("⏹ Búsqueda automática cancelada (resultados parciales conservados).", 12f, MUTED, false),
                new LinearLayout.LayoutParams(0, -2, 1));
            TextView retryAll = AddonPlayHelper.pillBtn(this, "↻ Reintentar", ACCENT, v -> searchAllRemote());
            focusable(retryAll, dp(14));
            canceledBar.addView(retryAll);
            results.addView(canceledBar);
        }

        // 1) Movies, Series, Anime, Doramas Catalogs
        if (haveTitles) {
            for (boolean series : new boolean[]{false, true}) {
                List<Catalog.Title> kind = new ArrayList<>();
                for (Catalog.Title t : titles) if (t.series() == series && Profiles.isTitleAllowedForCurrent(t)) kind.add(t);
                if (kind.isEmpty()) continue;
                results.addView(heading(App.t(series ? R.string.search_series_n : R.string.search_movies_n, kind.size())));
                LinearLayout row = row(results);
                for (Catalog.Title t : kind) row.addView(posterCard(t, posterW()));
            }
            if (pendingTitles) results.addView(searching(App.t(R.string.search_searching)));
        } else if (pendingTitles) {
            results.addView(heading(App.t(R.string.search_movies_series)));
            results.addView(searching(App.t(R.string.search_searching)));
        } else if (failed) {
            results.addView(heading(App.t(R.string.search_movies_series)));
            LinearLayout failRow = new LinearLayout(this);
            failRow.setGravity(Gravity.CENTER_VERTICAL);
            failRow.setPadding(dp(10), dp(8), dp(10), dp(8));
            failRow.setBackground(roundedCard(CARD, BORDER, dp(14)));
            ImageView errMascot = new ImageView(this);
            errMascot.setImageResource(R.drawable.mascot_inoel_error);
            errMascot.setScaleType(ImageView.ScaleType.FIT_CENTER);
            errMascot.setContentDescription("Inoel Nexus");
            LinearLayout.LayoutParams emlp = new LinearLayout.LayoutParams(dp(36), dp(36));
            emlp.rightMargin = dp(8);
            failRow.addView(errMascot, emlp);
            failRow.addView(note(App.t(R.string.search_catalog_failed)), new LinearLayout.LayoutParams(0, -2, 1));
            TextView retryBtn = AddonPlayHelper.pillBtn(this, "↻ " + App.t(R.string.torrent_retry), ACCENT, v -> {
                titlesFor = "";
                titlesFailed = false;
                searchAllRemote();
            });
            focusable(retryBtn, dp(16));
            failRow.addView(retryBtn);
            results.addView(failRow);
        }

        // 2) Direct Streaming Online & YouTube Sin Anuncios
        if (haveStreams) {
            List<StreamHit> safeStreams = new ArrayList<>();
            for (StreamHit sh : streamHits) if (!kid || Profiles.isSafeQuery(sh.title + " " + sh.sub)) safeStreams.add(sh);
            if (!safeStreams.isEmpty()) {
                results.addView(heading(App.t(R.string.search_streaming_n, safeStreams.size())));
                LinearLayout row = row(results);
                for (StreamHit sh : safeStreams) row.addView(streamCard(sh));
            }
        }

        // 3) Torrents & Magnet results (Stremio, Seanime, Knaben, Nyaa, YTS, Torrents-CSV, Apibay)
        if (haveTorrents) {
            List<TorrentHit> safeTor = new ArrayList<>();
            for (TorrentHit th : torrentHits) if (!kid || Profiles.isSafeQuery(th.title + " " + th.meta)) safeTor.add(th);
            if (!safeTor.isEmpty()) {
                results.addView(heading(App.t(R.string.search_torrents_n, safeTor.size())));
                LinearLayout row = row(results);
                for (TorrentHit th : safeTor) row.addView(torrentCard(th));
            }
        }

        if (pendingExtra && (!haveStreams || !haveTorrents)) {
            results.addView(searching(App.t(R.string.search_searching_more)));
        }

        // 4) Mangas & Manhwas
        if (haveMangas) {
            List<MangaManager.MangaEntry> safeMangas = new ArrayList<>();
            for (MangaManager.MangaEntry m : mangaHits) if (!kid || Profiles.isSafeQuery(m.title)) safeMangas.add(m);
            if (!safeMangas.isEmpty()) {
                results.addView(heading("Mangas y Manhwas (" + safeMangas.size() + ")"));
                LinearLayout row = row(results);
                for (MangaManager.MangaEntry m : safeMangas) row.addView(mangaCoverCard(m, m.sourceName, posterW()));
            }
        }

        // 5) Addons JavaScript, Stremio, Seanime & Repos Kodi/CloudStream
        if (!addonHits.isEmpty()) {
            results.addView(heading("Addons JS, Stremio, Seanime y Repos Kodi (" + addonHits.size() + ")"));
            LinearLayout row = row(results);
            for (RepoAddonHit ah : addonHits) row.addView(addonRepoCard(ah, q));
        }

        List<Iptv.Channel> chans = new ArrayList<>();
        for (Iptv.Channel c : Iptv.list("all", "")) {
            String hay = (c.name + " " + c.group + " " + c.source).toLowerCase(Locale.ROOT);
            boolean all = true;
            for (String w : words) if (!w.isEmpty() && !hay.contains(w)) { all = false; break; }
            if (all) chans.add(c);
        }

        if (seen.isEmpty() && found.isEmpty() && chans.isEmpty() && addonHits.isEmpty()
            && !haveTitles && !pendingTitles && !failed
            && !haveStreams && !haveTorrents && !pendingExtra && !haveMangas) {
            LinearLayout noneCard = Home.inoelMascotCard(this, R.drawable.mascot_inoel_error, App.t(R.string.search_nothing, q), ACCENT_LIGHT, false, false);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
            nlp.topMargin = dp(12);
            noneCard.setLayoutParams(nlp);
            results.addView(noneCard);
            return;
        }

        if (!seen.isEmpty()) {
            results.addView(heading(App.t(R.string.search_you_watched)));
            LinearLayout row = row(results);
            for (History.Entry e : seen) row.addView(historyCard(e));
        }
        if (!chans.isEmpty()) {
            results.addView(heading(App.t(R.string.search_channels_n, chans.size())));
            int cols = App.tv ? 8 : 3;
            LinearLayout row = row(results);
            for (Iptv.Channel c : chans.subList(0, Math.min(14, chans.size()))) row.addView(channelCard(c, cols, "search"));
            if (chans.size() > 14) {
                TextView more = text(App.t(R.string.search_all_n, chans.size()), sp(17, 15), TEXT, true);
                more.setGravity(Gravity.CENTER);
                more.setLayoutParams(cardParams(squareDp(cols), squareDp(cols)));
                more.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
                focusable(more, dp(16));
                more.setOnClickListener(v -> startActivity(new Intent(this, IptvActivity.class).putExtra("type", "all").putExtra("key", "")
                    .putExtra("title", App.t(R.string.search_channels_for, q)).putExtra("q", q)));
                row.addView(more);
            }
        }
        if (!found.isEmpty()) {
            boolean cut = found.size() > MAX_SITES;
            results.addView(heading(cut ? App.t(R.string.search_sites_cut, found.size(), MAX_SITES) : App.t(R.string.search_sites_n, found.size())));
            Grid grid = new Grid(results);
            for (Sites.Site s : cut ? found.subList(0, MAX_SITES) : found) grid.add(s);
        }
    }

    View torrentCard(TorrentHit th) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setLayoutParams(cardParams(dp(235), dp(104)));
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(roundedCard(CARD, BORDER, dp(14)));
        focusable(card, dp(14));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = text("MAGNET", 10, 0xFFFFFFFF, true);
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        badge.setBackground(rounded(AMBER, dp(6)));
        top.addView(badge);
        TextView meta = text("  " + th.meta, sp(11, 10), ACCENT_LIGHT, true);
        meta.setSingleLine();
        meta.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(top);

        TextView name = text(th.title, sp(13, 12.5f), TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, dp(6), 0, 0);
        card.addView(name);

        if (firstCard == null) firstCard = card;
        card.setOnClickListener(v -> {
            if (th.stremio != null) {
                AddonPlayHelper.openStremioStream(this, null, 1, 0, th.stremio);
            } else if (th.ext != null && (th.magnet == null || th.magnet.isEmpty())) {
                Toast.makeText(this, "Resolviendo magnet…", Toast.LENGTH_SHORT).show();
                App.io.execute(() -> {
                    String mag = SeanimeExtensions.resolveTorrentMagnet(th.ext, th.torrent);
                    runOnUiThread(() -> AddonPlayHelper.showMagnetActions(this, th.title, mag, th.infoHash));
                });
            } else {
                AddonPlayHelper.showMagnetActions(this, th.title, th.magnet, th.infoHash);
            }
        });
        return card;
    }

    View streamCard(StreamHit sh) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setLayoutParams(cardParams(dp(220), dp(98)));
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(roundedCard(CARD, BORDER, dp(14)));
        focusable(card, dp(14));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = text(sh.badge, 10, 0xFFFFFFFF, true);
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        badge.setBackground(rounded(sh.ytVideo != null ? 0xFFFF2D55 : GREEN, dp(6)));
        top.addView(badge);
        TextView sub = text("  " + sh.sub, sp(11, 10), MUTED, false);
        sub.setSingleLine();
        sub.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(sub, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(top);

        TextView name = text(sh.title, sp(14, 13), TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, dp(6), 0, 0);
        card.addView(name);

        if (firstCard == null) firstCard = card;
        card.setOnClickListener(v -> {
            if (sh.ytVideo != null) {
                playYouTubeSearchHit(sh.ytVideo);
            } else if (sh.online != null && sh.ext != null) {
                AddonPlayHelper.openSeanimeOnlineResult(this, sh.ext, sh.online, null, 1, 0);
            } else if (sh.customTitle != null) {
                openTitle(sh.customTitle);
            }
        });
        return card;
    }

    View addonRepoCard(RepoAddonHit ah, String q) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setLayoutParams(cardParams(dp(230), dp(100)));
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(roundedCard(CARD, BORDER, dp(14)));
        focusable(card, dp(14));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = text(ah.badge, 10, 0xFFFFFFFF, true);
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        badge.setBackground(rounded(0xFF0EA5E9, dp(6)));
        top.addView(badge);
        TextView sub = text("  " + ah.platform, sp(11, 10), ACCENT_LIGHT, true);
        sub.setSingleLine();
        sub.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(sub, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(top);

        TextView name = text(ah.name, sp(13.5f, 12.5f), TEXT, true);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, dp(5), 0, 0);
        card.addView(name);

        TextView desc = text(ah.sub, 11f, MUTED, false);
        desc.setMaxLines(1);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        desc.setPadding(0, dp(2), 0, 0);
        card.addView(desc);

        card.setOnClickListener(v -> {
            if (ah.url != null && !ah.url.isEmpty() && !ah.url.startsWith("repo:") && (AddonRepos.PLAT_KODI.equals(ah.platform) || AddonRepos.PLAT_CLOUDSTREAM.equals(ah.platform))) {
                String searchWeb = "https://duckduckgo.com/?q=" + Uri.encode(q + " " + ah.name + " watch");
                startActivity(WebActivity.open(this, ah.name, searchWeb, searchWeb));
            } else {
                openAddons();
            }
        });
        return card;
    }

    private void playYouTubeSearchHit(YouTubeEngine.VideoItem v) {
        Toast.makeText(this, "Abriendo video sin anuncios…", Toast.LENGTH_SHORT).show();
        App.io.execute(() -> {
            YouTubeEngine.PlaybackBundle b = YouTubeEngine.resolvePlayback(v.videoId);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (b.bestPlayUrl.isEmpty()) {
                    startActivity(WebActivity.open(this, "YouTube",
                        "https://m.youtube.com/watch?v=" + v.videoId,
                        "https://m.youtube.com/watch?v=" + v.videoId));
                    return;
                }
                Intent in = new Intent(this, PlayerActivity.class);
                in.putExtra("url", b.bestPlayUrl);
                in.putExtra("mime", b.bestPlayMime);
                if (!b.bestPlayAudioUrl.isEmpty()) in.putExtra("ytAudioUrl", b.bestPlayAudioUrl);
                in.putExtra("ytId", v.videoId);
                in.putExtra("ytLive", v.isLive || b.isLive);
                in.putExtra("title", !b.title.isEmpty() ? b.title : v.title);
                in.putExtra("pageTitle", !b.title.isEmpty() ? b.title : v.title);
                in.putExtra("site", "YouTube");
                in.putExtra("siteUrl", "https://www.youtube.com");
                in.putExtra("pageUrl", "https://www.youtube.com/watch?v=" + v.videoId);
                in.putExtra("image", !b.thumbnail.isEmpty() ? b.thumbnail : v.bestThumb());
                in.putExtra("headers", "{}");
                ArrayList<String> subs = new ArrayList<>();
                for (YouTubeEngine.SubTrack st : b.subtitles) if (!st.url.isEmpty()) subs.add(st.url);
                in.putStringArrayListExtra("subs", subs);
                startActivity(in);
            });
        });
    }

    void searchAllRemote() {
        final String q = query.trim();
        if (q.length() < 2) return;
        if (Profiles.isKidActive() && !Profiles.isSafeQuery(q)) {
            resetRemoteState();
            showResults();
            return;
        }
        App.recordInteraction();
        final int gen = searchGen.incrementAndGet();
        searchCanceled = false;
        titles = new ArrayList<>();
        torrentHits = new ArrayList<>();
        streamHits = new ArrayList<>();
        mangaHits = new ArrayList<>();
        addonHits = collectMatchingAddonsAndRepos(q);
        titlesFor = q;
        extraFor = q;
        mangaFor = q;
        titlesFailed = false;
        titlesLoading = true;
        extraLoading = true;
        mangaLoading = true;
        showResults();

        searchTitles(q, gen);
        searchTorrentsAndStreaming(q, gen);
        searchMangas(q, gen);
    }

    private List<RepoAddonHit> collectMatchingAddonsAndRepos(String q) {
        List<RepoAddonHit> out = new ArrayList<>();
        String[] words = q.toLowerCase(Locale.ROOT).split("\\s+");
        // 1) Seanime & JavaScript / Nuvio Extensions
        for (SeanimeExtensions.Extension ext : SeanimeExtensions.list()) {
            String hay = ext.name + " " + ext.id + " " + ext.lang + " " + ext.typeLabel();
            if (matches(hay, words)) {
                RepoAddonHit hit = new RepoAddonHit();
                hit.name = ext.name;
                hit.platform = ext.typeLabel();
                hit.badge = ext.id.startsWith("nuvio-") ? "JS ADDON" : "SEANIME";
                hit.sub = (ext.enabled ? "Activo" : "Pausado") + " · Idioma: " + ext.lang.toUpperCase(Locale.ROOT);
                hit.extId = ext.id;
                hit.enabled = ext.enabled;
                out.add(hit);
            }
        }
        // 2) Stremio Addons
        for (StremioAddons.Addon ad : StremioAddons.list()) {
            if (matches(ad.name + " " + ad.id + " " + ad.description, words)) {
                RepoAddonHit hit = new RepoAddonHit();
                hit.name = ad.name;
                hit.platform = "Stremio";
                hit.badge = "STREMIO";
                hit.sub = (ad.enabled ? "Activo" : "Pausado") + " · " + ad.manifestUrl;
                hit.url = ad.manifestUrl;
                hit.enabled = ad.enabled;
                out.add(hit);
            }
        }
        // 3) Kodi / CloudStream / Repo providers (always include matching bookmarks, plus top Kodi/CloudStream search bridges)
        List<AddonRepos.PlatformItem> kodiAndRepos = AddonRepos.savedExternalBookmarks();
        for (AddonRepos.PlatformItem item : kodiAndRepos) {
            boolean directMatch = matches(item.name + " " + item.repoName + " " + item.platform, words);
            boolean isKodiOrCs = AddonRepos.PLAT_KODI.equals(item.platform) || AddonRepos.PLAT_CLOUDSTREAM.equals(item.platform);
            if (directMatch || (isKodiOrCs && out.size() < 16)) {
                RepoAddonHit hit = new RepoAddonHit();
                hit.name = item.name;
                hit.platform = item.platform;
                hit.badge = AddonRepos.PLAT_KODI.equals(item.platform) ? "KODI" : "REPO";
                hit.sub = item.repoName + " · Buscar \"" + q + "\"";
                hit.url = item.sourceUrl;
                out.add(hit);
            }
        }
        // 4) Installed Addon Repositories
        for (AddonRepos.RepoEntry repo : AddonRepos.all()) {
            if (matches(repo.name + " " + repo.platform + " " + repo.url, words)) {
                RepoAddonHit hit = new RepoAddonHit();
                hit.name = repo.name;
                hit.platform = repo.platform;
                hit.badge = "REPOSITORIO";
                hit.sub = repo.url;
                hit.url = "repo:" + repo.url;
                out.add(hit);
            }
        }
        return out.size() > 24 ? new ArrayList<>(out.subList(0, 24)) : out;
    }

    void searchTitles(final String q, final int gen) {
        final String cacheKey = "search_titles:" + q.toLowerCase(Locale.ROOT);
        final String extra = "search=" + Uri.encode(q);
        final List<Catalog.Title> shared = Collections.synchronizedList(new ArrayList<>());
        final Set<String> seenIds = Collections.synchronizedSet(new HashSet<>());
        final String[] words = q.toLowerCase(Locale.ROOT).split("\\s+");

        List<Catalog.Title> cachedTitles = OfflineCache.loadTitleList(cacheKey);
        if (!cachedTitles.isEmpty()) {
            for (Catalog.Title ct : cachedTitles) if (seenIds.add(ct.id)) shared.add(ct);
            titles = new ArrayList<>(cachedTitles);
            titlesFor = q;
            showResults();
        }

        List<CompletableFuture<List<Catalog.Title>>> tasks = new ArrayList<>();
        tasks.add(CompletableFuture.supplyAsync(() -> Catalog.list("movie", extra), lane));
        tasks.add(CompletableFuture.supplyAsync(() -> Catalog.list("series", extra), lane));
        tasks.add(CompletableFuture.supplyAsync(() -> Catalog.searchKitsuTitles(q), lane));
        tasks.add(CompletableFuture.supplyAsync(() -> StremioAddons.searchCatalogs(q), lane));
        tasks.add(CompletableFuture.supplyAsync(() -> Doramas.searchAll(q, "all"), lane));
        tasks.add(CompletableFuture.supplyAsync(() -> ApiDeposuProviders.searchArchive(q, 10), lane));
        tasks.add(CompletableFuture.supplyAsync(() -> ApiDeposuProviders.searchTvMaze(q), lane));
        tasks.add(CompletableFuture.supplyAsync(() -> ApiDeposuProviders.searchShikimori(q), lane));

        final AtomicInteger done = new AtomicInteger(0);
        final int total = tasks.size();
        final AtomicBoolean finished = new AtomicBoolean(false);

        Runnable publish = () -> runOnUiThread(() -> {
            if (gen != searchGen.get() || !q.equals(query.trim())) return;
            List<Catalog.Title> snap;
            synchronized (shared) { snap = new ArrayList<>(shared); }
            snap.sort(java.util.Comparator.<Catalog.Title, Boolean>comparing(t -> !matches(t.name, words))
                .thenComparing(t -> -Catalog.startYear(t.year)));
            if (!snap.isEmpty()) OfflineCache.saveTitleList(cacheKey, snap);
            titles = snap;
            titlesFor = q;
            boolean allDone = done.get() >= total || finished.get();
            titlesLoading = !allDone;
            titlesFailed = allDone && snap.isEmpty();
            showResults();
            if (!snap.isEmpty()) fetchStremioAddonTorrentsForTopTitles(snap, q, gen);
        });

        for (CompletableFuture<List<Catalog.Title>> f : tasks) {
            f.whenComplete((list, err) -> {
                boolean added = false;
                if (list != null && !list.isEmpty()) {
                    synchronized (shared) {
                        for (Catalog.Title t : list) {
                            if (t != null && !t.id.isEmpty() && Profiles.isTitleAllowedForCurrent(t) && seenIds.add(t.id)) {
                                shared.add(t);
                                added = true;
                            }
                        }
                    }
                }
                int c = done.incrementAndGet();
                if (added || c >= total) publish.run();
            });
        }

        CompletableFuture.supplyAsync(() -> Catalog.animeIds(q), lane).whenComplete((ids, err) -> {
            if (gen != searchGen.get() || ids == null || ids.isEmpty()) return;
            boolean tagged = false;
            synchronized (shared) {
                for (Catalog.Title t : shared) if (!t.anime && ids.contains(t.id)) { t.anime = true; tagged = true; }
            }
            if (tagged) publish.run();
        });

        App.main.postDelayed(() -> {
            if (gen == searchGen.get() && finished.compareAndSet(false, true) && done.get() < total) {
                publish.run();
            }
        }, 6500L);
    }

    private final Set<String> stremioQueriedFor = Collections.synchronizedSet(new HashSet<>());

    private void fetchStremioAddonTorrentsForTopTitles(List<Catalog.Title> snap, String q, int gen) {
        int picked = 0;
        for (Catalog.Title t : snap) {
            String imdb = t.imdbId();
            if (imdb.isEmpty() && !t.id.startsWith("kitsu:")) continue;
            String key = gen + ":" + (!imdb.isEmpty() ? imdb : t.id);
            if (!stremioQueriedFor.add(key)) continue;
            if (++picked > 2) break;
            final String useId = !imdb.isEmpty() ? imdb : t.id;
            final String useType = t.series() ? "series" : "movie";
            final String videoId = t.series() ? (useId + ":1:1") : useId;
            lane.execute(() -> {
                try {
                    List<StremioAddons.StreamItem> items = StremioAddons.fetchStreams(useType, videoId);
                    if (gen != searchGen.get() || items.isEmpty()) return;
                    List<TorrentHit> newTor = new ArrayList<>();
                    for (StremioAddons.StreamItem si : items) {
                        if (si.infoHash.isEmpty() && si.url.isEmpty()) continue;
                        if (!si.infoHash.isEmpty()) {
                            TorrentHit th = new TorrentHit();
                            th.stremio = si;
                            th.title = t.name + " · " + si.displayTitle();
                            th.infoHash = si.infoHash;
                            th.magnet = si.magnetUri(t.name);
                            th.seeders = 50;
                            th.meta = si.addonName;
                            newTor.add(th);
                        }
                    }
                    if (!newTor.isEmpty()) {
                        runOnUiThread(() -> {
                            if (gen != searchGen.get() || !q.equals(query.trim())) return;
                            Set<String> seen = new HashSet<>();
                            List<TorrentHit> merged = new ArrayList<>(torrentHits);
                            for (TorrentHit ex : merged) {
                                String k = !ex.infoHash.isEmpty() ? ex.infoHash.toLowerCase(Locale.ROOT) : ex.title;
                                seen.add(k);
                            }
                            for (TorrentHit nt : newTor) {
                                String k = nt.infoHash.toLowerCase(Locale.ROOT);
                                if (seen.add(k)) merged.add(nt);
                            }
                            torrentHits = merged;
                            showResults();
                        });
                    }
                } catch (Exception ignored) { }
            });
        }
    }

    private static List<SeanimeExtensions.Extension> prioritizeExtensions(List<SeanimeExtensions.Extension> list, int limit) {
        String userLang = NexusVipEntitlements.detectedUserLanguageCode();
        List<SeanimeExtensions.Extension> sorted = new ArrayList<>(list);
        sorted.sort((a, b) -> {
            int pa = a.id.startsWith("nexus-") ? 0 : (userLang.equalsIgnoreCase(a.lang) ? 1 : ("es".equalsIgnoreCase(a.lang) ? 2 : 3));
            int pb = b.id.startsWith("nexus-") ? 0 : (userLang.equalsIgnoreCase(b.lang) ? 1 : ("es".equalsIgnoreCase(b.lang) ? 2 : 3));
            return Integer.compare(pa, pb);
        });
        return sorted.size() > limit ? sorted.subList(0, limit) : sorted;
    }

    /** Searches prioritized Seanime OnlineStream / Custom / JS / Torrent extensions, YouTube Ad-Free, and P2P indexers. */
    void searchTorrentsAndStreaming(final String q, final int gen) {
        List<SeanimeExtensions.Extension> onlineExts = prioritizeExtensions(SeanimeExtensions.byType(SeanimeExtensions.TYPE_ONLINESTREAM), 16);
        List<SeanimeExtensions.Extension> customExts = prioritizeExtensions(SeanimeExtensions.byType(SeanimeExtensions.TYPE_CUSTOM), 10);
        List<SeanimeExtensions.Extension> torrentExts = prioritizeExtensions(SeanimeExtensions.byType(SeanimeExtensions.TYPE_TORRENT), 14);

        List<CompletableFuture<List<StreamHit>>> streamFuts = new ArrayList<>();
        for (SeanimeExtensions.Extension ext : onlineExts) {
            streamFuts.add(CompletableFuture.supplyAsync(() -> {
                List<StreamHit> out = new ArrayList<>();
                try {
                    for (SeanimeExtensions.OnlineResult r : SeanimeExtensions.searchOnline(ext, q, false, 0)) {
                        StreamHit h = new StreamHit();
                        h.ext = ext;
                        h.online = r;
                        h.title = r.title;
                        h.sub = ext.name + (r.subOrDub.isEmpty() ? "" : " · " + r.subOrDub.toUpperCase(Locale.ROOT));
                        h.badge = "▶ STREAM";
                        out.add(h);
                    }
                } catch (Exception ignored) { }
                return out;
            }, lane));
        }
        for (SeanimeExtensions.Extension ext : customExts) {
            streamFuts.add(CompletableFuture.supplyAsync(() -> {
                List<StreamHit> out = new ArrayList<>();
                try {
                    for (Catalog.Title t : SeanimeExtensions.listCustomSource(ext, false, q, 1)) {
                        StreamHit h = new StreamHit();
                        h.ext = ext;
                        h.customTitle = t;
                        h.title = t.name;
                        h.sub = ext.name + (t.year.isEmpty() ? "" : " · " + t.year);
                        h.badge = "CATÁLOGO";
                        out.add(h);
                    }
                } catch (Exception ignored) { }
                return out;
            }, lane));
        }
        // Ad-free YouTube videos for the searched query
        streamFuts.add(CompletableFuture.supplyAsync(() -> {
            List<StreamHit> out = new ArrayList<>();
            try {
                YouTubeEngine.FeedResult yt = YouTubeEngine.search(q, "all", "");
                for (int i = 0; i < Math.min(8, yt.videos.size()); i++) {
                    YouTubeEngine.VideoItem yv = yt.videos.get(i);
                    StreamHit h = new StreamHit();
                    h.ytVideo = yv;
                    h.title = yv.title;
                    h.sub = "YouTube · " + yv.channelName + (yv.durationText.isEmpty() ? "" : " · " + yv.durationText);
                    h.badge = "▶ YT";
                    out.add(h);
                }
            } catch (Exception ignored) { }
            return out;
        }, lane));

        List<CompletableFuture<List<TorrentHit>>> torFuts = new ArrayList<>();
        for (SeanimeExtensions.Extension ext : torrentExts) {
            torFuts.add(CompletableFuture.supplyAsync(() -> {
                List<TorrentHit> out = new ArrayList<>();
                try {
                    for (SeanimeExtensions.TorrentResult tr : SeanimeExtensions.searchTorrents(ext, q, -1, "")) {
                        TorrentHit th = new TorrentHit();
                        th.ext = ext;
                        th.torrent = tr;
                        th.title = tr.name;
                        th.magnet = tr.magnetLink;
                        th.infoHash = tr.infoHash;
                        th.seeders = tr.seeders;
                        th.meta = ext.name + (tr.resolution.isEmpty() ? "" : " · " + tr.resolution)
                            + (tr.size.isEmpty() ? "" : " · " + tr.size) + " · S:" + tr.seeders;
                        out.add(th);
                    }
                } catch (Exception ignored) { }
                return out;
            }, lane));
        }
        torFuts.add(CompletableFuture.supplyAsync(() -> {
            List<TorrentHit> out = new ArrayList<>();
            for (SeanimeExtensions.TorrentResult tr : AddonPlayHelper.searchKnabenTorrents(q)) {
                TorrentHit th = new TorrentHit();
                th.torrent = tr;
                th.title = tr.name;
                th.magnet = tr.magnetLink;
                th.infoHash = tr.infoHash;
                th.seeders = tr.seeders;
                String src = tr.releaseGroup.isEmpty() ? "Knaben" : tr.releaseGroup;
                th.meta = src + (tr.size.isEmpty() ? "" : " · " + tr.size) + " · S:" + tr.seeders;
                out.add(th);
            }
            return out;
        }, lane));
        torFuts.add(CompletableFuture.supplyAsync(() -> {
            List<TorrentHit> out = new ArrayList<>();
            for (SeanimeExtensions.TorrentResult tr : AddonPlayHelper.searchPublicTorrents(q)) {
                TorrentHit th = new TorrentHit();
                th.torrent = tr;
                th.title = tr.name;
                th.magnet = tr.magnetLink;
                th.infoHash = tr.infoHash;
                th.seeders = tr.seeders;
                th.meta = "Nyaa" + (tr.size.isEmpty() ? "" : " · " + tr.size) + " · S:" + tr.seeders;
                out.add(th);
            }
            return out;
        }, lane));
        torFuts.add(CompletableFuture.supplyAsync(() -> {
            List<TorrentHit> out = new ArrayList<>();
            for (AddonPlayHelper.TitleTorrent tt : AddonPlayHelper.searchYtsTorrents(q, q)) {
                SeanimeExtensions.TorrentResult tr = new SeanimeExtensions.TorrentResult();
                tr.name = tt.title; tr.magnetLink = tt.magnet; tr.infoHash = tt.infoHash;
                tr.size = tt.size; tr.seeders = tt.seeders; tr.resolution = tt.quality;
                TorrentHit th = new TorrentHit();
                th.torrent = tr; th.title = tt.title; th.magnet = tt.magnet;
                th.infoHash = tt.infoHash; th.seeders = tt.seeders;
                th.meta = "YTS · " + tt.quality + (tt.size.isEmpty() ? "" : " · " + tt.size) + " · S:" + tt.seeders;
                out.add(th);
            }
            return out;
        }, lane));
        torFuts.add(CompletableFuture.supplyAsync(() -> {
            List<TorrentHit> out = new ArrayList<>();
            for (AddonPlayHelper.TitleTorrent tt : AddonPlayHelper.searchTorrentsCsv(q)) {
                SeanimeExtensions.TorrentResult tr = new SeanimeExtensions.TorrentResult();
                tr.name = tt.title; tr.magnetLink = tt.magnet; tr.infoHash = tt.infoHash;
                tr.size = tt.size; tr.seeders = tt.seeders; tr.resolution = tt.quality;
                TorrentHit th = new TorrentHit();
                th.torrent = tr; th.title = tt.title; th.magnet = tt.magnet;
                th.infoHash = tt.infoHash; th.seeders = tt.seeders;
                th.meta = "Torrents-CSV · " + tt.quality + (tt.size.isEmpty() ? "" : " · " + tt.size) + " · S:" + tt.seeders;
                out.add(th);
            }
            for (AddonPlayHelper.TitleTorrent tt : AddonPlayHelper.searchApibayTorrents(q)) {
                SeanimeExtensions.TorrentResult tr = new SeanimeExtensions.TorrentResult();
                tr.name = tt.title; tr.magnetLink = tt.magnet; tr.infoHash = tt.infoHash;
                tr.size = tt.size; tr.seeders = tt.seeders; tr.resolution = tt.quality;
                TorrentHit th = new TorrentHit();
                th.torrent = tr; th.title = tt.title; th.magnet = tt.magnet;
                th.infoHash = tt.infoHash; th.seeders = tt.seeders;
                th.meta = "Apibay · " + tt.quality + (tt.size.isEmpty() ? "" : " · " + tt.size) + " · S:" + tt.seeders;
                out.add(th);
            }
            return out;
        }, lane));

        final Map<String, TorrentHit> dedup = Collections.synchronizedMap(new LinkedHashMap<>());
        final String torCacheKey = "q:" + q.toLowerCase(Locale.ROOT);
        for (AddonPlayHelper.TitleTorrent tt : OfflineCache.loadTorrents(torCacheKey)) {
            String k = !tt.infoHash.isEmpty() ? tt.infoHash.toLowerCase(Locale.ROOT) : tt.magnet;
            if (k.isEmpty()) continue;
            SeanimeExtensions.TorrentResult tr = new SeanimeExtensions.TorrentResult();
            tr.name = tt.title; tr.magnetLink = tt.magnet; tr.infoHash = tt.infoHash;
            tr.size = tt.size; tr.seeders = tt.seeders; tr.resolution = tt.quality;
            TorrentHit th = new TorrentHit();
            th.torrent = tr; th.title = tt.title; th.magnet = tt.magnet;
            th.infoHash = tt.infoHash; th.seeders = tt.seeders;
            th.meta = tt.source + " · " + tt.quality + (tt.size.isEmpty() ? "" : " · " + tt.size) + (tt.seeders > 0 ? " · S:" + tt.seeders : "");
            dedup.put(k, th);
        }
        if (!dedup.isEmpty()) {
            List<TorrentHit> pre = new ArrayList<>(dedup.values());
            pre.sort((a, b) -> Integer.compare(b.seeders, a.seeders));
            torrentHits = pre;
            showResults();
        }

        final List<StreamHit> sAll = Collections.synchronizedList(new ArrayList<>());
        final int totalTasks = torFuts.size() + streamFuts.size();
        final AtomicInteger done = new AtomicInteger(0);
        final AtomicBoolean finalized = new AtomicBoolean(false);

        Runnable flush = () -> runOnUiThread(() -> {
            if (gen != searchGen.get() || !q.equals(query.trim())) return;
            List<TorrentHit> tSnap;
            synchronized (dedup) { tSnap = new ArrayList<>(dedup.values()); }
            final String userLang = NexusVipEntitlements.detectedUserLanguageCode();
            tSnap.sort((a, b) -> {
                int la = NexusVipEntitlements.languageMatchScore(a.title + " " + a.meta, userLang);
                int lb = NexusVipEntitlements.languageMatchScore(b.title + " " + b.meta, userLang);
                int lc = Integer.compare(lb, la);
                return lc != 0 ? lc : Integer.compare(b.seeders, a.seeders);
            });
            if (tSnap.size() > 45) tSnap = new ArrayList<>(tSnap.subList(0, 45));
            boolean allDone = done.get() >= totalTasks || finalized.get();
            if (!tSnap.isEmpty() && allDone) {
                List<AddonPlayHelper.TitleTorrent> toSave = new ArrayList<>();
                for (TorrentHit th : tSnap) {
                    AddonPlayHelper.TitleTorrent tt = new AddonPlayHelper.TitleTorrent();
                    tt.title = th.title; tt.magnet = th.magnet; tt.infoHash = th.infoHash;
                    tt.seeders = th.seeders;
                    tt.source = th.ext != null ? th.ext.name : "P2P";
                    tt.quality = th.torrent != null && !th.torrent.resolution.isEmpty() ? th.torrent.resolution : "HD P2P";
                    tt.size = th.torrent != null ? th.torrent.size : "";
                    toSave.add(tt);
                }
                OfflineCache.saveTorrents(torCacheKey, toSave);
            }
            List<StreamHit> sSnap;
            synchronized (sAll) { sSnap = new ArrayList<>(sAll); }
            sSnap.sort((a, b) -> {
                int la = NexusVipEntitlements.languageMatchScore(a.title + " " + a.sub, userLang);
                int lb = NexusVipEntitlements.languageMatchScore(b.title + " " + b.sub, userLang);
                return Integer.compare(lb, la);
            });
            streamHits = sSnap;
            torrentHits = tSnap;
            extraFor = q;
            extraLoading = !allDone;
            showResults();
        });

        for (CompletableFuture<List<TorrentHit>> f : torFuts) {
            f.whenComplete((hits, err) -> {
                boolean added = false;
                if (hits != null && !hits.isEmpty()) {
                    synchronized (dedup) {
                        for (TorrentHit th : hits) {
                            String k = !th.infoHash.isEmpty() ? th.infoHash.toLowerCase(Locale.ROOT) : th.magnet;
                            if (k.isEmpty()) continue;
                            TorrentHit prev = dedup.get(k);
                            if (prev == null || th.seeders > prev.seeders) {
                                dedup.put(k, th);
                                added = true;
                            }
                        }
                    }
                }
                int count = done.incrementAndGet();
                if (added || count >= totalTasks) flush.run();
            });
        }

        for (CompletableFuture<List<StreamHit>> f : streamFuts) {
            f.whenComplete((hits, err) -> {
                boolean added = false;
                if (hits != null && !hits.isEmpty()) {
                    synchronized (sAll) { sAll.addAll(hits); added = true; }
                }
                int count = done.incrementAndGet();
                if (added || count >= totalTasks) flush.run();
            });
        }

        App.main.postDelayed(() -> {
            if (gen == searchGen.get() && finalized.compareAndSet(false, true) && done.get() < totalTasks) {
                flush.run();
            }
        }, 6000L);
    }

    private void searchMangas(final String q, final int gen) {
        lane.execute(() -> {
            List<MangaManager.MangaEntry> list = Collections.emptyList();
            try {
                list = MangaManager.searchAllProviders(q);
            } catch (Exception ignored) { }
            final List<MangaManager.MangaEntry> snap = list == null ? Collections.emptyList() : list;
            runOnUiThread(() -> {
                if (gen != searchGen.get() || !q.equals(query.trim())) return;
                mangaHits = snap;
                mangaFor = q;
                mangaLoading = false;
                showResults();
            });
        });
    }

    LinearLayout searching(String msg) {
        LinearLayout card = Home.inoelMascotCard(this, R.drawable.mascot_inoel_loading, msg, ACCENT, true, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(6);
        card.setLayoutParams(lp);
        return card;
    }

    static boolean matches(String text, String[] words) {
        String t = plain(text);
        for (String w : words) if (!w.isEmpty() && !t.contains(plain(w))) return false;
        return true;
    }

    static String plain(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    static int rank(Sites.Site s, String word) {
        String n = s.name.toLowerCase(Locale.ROOT);
        return (n.startsWith(word) ? 0 : n.contains(word) ? 2 : 4) + (s.pick ? 0 : 1);
    }
}
