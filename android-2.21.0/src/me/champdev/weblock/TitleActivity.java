package me.champdev.weblock;

import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One movie or series: poster, details, episodes by season, and Watch on the site you picked (its search box is filled in for you). */
public class TitleActivity extends Home {
    final Catalog.Title t = new Catalog.Title();
    static final int PAGE = 100;   // episode rows added at a time as the page is scrolled
    int season = 1, shownEps = PAGE;
    boolean refocus = true;   // TV: land on Watch when the screen first appears, not after every season click
    private FrameLayout inlineTrailerBox;
    private ExoPlayer trailerExo;
    private WebView trailerWeb;
    private String activeTrailerId = "";
    private boolean trailerMuted = false;
    private int trailerGen = 0;
    private boolean userToggledOriginal = false;

    @Override boolean tabs() { return false; }

    @Override protected void onCreate(Bundle state) {
        t.id = getIntent().getStringExtra("id");
        t.type = getIntent().getStringExtra("type");
        t.name = getIntent().getStringExtra("name");
        t.year = String.valueOf(getIntent().getStringExtra("year"));
        t.poster = String.valueOf(getIntent().getStringExtra("poster"));
        t.anime = getIntent().getBooleanExtra("anime", false);
        t.dorama = getIntent().getBooleanExtra("dorama", false) || (t.id != null && t.id.startsWith("mdl:"));
        t.adult = getIntent().getBooleanExtra("adult", false);
        if (getIntent().getStringExtra("genres") != null) t.genres = getIntent().getStringExtra("genres");
        if (getIntent().getStringExtra("tmdb") != null) t.tmdb = getIntent().getStringExtra("tmdb");
        if (getIntent().getStringExtra("altImdb") != null) t.altImdb = getIntent().getStringExtra("altImdb");
        if (getIntent().getStringExtra("mdlSlug") != null) t.mdlSlug = getIntent().getStringExtra("mdlSlug");
        if (getIntent().getStringExtra("addonUrl") != null) t.addonUrl = getIntent().getStringExtra("addonUrl");
        if (t.name == null) t.name = "";
        Catalog.fillCached(t);
        if (Profiles.isKidActive() && (!Profiles.isTitleAllowedForCurrent(t) || AdultSection.isHentaiTitle(t))) {
            toast("🚫 Contenido +18 bloqueado en perfiles infantiles.");
            finish();
            return;
        }
        if (t.series() && Catalog.seasons(t) > 0 && season > Catalog.seasons(t)) season = 1;
        super.onCreate(state);
        final String preSnap = t.overview.hashCode() + ":" + t.genres.hashCode() + ":" + t.episodes.size() + ":" + t.background + ":" + t.anime + ":" + t.cast;
        App.io.execute(() -> {
            Catalog.fill(t);
            OfflineCache.saveTitleMeta(t);
            final String postSnap = t.overview.hashCode() + ":" + t.genres.hashCode() + ":" + t.episodes.size() + ":" + t.background + ":" + t.anime + ":" + t.cast;
            if (preSnap.equals(postSnap)) return;
            // An animated title from the movie / TV catalog (or search, My list) that the anime databases know: show anime sites
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (t.series() && Catalog.seasons(t) > 0 && season > Catalog.seasons(t)) season = 1;
                torrentsKey = "";
                refocus = true;
                build();
            });
        });
    }

    @Override void build() {
        col.removeAllViews();
        firstCard = null;
        nextPage = null;

        LinearLayout hero = new LinearLayout(this);
        int w = App.tv ? 190 : 112;
        FrameLayout poster = new FrameLayout(this);
        poster.setBackground(rounded(colorFor(t.name), dp(12)));
        poster.setClipToOutline(true);
        TextView letter = text(t.name.isEmpty() ? "?" : t.name.substring(0, 1).toUpperCase(), 40, 0x55FFFFFF, true);
        letter.setGravity(Gravity.CENTER);
        poster.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.addView(img, new FrameLayout.LayoutParams(-1, -1));
        if (!t.poster.isEmpty() && !t.poster.equals("null")) loadImage(img, t.poster, letter);
        hero.addView(poster, new LinearLayout.LayoutParams(dp(w), dp(w * 3 / 2)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(u(24, 14), 0, 0, 0);
        TextView name = text(t.name, sp(30, 21), TEXT, true);
        name.setMaxLines(3);
        name.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(name);
        List<String> meta = new ArrayList<>();
        if (!t.year.isEmpty() && !t.year.equals("null")) meta.add(t.year);
        if (!t.runtime.isEmpty()) meta.add(t.runtime);
        if (!t.rating.isEmpty()) meta.add("★ " + t.rating);
        TextView line = text(String.join("  ·  ", meta), sp(15, 13), MUTED, false);
        line.setPadding(0, dp(6), 0, 0);
        info.addView(line);
        if (!t.genres.isEmpty()) {
            TextView genres = text(t.genres, sp(14, 12), MUTED, false);
            genres.setPadding(0, dp(3), 0, 0);
            info.addView(genres);
            autoTranslateTextView(genres, t.genres, false);
        }
        if (App.tv && !t.overview.isEmpty()) {
            info.addView(buildOverviewWithTranslate(t.overview, 15, 6, dp(12)));
        }
        hero.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        // The title's wide picture runs edge to edge behind the top of the page and fades into it
        FrameLayout top = new FrameLayout(this);
        String art = Catalog.backdrop(t);
        int lead = col.getPaddingTop() + (art.isEmpty() ? 0 : u(10, 10));   // room above the poster
        int tall = lead + dp(w * 3 / 2) + u(8, 6);   // the picture is as tall as the poster and its margins, no more
        if (!art.isEmpty()) {
            ImageView back = new ImageView(this);
            back.setScaleType(ImageView.ScaleType.CENTER_CROP);
            top.addView(back, new FrameLayout.LayoutParams(-1, tall));
            loadImage(back, art, null, 1280);
            int clear = BG & 0xFFFFFF;
            View fade = new View(this);
            fade.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{clear | 0x80000000, clear | 0xB3000000, BG}));
            top.addView(fade, new FrameLayout.LayoutParams(-1, tall));
        }
        hero.setPadding(side, lead, side, 0);
        top.addView(hero);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.setMargins(-side, -col.getPaddingTop(), -side, 0);
        col.addView(top, tl);

        if (!App.tv && !t.overview.isEmpty()) {
            col.addView(buildOverviewWithTranslate(t.overview, 13, Integer.MAX_VALUE, dp(6)));
        }
        // Who made it and who is in it, where it is from, awards, and for a series whether it still runs and how much there is
        List<String[]> facts = new ArrayList<>();
        if (!t.cast.isEmpty()) facts.add(new String[]{App.t(R.string.title_cast), t.cast});
        if (!t.director.isEmpty()) facts.add(new String[]{App.t(R.string.title_director), t.director});
        else if (!t.writer.isEmpty()) facts.add(new String[]{App.t(R.string.title_writer), t.writer});
        if (t.series() && !t.episodes.isEmpty()) {
            int n = Catalog.seasons(t);
            String size = App.t(n == 1 ? R.string.title_size_one : R.string.title_size, n, t.episodes.size());
            facts.add(new String[]{App.t(R.string.title_show), t.status.isEmpty() ? size : size + "  ·  " + t.status});
        }
        if (!t.country.isEmpty()) facts.add(new String[]{App.t(R.string.title_country), t.country});
        if (!t.awards.isEmpty()) facts.add(new String[]{App.t(R.string.title_awards), t.awards});
        if (!facts.isEmpty()) {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(0, u(12, 8), 0, 0);
            for (String[] f : facts) {
                android.text.SpannableStringBuilder fact = new android.text.SpannableStringBuilder(f[0] + "   ");
                fact.setSpan(new android.text.style.ForegroundColorSpan(MUTED), 0, f[0].length(), 0);
                fact.append(f[1]);
                TextView v = text("", sp(14, 12), TEXT, false);
                v.setText(fact);
                v.setMaxLines(2);
                v.setEllipsize(TextUtils.TruncateAt.END);
                v.setPadding(0, dp(2), 0, dp(2));
                box.addView(v);
            }
            info.addView(box);   // beside the poster, not a block of its own under it
        }

        LinearLayout buttons = new LinearLayout(this);
        buttons.setPadding(0, u(4, 2), 0, 0);
        Sites.Site site = chosen();
        TextView watch = chip(v -> watch(null));
        watch.setText(bare(site == null ? App.t(R.string.title_no_site) : App.t(R.string.title_watch_on, site.name)));
        watch.setTextColor(0xFFFFFFFF);
        icon(watch, R.drawable.ic_pb_play);
        watch.setBackground(rounded(ACCENT, dp(22)));
        focusable(watch, dp(22));
        TextView list = chip(null);
        boolean mine = Catalog.isMine(t.id);
        list.setText(bare(App.t(mine ? R.string.title_in_list : R.string.title_add_list)));
        list.setTextColor(mine ? 0xFFFFFFFF : TEXT);
        icon(list, R.drawable.ic_heart);
        list.setBackground(roundedCard(mine ? 0x33F43F5E : CARD_HI, mine ? 0xFFF43F5E : BORDER, dp(22)));
        focusable(list, dp(22));
        list.setOnClickListener(v -> { toast(App.t(Catalog.toggleMine(t) ? R.string.title_added : R.string.title_removed)); rebuild(); });
        buttons.addView(watch);
        int activeAddons = StremioAddons.activeCount() + SeanimeExtensions.activeCount();
        TextView addonsBtn = chip(v ->
            AddonPlayHelper.showStreamsForTitle(this, t, t.series() ? season : 0, t.series() ? Math.max(1, selectedTorrentEp()) : 0));
        addonsBtn.setText(activeAddons > 0 ? App.t(R.string.addons_streams_btn, activeAddons) : App.t(R.string.addons_streams_chip));
        addonsBtn.setTextColor(0xFFFFFFFF);
        icon(addonsBtn, R.drawable.ic_extension);
        addonsBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(22)));
        focusable(addonsBtn, dp(22));
        buttons.addView(addonsBtn);
        buttons.addView(list);
        if (t.trailer.matches("[\\w-]{6,20}")) {   // Ad-free native YouTube trailer playback with fallback
            TextView trailer = chip(v -> playTrailerAdFree(t.trailer));
            trailer.setText(App.t(R.string.title_trailer));
            icon(trailer, R.drawable.ic_movie);
            buttons.addView(trailer);
        }
        String curReaction = LocalTasteEngine.getUserReactionSync(this, t.id);
        boolean isLiked = LocalTasteEngine.EVENT_LIKE.equals(curReaction);
        boolean isDisliked = LocalTasteEngine.EVENT_DISLIKE.equals(curReaction);
        String tasteTagsCsv = (t.anime ? "animación," : "") + (t.dorama ? "dorama," : "") + (t.series() ? "serie" : "película");
        TextView likeChip = chip(v -> {
            LocalTasteEngine.recordInteractionAsync(this, t.id, LocalTasteEngine.EVENT_LIKE, t.name, t.genres, tasteTagsCsv, t.type);
            toast("👍 Guardado en tu Perfil de Gustos");
            rebuild();
        });
        likeChip.setText(isLiked ? "👍 Te gusta" : "👍 Me gusta");
        likeChip.setTextColor(isLiked ? 0xFFFFFFFF : TEXT);
        likeChip.setBackground(roundedCard(isLiked ? 0x4410B981 : CARD_HI, isLiked ? 0xFF10B981 : BORDER, dp(22)));
        focusable(likeChip, dp(22));
        buttons.addView(likeChip);
        TextView dislikeChip = chip(v -> {
            LocalTasteEngine.recordInteractionAsync(this, t.id, LocalTasteEngine.EVENT_DISLIKE, t.name, t.genres, tasteTagsCsv, t.type);
            toast("👎 Mostraremos menos títulos similares");
            rebuild();
        });
        dislikeChip.setText(isDisliked ? "👎 No te gusta" : "👎 No me gusta");
        dislikeChip.setTextColor(isDisliked ? 0xFFFFFFFF : TEXT);
        dislikeChip.setBackground(roundedCard(isDisliked ? 0x44EF4444 : CARD_HI, isDisliked ? 0xFFEF4444 : BORDER, dp(22)));
        focusable(dislikeChip, dp(22));
        buttons.addView(dislikeChip);
        android.widget.HorizontalScrollView scroller = new android.widget.HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        scroller.setClipChildren(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(-slack, 0, -slack, 0);
        scroller.setLayoutParams(slp);
        scroller.setPadding(slack, 0, slack, 0);
        buttons.setClipChildren(false);
        scroller.addView(buttons);
        col.addView(scroller);
        if (firstCard == null) firstCard = watch;

        // Inline mini-player slot positioned RIGHT BETWEEN "Ver en…/Addons…" and "Ver en:" heading
        inlineTrailerBox = new FrameLayout(this);
        inlineTrailerBox.setBackground(roundedCard(0xFF060B16, BORDER, dp(14)));
        inlineTrailerBox.setClipToOutline(true);
        inlineTrailerBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams itlp = new LinearLayout.LayoutParams(-1, -2);
        itlp.setMargins(0, dp(10), 0, dp(4));
        col.addView(inlineTrailerBox, itlp);

        if (SmartFeatures.isAutoTrailersEnabled()) {
            LinearLayout trailerCard = new LinearLayout(this);
            trailerCard.setGravity(Gravity.CENTER_VERTICAL);
            trailerCard.setPadding(dp(12), dp(8), dp(12), dp(8));
            trailerCard.setBackground(roundedCard(0x2238BDF8, ACCENT_LIGHT, dp(14)));
            LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(-1, -2);
            tclp.setMargins(0, dp(8), 0, dp(4));
            TextView tLabel = text("Tráiler · Buscando…", sp(13, 12), TEXT, true);
            trailerCard.addView(tLabel, new LinearLayout.LayoutParams(0, -2, 1));
            TextView tGo = text("▶ Ver aquí", sp(12, 11), 0xFFFFFFFF, true);
            tGo.setPadding(dp(12), dp(6), dp(12), dp(6));
            tGo.setMinimumHeight(dp(40));
            tGo.setGravity(Gravity.CENTER);
            tGo.setBackground(rounded(ACCENT, dp(16)));
            tGo.setVisibility(View.GONE);
            trailerCard.addView(tGo);
            col.addView(trailerCard, tclp);
            App.io.execute(() -> {
                String vid = SmartFeatures.resolveTrailerVideoId(t);
                runOnUiThread(() -> {
                    if (isFinishing() || trailerCard.getWindowToken() == null) return;
                    if (vid.isEmpty()) {
                        trailerCard.setVisibility(View.GONE);
                    } else {
                        tLabel.setText("Tráiler disponible");
                        tGo.setVisibility(View.VISIBLE);
                        View.OnClickListener goPlay = v -> playTrailerInline(vid);
                        tGo.setOnClickListener(goPlay);
                        trailerCard.setOnClickListener(goPlay);
                        focusable(trailerCard, dp(14));
                    }
                });
            });
        }

        // "Ver en": always includes selectable Stremio/Seanime Addons alongside streaming sites
        List<Sites.Site> sites = options();
        String watchHeading = App.t(R.string.title_watch_heading, "").split("\u00B7")[0].trim();
        col.addView(heading(watchHeading));
        if (sites.isEmpty()) sourcesNote(Sources.SITES);
        if (t.series()) {
            LinearLayout row = row();
            row.addView(addonsStreamCard());
            for (Sites.Site s : sites) row.addView(siteCard(s, true));
        } else {
            Grid grid = new Grid(col);
            grid.add(addonsStreamCard());
            for (Sites.Site s : sites) grid.add(s);
            cardW = App.tv ? 220 : 156;
        }
        if (t.series() && !t.episodes.isEmpty()) episodes();
        torrentsSection();
        if (App.tv && refocus && !watch.requestFocus()) col.post(watch::requestFocus);
        refocus = false;
    }

    int torrentEp = 1;
    boolean bypassTorrentCache = false;
    List<AddonPlayHelper.TitleTorrent> loadedTorrents;
    String torrentsKey = "";
    final List<Runnable> torrentCardRefreshes = new ArrayList<>();
    private final Runnable torrentTick = new Runnable() {
        @Override public void run() {
            for (Runnable r : torrentCardRefreshes) r.run();
            col.postDelayed(this, 1000);
        }
    };

    int selectedTorrentEp() {
        if (!t.series()) return 0;
        for (Catalog.Episode e : t.episodes) if (e.season == season) return Math.max(1, torrentEp);
        return 1;
    }

    @Override protected void onPause() {
        if (col != null) {
            col.removeCallbacks(torrentTick);
        }
        if (trailerExo != null) {
            try { trailerExo.setPlayWhenReady(false); } catch (Throwable ignored) { }
        }
        super.onPause();
    }

    @Override protected void onResume() {
        refocus = focusKey == null && focusPath == null;
        super.onResume();
        if (col != null && !torrentCardRefreshes.isEmpty()) {
            col.removeCallbacks(torrentTick);
            col.postDelayed(torrentTick, 1000);
        }
    }

    /** Interactive Addons card inside "Ver en" that opens the Stremio & Seanime stream picker instead of Addons settings. */
    View addonsStreamCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setLayoutParams(cardParams(cardW, cardH));
        card.setPadding(u(16, 10), u(10, 6), u(16, 10), u(10, 6));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView ic = new ImageView(this);
        ic.setImageResource(R.drawable.ic_extension);
        ic.setColorFilter(ACCENT_LIGHT);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(u(24, 20), u(24, 20));
        ip.rightMargin = u(10, 8);
        top.addView(ic, ip);
        TextView name = text("Addons · Stremio", sp(17, 15), 0xFFFFFFFF, true);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(name);
        card.addView(top);

        int n = StremioAddons.activeCount() + SeanimeExtensions.activeCount();
        TextView sub = text(n > 0 ? App.t(R.string.addons_choose_stream_sub, n) : App.t(R.string.addons_streams_chip), sp(12, 11), ACCENT_LIGHT, false);
        sub.setSingleLine();
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(0, u(4, 2), 0, 0);
        card.addView(sub);

        card.setBackground(roundedCard(CARD_HI, ACCENT_LIGHT, dp(16)));
        focusable(card, dp(16));
        card.setOnClickListener(v -> AddonPlayHelper.showStreamsForTitle(this, t, t.series() ? season : 0, t.series() ? Math.max(1, torrentEp) : 0));
        return card;
    }

    /** Crunchyroll-style horizontal Torrents section placed directly below episodes before entering any website. */
    void torrentsSection() {
        torrentCardRefreshes.clear();
        col.removeCallbacks(torrentTick);

        LinearLayout headRow = new LinearLayout(this);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        String epTag = t.series() ? " · T" + season + " E" + selectedTorrentEp() : "";
        TextView headTv = heading(App.t(R.string.torrent_section_title), epTag);
        headRow.addView(headTv, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        final int[] torSearchGen = {0};
        Runnable[] loadSection = new Runnable[1];
        loadSection[0] = () -> {
            final int runGen = ++torSearchGen[0];
            int selEp = selectedTorrentEp();
            String tag = t.series() ? " · T" + season + " E" + selEp : "";
            headTv.setText(heading(App.t(R.string.torrent_section_title), tag).getText());
            final String wantKey = t.id + ":" + season + ":" + selEp;
            container.removeAllViews();
            if (wantKey.equals(torrentsKey) && loadedTorrents != null) {
                renderTorrentCards(container, loadedTorrents);
                return;
            }
            LinearLayout loadingRow = new LinearLayout(this);
            loadingRow.setGravity(Gravity.CENTER_VERTICAL);
            loadingRow.setPadding(dp(10), dp(8), dp(10), dp(8));
            loadingRow.setBackground(roundedCard(CARD, BORDER, dp(12)));
            LinearLayout.LayoutParams lrlp = new LinearLayout.LayoutParams(-1, -2);
            lrlp.bottomMargin = dp(10);
            loadingRow.setLayoutParams(lrlp);
            ImageView mascot = new ImageView(this);
            mascot.setImageResource(R.drawable.mascot_inoel_loading);
            mascot.setScaleType(ImageView.ScaleType.FIT_CENTER);
            mascot.setContentDescription("Inoel Nexus");
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(34), dp(34));
            mlp.rightMargin = dp(8);
            loadingRow.addView(mascot, mlp);
            android.widget.ProgressBar spin = new android.widget.ProgressBar(this);
            spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT_LIGHT));
            loadingRow.addView(spin, new LinearLayout.LayoutParams(dp(20), dp(20)));
            TextView wait = text(App.t(R.string.torrent_searching), 13, MUTED, false);
            wait.setPadding(dp(8), 0, dp(8), 0);
            loadingRow.addView(wait, new LinearLayout.LayoutParams(0, -2, 1));
            TextView cancelTorBtn = AddonPlayHelper.pillBtn(this, "✕ Cancelar", 0xFFDC2626, v -> {
                torSearchGen[0]++;
                container.removeAllViews();
                List<AddonPlayHelper.TitleTorrent> partial = loadedTorrents != null ? loadedTorrents : new ArrayList<>();
                renderTorrentCards(container, partial);
                toast("Búsqueda automática de torrents cancelada");
            });
            focusable(cancelTorBtn, dp(14));
            loadingRow.addView(cancelTorBtn);
            container.addView(loadingRow);

            final boolean bypass = bypassTorrentCache;
            bypassTorrentCache = false;
            App.io.execute(() -> {
                List<AddonPlayHelper.TitleTorrent> found = AddonPlayHelper.searchTitleTorrents(t, season, selEp, bypass, partial ->
                    runOnUiThread(() -> {
                        if (isFinishing() || runGen != torSearchGen[0] || selEp != selectedTorrentEp() || partial == null || partial.isEmpty()) return;
                        loadedTorrents = partial;
                        container.removeAllViews();
                        container.addView(loadingRow);
                        renderTorrentCards(container, partial);
                    })
                );
                runOnUiThread(() -> {
                    if (isFinishing() || runGen != torSearchGen[0] || selEp != selectedTorrentEp()) return;
                    loadedTorrents = found;
                    torrentsKey = wantKey;
                    container.removeAllViews();
                    renderTorrentCards(container, found);
                });
            });
        };

        if (t.series()) {
            int maxEp = 1;
            for (Catalog.Episode e : t.episodes) if (e.season == season && e.number > maxEp) maxEp = e.number;
            final int capEp = Math.max(maxEp, selectedTorrentEp());
            TextView prevEp = AddonPlayHelper.pillBtn(this, "◀", CARD_HI, v -> {
                if (selectedTorrentEp() > 1) {
                    torrentEp = selectedTorrentEp() - 1;
                    torrentsKey = "";
                    loadSection[0].run();
                }
            });
            focusable(prevEp, dp(16));
            headRow.addView(prevEp);
            TextView nextEp = AddonPlayHelper.pillBtn(this, "▶", CARD_HI, v -> {
                if (selectedTorrentEp() < capEp || capEp == 1) {
                    torrentEp = selectedTorrentEp() + 1;
                    torrentsKey = "";
                    loadSection[0].run();
                }
            });
            focusable(nextEp, dp(16));
            headRow.addView(nextEp);
        }

        TextView dlShortcut = AddonPlayHelper.pillBtn(this, App.t(R.string.player_downloads), CARD_HI,
            v -> startActivity(new android.content.Intent(this, DownloadsActivity.class)));
        focusable(dlShortcut, dp(16));
        headRow.addView(dlShortcut);
        col.addView(headRow);

        String userLang = NexusVipEntitlements.detectedUserLanguageCode().toUpperCase(java.util.Locale.ROOT);
        TextView subNote = text("🌐 Idioma detectado: " + userLang + " · " + App.t(R.string.torrent_section_sub), 12, MUTED, false);
        subNote.setPadding(0, 0, 0, dp(8));
        col.addView(subNote);
        col.addView(container);

        loadSection[0].run();
    }

    void renderTorrentCards(LinearLayout container, List<AddonPlayHelper.TitleTorrent> list) {
        torrentCardRefreshes.clear();
        if (list == null || list.isEmpty()) {
            LinearLayout emptyBox = new LinearLayout(this);
            emptyBox.setGravity(Gravity.CENTER_VERTICAL);
            emptyBox.setPadding(dp(12), dp(10), dp(12), dp(10));
            emptyBox.setBackground(roundedCard(CARD, BORDER, dp(14)));
            ImageView errMascot = new ImageView(this);
            errMascot.setImageResource(R.drawable.mascot_inoel_error);
            errMascot.setScaleType(ImageView.ScaleType.FIT_CENTER);
            errMascot.setContentDescription("Inoel Nexus");
            LinearLayout.LayoutParams emlp = new LinearLayout.LayoutParams(dp(36), dp(36));
            emlp.rightMargin = dp(8);
            emptyBox.addView(errMascot, emlp);
            emptyBox.addView(text(App.t(R.string.torrent_none_found), 13, MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
            TextView retry = AddonPlayHelper.pillBtn(this, App.t(R.string.torrent_retry), ACCENT, v -> {
                torrentsKey = "";
                bypassTorrentCache = true;
                rebuild();
            });
            focusable(retry, dp(16));
            emptyBox.addView(retry);
            container.addView(emptyBox);
            return;
        }

        LinearLayout row = row(container);
        for (int i = 0; i < list.size(); i++) {
            row.addView(crunchyTorrentCard(list.get(i), i == 0));
        }
        col.removeCallbacks(torrentTick);
        col.postDelayed(torrentTick, 1000);
    }

    /** Crunchyroll-plan-inspired Torrent Card: floating top badge, quality header, size/seeders metric, CTA button, and checkmark specs. */
    View crunchyTorrentCard(AddonPlayHelper.TitleTorrent tt, boolean featured) {
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(dp(App.tv ? 256 : 236), -2);
        wlp.setMargins(0, dp(4), dp(12), dp(8));
        wrap.setLayoutParams(wlp);
        wrap.setClipChildren(false);
        wrap.setClipToPadding(false);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(14), dp(22), dp(14), dp(14));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(featured ? 0xFF13203B : CARD);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(featured ? 2 : 1), featured ? ACCENT_LIGHT : BORDER);
        card.setBackground(bg);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-1, -2);
        clp.topMargin = dp(11);
        wrap.addView(card, clp);

        // Top floating pill badge (matching Crunchyroll "★ MOST POPULAR ★")
        TextView topBadge = text(featured ? "★  " + App.t(R.string.torrent_best_badge) + "  ★" : tt.source.toUpperCase(java.util.Locale.ROOT),
            10, featured ? 0xFFFFFFFF : ACCENT_LIGHT, true);
        topBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        topBadge.setBackground(rounded(featured ? ACCENT : CARD_HI, dp(10)));
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        wrap.addView(topBadge, bp);

        // Centered Quality / Codec Heading (like "Mega Fan")
        TextView qHeader = text(tt.quality, sp(20, 18), 0xFFFFFFFF, true);
        qHeader.setGravity(Gravity.CENTER);
        card.addView(qHeader);

        // Main Metric (Size or P2P) + Seeders subline (like "$11.99/mo + APPLICABLE TAXES")
        String mainMetric = tt.size.isEmpty() ? tt.codec : tt.size;
        TextView metricTv = text(mainMetric, sp(22, 19), ACCENT_LIGHT, true);
        metricTv.setGravity(Gravity.CENTER);
        metricTv.setPadding(0, dp(4), 0, 0);
        card.addView(metricTv);

        String peersText = tt.seeders > 0
            ? "+ " + tt.seeders + " SEEDERS" + (tt.leechers > 0 ? " · " + tt.leechers + " LEECHERS" : "")
            : "+ P2P DHT · TRACKERS";
        TextView peersTv = text(peersText, 10, MUTED, true);
        peersTv.setGravity(Gravity.CENTER);
        peersTv.setPadding(0, dp(2), 0, dp(12));
        card.addView(peersTv);

        // Full-width Action CTA Button: Download -> Live %/Speed -> Play in NEXUS
        TextView cta = text("", 12, 0xFFFFFFFF, true);
        cta.setGravity(Gravity.CENTER);
        cta.setPadding(dp(10), dp(11), dp(10), dp(11));
        cta.setSingleLine();
        cta.setEllipsize(TextUtils.TruncateAt.END);
        focusable(cta, dp(10));
        card.addView(cta, new LinearLayout.LayoutParams(-1, -2));

        android.widget.ProgressBar pBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pBar.setMax(100);
        pBar.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT_LIGHT));
        pBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x26FFFFFF));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, dp(4));
        pblp.topMargin = dp(6);
        card.addView(pBar, pblp);

        // Divider spacing before checklist specs
        LinearLayout specs = new LinearLayout(this);
        specs.setOrientation(LinearLayout.VERTICAL);
        specs.setPadding(0, dp(12), 0, 0);
        specs.addView(checkSpecLine(tt.title));
        specs.addView(checkSpecLine(tt.codec + " · " + tt.source));
        specs.addView(checkSpecLine(App.t(R.string.torrent_spec_offline)));
        card.addView(specs, new LinearLayout.LayoutParams(-1, -2));

        TextView bgDlLink = text("⬇  " + App.t(R.string.torrent_cta_download), 11, MUTED, true);
        bgDlLink.setGravity(Gravity.CENTER);
        bgDlLink.setPadding(dp(8), dp(6), dp(8), dp(4));
        focusable(bgDlLink, dp(8));
        card.addView(bgDlLink);

        Runnable refreshState = () -> {
            Downloads.Item dl = Downloads.findTorrent(tt.magnet, tt.infoHash);
            String dlName = t.name + (t.series() ? " T" + season + " E" + selectedTorrentEp() : "") + " [" + tt.quality + "]";
            boolean locked4k = NexusVipEntitlements.isQualityRequiresVip(this, 0, tt.quality + " " + tt.title);
            if (dl == null) {
                cta.setText(locked4k ? "👑 4K VIP · Requiere Nexus VIP" : App.t(R.string.torrent_cta_watch_dl));
                cta.setTextColor(locked4k ? 0xFF0A0A0A : 0xFFFFFFFF);
                cta.setBackground(rounded(locked4k ? AMBER : ACCENT, dp(10)));
                pBar.setVisibility(View.GONE);
                cta.setOnClickListener(v -> {
                    if (locked4k) {
                        NexusVipEntitlements.showVipUpgradeDialog(
                            this,
                            "Los torrents en " + tt.quality + " requieren Nexus VIP (10 USDT/mes). En plan Free puedes usar fuentes hasta HD 1080p."
                        );
                        return;
                    }
                    AddonPlayHelper.showTorrentChoiceDialog(this, dlName, tt.magnet, tt.infoHash, selectedTorrentEp(), () -> {
                        torrentsKey = t.id + ":" + season + ":" + selectedTorrentEp();
                        col.post(torrentTick);
                    });
                });
                bgDlLink.setVisibility(View.VISIBLE);
                bgDlLink.setText(locked4k ? "👑 Desbloquear 4K+ (10 USDT/mes)" : "⬇  " + App.t(R.string.torrent_cta_download));
                bgDlLink.setOnClickListener(v -> {
                    if (locked4k) {
                        NexusVipEntitlements.showVipUpgradeDialog(
                            this,
                            "La descarga de torrents 4K / UHD requiere Nexus VIP (10 USDT/mes)."
                        );
                        return;
                    }
                    AddonPlayHelper.startTorrentDownload(this, dlName, tt.magnet, tt.infoHash, selectedTorrentEp());
                    torrentsKey = t.id + ":" + season + ":" + selectedTorrentEp();
                    col.post(torrentTick);
                });
            } else if ("done".equals(dl.status)) {
                cta.setText("▶  " + App.t(R.string.torrent_cta_play));
                cta.setTextColor(0xFFFFFFFF);
                cta.setBackground(rounded(GREEN, dp(10)));
                pBar.setVisibility(View.GONE);
                bgDlLink.setVisibility(View.GONE);
                cta.setOnClickListener(v -> AddonPlayHelper.playDownloadedItem(this, dl));
            } else if (dl.active()) {
                int pct = dl.percent();
                String spd = android.text.format.Formatter.formatFileSize(this, dl.speed) + "/s";
                cta.setText(App.t(R.string.torrent_cta_watch_live, pct, spd));
                cta.setTextColor(0xFFFFFFFF);
                cta.setBackground(rounded(GREEN, dp(10)));
                pBar.setVisibility(View.VISIBLE);
                pBar.setProgress(pct);
                cta.setOnClickListener(v -> AddonPlayHelper.streamAndDownloadTorrent(this, dlName, tt.magnet, tt.infoHash, selectedTorrentEp()));
                bgDlLink.setVisibility(View.VISIBLE);
                bgDlLink.setText("⏳  " + App.t(R.string.player_downloads));
                bgDlLink.setOnClickListener(v -> startActivity(new android.content.Intent(this, DownloadsActivity.class)));
            } else {
                cta.setText(App.t(R.string.torrent_cta_watch_dl) + " (" + dl.percent() + "%)");
                cta.setTextColor(0xFFFFFFFF);
                cta.setBackground(rounded(AMBER, dp(10)));
                pBar.setVisibility(View.VISIBLE);
                pBar.setProgress(dl.percent());
                cta.setOnClickListener(v -> {
                    AddonPlayHelper.streamAndDownloadTorrent(this, dlName, tt.magnet, tt.infoHash, selectedTorrentEp());
                    col.post(torrentTick);
                });
                bgDlLink.setVisibility(View.VISIBLE);
                bgDlLink.setText("▶  " + App.t(R.string.torrent_cta_resume, dl.percent()));
                bgDlLink.setOnClickListener(v -> {
                    Downloads.resume(dl);
                    col.post(torrentTick);
                });
            }
        };
        refreshState.run();
        torrentCardRefreshes.add(refreshState);
        return wrap;
    }

    View checkSpecLine(String label) {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.TOP);
        line.setPadding(0, dp(3), 0, dp(3));
        TextView chk = text("✓", 12, ACCENT_LIGHT, true);
        chk.setPadding(0, 0, dp(7), 0);
        line.addView(chk);
        TextView txt = text(label, 11.5f, 0xFFE2E8F0, false);
        txt.setMaxLines(2);
        txt.setEllipsize(TextUtils.TruncateAt.END);
        line.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
        return line;
    }

    void episodes() {
        col.addView(heading(App.t(R.string.title_episodes)));
        LinearLayout seasons = new LinearLayout(this);
        seasons.setClipChildren(false);
        for (int s = 1; s <= Catalog.seasons(t); s++) {
            final int n = s;
            TextView c = chip(v -> { season = n; torrentEp = 1; shownEps = PAGE; rebuild(); });
            c.setText(App.t(R.string.title_season, s));
            c.setTextColor(s == season ? 0xFFFFFFFF : TEXT);
            c.setBackground(rounded(s == season ? ACCENT : CARD, dp(22)));
            focusable(c, dp(22));
            seasons.addView(c);
        }
        android.widget.HorizontalScrollView sc = new android.widget.HorizontalScrollView(this);
        sc.setHorizontalScrollBarEnabled(false);
        sc.setClipToPadding(false);
        sc.setClipChildren(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(-slack, 0, -slack, 0);
        sc.setLayoutParams(lp);
        sc.setPadding(slack, 0, slack, dp(6));
        sc.addView(seasons);
        col.addView(sc);

        addEpisodes(0, shownEps);
        moreEpisodes();
    }

    /** Adds the rows for episodes [from, to) of the open season. */
    void addEpisodes(int from, int to) {
        int n = 0;
        for (Catalog.Episode e : t.episodes) {
            if (e.season != season) continue;
            if (n >= to) break;
            if (n++ < from) continue;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(u(12, 8), u(10, 7), u(14, 10), u(10, 7));
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(rounded(colorFor(e.title), dp(8)));
            thumb.setClipToOutline(true);
            if (!e.thumb.isEmpty()) loadImage(thumb, e.thumb, null, dp(App.tv ? 160 : 100));
            row.addView(thumb, new LinearLayout.LayoutParams(dp(App.tv ? 160 : 100), dp(App.tv ? 90 : 56)));
            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            text.setPadding(u(16, 10), 0, 0, 0);
            TextView title = text(e.number + "  " + (e.title.isEmpty() ? App.t(R.string.title_episode, e.number) : e.title), sp(16, 14), TEXT, true);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(title);
            if (!e.overview.isEmpty()) {
                TextView o = text(e.overview, sp(13, 12), MUTED, false);
                o.setMaxLines(2);
                o.setEllipsize(TextUtils.TruncateAt.END);
                o.setPadding(0, dp(2), 0, 0);
                text.addView(o);
            }
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            TextView epTorr = AddonPlayHelper.pillBtn(this, "Torrents", CARD_HI, v -> {
                season = e.season;
                torrentEp = e.number;
                torrentsKey = "";
                AddonPlayHelper.showEpisodeTorrentsDialog(this, t, e.season, e.number);
            });
            focusable(epTorr, dp(16));
            row.addView(epTorr);
            TextView epAddons = AddonPlayHelper.pillBtn(this, "Addons", ACCENT,
                v -> AddonPlayHelper.showStreamsForTitle(this, t, e.season, e.number));
            focusable(epAddons, dp(16));
            row.addView(epAddons);

            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.bottomMargin = dp(8);
            row.setLayoutParams(rp);
            row.setBackground(rounded(CARD, dp(14)));
            focusable(row, dp(14));
            row.setOnClickListener(v -> watch(e));
            col.addView(row);
        }
    }

    /** If the open season has more episodes than are shown, the next page is added when the page is scrolled near its end. */
    void moreEpisodes() {
        int inSeason = 0;
        for (Catalog.Episode e : t.episodes) if (e.season == season) inSeason++;
        if (inSeason <= shownEps) return;
        int openSeason = season;
        nextPage = () -> {
            if (season != openSeason) return;
            int from = shownEps;
            shownEps += PAGE;
            addEpisodes(from, shownEps);
            moreEpisodes();
        };
        page.postDelayed(this::nearEnd, 300);
    }

    /**
     * The sites for this kind of title: your favorites first, then the sources' sites. Anime gets only dedicated anime sites
     * (favorites included only when they are among them), and the TV ones only if there are none.
     */
    List<Sites.Site> options() {
        if (t.dorama) {
            List<Sites.Site> out = new ArrayList<>(Doramas.allProviderSites());
            List<Sites.Site> fallback = Sites.load().get(t.series() ? Cats.TV : Cats.MOVIES);
            if (fallback != null) for (Sites.Site s : fallback) if (!Sites.has(out, s.url) && out.size() < 28) out.add(s);
            return out;
        }
        List<Sites.Site> row = Sites.load().get(t.anime ? Cats.ANIME : t.series() ? Cats.TV : Cats.MOVIES);
        if (t.anime && row != null) {
            // anime sites only (their list's own anime section), not the general ones that also carry anime
            List<Sites.Site> only = new ArrayList<>();
            for (Sites.Site s : row) if (s.group.toLowerCase(java.util.Locale.ROOT).contains("anime")) only.add(s);
            if (!only.isEmpty()) row = only;
        }
        if (t.anime && (row == null || row.isEmpty())) row = Sites.load().get(Cats.TV);
        if (row != null) {
            // the sites that open the title (or episode) directly come first, the list's order kept within each half
            String kind = t.anime ? "anime" : t.series() ? "tv" : "movie";
            row = new ArrayList<>(row);
            row.sort(java.util.Comparator.comparing(s -> !Sites.hasLink(s.url, kind)));
        }
        List<Sites.Site> out = new ArrayList<>();
        for (Sites.Site f : Sites.favorites()) if (!t.anime || (row != null && Sites.has(row, f.url))) out.add(f);
        if (row != null) for (Sites.Site s : row) if (!Sites.has(out, s.url) && out.size() < 30) out.add(s);
        return out;
    }

    /** The site picked last time for this kind (anime/dorama keep their own), else the first option. */
    Sites.Site chosen() {
        List<Sites.Site> options = options();
        String url = App.prefs.getString(siteKey(), "");
        for (Sites.Site s : options) if (s.url.equals(url)) return s;
        return options.isEmpty() ? null : options.get(0);
    }

    String siteKey() {
        return t.dorama ? "watchsite:dorama" : t.anime ? "watchsite:anime" : "watchsite";
    }

    @Override void openSite(Sites.Site s) {
        App.prefs.edit().putString(siteKey(), s.url).apply();
        launchSiteWatch(s, null);
    }

    // The title's own page when the site is known (by TMDB id), else the site with a search for its name
    android.content.Intent titleIntent(Sites.Site s) {
        String link = Sites.deeplink(s.url, t);
        String targetUrl = link != null ? link
            : (t.dorama ? Doramas.searchUrl(s.url, t.name) : s.url);
        android.content.Intent in = WebActivity.open(this, s.name, s.url, targetUrl);
        return link != null ? in.putExtra("play", !t.series()) : in.putExtra("q", Doramas.cleanTitleForSearch(t.name)).putExtra("year", t.year);
    }

    void watch(Catalog.Episode e) {
        Sites.Site s = chosen();
        launchSiteWatch(s, e);
    }

    private View buildOverviewWithTranslate(String rawOverview, int textSizeSp, int maxLines, int topPadPx) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, topPadPx, 0, dp(2));

        TextView overview = text(rawOverview, textSizeSp, TEXT, false);
        if (maxLines < Integer.MAX_VALUE) {
            overview.setMaxLines(maxLines);
            overview.setEllipsize(TextUtils.TruncateAt.END);
        }
        wrap.addView(overview);

        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        toolRow.setPadding(0, dp(6), 0, 0);

        final String[] translatedHolder = {""};
        final boolean[] showingTranslated = {false};

        TextView trBtn = text("Traducir", sp(12.5f, 11.5f), ACCENT_LIGHT, true);
        icon(trBtn, R.drawable.ic_language);
        trBtn.setCompoundDrawablePadding(dp(5));
        trBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        trBtn.setMinimumHeight(dp(40));
        trBtn.setGravity(Gravity.CENTER_VERTICAL);
        trBtn.setBackground(roundedCard(0x2238BDF8, 0x5538BDF8, dp(18)));
        trBtn.setContentDescription("Traducir descripción");
        trBtn.setTag("title_translate_btn");
        focusable(trBtn, dp(18));

        // Seed from cache immediately if already translated
        final String target = TextTranslator.deviceTargetLang();
        final String src = TextTranslator.detectSourceLang(rawOverview, "auto");
        if (target != null && !target.isEmpty() && !target.equalsIgnoreCase(src) && !(target.startsWith(src) && src.length() == 2)) {
            String cached = TextTranslator.peekCache(rawOverview, src, target);
            if (cached != null && !cached.trim().isEmpty() && !userToggledOriginal) {
                translatedHolder[0] = cached.trim();
                showingTranslated[0] = true;
                overview.setText(translatedHolder[0]);
                trBtn.setText("Original");
            }
        }

        trBtn.setOnClickListener(v -> {
            if (showingTranslated[0]) {
                showingTranslated[0] = false;
                userToggledOriginal = true;
                overview.setText(rawOverview);
                trBtn.setText("Traducir");
                return;
            }
            if (!translatedHolder[0].isEmpty()) {
                showingTranslated[0] = true;
                userToggledOriginal = false;
                overview.setText(translatedHolder[0]);
                trBtn.setText("Original");
                return;
            }
            trBtn.setText("Traduciendo…");
            trBtn.setEnabled(false);
            final String tgt = (target == null || target.isEmpty()) ? "es" : target;
            final String effectiveSrc = tgt.equalsIgnoreCase(src) ? "auto" : src;
            App.io.execute(() -> {
                boolean[] failed = {false};
                String out = "";
                try {
                    out = TextTranslator.translate(rawOverview, effectiveSrc, tgt, failed);
                } catch (Throwable ignored) {
                    failed[0] = true;
                }
                final String finalOut = out == null ? "" : out.trim();
                final boolean didFail = failed[0] || finalOut.isEmpty();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    trBtn.setEnabled(true);
                    if (didFail) {
                        trBtn.setText("Traducir");
                        toast("No se pudo traducir ahora. Revisa tu conexión.");
                    } else {
                        translatedHolder[0] = finalOut;
                        showingTranslated[0] = true;
                        userToggledOriginal = false;
                        overview.setText(finalOut);
                        trBtn.setText("Original");
                    }
                });
            });
        });

        toolRow.addView(trBtn);
        wrap.addView(toolRow);
        if (!showingTranslated[0] && !userToggledOriginal) {
            autoTranslateTextView(overview, rawOverview, true);
        }
        return wrap;
    }

    private void autoTranslateTextView(TextView tv, String rawText, boolean isSynopsis) {
        if (tv == null || rawText == null || rawText.trim().isEmpty()) return;
        final String target = TextTranslator.deviceTargetLang();
        if (target == null || target.isEmpty()) return;
        String src = TextTranslator.detectSourceLang(rawText, "auto");
        if (target.equalsIgnoreCase(src) || (target.startsWith(src) && src.length() == 2)) return;
        String cached = TextTranslator.peekCache(rawText, src, target);
        if (cached != null && !cached.trim().isEmpty()) {
            tv.setText(cached.trim());
            return;
        }
        App.io.execute(() -> {
            String tr = TextTranslator.translate(rawText, src, target);
            if (tr != null && !tr.trim().isEmpty() && !tr.trim().equals(rawText.trim())) {
                final String out = tr.trim();
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && (!isSynopsis || !userToggledOriginal)) {
                        tv.setText(out);
                    }
                });
            }
        });
    }

    private void launchSiteWatch(Sites.Site s, Catalog.Episode e) {
        if (s == null) {
            if (Sources.added(Sources.SITES).isEmpty()) openSources();
            toast(App.t(Sources.added(Sources.SITES).isEmpty() ? R.string.sources_none : R.string.title_no_site_toast));
            return;
        }
        if (e == null && t.series())
            for (Catalog.Episode x : t.episodes) if (e == null || x.season < e.season || (x.season == e.season && x.number < e.number)) e = x;
        startActivity(withTitle(titleIntent(s))
            .putExtra("season", e == null ? 0 : e.season).putExtra("episode", e == null ? 0 : e.number));
    }

    // What the native player needs to look up subtitles for this title
    android.content.Intent withTitle(android.content.Intent in) {
        String imdbForPlayer = !t.imdbId().isEmpty() ? t.imdbId() : t.id;
        return in.putExtra("imdb", imdbForPlayer).putExtra("series", t.series()).putExtra("name", t.name).putExtra("poster", t.poster)
            .putExtra("tmdb", t.tmdb).putExtra("anime", t.anime).putExtra("dorama", t.dorama);
    }

    void playTrailerAdFree(String ytId) {
        playTrailerInline(ytId);
    }

    /** Plays trailer in an inline 16:9 mini-window right between "Ver en…/Addons…" and "Ver en:". */
    void playTrailerInline(String ytId) {
        if (ytId == null || ytId.trim().isEmpty()) return;
        final String cleanId = ytId.trim();
        if (inlineTrailerBox == null) {
            openTrailerFullscreen(cleanId, null);
            return;
        }
        stopInlineTrailer();
        activeTrailerId = cleanId;
        final int gen = ++trailerGen;

        inlineTrailerBox.removeAllViews();
        inlineTrailerBox.setVisibility(View.VISIBLE);

        int availW = col.getWidth() > 0 ? col.getWidth() : getResources().getDisplayMetrics().widthPixels - dp(32);
        int playerW = App.tv ? Math.min(availW, dp(640)) : availW;
        int playerH = Math.round(playerW * 9f / 16f);

        FrameLayout stage = new FrameLayout(this);
        stage.setBackgroundColor(0xFF000000);
        TextureView tv = new TextureView(this);
        stage.addView(tv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        ProgressBar spin = new ProgressBar(this);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFF38BDF8));
        stage.addView(spin, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));

        // Top mini-player toolbar: label | Mute | Fullscreen | Close
        LinearLayout topCtrl = new LinearLayout(this);
        topCtrl.setGravity(Gravity.CENTER_VERTICAL);
        topCtrl.setPadding(dp(10), dp(6), dp(6), dp(6));
        topCtrl.setBackgroundColor(0x88000000);

        TextView label = text("Tráiler · " + t.name, sp(12.5f, 11.5f), 0xFFFFFFFF, true);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        topCtrl.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageView muteBtn = new ImageView(this);
        muteBtn.setImageResource(R.drawable.ic_p_volume);
        muteBtn.setColorFilter(0xFFFFFFFF);
        muteBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        muteBtn.setContentDescription("Silenciar o activar audio");
        muteBtn.setOnClickListener(v -> {
            trailerMuted = !trailerMuted;
            if (trailerExo != null) trailerExo.setVolume(trailerMuted ? 0f : 1f);
            muteBtn.setAlpha(trailerMuted ? 0.45f : 1f);
        });
        topCtrl.addView(muteBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        ImageView fullBtn = new ImageView(this);
        fullBtn.setImageResource(R.drawable.ic_p_fullscreen);
        fullBtn.setColorFilter(0xFFFFFFFF);
        fullBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        fullBtn.setContentDescription("Pantalla completa");
        fullBtn.setOnClickListener(v -> openTrailerFullscreen(cleanId, null));
        topCtrl.addView(fullBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        ImageView closeBtn = new ImageView(this);
        closeBtn.setImageResource(R.drawable.ic_p_close);
        closeBtn.setColorFilter(0xFFFFFFFF);
        closeBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        closeBtn.setContentDescription("Cerrar tráiler");
        closeBtn.setOnClickListener(v -> stopInlineTrailer());
        topCtrl.addView(closeBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        stage.addView(topCtrl, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        inlineTrailerBox.addView(stage, new FrameLayout.LayoutParams(-1, playerH));

        stage.setOnClickListener(v -> {
            if (trailerExo != null) {
                trailerExo.setPlayWhenReady(!trailerExo.getPlayWhenReady());
            }
        });

        App.io.execute(() -> {
            YouTubeEngine.PlaybackBundle b = YouTubeEngine.resolvePlayback(cleanId);
            runOnUiThread(() -> {
                if (gen != trailerGen || isFinishing() || isDestroyed()) return;
                if (b == null || b.bestPlayUrl.isEmpty()) {
                    loadInlineTrailerWebFallback(stage, spin, cleanId);
                    return;
                }
                try {
                    Map<String, String> headers = new HashMap<>();
                    String hdrJson = YouTubeEngine.headersJsonForStreamUrl(b.bestPlayUrl, "");
                    if (hdrJson != null && hdrJson.startsWith("{")) {
                        org.json.JSONObject jo = new org.json.JSONObject(hdrJson);
                        java.util.Iterator<String> keys = jo.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            headers.put(k, jo.optString(k, ""));
                        }
                    }
                    DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                        .setAllowCrossProtocolRedirects(true)
                        .setConnectTimeoutMs(10_000)
                        .setReadTimeoutMs(12_000);
                    if (!headers.isEmpty()) httpFactory.setDefaultRequestProperties(headers);

                    trailerExo = new ExoPlayer.Builder(this)
                        .setMediaSourceFactory(new DefaultMediaSourceFactory(httpFactory))
                        .build();
                    trailerExo.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(), true);
                    trailerExo.setVideoTextureView(tv);
                    trailerExo.setVolume(trailerMuted ? 0f : 1f);

                    if (b.bestPlayAudioUrl != null && !b.bestPlayAudioUrl.isEmpty() && !b.bestPlayUrl.contains(".m3u8")) {
                        MediaSource vSrc = new ProgressiveMediaSource.Factory(httpFactory)
                            .createMediaSource(MediaItem.fromUri(Uri.parse(b.bestPlayUrl)));
                        MediaSource aSrc = new ProgressiveMediaSource.Factory(httpFactory)
                            .createMediaSource(MediaItem.fromUri(Uri.parse(b.bestPlayAudioUrl)));
                        trailerExo.setMediaSource(new MergingMediaSource(vSrc, aSrc));
                    } else {
                        trailerExo.setMediaItem(MediaItem.fromUri(Uri.parse(b.bestPlayUrl)));
                    }

                    trailerExo.addListener(new Player.Listener() {
                        @Override public void onRenderedFirstFrame() {
                            spin.setVisibility(View.GONE);
                        }
                        @Override public void onPlaybackStateChanged(int state) {
                            if (state == Player.STATE_BUFFERING) spin.setVisibility(View.VISIBLE);
                            else if (state == Player.STATE_READY || state == Player.STATE_ENDED) spin.setVisibility(View.GONE);
                        }
                        @Override public void onPlayerError(PlaybackException error) {
                            if (gen == trailerGen) loadInlineTrailerWebFallback(stage, spin, cleanId);
                        }
                    });
                    trailerExo.prepare();
                    trailerExo.setPlayWhenReady(true);
                    fullBtn.setOnClickListener(v -> openTrailerFullscreen(cleanId, b));
                } catch (Throwable err) {
                    loadInlineTrailerWebFallback(stage, spin, cleanId);
                }
            });
        });
    }

    private void destroyTrailerWeb() {
        WebView dead = trailerWeb;
        trailerWeb = null;
        if (dead == null) return;
        try {
            dead.stopLoading();
            dead.setWebViewClient(new WebActivity.SafeEmptyWebViewClient());
            dead.setWebChromeClient(null);
            android.view.ViewParent p = dead.getParent();
            if (p instanceof android.view.ViewGroup) ((android.view.ViewGroup) p).removeView(dead);
            dead.destroy();
        } catch (Throwable ignored) { }
    }

    private void loadInlineTrailerWebFallback(FrameLayout stage, ProgressBar spin, String cleanId) {
        if (trailerExo != null) {
            try { trailerExo.release(); } catch (Throwable ignored) { }
            trailerExo = null;
        }
        try {
            destroyTrailerWeb();
            WebView wv = new WebView(new android.view.ContextThemeWrapper(getApplicationContext(), R.style.AppTheme));
            WebSettings ws = wv.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setMediaPlaybackRequiresUserGesture(false);
            wv.setBackgroundColor(0xFF000000);
            wv.setWebViewClient(new WebViewClient() {
                @Override public void onPageFinished(WebView view, String url) {
                    spin.setVisibility(View.GONE);
                }
                @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                    if (view == trailerWeb) destroyTrailerWeb();
                    spin.setVisibility(View.GONE);
                    if (inlineTrailerBox != null) inlineTrailerBox.setVisibility(View.GONE);
                    return true;
                }
            });
            stage.addView(wv, 0, new FrameLayout.LayoutParams(-1, -1));
            trailerWeb = wv;
            String embed = "https://www.youtube-nocookie.com/embed/" + Uri.encode(cleanId) + "?autoplay=1&rel=0&playsinline=1";
            wv.loadUrl(embed);
        } catch (Throwable ignored) {
            spin.setVisibility(View.GONE);
            openTrailerFullscreen(cleanId, null);
        }
    }

    private void openTrailerFullscreen(String ytId, YouTubeEngine.PlaybackBundle preloaded) {
        stopInlineTrailer();
        App.io.execute(() -> {
            YouTubeEngine.PlaybackBundle b = preloaded != null ? preloaded : YouTubeEngine.resolvePlayback(ytId);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                String link = "https://www.youtube.com/watch?v=" + ytId;
                if (b == null || b.bestPlayUrl.isEmpty()) {
                    startActivity(WebActivity.open(this, "Nexus-Tube", "https://www.youtube.com", link));
                    return;
                }
                android.content.Intent in = new android.content.Intent(this, PlayerActivity.class)
                    .putExtra("url", b.bestPlayUrl)
                    .putExtra("mime", b.bestPlayMime)
                    .putExtra("ytId", ytId)
                    .putExtra("title", (b.title.isEmpty() ? t.name + " · Tráiler" : b.title))
                    .putExtra("pageTitle", t.name + " · Tráiler")
                    .putExtra("site", "Nexus-Tube")
                    .putExtra("siteUrl", "https://www.youtube.com")
                    .putExtra("pageUrl", link)
                    .putExtra("image", !b.thumbnail.isEmpty() ? b.thumbnail : t.poster)
                    .putExtra("headers", "{}");
                if (!b.bestPlayAudioUrl.isEmpty()) in.putExtra("ytAudioUrl", b.bestPlayAudioUrl);
                ArrayList<String> subs = new ArrayList<>();
                for (YouTubeEngine.SubTrack st : b.subtitles) if (!st.url.isEmpty()) subs.add(st.url);
                in.putStringArrayListExtra("subs", subs);
                startActivity(in);
            });
        });
    }

    private void stopInlineTrailer() {
        trailerGen++;
        activeTrailerId = "";
        if (trailerExo != null) {
            try { trailerExo.release(); } catch (Throwable ignored) { }
            trailerExo = null;
        }
        destroyTrailerWeb();
        if (inlineTrailerBox != null) {
            inlineTrailerBox.removeAllViews();
            inlineTrailerBox.setVisibility(View.GONE);
        }
    }

    @Override protected void onDestroy() {
        stopInlineTrailer();
        super.onDestroy();
    }
}
