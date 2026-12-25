package me.champdev.weblock;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * NEXUS Tube · YouTube Sin Anuncios accesible desde la Barra Deslizable Multifunciones y el Rail TV:
 * - Para Ti, Tendencias y Últimos Videos Subidos por categoría y región
 * - Suscripciones, Canales con vista de perfil y botón Suscribirse, Historial y Ver Más Tarde
 * - Reproducción nativa 100% sin anuncios + Subtítulos VTT + SponsorBlock Auto-Skip
 * - Descarga directa en 1080p/720p/360p MP4, HLS o Solo Audio M4A a Movies/NEXUS
 * - Inicio de sesión con cuenta Google/YouTube y addons preconfigurados (YouTubio ElfHosted, Kodi, Piped, Invidious)
 */
public class YouTubeActivity extends Home {

    private static final int REQ_YT_AUTH = 945;
    private static final int DEBOUNCE_MS = 450;

    static Intent openTab(android.content.Context ctx, String tab) {
        return new Intent(ctx, YouTubeActivity.class).putExtra("tab", tab);
    }

    private static final String[][] MAIN_TABS = {
        {"for_you", "Para Ti"},
        {"recent", "Más Recientes"},
        {"shorts", "Shorts"},
        {"posts", "Publicaciones"},
        {"subscriptions", "Suscripciones"},
        {"watch_later", "Ver Más Tarde"},
        {"channels", "Canales"},
        {"history", "Historial"},
        {"account", "Mi Cuenta"}
    };

    private static final String[][] CATEGORIES = {
        {"all", "Todo"},
        {"music", "Música"},
        {"gaming", "Gaming"},
        {"movies", "Cine / Trailers"},
        {"news", "Noticias"},
        {"live", "En Vivo"}
    };

    private static final String[][] REGIONS = {
        {"LOCAL", "Tu País"},
        {"ES", "España"},
        {"MX", "México"},
        {"AR", "Argentina"},
        {"CO", "Colombia"},
        {"US", "USA"},
        {"JP", "Japón"}
    };

    private static final String[][] SEARCH_FILTERS = {
        {"all", "Todos"},
        {"recent", "Subidos Recientes"},
        {"shorts", "Shorts"},
        {"channels", "Canales"},
        {"live", "En Vivo"}
    };

    private String activeTab = "recent";
    private String activeCat = "all";
    private String activeRegion = "LOCAL";
    private String searchQuery = "";
    private String searchFilter = "all";
    private boolean historySubWatchLater = false;
    private String openChannelId = "";
    private String channelSubTab = "videos";

    private EditText searchBox;
    private LinearLayout resultsWrap;
    private int gen = 0;
    private YouTubeEngine.AccountInfo account = new YouTubeEngine.AccountInfo();
    private YouTubeEngine.VideoItem pendingAuthVideo;
    private String pendingAuthAction = "";
    private final java.util.ArrayDeque<Runnable> pendingPostAuthQueue = new java.util.ArrayDeque<>();

    private final Runnable runSearch = () -> {
        openChannelId = "";
        channelSubTab = "videos";
        loadFeedOrSearch("");
    };

    @Override boolean tabs() { return false; }

    @Override boolean kindBadges() { return false; }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        account = YouTubeEngine.cachedAccount();
        String initialTab = getIntent() != null ? getIntent().getStringExtra("tab") : null;
        if (initialTab != null && !initialTab.isEmpty()) {
            for (String[] t : MAIN_TABS) {
                if (t[0].equals(initialTab)) {
                    activeTab = initialTab;
                    break;
                }
            }
        }
        super.onCreate(savedInstanceState);
        refreshAccountAsync();
    }

    @Override
    protected void onDestroy() {
        App.main.removeCallbacks(runSearch);
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_YT_AUTH) {
            refreshAccountAsync();
            if (res == RESULT_OK) {
                if ("subscriptions".equals(activeTab) || "account".equals(activeTab)) build();
                if (YouTubeEngine.isLoggedIn()) {
                    List<Runnable> tasks = new ArrayList<>();
                    synchronized (pendingPostAuthQueue) {
                        while (!pendingPostAuthQueue.isEmpty()) tasks.add(pendingPostAuthQueue.poll());
                    }
                    if (!tasks.isEmpty()) {
                        pendingAuthVideo = null;
                        pendingAuthAction = "";
                        for (Runnable r : tasks) {
                            if (r != null) r.run();
                        }
                    } else if (pendingAuthVideo != null && !YouTubeEngine.requiresLoginForOpenVideo()) {
                        YouTubeEngine.VideoItem resumeVideo = pendingAuthVideo;
                        String action = pendingAuthAction;
                        pendingAuthVideo = null;
                        pendingAuthAction = "";
                        if ("cast".equals(action)) castVideo(resumeVideo);
                        else if ("web".equals(action)) {
                            startActivity(WebActivity.open(this, "YouTube",
                                "https://m.youtube.com/watch?v=" + resumeVideo.videoId,
                                "https://m.youtube.com/watch?v=" + resumeVideo.videoId));
                        } else {
                            playVideo(resumeVideo);
                        }
                    }
                }
            } else {
                pendingAuthVideo = null;
                pendingAuthAction = "";
                synchronized (pendingPostAuthQueue) { pendingPostAuthQueue.clear(); }
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (!openChannelId.isEmpty()) {
            openChannelId = "";
            channelSubTab = "videos";
            build();
            return;
        }
        if (searchQuery != null && !searchQuery.isEmpty()) {
            searchQuery = "";
            if (searchBox != null) searchBox.setText("");
            build();
            return;
        }
        super.onBackPressed();
    }

    private void refreshAccountAsync() {
        App.io.execute(() -> {
            YouTubeEngine.AccountInfo fresh = YouTubeEngine.fetchAccountInfo(false);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                boolean changed = fresh.loggedIn != account.loggedIn || !fresh.name.equals(account.name);
                account = fresh;
                if (changed) build();
            });
        });
    }

    @Override
    void build() {
        col.removeAllViews();
        firstCard = null;
        nextPage = null;
        gen++;
        account = YouTubeEngine.cachedAccount();

        // 1) Top Header
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(10));

        if (!App.tv) {
            ImageView back = iconButton(R.drawable.ic_p_back, App.t(R.string.home_close), v -> {
                if (!openChannelId.isEmpty()) {
                    openChannelId = "";
                    build();
                } else {
                    finish();
                }
            });
            LinearLayout.LayoutParams bp = (LinearLayout.LayoutParams) back.getLayoutParams();
            bp.rightMargin = dp(8);
            header.addView(back);
        }

        ImageView ytIcon = new ImageView(this);
        ytIcon.setImageResource(R.drawable.ic_youtube);
        ytIcon.setColorFilter(0xFFFF2D55);
        ytIcon.setContentDescription("YouTube");
        LinearLayout.LayoutParams yilp = new LinearLayout.LayoutParams(dp(28), dp(28));
        yilp.rightMargin = dp(8);
        header.addView(ytIcon, yilp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(App.t(R.string.yt_hub_title), sp(22, 18), TEXT, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(title);
        String ytSubBadge = "⚡ NEXUS Video · Sin anuncios · "
            + (NexusVipEntitlements.isVipUnlocked(this) ? "12 hilos VIP" : "Canal opcional");
        TextView sub = text(ytSubBadge, 11f, 0xFF38BDF8, true);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(sub);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));

        TextView acctBtn = chip(v -> {
            if (account.loggedIn) {
                openChannelId = "";
                activeTab = "account";
                build();
            } else {
                startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_YT_AUTH);
            }
        });
        acctBtn.setText(account.loggedIn ? ("✓ " + shortName(account.name, 14)) : "👤 " + App.t(R.string.yt_login_btn));
        acctBtn.setTextColor(0xFFFFFFFF);
        acctBtn.setBackground(roundedCard(account.loggedIn ? 0x2622C55E : 0x28FF2D55,
            account.loggedIn ? 0x664ADE80 : 0x66FF2D55, dp(18)));
        focusable(acctBtn, dp(18));
        header.addView(acctBtn);

        TextView dlShortcut = chip(v -> startActivity(new Intent(this, DownloadsActivity.class)));
        dlShortcut.setText("⬇");
        dlShortcut.setContentDescription(App.t(R.string.player_downloads));
        dlShortcut.setTextColor(TEXT);
        dlShortcut.setBackground(roundedCard(CARD_HI, BORDER, dp(18)));
        focusable(dlShortcut, dp(18));
        header.addView(dlShortcut);

        col.addView(header);

        // 2) Search Bar (Videos, Channels, Live)
        searchBox = WebActivity.field(this, App.t(R.string.yt_search_hint), InputType.TYPE_CLASS_TEXT);
        searchBox.setSingleLine(true);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchBox.setTextColor(TEXT);
        searchBox.setHintTextColor(MUTED);
        searchBox.setTextSize(sp(16, 14));
        searchBox.setBackground(null);
        searchBox.setPadding(dp(12), dp(10), dp(4), dp(10));
        iconize(searchBox, R.drawable.ic_search, 0xFFFF2D55);
        searchBox.setTextColor(TEXT);
        searchBox.setText(searchQuery);
        searchBox.setSelection(searchQuery.length());
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) {
                String next = e.toString();
                if (next.equals(searchQuery)) return;
                searchQuery = next;
                App.main.removeCallbacks(runSearch);
                App.main.postDelayed(runSearch, DEBOUNCE_MS);
            }
        });
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            App.main.removeCallbacks(runSearch);
            openChannelId = "";
            loadFeedOrSearch("");
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
            return true;
        });

        LinearLayout searchBar = new LinearLayout(this);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackground(roundedCard(CARD, 0x44FF2D55, dp(14)));
        searchBar.setPadding(0, 0, dp(6), 0);
        searchBar.addView(searchBox, new LinearLayout.LayoutParams(0, -2, 1));
        if (!searchQuery.isEmpty()) {
            ImageView clear = iconButton(R.drawable.ic_p_close, App.t(R.string.home_clear), v -> {
                searchQuery = "";
                searchBox.setText("");
                openChannelId = "";
                build();
            });
            searchBar.addView(clear);
        }
        ImageView mic = iconButton(R.drawable.ic_mic, App.t(R.string.search_voice), v -> listen(said -> {
            searchQuery = said;
            searchBox.setText(said);
            searchBox.setSelection(said.length());
            openChannelId = "";
            loadFeedOrSearch("");
        }));
        searchBar.addView(mic);
        LinearLayout.LayoutParams sbl = new LinearLayout.LayoutParams(-1, -2);
        sbl.bottomMargin = dp(8);
        col.addView(searchBar, sbl);

        // 3) Main Tabs Strip
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setPadding(0, dp(2), 0, dp(8));
        for (String[] t : MAIN_TABS) {
            final boolean on = openChannelId.isEmpty() && t[0].equals(activeTab) && searchQuery.trim().length() < 2;
            TextView pill = chip(v -> {
                openChannelId = "";
                searchQuery = "";
                if (searchBox != null) searchBox.setText("");
                activeTab = t[0];
                build();
            });
            pill.setText(t[1]);
            pill.setTextColor(on ? 0xFFFFFFFF : MUTED);
            pill.setBackground(roundedCard(on ? 0x38FF2D55 : CARD, on ? 0xFFFF2D55 : 0x22FFFFFF, dp(18)));
            focusable(pill, dp(18));
            tabRow.addView(pill);
            if (firstCard == null && on) firstCard = pill;
        }

        // Quick Web YouTube button on same row
        TextView webYt = chip(v -> startActivity(WebActivity.open(this, "YouTube Web",
            "https://m.youtube.com/", "https://m.youtube.com/").putExtra("showUrlBar", true)));
        webYt.setText("🌐 Web YouTube");
        webYt.setTextColor(0xFF38BDF8);
        webYt.setBackground(roundedCard(CARD_HI, 0x4438BDF8, dp(18)));
        focusable(webYt, dp(18));
        tabRow.addView(webYt);

        tabScroll.addView(tabRow);
        col.addView(tabScroll);

        // 4) Contextual Sub-filters
        if (searchQuery.trim().length() >= 2 && openChannelId.isEmpty()) {
            addFilterRow(SEARCH_FILTERS, searchFilter, key -> {
                searchFilter = key;
                loadFeedOrSearch("");
            });
        } else if (openChannelId.isEmpty() && "recent".equals(activeTab)) {
            addFilterRow(CATEGORIES, activeCat, key -> {
                activeCat = key;
                build();
            });
            addFilterRow(REGIONS, activeRegion, key -> {
                activeRegion = key;
                build();
            });
        } else if (openChannelId.isEmpty() && "history".equals(activeTab)) {
            addFilterRow(new String[][]{{"hist", "Historial Visto"}, {"wl", "Ver Más Tarde"}},
                historySubWatchLater ? "wl" : "hist",
                key -> {
                    historySubWatchLater = "wl".equals(key);
                    build();
                });
        }

        resultsWrap = new LinearLayout(this);
        resultsWrap.setOrientation(LinearLayout.VERTICAL);
        col.addView(resultsWrap, new LinearLayout.LayoutParams(-1, -2));

        if (!openChannelId.isEmpty()) {
            loadChannelDetailView(openChannelId);
        } else if ("account".equals(activeTab) && searchQuery.trim().length() < 2) {
            renderAccountAndAddonsTab();
        } else {
            loadFeedOrSearch("");
        }

        if (App.tv && firstCard != null && !skipFocus && !firstCard.requestFocus()) {
            col.post(firstCard::requestFocus);
        }
    }

    private void addFilterRow(String[][] opts, String selected, java.util.function.Consumer<String> onPick) {
        if (onPick == null) return;
        HorizontalScrollView sv = new HorizontalScrollView(this);
        sv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, dp(1), 0, dp(6));
        for (String[] o : opts) {
            final boolean on = o[0].equals(selected);
            TextView pill = chip(v -> onPick.accept(o[0]));
            pill.setText(o[1]);
            pill.setTextSize(12f);
            pill.setTextColor(on ? 0xFFFFFFFF : MUTED);
            pill.setBackground(roundedCard(on ? 0x2B38BDF8 : CARD, on ? 0xFF38BDF8 : 0x1EFFFFFF, dp(16)));
            focusable(pill, dp(16));
            row.addView(pill);
        }
        sv.addView(row);
        col.addView(sv);
    }

    // ---- Feed & Search ----

    private void loadFeedOrSearch(String continuation) {
        if (resultsWrap == null || isFinishing()) return;
        final int runId = ++gen;
        final String q = searchQuery == null ? "" : searchQuery.trim();
        final boolean isSearch = q.length() >= 2;
        final String tabKey = "history".equals(activeTab) && historySubWatchLater ? "watch_later" : activeTab;
        final String catKey = activeCat;
        final String regKey = "LOCAL".equals(activeRegion) ? YouTubeEngine.defaultRegionCode() : activeRegion;
        final String filterKey = searchFilter;
        final boolean appending = continuation != null && !continuation.isEmpty();

        if (!appending) {
            nextPage = null;
            resultsWrap.removeAllViews();
            if ("subscriptions".equals(tabKey) && !isSearch && !account.loggedIn) {
                renderLoginPromptCard("Enlaza tu cuenta de YouTube para ver aquí las últimas subidas de tus suscripciones reales.");
            }
            LinearLayout spinRow = new LinearLayout(this);
            spinRow.setGravity(Gravity.CENTER_VERTICAL);
            spinRow.setPadding(0, dp(16), 0, dp(16));
            ProgressBar pb = new ProgressBar(this);
            pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFFF2D55));
            spinRow.addView(pb, new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView lt = text(isSearch ? ("Buscando \"" + q + "\"…") : "Cargando videos…", 13.5f, MUTED, false);
            lt.setPadding(dp(10), 0, 0, 0);
            spinRow.addView(lt);
            resultsWrap.addView(spinRow);
        }

        App.io.execute(() -> {
            YouTubeEngine.FeedResult res = isSearch
                ? YouTubeEngine.search(q, filterKey, continuation)
                : YouTubeEngine.fetchFeed(tabKey, catKey, regKey, continuation);
            runOnUiThread(() -> {
                if (runId != gen || isFinishing() || isDestroyed()) return;
                if (!appending) {
                    resultsWrap.removeAllViews();
                    if ("subscriptions".equals(tabKey) && !isSearch && !account.loggedIn) {
                        renderLoginPromptCard("Enlaza tu cuenta de YouTube para sincronizar todas tus suscripciones y recibir los últimos videos al instante.");
                    }
                    if (!res.sourceLabel.isEmpty()) {
                        TextView src = text("Fuente activa: " + res.sourceLabel + "  ·  0 Anuncios + SponsorBlock", 11.5f, ACCENT_LIGHT, false);
                        src.setPadding(0, dp(2), 0, dp(8));
                        resultsWrap.addView(src);
                    }
                }

                if (!appending && res.videos.isEmpty() && res.channels.isEmpty() && res.posts.isEmpty()) {
                    String msg = !res.error.isEmpty() ? res.error
                        : (isSearch ? ("Sin resultados para \"" + q + "\".")
                        : "posts".equals(tabKey) ? "Aún no hay publicaciones recientes de la comunidad."
                        : "No hay elementos disponibles aquí todavía.");
                    TextView empty = text(msg, 13.5f, MUTED, false);
                    empty.setPadding(dp(14), dp(14), dp(14), dp(14));
                    empty.setBackground(roundedCard(CARD, BORDER, dp(12)));
                    empty.setOnClickListener(v -> loadFeedOrSearch(""));
                    resultsWrap.addView(empty);
                    return;
                }

                if (!res.channels.isEmpty() && (!appending || "channels".equals(tabKey) || "channels".equals(filterKey))) {
                    if (!appending) resultsWrap.addView(heading("Canales", res.channels.size() + " canales"));
                    if ("channels".equals(tabKey) || "channels".equals(filterKey)) {
                        for (YouTubeEngine.ChannelItem ch : res.channels) {
                            resultsWrap.addView(channelCard(ch));
                        }
                    } else {
                        HorizontalScrollView csv = new HorizontalScrollView(this);
                        csv.setHorizontalScrollBarEnabled(false);
                        LinearLayout crow = new LinearLayout(this);
                        crow.setPadding(0, dp(2), 0, dp(10));
                        for (YouTubeEngine.ChannelItem ch : res.channels) {
                            crow.addView(channelPillCard(ch));
                        }
                        csv.addView(crow);
                        resultsWrap.addView(csv);
                    }
                }

                if (!res.posts.isEmpty()) {
                    if (!appending) {
                        resultsWrap.addView(heading("Publicaciones", res.posts.size() + " publicaciones"));
                    }
                    renderPostsIntoResults(resultsWrap, res.posts);
                }

                if (!res.videos.isEmpty()) {
                    if (!appending && (!res.channels.isEmpty() || !res.posts.isEmpty())) {
                        resultsWrap.addView(heading("shorts".equals(tabKey) ? "YouTube Shorts" : "Últimos Videos",
                            res.videos.size() + " videos"));
                    }
                    renderVideosIntoResults(resultsWrap, res.videos);
                }

                if (!res.continuation.isEmpty()) {
                    final String nextCont = res.continuation;
                    TextView more = chip(v -> {
                        if (v.getParent() instanceof LinearLayout) ((LinearLayout) v.getParent()).removeView(v);
                        loadFeedOrSearch(nextCont);
                    });
                    more.setText("Cargar más videos ▾");
                    more.setGravity(Gravity.CENTER);
                    more.setTextColor(0xFFFFFFFF);
                    more.setBackground(roundedCard(CARD_HI, 0x66FF2D55, dp(14)));
                    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, dp(48));
                    mlp.topMargin = dp(8);
                    mlp.bottomMargin = dp(12);
                    more.setLayoutParams(mlp);
                    focusable(more, dp(14));
                    resultsWrap.addView(more);
                }
            });
        });
    }

    private void renderVideosIntoResults(LinearLayout target, List<YouTubeEngine.VideoItem> videos) {
        if (target == null) return;
        int cols = App.tv ? 3 : (getResources().getDisplayMetrics().widthPixels >= dp(700) ? 2 : 1);
        if (cols == 1) {
            for (YouTubeEngine.VideoItem v : videos) {
                target.addView(videoCard(v));
            }
            return;
        }
        LinearLayout row = null;
        for (int i = 0; i < videos.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                target.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            View card = videoCard(videos.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(4), 0, dp(4), dp(10));
            row.addView(card, lp);
        }
        if (row != null) {
            int rem = videos.size() % cols;
            if (rem != 0) {
                for (int k = rem; k < cols; k++) {
                    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 1, 1f);
                    sp.setMargins(dp(4), 0, dp(4), 0);
                    row.addView(new View(this), sp);
                }
            }
        }
    }

    // ---- Channel Detail View ----

    private void loadChannelDetailView(String channelId) {
        if (resultsWrap == null || isFinishing()) return;
        final int runId = ++gen;
        resultsWrap.removeAllViews();

        LinearLayout spinRow = new LinearLayout(this);
        spinRow.setGravity(Gravity.CENTER_VERTICAL);
        spinRow.setPadding(0, dp(16), 0, dp(16));
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFFF2D55));
        spinRow.addView(pb, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView lt = text("Cargando canal y últimos videos subidos…", 13.5f, MUTED, false);
        lt.setPadding(dp(10), 0, 0, 0);
        spinRow.addView(lt);
        resultsWrap.addView(spinRow);

        App.io.execute(() -> {
            YouTubeEngine.ChannelDetail cd = YouTubeEngine.fetchChannelDetail(channelId);
            runOnUiThread(() -> {
                if (runId != gen || isFinishing() || isDestroyed()) return;
                resultsWrap.removeAllViews();

                // Back to list pill
                TextView backPill = chip(v -> {
                    openChannelId = "";
                    channelSubTab = "videos";
                    build();
                });
                backPill.setText("← Volver a YouTube");
                backPill.setTextColor(TEXT);
                backPill.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
                LinearLayout.LayoutParams bplp = new LinearLayout.LayoutParams(-2, dp(48));
                bplp.bottomMargin = dp(8);
                backPill.setLayoutParams(bplp);
                focusable(backPill, dp(16));
                resultsWrap.addView(backPill);

                // Channel Header Card
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(roundedCard(CARD_HI, 0x55FF2D55, dp(16)));
                card.setPadding(dp(14), dp(14), dp(14), dp(14));

                if (!cd.info.bannerUrl.isEmpty()) {
                    ImageView banner = new ImageView(this);
                    banner.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    banner.setContentDescription(cd.info.name);
                    LinearLayout.LayoutParams bnLp = new LinearLayout.LayoutParams(-1, dp(96));
                    bnLp.bottomMargin = dp(10);
                    card.addView(banner, bnLp);
                    loadImageNow(banner, cd.info.bannerUrl, null, 720);
                }

                LinearLayout topRow = new LinearLayout(this);
                topRow.setGravity(Gravity.CENTER_VERTICAL);
                ImageView av = new ImageView(this);
                av.setScaleType(ImageView.ScaleType.CENTER_CROP);
                av.setContentDescription(cd.info.name);
                av.setBackground(rounded(CARD, dp(28)));
                topRow.addView(av, new LinearLayout.LayoutParams(dp(56), dp(56)));
                if (!cd.info.avatarUrl.isEmpty()) loadImageNow(av, cd.info.avatarUrl, null, 180);

                LinearLayout meta = new LinearLayout(this);
                meta.setOrientation(LinearLayout.VERTICAL);
                meta.setPadding(dp(12), 0, dp(8), 0);
                meta.addView(text(cd.info.name.isEmpty() ? channelId : cd.info.name, 17f, TEXT, true));
                String subLine = (!cd.info.handle.isEmpty() ? cd.info.handle + " · " : "")
                    + (cd.info.subscribersText.isEmpty() ? "Canal de YouTube" : cd.info.subscribersText);
                meta.addView(text(subLine, 12f, MUTED, false));
                topRow.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));

                final boolean[] isSub = {cd.info.subscribed};
                TextView subBtn = chip(null);
                Runnable styleSub = () -> {
                    subBtn.setText(isSub[0] ? "✓ Suscrito" : "Suscribirse");
                    subBtn.setTextColor(Color.WHITE);
                    subBtn.setBackground(roundedCard(isSub[0] ? 0x2622C55E : 0xFFFF2D55,
                        isSub[0] ? 0xFF4ADE80 : 0xFFFF2D55, dp(18)));
                };
                styleSub.run();
                subBtn.setOnClickListener(v -> requireLoginForAction("suscribirte a este canal", () -> {
                    boolean next = !isSub[0];
                    isSub[0] = next;
                    styleSub.run();
                    App.io.execute(() -> {
                        boolean ok = YouTubeEngine.toggleSubscribeChannel(cd.info, next);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (ok) toast(next ? "✓ Suscrito en tu cuenta YouTube" : "Suscripción cancelada");
                            else toast(next ? "✓ Seguido localmente (reintenta si la API falló)" : "Suscripción quitada");
                        });
                    });
                }));
                focusable(subBtn, dp(18));
                topRow.addView(subBtn);
                card.addView(topRow);

                if (!cd.info.description.isEmpty()) {
                    TextView desc = text(cd.info.description, 12f, MUTED, false);
                    desc.setMaxLines(3);
                    desc.setEllipsize(TextUtils.TruncateAt.END);
                    desc.setPadding(0, dp(8), 0, 0);
                    card.addView(desc);
                }

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
                clp.bottomMargin = dp(10);
                resultsWrap.addView(card, clp);

                // Sub-tabs: Videos | Shorts | Publicaciones
                LinearLayout subTabRow = new LinearLayout(this);
                subTabRow.setPadding(0, 0, 0, dp(10));
                String[][] chTabs = {
                    {"videos", "Videos (" + cd.latest.size() + ")"},
                    {"shorts", "Shorts (" + cd.shorts.size() + ")"},
                    {"posts", "Publicaciones (" + cd.posts.size() + ")"}
                };
                LinearLayout bodySlot = new LinearLayout(this);
                bodySlot.setOrientation(LinearLayout.VERTICAL);

                Runnable renderSubTab = new Runnable() {
                    @Override public void run() {
                        subTabRow.removeAllViews();
                        for (String[] ct : chTabs) {
                            boolean sel = ct[0].equals(channelSubTab);
                            TextView p = chip(v -> {
                                channelSubTab = ct[0];
                                run();
                            });
                            p.setText(ct[1]);
                            p.setTextSize(12f);
                            p.setTextColor(sel ? Color.WHITE : MUTED);
                            p.setBackground(roundedCard(sel ? 0x38FF2D55 : CARD, sel ? 0xFFFF2D55 : BORDER, dp(16)));
                            focusable(p, dp(16));
                            subTabRow.addView(p);
                        }
                        bodySlot.removeAllViews();
                        if ("shorts".equals(channelSubTab)) {
                            if (cd.shorts.isEmpty()) {
                                bodySlot.addView(text("Este canal no tiene Shorts recientes.", 13f, MUTED, false));
                            } else {
                                renderVideosIntoResults(bodySlot, cd.shorts);
                            }
                        } else if ("posts".equals(channelSubTab)) {
                            if (cd.posts.isEmpty()) {
                                bodySlot.addView(text("Este canal no tiene publicaciones de comunidad visibles.", 13f, MUTED, false));
                            } else {
                                renderPostsIntoResults(bodySlot, cd.posts);
                            }
                        } else {
                            if (cd.latest.isEmpty()) {
                                bodySlot.addView(text("No se encontraron videos públicos recientes en este canal.", 13f, MUTED, false));
                            } else {
                                renderVideosIntoResults(bodySlot, cd.latest);
                            }
                        }
                    }
                };
                resultsWrap.addView(subTabRow);
                resultsWrap.addView(bodySlot, new LinearLayout.LayoutParams(-1, -2));
                renderSubTab.run();
            });
        });
    }

    // ---- Account & Pre-configured YouTube Addons Tab ----

    private void renderAccountAndAddonsTab() {
        resultsWrap.removeAllViews();

        // 1) Account Card
        LinearLayout acctCard = new LinearLayout(this);
        acctCard.setOrientation(LinearLayout.VERTICAL);
        acctCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        acctCard.setBackground(roundedCard(CARD_HI, account.loggedIn ? 0x664ADE80 : 0x66FF2D55, dp(16)));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        if (!account.avatarUrl.isEmpty()) {
            ImageView av = new ImageView(this);
            av.setScaleType(ImageView.ScaleType.CENTER_CROP);
            av.setContentDescription(account.name);
            top.addView(av, new LinearLayout.LayoutParams(dp(48), dp(48)));
            loadImageNow(av, account.avatarUrl, null, 140);
        }
        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setPadding(account.avatarUrl.isEmpty() ? 0 : dp(12), 0, 0, 0);
        infoCol.addView(text(account.loggedIn ? ("Cuenta enlazada: " + account.name) : "Enlazar Cuenta de YouTube", 16f, TEXT, true));
        infoCol.addView(text(account.loggedIn
            ? ((account.handle.isEmpty() ? "Sesión activa vía cookies Google/YouTube" : account.handle) + " · Suscripciones, Historial, Likes y Comentarios activos")
            : "Inicia sesión para comentar, dar Me gusta, guardar videos en Ver Más Tarde, gestionar suscripciones y administrar tu cuenta de YouTube.",
            12f, MUTED, false));
        top.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1));
        acctCard.addView(top);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(12), 0, 0);

        TextView loginBtn = chip(v -> startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_YT_AUTH));
        loginBtn.setText(account.loggedIn ? "Cambiar / Re-enlazar" : "Iniciar Sesión YouTube");
        loginBtn.setTextColor(Color.WHITE);
        loginBtn.setBackground(roundedCard(0xFFFF2D55, 0xFFFF2D55, dp(16)));
        focusable(loginBtn, dp(16));
        if (firstCard == null) firstCard = loginBtn;
        btnRow.addView(loginBtn);

        if (account.loggedIn) {
            TextView unlinkBtn = chip(v -> {
                YouTubeEngine.signOut();
                toast(App.t(R.string.yt_login_unlink));
                build();
            });
            unlinkBtn.setText(R.string.yt_login_unlink);
            unlinkBtn.setTextColor(0xFFFCA5A5);
            unlinkBtn.setBackground(roundedCard(CARD, 0x55EF4444, dp(16)));
            focusable(unlinkBtn, dp(16));
            btnRow.addView(unlinkBtn);
        }
        acctCard.addView(btnRow);

        // Export cookies.txt + YouTubio ElfHosted 1-click config
        LinearLayout ytubioRow = new LinearLayout(this);
        ytubioRow.setOrientation(LinearLayout.HORIZONTAL);
        ytubioRow.setPadding(0, dp(8), 0, 0);

        TextView openYtubio = chip(v -> {
            String cookiesTxt = YouTubeEngine.exportNetscapeCookies();
            if (!cookiesTxt.isEmpty()) {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("youtube_cookies.txt", cookiesTxt));
                toast("✓ cookies.txt copiado al portapapeles — pégalo en YouTubio si deseas sincronizar Stremio");
            }
            startActivity(WebActivity.open(this, "YouTubio ElfHosted",
                "https://youtubio.elfhosted.com/", "https://youtubio.elfhosted.com/").putExtra("showUrlBar", true));
        });
        openYtubio.setText("⚙ Configurar YouTubio ElfHosted");
        openYtubio.setTextColor(0xFF38BDF8);
        openYtubio.setBackground(roundedCard(CARD, 0x5538BDF8, dp(16)));
        focusable(openYtubio, dp(16));
        ytubioRow.addView(openYtubio);
        acctCard.addView(ytubioRow);

        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.bottomMargin = dp(12);
        resultsWrap.addView(acctCard, alp);

        // 1b) Full YouTube Account & Studio Management Portals
        resultsWrap.addView(heading("Administrar mi cuenta de YouTube", "Como en la app oficial, con tu sesión actual"));
        String[][] portals = {
            {"Mi cuenta Google", "Seguridad, datos y privacidad de tu cuenta", "https://myaccount.google.com/"},
            {"Mi canal / Tú", "Perfil, actividad y accesos rápidos de YouTube", "https://m.youtube.com/feed/you"},
            {"YouTube Studio", "Videos, estadísticas, comentarios y monetización", "https://studio.youtube.com/"},
            {"Mis suscripciones", "Administra los canales que sigues y notificaciones", "https://m.youtube.com/feed/subscriptions"},
            {"Playlists y Ver Más Tarde", "Listas de reproducción guardadas y creadas", "https://m.youtube.com/feed/library"},
            {"Historial", "Administra o pausa tu historial de reproducción", "https://m.youtube.com/feed/history"},
            {"Videos que me gustaron", "Tu colección completa de Me gusta", "https://m.youtube.com/playlist?list=LL"},
            {"YouTube completo", "Abre la versión web completa con tu cuenta", "https://m.youtube.com/"}
        };
        for (String[] portal : portals) {
            final String pTitle = portal[0];
            final String pSub = portal[1];
            final String pUrl = portal[2];
            addAddonStatusRow(pTitle, pSub, true, () ->
                startActivity(WebActivity.open(this, pTitle, pUrl, pUrl).putExtra("showUrlBar", true)), "ABRIR →");
        }

        // 2) SponsorBlock Auto-Skip Setting
        final boolean[] sbOn = {App.prefs.getBoolean("ytSponsorBlock", true)};
        LinearLayout sbCard = new LinearLayout(this);
        sbCard.setGravity(Gravity.CENTER_VERTICAL);
        sbCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        sbCard.setBackground(roundedCard(CARD, BORDER, dp(14)));
        sbCard.setMinimumHeight(dp(56));
        LinearLayout sbInfo = new LinearLayout(this);
        sbInfo.setOrientation(LinearLayout.VERTICAL);
        sbInfo.addView(text("SponsorBlock · Auto-Saltar Patrocinios", 14f, TEXT, true));
        sbInfo.addView(text("Omite segmentos patrocinados, intros y rellenos automáticamente al reproducir", 11.5f, MUTED, false));
        sbCard.addView(sbInfo, new LinearLayout.LayoutParams(0, -2, 1));
        TextView sbBadge = text(sbOn[0] ? "ACTIVO" : "MANUAL", 11.5f, sbOn[0] ? 0xFF4ADE80 : MUTED, true);
        sbCard.addView(sbBadge);
        sbCard.setOnClickListener(v -> {
            sbOn[0] = !sbOn[0];
            App.prefs.edit().putBoolean("ytSponsorBlock", sbOn[0]).apply();
            sbBadge.setText(sbOn[0] ? "ACTIVO" : "MANUAL");
            sbBadge.setTextColor(sbOn[0] ? 0xFF4ADE80 : MUTED);
            toast(sbOn[0] ? "⚡ SponsorBlock auto-skip activado" : "SponsorBlock en modo botón manual");
        });
        focusable(sbCard, dp(14));
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-1, -2);
        sblp.bottomMargin = dp(12);
        resultsWrap.addView(sbCard, sblp);

        // 3) Pre-configured & Active YouTube Engines & Addons Status
        resultsWrap.addView(heading("Motor NEXUS Video & Addons de YouTube", "NEXUS Video · Stremio · Seanime · Kodi · CloudStream"));
        addAddonStatusRow(
            "NEXUS Video · Extractor Nativo HD/4K",
            "Motor principal para reproducción HD/4K, HLS y descargas MP4/M4A (con failover multicliente)",
            true,
            () -> toast("✓ Motor Nativo NEXUS Video activo en YouTube")
        );

        for (StremioAddons.Addon a : StremioAddons.list()) {
            String low = (a.id + " " + a.name + " " + a.manifestUrl).toLowerCase(java.util.Locale.ROOT);
            if (!low.contains("youtub")) continue;
            addAddonStatusRow(a.name, "Stremio · " + a.manifestUrl, a.enabled, () -> {
                StremioAddons.setEnabled(a.manifestUrl, !a.enabled);
                build();
            });
        }

        for (SeanimeExtensions.Extension ext : SeanimeExtensions.list()) {
            if (!"nexus-youtube-adfree".equals(ext.id)) continue;
            addAddonStatusRow(ext.name, "Seanime Provider · " + ext.typeLabel(), ext.enabled, () -> {
                SeanimeExtensions.setEnabled(ext.id, !ext.enabled);
                build();
            });
        }

        for (AddonRepos.PlatformItem bm : AddonRepos.savedExternalBookmarks()) {
            String low = (bm.id + " " + bm.name + " " + bm.sourceUrl).toLowerCase(java.util.Locale.ROOT);
            if (!low.contains("youtub") && !low.contains("invidious") && !low.contains("tubed")) continue;
            addAddonStatusRow(bm.name, bm.platform.toUpperCase(java.util.Locale.ROOT) + " · " + bm.repoName, true, this::openAddons);
        }

        TextView manageAll = chip(v -> openAddons());
        manageAll.setText("Abrir Centro Completo de Addons →");
        manageAll.setGravity(Gravity.CENTER);
        manageAll.setTextColor(0xFFFFFFFF);
        manageAll.setBackground(roundedCard(ACCENT, 0xFF38BDF8, dp(14)));
        LinearLayout.LayoutParams malp = new LinearLayout.LayoutParams(-1, dp(48));
        malp.topMargin = dp(10);
        manageAll.setLayoutParams(malp);
        focusable(manageAll, dp(14));
        resultsWrap.addView(manageAll);
    }

    private void addAddonStatusRow(String name, String sub, boolean enabled, Runnable onClick) {
        addAddonStatusRow(name, sub, enabled, onClick, enabled ? "ACTIVO" : "PAUSADO");
    }

    private void addAddonStatusRow(String name, String sub, boolean enabled, Runnable onClick, String badgeText) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        row.setMinimumHeight(dp(54));
        row.setBackground(roundedCard(CARD, enabled ? 0x444ADE80 : BORDER, dp(12)));
        LinearLayout colInfo = new LinearLayout(this);
        colInfo.setOrientation(LinearLayout.VERTICAL);
        colInfo.addView(text(name, 13.5f, TEXT, true));
        TextView sTv = text(sub, 11f, MUTED, false);
        sTv.setMaxLines(1);
        sTv.setEllipsize(TextUtils.TruncateAt.END);
        colInfo.addView(sTv);
        row.addView(colInfo, new LinearLayout.LayoutParams(0, -2, 1));

        TextView st = text(badgeText, 11f, enabled ? 0xFF4ADE80 : MUTED, true);
        row.addView(st);
        row.setOnClickListener(v -> onClick.run());
        focusable(row, dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);
        resultsWrap.addView(row, lp);
    }

    // ---- Cards ----

    private View videoCard(YouTubeEngine.VideoItem v) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedCard(CARD, v.isPromotedCreator ? 0x88FBBF24 : BORDER, dp(14)));
        card.setPadding(0, 0, 0, dp(10));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.bottomMargin = dp(10);
        card.setLayoutParams(cardLp);
        card.setContentDescription(v.title);

        // 16:9 (or taller Shorts) Thumbnail box + Badges + Duration/LIVE overlay
        FrameLayout thumbBox = new FrameLayout(this);
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setContentDescription(v.title);
        thumb.setBackgroundColor(0xFF0F172A);
        int thumbH = v.isShort ? (App.tv ? dp(210) : dp(248)) : (App.tv ? dp(156) : dp(196));
        thumbBox.addView(thumb, new FrameLayout.LayoutParams(-1, thumbH));
        loadImage(thumb, v.bestThumb(), null, 540);

        if (v.isPromotedCreator) {
            TextView promo = text("⭐ @InoelNexus", 10.5f, 0xFF0F172A, true);
            promo.setPadding(dp(8), dp(3), dp(8), dp(3));
            promo.setBackground(rounded(0xFFFBBF24, dp(8)));
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            plp.setMargins(dp(8), dp(8), dp(8), dp(8));
            thumbBox.addView(promo, plp);
        }

        if (v.isShort) {
            TextView shBadge = text("⚡ SHORT", 10.5f, Color.WHITE, true);
            shBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
            shBadge.setBackground(rounded(0xDDFF2D55, dp(8)));
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            slp.setMargins(dp(8), dp(8), dp(8), dp(8));
            thumbBox.addView(shBadge, slp);
        }

        if (!v.durationText.isEmpty()) {
            TextView dur = text(v.durationText, 11f, Color.WHITE, true);
            dur.setPadding(dp(7), dp(3), dp(7), dp(3));
            dur.setBackground(rounded(v.isLive ? 0xDDE11D48 : 0xCC000000, dp(6)));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            dlp.setMargins(dp(8), dp(8), dp(8), dp(8));
            thumbBox.addView(dur, dlp);
        }
        card.addView(thumbBox, new LinearLayout.LayoutParams(-1, thumbH));

        // Title + Channel Meta
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(dp(12), dp(10), dp(12), dp(6));

        if (!v.channelAvatar.isEmpty()) {
            ImageView cav = new ImageView(this);
            cav.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cav.setContentDescription(v.channelName);
            cav.setBackground(rounded(CARD_HI, dp(18)));
            LinearLayout.LayoutParams calp = new LinearLayout.LayoutParams(dp(36), dp(36));
            calp.rightMargin = dp(10);
            body.addView(cav, calp);
            loadImage(cav, v.channelAvatar, null, 96);
        }

        LinearLayout txtCol = new LinearLayout(this);
        txtCol.setOrientation(LinearLayout.VERTICAL);
        TextView tvTitle = text(v.title, 14.5f, TEXT, true);
        tvTitle.setMaxLines(2);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        txtCol.addView(tvTitle);

        StringBuilder metaSb = new StringBuilder();
        if (!v.channelName.isEmpty()) metaSb.append(v.channelName);
        if (!v.viewsText.isEmpty()) metaSb.append(metaSb.length() > 0 ? " · " : "").append(v.viewsText);
        if (!v.publishedText.isEmpty()) metaSb.append(metaSb.length() > 0 ? " · " : "").append(v.publishedText);
        if (metaSb.length() > 0) {
            TextView tvMeta = text(metaSb.toString(), 11.5f, MUTED, false);
            tvMeta.setMaxLines(1);
            tvMeta.setEllipsize(TextUtils.TruncateAt.END);
            tvMeta.setPadding(0, dp(3), 0, 0);
            txtCol.addView(tvMeta);
        }
        body.addView(txtCol, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(body);

        // Quick Actions Row (Play, Info & Comments, TV Cast, Download, Channel, Watch Later)
        HorizontalScrollView actScroll = new HorizontalScrollView(this);
        actScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        acts.setPadding(dp(10), dp(2), dp(10), 0);

        TextView playBtn = miniAction("▶ Ver", 0xFFFF2D55, true, btn -> playVideo(v));
        acts.addView(playBtn);

        TextView infoBtn = miniAction("Info / Comentar", 0xFF34D399, false, btn -> showVideoDetailDialog(v));
        infoBtn.setContentDescription("Descripción, likes y comentarios");
        acts.addView(infoBtn);

        final boolean[] cardLiked = {false};
        LinearLayout likeQuick = makeThumbButton(R.drawable.ic_thumb_up_outline, "", TEXT, null);
        likeQuick.setContentDescription("Me gusta");
        likeQuick.setOnClickListener(btn -> requireLoginForAction("dar Me gusta", () -> {
            cardLiked[0] = !cardLiked[0];
            String action = cardLiked[0] ? "LIKE" : "INDIFFERENT";
            updateThumbButton(likeQuick, cardLiked[0] ? R.drawable.ic_thumb_up_filled : R.drawable.ic_thumb_up_outline,
                "", cardLiked[0] ? 0xFF4ADE80 : TEXT, cardLiked[0] ? 0x2622C55E : CARD_HI, cardLiked[0] ? 0xFF4ADE80 : BORDER);
            App.io.execute(() -> {
                boolean ok = YouTubeEngine.likeVideo(v.videoId, action);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        toast(ok ? (cardLiked[0] ? "Me gusta guardado en YouTube" : "Me gusta quitado") : "No se pudo actualizar Me gusta");
                    }
                });
            });
        }));
        acts.addView(likeQuick);

        TextView tvBtn = miniAction("📺 TV", 0xFF818CF8, false, btn -> castVideo(v));
        tvBtn.setContentDescription("Transmitir a la TV");
        acts.addView(tvBtn);

        TextView dlBtn = miniAction("⬇", 0xFF38BDF8, false, btn -> downloadVideoDialog(v));
        dlBtn.setContentDescription("Descargar video");
        acts.addView(dlBtn);

        if (!v.channelId.isEmpty()) {
            TextView chBtn = miniAction("Canal", TEXT, false, btn -> {
                openChannelId = v.channelId;
                channelSubTab = "videos";
                build();
            });
            acts.addView(chBtn);
        }

        final boolean[] inWl = {YouTubeEngine.isInWatchLater(v.videoId)};
        TextView wlBtn = miniAction(inWl[0] ? "✓ Guardado" : "+ Lista", inWl[0] ? 0xFF4ADE80 : MUTED, false, btn -> {
            inWl[0] = YouTubeEngine.toggleWatchLater(v);
            ((TextView) btn).setText(inWl[0] ? "✓ Guardado" : "+ Lista");
            ((TextView) btn).setTextColor(inWl[0] ? 0xFF4ADE80 : MUTED);
            toast(inWl[0] ? "Guardado en Ver Más Tarde" : "Quitado de Ver Más Tarde");
        });
        wlBtn.setContentDescription("Guardar en Ver más tarde");
        acts.addView(wlBtn);

        actScroll.addView(acts);
        card.addView(actScroll);

        card.setOnClickListener(view -> playVideo(v));
        card.setOnLongClickListener(view -> {
            showVideoActionSheet(v);
            return true;
        });
        focusable(card, dp(14));
        if (firstCard == null && App.tv) firstCard = card;
        return card;
    }

    private TextView miniAction(String label, int color, boolean filled, View.OnClickListener click) {
        TextView t = text(label, 12f, filled ? Color.WHITE : color, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(48));
        t.setMinWidth(dp(48));
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        t.setBackground(roundedCard(filled ? color : CARD_HI, filled ? color : BORDER, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        t.setLayoutParams(lp);
        t.setOnClickListener(click);
        focusable(t, dp(12));
        return t;
    }

    private LinearLayout makeThumbButton(int iconRes, String label, int color, View.OnClickListener click) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        box.setMinimumHeight(dp(48));
        box.setMinimumWidth(dp(48));
        box.setPadding(dp(12), dp(6), dp(12), dp(6));
        box.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        box.setLayoutParams(lp);
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(color);
        iv.setContentDescription(label.isEmpty() ? "Valoración" : label);
        box.addView(iv, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView tv = text(label, 12f, color, true);
        tv.setPadding(label.isEmpty() ? 0 : dp(6), 0, 0, 0);
        tv.setVisibility(label.isEmpty() ? View.GONE : View.VISIBLE);
        box.addView(tv);
        if (click != null) box.setOnClickListener(click);
        focusable(box, dp(12));
        return box;
    }

    private void updateThumbButton(LinearLayout box, int iconRes, String label, int tintColor, int bgColor, int strokeColor) {
        if (box == null || box.getChildCount() < 2) return;
        ImageView iv = (ImageView) box.getChildAt(0);
        TextView tv = (TextView) box.getChildAt(1);
        iv.setImageResource(iconRes);
        iv.setColorFilter(tintColor);
        tv.setText(label);
        tv.setTextColor(tintColor);
        tv.setPadding(label.isEmpty() ? 0 : dp(6), 0, 0, 0);
        tv.setVisibility(label.isEmpty() ? View.GONE : View.VISIBLE);
        box.setBackground(roundedCard(bgColor, strokeColor, dp(12)));
    }

    private View channelCard(YouTubeEngine.ChannelItem c) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(roundedCard(CARD, BORDER, dp(14)));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(8);
        card.setLayoutParams(clp);

        ImageView av = new ImageView(this);
        av.setScaleType(ImageView.ScaleType.CENTER_CROP);
        av.setContentDescription(c.name);
        av.setBackground(rounded(CARD_HI, dp(24)));
        card.addView(av, new LinearLayout.LayoutParams(dp(48), dp(48)));
        if (!c.avatarUrl.isEmpty()) loadImage(av, c.avatarUrl, null, 128);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(12), 0, dp(8), 0);
        info.addView(text(c.name, 14.5f, TEXT, true));
        String sub = (!c.subscribersText.isEmpty() ? c.subscribersText : c.handle)
            + (!c.videoCountText.isEmpty() ? " · " + c.videoCountText : "");
        if (!sub.isEmpty()) info.addView(text(sub, 11.5f, MUTED, false));
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView openBtn = text("Ver Canal →", 12f, 0xFFFF2D55, true);
        card.addView(openBtn);
        card.setOnClickListener(v -> {
            openChannelId = c.channelId;
            build();
        });
        focusable(card, dp(14));
        return card;
    }

    private View channelPillCard(YouTubeEngine.ChannelItem c) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        card.setBackground(roundedCard(CARD_HI, BORDER, dp(14)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(92), -2);
        lp.rightMargin = dp(8);
        card.setLayoutParams(lp);

        ImageView av = new ImageView(this);
        av.setScaleType(ImageView.ScaleType.CENTER_CROP);
        av.setContentDescription(c.name);
        av.setBackground(rounded(CARD, dp(22)));
        card.addView(av, new LinearLayout.LayoutParams(dp(44), dp(44)));
        if (!c.avatarUrl.isEmpty()) loadImage(av, c.avatarUrl, null, 128);

        TextView nm = text(c.name, 11.5f, TEXT, true);
        nm.setGravity(Gravity.CENTER);
        nm.setMaxLines(1);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        nm.setPadding(0, dp(6), 0, 0);
        card.addView(nm);

        card.setOnClickListener(v -> {
            openChannelId = c.channelId;
            build();
        });
        focusable(card, dp(14));
        return card;
    }

    // ---- Playback & Multi-Quality Downloads ----

    private void showVideoActionSheet(YouTubeEngine.VideoItem v) {
        List<String> opts = new ArrayList<>();
        opts.add("▶ Reproducir Sin Anuncios");
        opts.add("💬 Ver Descripción y Comentarios");
        opts.add("📡 Transmitir a la TV");
        opts.add("⬇ Descargar Video / Audio");
        if (!v.channelId.isEmpty()) opts.add("📺 Ver Canal (" + v.channelName + ")");
        opts.add(YouTubeEngine.isInWatchLater(v.videoId) ? "✓ Quitar de Ver Más Tarde" : "⏰ Guardar para Ver Más Tarde");
        opts.add("🌐 Abrir en Web Sin Anuncios");
        new AlertDialog.Builder(this)
            .setTitle(v.title)
            .setItems(opts.toArray(new String[0]), (d, which) -> {
                String sel = opts.get(which);
                if (sel.startsWith("▶")) playVideo(v);
                else if (sel.startsWith("💬")) showVideoDetailDialog(v);
                else if (sel.startsWith("📡")) castVideo(v);
                else if (sel.startsWith("⬇")) downloadVideoDialog(v);
                else if (sel.startsWith("📺")) { openChannelId = v.channelId; channelSubTab = "videos"; build(); }
                else if (sel.startsWith("🌐")) {
                    startActivity(WebActivity.open(this, "YouTube",
                        "https://m.youtube.com/watch?v=" + v.videoId,
                        "https://m.youtube.com/watch?v=" + v.videoId));
                } else {
                    boolean added = YouTubeEngine.toggleWatchLater(v);
                    toast(added ? "Guardado en Ver Más Tarde" : "Quitado de Ver Más Tarde");
                }
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private void requireLoginForAction(String reason, Runnable onAuthed) {
        if (YouTubeEngine.isLoggedIn()) {
            onAuthed.run();
            return;
        }
        synchronized (pendingPostAuthQueue) {
            if (onAuthed != null) pendingPostAuthQueue.add(onAuthed);
        }
        new AlertDialog.Builder(this)
            .setTitle("🔐 Inicia sesión en YouTube")
            .setMessage("Para " + reason + ", primero inicia sesión con tu cuenta de Google/YouTube.")
            .setPositiveButton("Iniciar sesión", (d, w) ->
                startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_YT_AUTH))
            .setNegativeButton(R.string.home_close, (d, w) -> {
                synchronized (pendingPostAuthQueue) { pendingPostAuthQueue.clear(); }
            })
            .setOnCancelListener(d -> {
                synchronized (pendingPostAuthQueue) { pendingPostAuthQueue.clear(); }
            })
            .show();
    }

    private boolean requireLoginThen(YouTubeEngine.VideoItem v, String action, Runnable onAuthed) {
        if (!YouTubeEngine.requiresLoginForOpenVideo()) {
            onAuthed.run();
            return true;
        }
        pendingAuthVideo = v;
        pendingAuthAction = action;
        new AlertDialog.Builder(this)
            .setTitle("🔐 Inicio de sesión obligatorio")
            .setMessage("Para abrir videos de YouTube sin bloqueos ni errores, primero inicia sesión con tu cuenta de Google/YouTube. Tu sesión quedará guardada para siempre.")
            .setPositiveButton("Iniciar sesión en YouTube", (d, w) ->
                startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_YT_AUTH))
            .setNegativeButton(R.string.home_close, (d, w) -> {
                pendingAuthVideo = null;
                pendingAuthAction = "";
            })
            .setOnCancelListener(d -> {
                pendingAuthVideo = null;
                pendingAuthAction = "";
            })
            .show();
        return false;
    }

    private void castVideo(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        if (YouTubeEngine.requiresLoginForOpenVideo()) {
            requireLoginThen(v, "cast", () -> castVideo(v));
            return;
        }
        YouTubeEngine.recordLocalHistory(v);
        resolveWithProgress(v.videoId, "Preparando transmisión a TV…", bundle -> {
            String title = !bundle.title.isEmpty() ? bundle.title : v.title;
            String playUrl = !bundle.bestPlayUrl.isEmpty() ? bundle.bestPlayUrl : "";
            Cast.castDirect(this, title, playUrl, "{}", false, null, null);
        });
    }

    private void playVideo(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        if (YouTubeEngine.requiresLoginForOpenVideo()) {
            requireLoginThen(v, "play", () -> playVideo(v));
            return;
        }
        YouTubeEngine.recordLocalHistory(v);
        resolveWithProgress(v.videoId, "Preparando stream sin anuncios…", bundle -> {
            if (bundle.bestPlayUrl.isEmpty()) {
                new AlertDialog.Builder(this)
                    .setTitle(v.title)
                    .setMessage(bundle.error.isEmpty() ? "No se pudo extraer el video directo." : bundle.error)
                    .setPositiveButton("Abrir Web Sin Anuncios", (d, w) -> startActivity(
                        WebActivity.open(this, "YouTube",
                            "https://m.youtube.com/watch?v=" + v.videoId,
                            "https://m.youtube.com/watch?v=" + v.videoId)))
                    .setNegativeButton(R.string.home_close, null)
                    .show();
                return;
            }
            startActivity(buildPlayIntent(this, v, bundle));
        });
    }

    static Intent buildPlayIntent(android.content.Context ctx, YouTubeEngine.VideoItem v, YouTubeEngine.PlaybackBundle bundle) {
        Intent in = new Intent(ctx, PlayerActivity.class);
        String vid = !bundle.videoId.isEmpty() ? bundle.videoId : (v != null ? v.videoId : "");
        String title = !bundle.title.isEmpty() ? bundle.title : (v != null ? v.title : "YouTube");
        String thumb = !bundle.thumbnail.isEmpty() ? bundle.thumbnail : (v != null ? v.bestThumb() : "");
        in.putExtra("url", bundle.bestPlayUrl);
        in.putExtra("mime", bundle.bestPlayMime);
        if (!bundle.bestPlayAudioUrl.isEmpty()) {
            in.putExtra("ytAudioUrl", bundle.bestPlayAudioUrl);
        }
        if (!bundle.bestPlayAudioLabel.isEmpty()) {
            in.putExtra("ytAudioLabel", bundle.bestPlayAudioLabel);
        }
        in.putExtra("ytId", vid);
        in.putExtra("ytLive", (v != null && v.isLive) || bundle.isLive);
        in.putExtra("title", title);
        in.putExtra("pageTitle", title);
        in.putExtra("site", bundle.sourceUsed.isEmpty() ? "YouTube" : bundle.sourceUsed);
        in.putExtra("siteUrl", "https://www.youtube.com");
        in.putExtra("pageUrl", "https://www.youtube.com/watch?v=" + vid);
        in.putExtra("image", thumb);

        String bestHeaders = "{}";
        int bestHeight = 1080;
        long bestSizeBytes = 0L;
        String effectiveUrl = bundle.bestPlayUrl;
        String effectiveMime = bundle.bestPlayMime;
        String effectiveAudio = bundle.bestPlayAudioUrl;
        boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(ctx);

        for (YouTubeEngine.StreamOption so : bundle.streams) {
            if (effectiveUrl.equals(so.url)) {
                if (so.headersJson != null && !so.headersJson.isEmpty()) bestHeaders = so.headersJson;
                if (so.height > 0) bestHeight = so.height;
                if (so.sizeBytes > 0L) bestSizeBytes = so.sizeBytes;
                break;
            }
        }
        if (!vipUnlocked && bestHeight > NexusVipEntitlements.FREE_MAX_VIDEO_HEIGHT) {
            YouTubeEngine.StreamOption hdFallback = null;
            for (YouTubeEngine.StreamOption so : bundle.streams) {
                if (so == null || so.url.isEmpty() || so.verifiedDead || so.isAudioOnly) continue;
                if (so.height > 0 && so.height <= NexusVipEntitlements.FREE_MAX_VIDEO_HEIGHT) {
                    if (hdFallback == null || so.height > hdFallback.height) hdFallback = so;
                }
            }
            if (hdFallback != null) {
                effectiveUrl = hdFallback.url;
                effectiveMime = hdFallback.mime;
                if (!hdFallback.audioUrl.isEmpty()) effectiveAudio = hdFallback.audioUrl;
                bestHeight = hdFallback.height;
                bestSizeBytes = hdFallback.sizeBytes;
                if (hdFallback.headersJson != null && !hdFallback.headersJson.isEmpty()) bestHeaders = hdFallback.headersJson;
                in.putExtra("url", effectiveUrl);
                in.putExtra("mime", effectiveMime);
                if (!effectiveAudio.isEmpty()) in.putExtra("ytAudioUrl", effectiveAudio);
            }
        }
        if ("{}".equals(bestHeaders)) {
            bestHeaders = YouTubeEngine.headersJsonForStreamUrl(effectiveUrl, "");
        }
        if (bestSizeBytes > 0L) in.putExtra("ytSizeBytes", bestSizeBytes);
        in.putExtra("headers", bestHeaders);
        in.putExtra("ytHeight", bestHeight);

        String chId = v != null && !v.channelId.isEmpty() ? v.channelId : bundle.channelId;
        String chName = v != null && !v.channelName.isEmpty() ? v.channelName : bundle.channelName;
        if (!chId.isEmpty()) in.putExtra("ytChannelId", chId);
        if (!chName.isEmpty()) in.putExtra("ytChannelName", chName);

        List<PlaybackFailoverManager.SourceCandidate> cands = new ArrayList<>();
        for (YouTubeEngine.StreamOption so : bundle.streams) {
            PlaybackFailoverManager.SourceCandidate sc = PlaybackFailoverManager.candidateFromYouTubeStream(
                so, bundle.subtitles);
            if (sc != null) cands.add(sc);
        }
        if (!cands.isEmpty()) {
            PlaybackFailoverManager.FailoverSession fs = PlaybackFailoverManager.registerSession(
                title, "", "", false, 0, 0, false, false, vid, cands);
            in.putExtra("failoverId", fs.id);
        }

        ArrayList<String> subs = new ArrayList<>();
        ArrayList<String> subLabels = new ArrayList<>();
        ArrayList<String> subLangs = new ArrayList<>();
        for (YouTubeEngine.SubTrack st : bundle.subtitles) {
            if (!st.url.isEmpty()) {
                subs.add(st.url);
                subLabels.add(st.label != null ? st.label : "");
                subLangs.add(st.langCode != null ? st.langCode : "");
            }
        }

        // Deduplicated multi-language / auto-dubbed audio tracks for live PlayerActivity audio switching
        java.util.Map<String, YouTubeEngine.AudioTrackOption> distinctAuds = new java.util.LinkedHashMap<>();
        for (YouTubeEngine.AudioTrackOption ao : bundle.audioTracks) {
            if (ao == null || ao.url.isEmpty() || ao.verifiedDead) continue;
            String key = (ao.langCode == null ? "" : ao.langCode.toLowerCase(Locale.ROOT))
                + "|" + (ao.label == null ? "" : ao.label.toLowerCase(Locale.ROOT));
            YouTubeEngine.AudioTrackOption prev = distinctAuds.get(key);
            if (prev == null || ("m4a".equalsIgnoreCase(ao.ext) && !"m4a".equalsIgnoreCase(prev.ext))) {
                distinctAuds.put(key, ao);
            }
        }
        ArrayList<String> aUrls = new ArrayList<>();
        ArrayList<String> aMimes = new ArrayList<>();
        ArrayList<String> aLangs = new ArrayList<>();
        ArrayList<String> aLabels = new ArrayList<>();
        for (YouTubeEngine.AudioTrackOption ao : distinctAuds.values()) {
            aUrls.add(ao.url);
            aMimes.add(ao.mime != null && !ao.mime.isEmpty() ? ao.mime : "audio/mp4");
            aLangs.add(ao.langCode != null ? ao.langCode : "");
            aLabels.add(ao.label != null && !ao.label.isEmpty() ? ao.label : "Audio");
        }

        // Guard Android Binder limit (~1MB shared across transaction): spill large URL lists in memory
        int totalStrings = subs.size() + aUrls.size();
        int approxChars = 0;
        for (String s : subs) approxChars += s.length();
        for (String s : aUrls) approxChars += s.length();
        boolean oversizedForBinder = totalStrings > 48 || approxChars > 96_000;
        String payloadId = YouTubeEngine.registerPlaybackPayload(subs, subLabels, subLangs, aUrls, aMimes, aLangs, aLabels);
        in.putExtra("ytPayloadId", payloadId);
        if (!oversizedForBinder) {
            in.putStringArrayListExtra("subs", subs);
            in.putStringArrayListExtra("subLabels", subLabels);
            in.putStringArrayListExtra("subLangs", subLangs);
            if (!aUrls.isEmpty()) {
                in.putStringArrayListExtra("ytAudioUrls", aUrls);
                in.putStringArrayListExtra("ytAudioMimes", aMimes);
                in.putStringArrayListExtra("ytAudioLangs", aLangs);
                in.putStringArrayListExtra("ytAudioLabels", aLabels);
            }
        }
        return in;
    }

    private void downloadVideoDialog(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        if (YouTubeEngine.requiresLoginForOpenVideo()) {
            requireLoginForAction("descargar este video de YouTube", () -> downloadVideoDialog(v));
            return;
        }
        resolveWithProgress(v.videoId, "Extrayendo calidades, pistas de audio, subtítulos y tamaños…", bundle -> {
            List<YouTubeEngine.StreamOption> videoOpts = YouTubeEngine.filterVideoDownloadOptions(bundle.streams);
            List<YouTubeEngine.StreamOption> audioOpts = YouTubeEngine.filterAudioDownloadOptions(bundle.streams);
            List<YouTubeEngine.SubTrack> subOpts = bundle.subtitles;
            if (videoOpts.isEmpty() && audioOpts.isEmpty() && subOpts.isEmpty()) {
                toast("No se encontraron enlaces descargables para este video.");
                return;
            }

            boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(this);
            int maxThreads = NexusVipEntitlements.effectiveDownloadThreads(this);
            String speedLabel = vipUnlocked ? "Velocidad ilimitada" : "Máx 50 MB/s";
            String srcTag = bundle.sourceUsed.isEmpty() ? "NEXUS Video" : bundle.sourceUsed;
            String baseName = v.title.isEmpty() ? ("YouTube_" + v.videoId) : v.title;

            LinearLayout container = new LinearLayout(this);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setBackgroundColor(BG);
            container.setPadding(dp(14), dp(12), dp(14), dp(8));

            TextView metaInfo = new TextView(this);
            metaInfo.setText("Fuente: " + srcTag + " · " + maxThreads + " hilos · " + speedLabel);
            metaInfo.setTextColor(MUTED);
            metaInfo.setTextSize(12f);
            metaInfo.setPadding(dp(2), 0, dp(2), dp(10));
            container.addView(metaInfo);

            // Category Tabs: Video | Audio | Subtitulos
            LinearLayout tabRow = new LinearLayout(this);
            tabRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams tabRowLp = new LinearLayout.LayoutParams(-1, -2);
            tabRowLp.bottomMargin = dp(10);
            container.addView(tabRow, tabRowLp);

            TextView tabVideo = new TextView(this);
            TextView tabAudio = new TextView(this);
            TextView tabSubs = new TextView(this);
            tabVideo.setText("🎬 Video (" + videoOpts.size() + ")");
            tabAudio.setText("🎵 Audio (" + audioOpts.size() + ")");
            tabSubs.setText("💬 Subs (" + subOpts.size() + ")");
            TextView[] tabs = new TextView[]{tabVideo, tabAudio, tabSubs};
            for (int i = 0; i < tabs.length; i++) {
                TextView tb = tabs[i];
                tb.setGravity(Gravity.CENTER);
                tb.setTextSize(12.5f);
                tb.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tb.setPadding(dp(6), dp(10), dp(6), dp(10));
                tb.setMinimumHeight(dp(44));
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (i < tabs.length - 1) tlp.rightMargin = dp(6);
                tabRow.addView(tb, tlp);
                focusable(tb, dp(10));
            }

            ScrollView sv = new ScrollView(this);
            LinearLayout listBox = new LinearLayout(this);
            listBox.setOrientation(LinearLayout.VERTICAL);
            sv.addView(listBox);
            container.addView(sv, new LinearLayout.LayoutParams(-1, dp(320)));

            final AlertDialog[] dlgRef = new AlertDialog[1];
            final int[] activeCat = new int[]{ !videoOpts.isEmpty() ? 0 : (!audioOpts.isEmpty() ? 1 : 2) };

            Runnable renderCategory = new Runnable() {
                @Override
                public void run() {
                    for (int i = 0; i < tabs.length; i++) {
                        boolean sel = i == activeCat[0];
                        tabs[i].setBackground(roundedCard(sel ? ACCENT : CARD, sel ? ACCENT_LIGHT : BORDER, dp(10)));
                        tabs[i].setTextColor(sel ? 0xFFFFFFFF : MUTED);
                    }
                    listBox.removeAllViews();

                    if (activeCat[0] == 0) {
                        if (videoOpts.isEmpty()) {
                            TextView empty = new TextView(YouTubeActivity.this);
                            empty.setText("No hay pistas de video directas disponibles.");
                            empty.setTextColor(MUTED);
                            empty.setPadding(dp(8), dp(16), dp(8), dp(16));
                            listBox.addView(empty);
                            return;
                        }
                        for (YouTubeEngine.StreamOption opt : videoOpts) {
                            boolean locked4k = !vipUnlocked && NexusVipEntitlements.isQualityBlockedForPlan(false, opt.height, opt.label);
                            String sizeText = opt.sizeBytes > 0L
                                ? ((opt.sizeEstimated ? "~" : "") + Downloads.formatSize(opt.sizeBytes))
                                : "Peso variable";
                            String subtitle = opt.ext.toUpperCase(Locale.US)
                                + (opt.fps >= 50 ? (" · " + opt.fps + "fps") : "")
                                + (!opt.audioUrl.isEmpty() ? " · Video+Audio" : " · Directo")
                                + " · " + sizeText
                                + (locked4k ? " · 👑 VIP 4K" : "");
                            View row = buildDownloadOptionCard(opt.label, subtitle, locked4k, () -> {
                                if (dlgRef[0] != null) dlgRef[0].dismiss();
                                if (NexusVipEntitlements.isQualityRequiresVip(YouTubeActivity.this, opt.height, opt.label)) {
                                    NexusVipEntitlements.showVipUpgradeDialog(
                                        YouTubeActivity.this,
                                        "Las descargas en 2K/4K (" + opt.label + ") están reservadas para Nexus VIP (10 USDT/mes). En el plan Free puedes descargar hasta HD 1080p."
                                    );
                                    return;
                                }
                                if (!opt.audioUrl.isEmpty()) {
                                    List<YouTubeEngine.AudioTrackOption> dubs = collectDistinctAudioForExt(bundle.audioTracks, opt.ext);
                                    if (dubs.size() > 1) {
                                        String[] dLabels = new String[dubs.size()];
                                        for (int k = 0; k < dubs.size(); k++) {
                                            YouTubeEngine.AudioTrackOption ao = dubs.get(k);
                                            String sz = ao.sizeBytes > 0L ? (" · " + Downloads.formatSize(ao.sizeBytes)) : "";
                                            dLabels[k] = ao.label + sz;
                                        }
                                        new AlertDialog.Builder(YouTubeActivity.this)
                                            .setTitle("🔊 Pista de audio / Auto-doblaje (" + (opt.height > 0 ? opt.height + "p" : opt.ext) + ")")
                                            .setItems(dLabels, (d2, k) -> startStreamDownload(opt, dubs.get(k).url, baseName))
                                            .setNegativeButton(R.string.home_close, null)
                                            .show();
                                        return;
                                    }
                                }
                                startStreamDownload(opt, opt.audioUrl, baseName);
                            });
                            listBox.addView(row);
                        }
                    } else if (activeCat[0] == 1) {
                        if (audioOpts.isEmpty()) {
                            TextView empty = new TextView(YouTubeActivity.this);
                            empty.setText("No hay pistas solo-audio disponibles.");
                            empty.setTextColor(MUTED);
                            empty.setPadding(dp(8), dp(16), dp(8), dp(16));
                            listBox.addView(empty);
                            return;
                        }
                        for (YouTubeEngine.StreamOption opt : audioOpts) {
                            String sizeText = opt.sizeBytes > 0L
                                ? ((opt.sizeEstimated ? "~" : "") + Downloads.formatSize(opt.sizeBytes))
                                : "Peso variable";
                            String subtitle = opt.ext.toUpperCase(Locale.US)
                                + (opt.audioTrackLabel != null && !opt.audioTrackLabel.isEmpty() ? (" · " + opt.audioTrackLabel) : "")
                                + " · " + sizeText;
                            View row = buildDownloadOptionCard(opt.label, subtitle, false, () -> {
                                if (dlgRef[0] != null) dlgRef[0].dismiss();
                                startStreamDownload(opt, "", baseName);
                            });
                            listBox.addView(row);
                        }
                    } else {
                        if (subOpts.isEmpty()) {
                            TextView empty = new TextView(YouTubeActivity.this);
                            empty.setText("Este video no incluye pistas de subtítulos.");
                            empty.setTextColor(MUTED);
                            empty.setPadding(dp(8), dp(16), dp(8), dp(16));
                            listBox.addView(empty);
                            return;
                        }
                        for (YouTubeEngine.SubTrack st : subOpts) {
                            String sizeText = st.sizeBytes > 0L ? Downloads.formatSize(st.sizeBytes) : "~15 KB";
                            String kind = st.isAutoTranslated ? "Auto-traducido" : (st.isAutoGenerated ? "Auto-generado" : "Manual");
                            String subtitle = kind + " · VTT / SRT · " + sizeText;
                            View row = buildDownloadOptionCard("💬 " + st.label, subtitle, false, () -> {
                                if (dlgRef[0] != null) dlgRef[0].dismiss();
                                chooseSubtitleFormatAndDownload(baseName, st);
                            });
                            listBox.addView(row);
                        }
                    }
                }
            };

            tabVideo.setOnClickListener(x -> { activeCat[0] = 0; renderCategory.run(); });
            tabAudio.setOnClickListener(x -> { activeCat[0] = 1; renderCategory.run(); });
            tabSubs.setOnClickListener(x -> { activeCat[0] = 2; renderCategory.run(); });
            renderCategory.run();

            dlgRef[0] = new AlertDialog.Builder(this)
                .setTitle("⬇ Descargar · " + shortName(v.title, 28))
                .setView(container)
                .setNeutralButton(R.string.player_downloads, (d, w) -> startActivity(new Intent(this, DownloadsActivity.class)))
                .setNegativeButton(R.string.home_close, null)
                .create();
            dlgRef[0].show();
        });
    }

    private View buildDownloadOptionCard(String title, String subtitle, boolean highlightVip, Runnable onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(roundedCard(
            CARD_HI,
            highlightVip ? 0x88FBBF24 : BORDER,
            dp(10)
        ));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);
        card.setMinimumHeight(dp(48));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(highlightVip ? 0xFFFDE68A : TEXT);
        tvTitle.setTextSize(13.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        card.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText(subtitle);
        tvSub.setTextColor(MUTED);
        tvSub.setTextSize(11.5f);
        tvSub.setPadding(0, dp(3), 0, 0);
        card.addView(tvSub);

        card.setOnClickListener(v -> onClick.run());
        focusable(card, dp(10));
        return card;
    }

    private void chooseSubtitleFormatAndDownload(String baseName, YouTubeEngine.SubTrack st) {
        String[] fmts = new String[]{"Formato WebVTT (.vtt)", "Formato SubRip (.srt)"};
        new AlertDialog.Builder(this)
            .setTitle("💬 " + st.label)
            .setItems(fmts, (d, idx) -> {
                String fmt = idx == 1 ? "srt" : "vtt";
                Downloads.Plan plan = new Downloads.Plan();
                plan.ext = fmt;
                plan.kind = "file";
                plan.height = 0;
                plan.total = st.sizeBytes;
                String tag = st.langCode != null && !st.langCode.isEmpty() ? ("_" + st.langCode) : "";
                String subUrl = YouTubeEngine.ensureSubtitleUrlFormat(st.url, fmt);
                Downloads.Item dl = Downloads.enqueue(subUrl, "{}", baseName + tag + "_subs", false, plan);
                if (dl != null) {
                    dl.category = Downloads.CAT_SUBTITLES;
                    App.io.execute(Downloads::save);
                }
                toast(dl != null
                    ? ("⬇ Subtítulo ." + fmt.toUpperCase(Locale.US) + " (" + st.label + ") → " + Downloads.folder())
                    : "No se pudo descargar el subtítulo.");
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private static List<YouTubeEngine.AudioTrackOption> collectDistinctAudioForExt(
            List<YouTubeEngine.AudioTrackOption> tracks, String videoExt) {
        String wantExt = "webm".equalsIgnoreCase(videoExt) ? "webm" : "m4a";
        java.util.Map<String, YouTubeEngine.AudioTrackOption> map = new java.util.LinkedHashMap<>();
        if (tracks != null) {
            for (YouTubeEngine.AudioTrackOption ao : tracks) {
                if (ao == null || ao.url.isEmpty() || ao.verifiedDead) continue;
                String key = (ao.langCode == null ? "" : ao.langCode.toLowerCase(Locale.ROOT))
                    + "|" + (ao.label == null ? "" : ao.label.toLowerCase(Locale.ROOT));
                YouTubeEngine.AudioTrackOption prev = map.get(key);
                if (prev == null || (wantExt.equalsIgnoreCase(ao.ext) && !wantExt.equalsIgnoreCase(prev.ext))) {
                    map.put(key, ao);
                }
            }
        }
        return new ArrayList<>(map.values());
    }

    private void startStreamDownload(YouTubeEngine.StreamOption opt, String audioUrlOverride, String baseName) {
        String effAudio = (audioUrlOverride != null && !audioUrlOverride.isEmpty()) ? audioUrlOverride : opt.audioUrl;
        Downloads.Item dl;
        if (effAudio != null && !effAudio.isEmpty() && !opt.isAudioOnly) {
            dl = Downloads.enqueueAv(opt.url, effAudio, opt.headersJson, baseName, opt.height > 0 ? opt.height : 1080, opt.ext);
        } else {
            Downloads.Plan plan = new Downloads.Plan();
            plan.ext = opt.ext;
            plan.kind = opt.isHls ? "hls" : "file";
            plan.height = opt.height > 0 ? opt.height : 720;
            plan.total = opt.sizeBytes;
            plan.audioOnly = opt.isAudioOnly;
            dl = Downloads.enqueue(opt.url, opt.headersJson, baseName, false, plan);
        }
        if (dl != null) {
            dl.category = Downloads.CAT_YOUTUBE;
            if (opt.sizeBytes > 0L && dl.total <= 0L) {
                dl.total = opt.sizeBytes;
            }
            App.io.execute(Downloads::save);
            toast("⬇ Descargando (" + opt.label + ") → " + Downloads.folder());
        } else {
            toast("No se pudo iniciar la descarga.");
        }
    }

    private void downloadSubtitlesPicker(String baseName, List<YouTubeEngine.SubTrack> subs) {
        String[] labels = new String[subs.size()];
        for (int i = 0; i < subs.size(); i++) labels[i] = subs.get(i).label;
        new AlertDialog.Builder(this)
            .setTitle("💬 Descargar subtítulo (.vtt / .srt)")
            .setItems(labels, (d, idx) -> chooseSubtitleFormatAndDownload(baseName, subs.get(idx)))
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    // ---- Community Posts & Interactive Comments / Video Details ----

    private void renderPostsIntoResults(LinearLayout target, List<YouTubeEngine.CommunityPost> posts) {
        if (target == null) return;
        for (YouTubeEngine.CommunityPost p : posts) {
            target.addView(postCard(p));
        }
    }

    private View postCard(YouTubeEngine.CommunityPost p) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedCard(CARD, BORDER, dp(14)));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);

        // Header: Avatar + Author + Time
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        if (!p.channelAvatar.isEmpty()) {
            ImageView av = new ImageView(this);
            av.setScaleType(ImageView.ScaleType.CENTER_CROP);
            av.setContentDescription(p.channelName);
            av.setBackground(rounded(CARD_HI, dp(18)));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(36), dp(36));
            alp.rightMargin = dp(10);
            top.addView(av, alp);
            loadImageNow(av, p.channelAvatar, null, 96);
        }
        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.addView(text(p.channelName.isEmpty() ? "Publicación de Comunidad" : p.channelName, 14f, TEXT, true));
        if (!p.publishedText.isEmpty()) meta.addView(text(p.publishedText, 11.5f, MUTED, false));
        top.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));
        if (!p.channelId.isEmpty()) {
            TextView chBtn = miniAction("Canal", ACCENT_LIGHT, false, btn -> {
                openChannelId = p.channelId;
                channelSubTab = "posts";
                build();
            });
            top.addView(chBtn);
        }
        card.addView(top);

        if (!p.text.isEmpty()) {
            TextView body = text(p.text, 13.5f, TEXT, false);
            body.setPadding(0, dp(8), 0, dp(6));
            card.addView(body);
        }

        if (!p.imageUrl.isEmpty()) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setContentDescription("Imagen de publicación");
            img.setBackground(rounded(CARD_HI, dp(10)));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, dp(200));
            ilp.bottomMargin = dp(8);
            card.addView(img, ilp);
            loadImageNow(img, p.imageUrl, null, 720);
        }

        if (!p.pollChoices.isEmpty()) {
            LinearLayout pollBox = new LinearLayout(this);
            pollBox.setOrientation(LinearLayout.VERTICAL);
            pollBox.setPadding(dp(10), dp(8), dp(10), dp(8));
            pollBox.setBackground(roundedCard(CARD_HI, 0x3338BDF8, dp(12)));
            Runnable[] redrawPoll = new Runnable[1];
            redrawPoll[0] = () -> {
                pollBox.removeAllViews();
                pollBox.addView(text("📊 Encuesta de la comunidad", 12f, ACCENT_LIGHT, true));
                for (YouTubeEngine.PollChoice c : p.pollChoices) {
                    LinearLayout row = new LinearLayout(this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(dp(48));
                    row.setPadding(dp(10), dp(6), dp(10), dp(6));
                    row.setBackground(roundedCard(c.selected ? 0x2622C55E : CARD, c.selected ? 0xFF4ADE80 : BORDER, dp(10)));
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.topMargin = dp(6);
                    row.setLayoutParams(rlp);
                    row.addView(text((c.selected ? "✓ " : "○ ") + c.text, 13f, TEXT, c.selected),
                        new LinearLayout.LayoutParams(0, -2, 1));
                    if (!c.voteRatio.isEmpty()) {
                        row.addView(text(c.voteRatio, 12f, c.selected ? 0xFF4ADE80 : MUTED, true));
                    }
                    row.setOnClickListener(v -> requireLoginForAction("votar en esta encuesta", () -> {
                        boolean wantVote = !c.selected;
                        for (YouTubeEngine.PollChoice other : p.pollChoices) other.selected = false;
                        c.selected = wantVote;
                        redrawPoll[0].run();
                        App.io.execute(() -> {
                            boolean ok = YouTubeEngine.voteCommunityPoll(c.voteParams);
                            runOnUiThread(() -> {
                                if (!isFinishing() && !isDestroyed()) {
                                    toast(ok ? "✓ Voto registrado en YouTube" : "No se pudo enviar el voto");
                                }
                            });
                        });
                    }));
                    focusable(row, dp(10));
                    pollBox.addView(row);
                }
            };
            redrawPoll[0].run();
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
            plp.bottomMargin = dp(8);
            card.addView(pollBox, plp);
        }

        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout likeMeta = new LinearLayout(this);
        likeMeta.setGravity(Gravity.CENTER_VERTICAL);
        ImageView pThumb = new ImageView(this);
        pThumb.setImageResource(R.drawable.ic_thumb_up_outline);
        pThumb.setColorFilter(MUTED);
        pThumb.setContentDescription("Me gusta");
        likeMeta.addView(pThumb, new LinearLayout.LayoutParams(dp(16), dp(16)));
        TextView likesTv = text(p.likesText.isEmpty() ? "Me gusta" : p.likesText, 12f, MUTED, false);
        likesTv.setPadding(dp(6), 0, 0, 0);
        likeMeta.addView(likesTv);
        foot.addView(likeMeta, new LinearLayout.LayoutParams(0, -2, 1));
        String cLbl = "Comentarios" + (p.commentsCountText.isEmpty() ? "" : " (" + p.commentsCountText + ")");
        TextView cBtn = miniAction(cLbl, ACCENT_LIGHT, false, btn ->
            openCommentsDialog("", p.channelName + " · Publicación", p.commentsContinuation, p.createCommentParams));
        foot.addView(cBtn);
        card.addView(foot);
        return card;
    }

    private void showVideoDetailDialog(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty() || isFinishing() || isDestroyed()) return;
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(16));
        sv.addView(box);

        box.addView(text(v.title, 16.5f, TEXT, true));
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFFF2D55));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(dp(28), dp(28));
        pblp.topMargin = dp(14);
        pblp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(pb, pblp);

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setView(sv)
            .setNegativeButton(R.string.home_close, null)
            .create();
        dlg.show();

        App.io.execute(() -> {
            YouTubeEngine.VideoDetail detail = YouTubeEngine.fetchVideoDetail(v.videoId);
            runOnUiThread(() -> {
                if (!dlg.isShowing() || isFinishing() || isDestroyed()) return;
                box.removeAllViews();

                String showTitle = detail.title.isEmpty() ? v.title : detail.title;
                box.addView(text(showTitle, 16.5f, TEXT, true));
                String statLine = (!detail.viewsText.isEmpty() ? detail.viewsText : v.viewsText)
                    + (detail.publishedText.isEmpty() ? "" : " · " + detail.publishedText);
                if (!statLine.isEmpty()) {
                    TextView stv = text(statLine, 12f, MUTED, false);
                    stv.setPadding(0, dp(3), 0, dp(8));
                    box.addView(stv);
                }

                // Channel + Subscribe Row
                LinearLayout chRow = new LinearLayout(this);
                chRow.setGravity(Gravity.CENTER_VERTICAL);
                chRow.setPadding(dp(10), dp(8), dp(10), dp(8));
                chRow.setBackground(roundedCard(CARD, BORDER, dp(12)));
                String chAv = detail.channelAvatar.isEmpty() ? v.channelAvatar : detail.channelAvatar;
                if (!chAv.isEmpty()) {
                    ImageView av = new ImageView(this);
                    av.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    av.setContentDescription(detail.channelName);
                    LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(40), dp(40));
                    alp.rightMargin = dp(10);
                    chRow.addView(av, alp);
                    loadImageNow(av, chAv, null, 110);
                }
                LinearLayout chMeta = new LinearLayout(this);
                chMeta.setOrientation(LinearLayout.VERTICAL);
                chMeta.addView(text(detail.channelName.isEmpty() ? v.channelName : detail.channelName, 14f, TEXT, true));
                if (!detail.subscribersText.isEmpty()) chMeta.addView(text(detail.subscribersText, 11.5f, MUTED, false));
                chRow.addView(chMeta, new LinearLayout.LayoutParams(0, -2, 1));

                final boolean[] subState = {detail.channelSubscribed};
                TextView subBtn = miniAction(subState[0] ? "✓ Suscrito" : "Suscribirse",
                    subState[0] ? 0xFF4ADE80 : 0xFFFF2D55, !subState[0], null);
                subBtn.setOnClickListener(btn -> requireLoginForAction("suscribirte a este canal", () -> {
                    boolean next = !subState[0];
                    subState[0] = next;
                    subBtn.setText(next ? "✓ Suscrito" : "Suscribirse");
                    subBtn.setBackground(roundedCard(next ? 0x2622C55E : 0xFFFF2D55, next ? 0xFF4ADE80 : 0xFFFF2D55, dp(12)));
                    YouTubeEngine.ChannelItem ci = new YouTubeEngine.ChannelItem();
                    ci.channelId = detail.channelId.isEmpty() ? v.channelId : detail.channelId;
                    ci.name = detail.channelName.isEmpty() ? v.channelName : detail.channelName;
                    ci.avatarUrl = chAv;
                    App.io.execute(() -> {
                        boolean ok = YouTubeEngine.toggleSubscribeChannel(ci, next);
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) {
                                toast(ok ? (next ? "✓ Suscrito en YouTube" : "Suscripción cancelada") : "Estado actualizado");
                            }
                        });
                    });
                }));
                chRow.addView(subBtn);
                LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(-1, -2);
                crlp.bottomMargin = dp(8);
                box.addView(chRow, crlp);

                // Like / Dislike / Play / Download Row
                HorizontalScrollView actScroll = new HorizontalScrollView(this);
                actScroll.setHorizontalScrollBarEnabled(false);
                LinearLayout actRow = new LinearLayout(this);
                actRow.setPadding(0, 0, 0, dp(8));

                final String[] likeSt = {detail.likeStatus.isEmpty() ? "INDIFFERENT" : detail.likeStatus};
                final String likeLbl = detail.likesText.isEmpty() ? "Me gusta" : detail.likesText;
                LinearLayout likeBtn = makeThumbButton(R.drawable.ic_thumb_up_outline, likeLbl, TEXT, null);
                likeBtn.setContentDescription("Me gusta");
                LinearLayout disBtn = makeThumbButton(R.drawable.ic_thumb_down_outline, "", MUTED, null);
                disBtn.setContentDescription("No me gusta");
                Runnable refreshLikes = () -> {
                    boolean liked = "LIKE".equals(likeSt[0]);
                    boolean dis = "DISLIKE".equals(likeSt[0]);
                    updateThumbButton(likeBtn, liked ? R.drawable.ic_thumb_up_filled : R.drawable.ic_thumb_up_outline,
                        likeLbl, liked ? 0xFF4ADE80 : TEXT, liked ? 0x2622C55E : CARD_HI, liked ? 0xFF4ADE80 : BORDER);
                    updateThumbButton(disBtn, dis ? R.drawable.ic_thumb_down_filled : R.drawable.ic_thumb_down_outline,
                        "", dis ? 0xFFF87171 : MUTED, dis ? 0x26EF4444 : CARD_HI, dis ? 0xFFF87171 : BORDER);
                };
                refreshLikes.run();
                likeBtn.setOnClickListener(btn -> requireLoginForAction("dar Me gusta", () -> {
                    String action = "LIKE".equals(likeSt[0]) ? "INDIFFERENT" : "LIKE";
                    likeSt[0] = action;
                    refreshLikes.run();
                    App.io.execute(() -> {
                        boolean ok = YouTubeEngine.likeVideo(v.videoId, action);
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) {
                                toast(ok ? ("LIKE".equals(action) ? "Me gusta guardado" : "Me gusta quitado")
                                    : "No se pudo actualizar Me gusta");
                            }
                        });
                    });
                }));
                disBtn.setOnClickListener(btn -> requireLoginForAction("valorar este video", () -> {
                    String action = "DISLIKE".equals(likeSt[0]) ? "INDIFFERENT" : "DISLIKE";
                    likeSt[0] = action;
                    refreshLikes.run();
                    App.io.execute(() -> {
                        YouTubeEngine.likeVideo(v.videoId, action);
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) {
                                toast("DISLIKE".equals(action) ? "No me gusta enviado" : "Valoración quitada");
                            }
                        });
                    });
                }));

                final boolean[] dInWl = {YouTubeEngine.isInWatchLater(v.videoId)};
                TextView wlDlgBtn = miniAction(dInWl[0] ? "✓ Guardado" : "+ Ver después", dInWl[0] ? 0xFF4ADE80 : TEXT, false, null);
                wlDlgBtn.setOnClickListener(btn -> {
                    dInWl[0] = YouTubeEngine.toggleWatchLater(v);
                    wlDlgBtn.setText(dInWl[0] ? "✓ Guardado" : "+ Ver después");
                    wlDlgBtn.setTextColor(dInWl[0] ? 0xFF4ADE80 : TEXT);
                    toast(dInWl[0] ? "Guardado en Ver Más Tarde" : "Quitado de Ver Más Tarde");
                });

                actRow.addView(miniAction("▶ Ver", 0xFFFF2D55, true, b -> { dlg.dismiss(); playVideo(v); }));
                actRow.addView(likeBtn);
                actRow.addView(disBtn);
                actRow.addView(wlDlgBtn);
                actRow.addView(miniAction("⬇ Descargar", 0xFF38BDF8, false, b -> { dlg.dismiss(); downloadVideoDialog(v); }));
                actScroll.addView(actRow);
                box.addView(actScroll);

                // Expandable Description with > / ⌄ indicator
                if (!detail.description.isEmpty()) {
                    LinearLayout descCard = new LinearLayout(this);
                    descCard.setOrientation(LinearLayout.VERTICAL);
                    descCard.setPadding(dp(12), dp(10), dp(12), dp(10));
                    descCard.setBackground(roundedCard(CARD, BORDER, dp(12)));
                    LinearLayout dHead = new LinearLayout(this);
                    dHead.setGravity(Gravity.CENTER_VERTICAL);
                    dHead.addView(text("Descripción", 12.5f, ACCENT_LIGHT, true), new LinearLayout.LayoutParams(0, -2, 1));
                    TextView dChev = text("›", 18f, ACCENT_LIGHT, true);
                    dHead.addView(dChev);
                    TextView descBody = text(detail.description, 12.5f, TEXT, false);
                    descBody.setMaxLines(4);
                    descBody.setEllipsize(TextUtils.TruncateAt.END);
                    descBody.setPadding(0, dp(4), 0, 0);
                    final boolean[] expanded = {false};
                    descCard.setOnClickListener(x -> {
                        expanded[0] = !expanded[0];
                        descBody.setMaxLines(expanded[0] ? 500 : 4);
                        dChev.setText(expanded[0] ? "⌄" : "›");
                    });
                    descCard.addView(dHead);
                    descCard.addView(descBody);
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
                    dlp.bottomMargin = dp(10);
                    box.addView(descCard, dlp);
                }

                // Live Comments Section (Pinned + Normal + Post + Replies)
                buildCommentsSectionUi(box, v.videoId, detail.comments, detail.commentsContinuation, detail.createCommentParams);
            });
        });
    }

    private void openCommentsDialog(String videoId, String titleText, String initialCont, String createParams) {
        if (isFinishing() || isDestroyed()) return;
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(16));
        sv.addView(box);

        box.addView(text(titleText.isEmpty() ? "Comentarios" : titleText, 15.5f, TEXT, true));
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT_LIGHT));
        box.addView(pb, new LinearLayout.LayoutParams(dp(26), dp(26)));

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setView(sv)
            .setNegativeButton(R.string.home_close, null)
            .create();
        dlg.show();

        App.io.execute(() -> {
            List<YouTubeEngine.CommentItem> initial = new ArrayList<>();
            String[] nextCont = {""};
            if (!initialCont.isEmpty()) {
                YouTubeEngine.VideoDetail page = YouTubeEngine.fetchCommentsByContinuation(initialCont);
                initial.addAll(page.comments);
                nextCont[0] = page.commentsContinuation;
            } else if (!videoId.isEmpty()) {
                YouTubeEngine.VideoDetail vd = YouTubeEngine.fetchVideoDetail(videoId);
                initial.addAll(vd.comments);
                nextCont[0] = vd.commentsContinuation;
            }
            runOnUiThread(() -> {
                if (!dlg.isShowing() || isFinishing() || isDestroyed()) return;
                box.removeAllViews();
                box.addView(text(titleText.isEmpty() ? "Comentarios" : titleText, 15.5f, TEXT, true));
                buildCommentsSectionUi(box, videoId, initial, nextCont[0], createParams);
            });
        });
    }

    private void buildCommentsSectionUi(LinearLayout parent, String videoId,
                                        List<YouTubeEngine.CommentItem> initialComments,
                                        String commentsContinuation, String createCommentParams) {
        parent.addView(heading("Comentarios", initialComments.size() + " cargados"));

        LinearLayout commentsContainer = new LinearLayout(this);
        commentsContainer.setOrientation(LinearLayout.VERTICAL);

        // Composer row
        LinearLayout compRow = new LinearLayout(this);
        compRow.setGravity(Gravity.CENTER_VERTICAL);
        compRow.setPadding(dp(10), dp(6), dp(6), dp(6));
        compRow.setBackground(roundedCard(CARD, 0x4438BDF8, dp(12)));
        EditText input = WebActivity.field(this, "Escribe un comentario público…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setTextSize(13f);
        input.setBackground(null);
        compRow.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        TextView sendBtn = miniAction("Enviar", 0xFFFF2D55, true, btn -> {
            final String txt = input.getText().toString().trim();
            if (txt.isEmpty()) return;
            requireLoginForAction("comentar en YouTube", () -> {
                btn.setEnabled(false);
                App.io.execute(() -> {
                    YouTubeEngine.CommentItem posted = YouTubeEngine.postComment(videoId, createCommentParams, txt);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        btn.setEnabled(true);
                        if (posted != null) {
                            input.setText("");
                            commentsContainer.addView(renderCommentCard(posted, videoId), 0);
                            toast("✓ Comentario publicado en YouTube");
                        } else {
                            toast("No se pudo publicar el comentario (verifica tu sesión)");
                        }
                    });
                });
            });
        });
        compRow.addView(sendBtn);
        LinearLayout.LayoutParams cplp = new LinearLayout.LayoutParams(-1, -2);
        cplp.bottomMargin = dp(10);
        parent.addView(compRow, cplp);

        parent.addView(commentsContainer, new LinearLayout.LayoutParams(-1, -2));

        if (initialComments.isEmpty()) {
            commentsContainer.addView(text("Aún no hay comentarios visibles.", 13f, MUTED, false));
        } else {
            for (YouTubeEngine.CommentItem c : initialComments) {
                commentsContainer.addView(renderCommentCard(c, videoId));
            }
        }

        final String[] curCont = {commentsContinuation};
        if (curCont[0] != null && !curCont[0].isEmpty()) {
            TextView moreBtn = chip(null);
            moreBtn.setText("Cargar más comentarios ▾");
            moreBtn.setGravity(Gravity.CENTER);
            moreBtn.setTextColor(Color.WHITE);
            moreBtn.setBackground(roundedCard(CARD_HI, 0x5538BDF8, dp(12)));
            moreBtn.setOnClickListener(btn -> {
                moreBtn.setText("Cargando…");
                App.io.execute(() -> {
                    YouTubeEngine.VideoDetail page = YouTubeEngine.fetchCommentsByContinuation(curCont[0]);
                    List<YouTubeEngine.CommentItem> batch = page.comments;
                    String next = page.commentsContinuation;
                    curCont[0] = next;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (batch.isEmpty() || next.isEmpty()) {
                            moreBtn.setVisibility(View.GONE);
                        } else {
                            moreBtn.setText("Cargar más comentarios ▾");
                        }
                        for (YouTubeEngine.CommentItem c : batch) {
                            commentsContainer.addView(renderCommentCard(c, videoId));
                        }
                    });
                });
            });
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, dp(48));
            mlp.topMargin = dp(6);
            moreBtn.setLayoutParams(mlp);
            parent.addView(moreBtn);
        }
    }

    private View renderCommentCard(YouTubeEngine.CommentItem c, String videoId) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedCard(CARD, c.isPinned ? 0x664ADE80 : BORDER, dp(12)));
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        if (c.isPinned) {
            TextView pin = text("📌 Comentario fijado", 11f, 0xFF4ADE80, true);
            pin.setPadding(0, 0, 0, dp(4));
            card.addView(pin);
        }

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        if (!c.authorAvatar.isEmpty()) {
            ImageView av = new ImageView(this);
            av.setScaleType(ImageView.ScaleType.CENTER_CROP);
            av.setContentDescription(c.authorName);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(28), dp(28));
            alp.rightMargin = dp(8);
            head.addView(av, alp);
            loadImageNow(av, c.authorAvatar, null, 72);
        }
        String authorLine = (c.authorName.isEmpty() ? "Usuario" : c.authorName)
            + (c.isCreator ? " ✓" : "")
            + (c.publishedText.isEmpty() ? "" : " · " + c.publishedText);
        head.addView(text(authorLine, 12f, MUTED, true), new LinearLayout.LayoutParams(0, -2, 1));
        if (c.isHearted) {
            head.addView(text("❤️ Creador", 11f, 0xFFF43F5E, true));
        }
        card.addView(head);

        TextView txt = text(c.text, 13f, TEXT, false);
        txt.setPadding(0, dp(5), 0, dp(6));
        card.addView(txt);

        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout cLikeRow = new LinearLayout(this);
        cLikeRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView cThumb = new ImageView(this);
        cThumb.setImageResource(R.drawable.ic_thumb_up_outline);
        cThumb.setColorFilter(MUTED);
        cThumb.setContentDescription("Me gusta");
        cLikeRow.addView(cThumb, new LinearLayout.LayoutParams(dp(15), dp(15)));
        TextView cLikeTv = text(c.likesText.isEmpty() ? "0" : c.likesText, 11.5f, MUTED, false);
        cLikeTv.setPadding(dp(5), 0, 0, 0);
        cLikeRow.addView(cLikeTv);
        foot.addView(cLikeRow, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout repliesWrap = new LinearLayout(this);
        repliesWrap.setOrientation(LinearLayout.VERTICAL);
        repliesWrap.setPadding(dp(12), dp(6), 0, 0);
        repliesWrap.setVisibility(View.GONE);

        TextView replyBtn = miniAction("Responder", ACCENT_LIGHT, false, btn -> {
            EditText rInput = WebActivity.field(this, "Responder a " + c.authorName + "…", InputType.TYPE_CLASS_TEXT);
            rInput.setTextColor(TEXT);
            rInput.setHintTextColor(MUTED);
            new AlertDialog.Builder(this)
                .setTitle("Responder comentario")
                .setView(rInput)
                .setPositiveButton("Publicar", (d, w) -> {
                    String rTxt = rInput.getText().toString().trim();
                    if (rTxt.isEmpty()) return;
                    requireLoginForAction("responder a este comentario", () -> App.io.execute(() -> {
                        YouTubeEngine.CommentItem rep = YouTubeEngine.postCommentReply(c.createReplyParams, rTxt);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (rep != null) {
                                repliesWrap.setVisibility(View.VISIBLE);
                                repliesWrap.addView(renderCommentCard(rep, videoId), 0);
                                toast("✓ Respuesta publicada");
                            } else {
                                toast("No se pudo publicar la respuesta");
                            }
                        });
                    }));
                })
                .setNegativeButton(R.string.home_close, null)
                .show();
        });
        foot.addView(replyBtn);

        if (!c.repliesContinuation.isEmpty() || c.replyCount > 0) {
            String lbl = c.replyCount > 0 ? ("💬 " + c.replyCount) : "💬 Respuestas";
            TextView showRep = miniAction(lbl, 0xFF38BDF8, false, null);
            final boolean[] loaded = {false};
            showRep.setOnClickListener(btn -> {
                if (repliesWrap.getVisibility() == View.VISIBLE) {
                    repliesWrap.setVisibility(View.GONE);
                    return;
                }
                repliesWrap.setVisibility(View.VISIBLE);
                if (loaded[0] || c.repliesContinuation.isEmpty()) return;
                loaded[0] = true;
                showRep.setText("Cargando…");
                App.io.execute(() -> {
                    List<YouTubeEngine.CommentItem> reps = YouTubeEngine.fetchCommentReplies(c.repliesContinuation);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        showRep.setText(lbl);
                        if (reps.isEmpty()) {
                            repliesWrap.addView(text("No se pudieron cargar más respuestas.", 12f, MUTED, false));
                        } else {
                            for (YouTubeEngine.CommentItem r : reps) {
                                repliesWrap.addView(renderCommentCard(r, videoId));
                            }
                        }
                    });
                });
            });
            foot.addView(showRep);
        }

        card.addView(foot);
        card.addView(repliesWrap);
        return card;
    }

    private void resolveWithProgress(String videoId, String message, java.util.function.Consumer<YouTubeEngine.PlaybackBundle> onDone) {
        if (isFinishing() || isDestroyed()) return;
        final boolean[] cancelled = {false};
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(22), dp(18), dp(22), dp(18));
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFFF2D55));
        box.addView(pb, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView msg = text(message, 14f, TEXT, false);
        msg.setPadding(dp(14), 0, 0, 0);
        box.addView(msg);

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setView(box)
            .setNegativeButton(R.string.home_close, (d, w) -> cancelled[0] = true)
            .setOnCancelListener(d -> cancelled[0] = true)
            .create();
        dlg.show();

        App.io.execute(() -> {
            YouTubeEngine.PlaybackBundle b = YouTubeEngine.resolvePlayback(videoId);
            runOnUiThread(() -> {
                if (cancelled[0] || isFinishing() || isDestroyed()) {
                    if (dlg.isShowing()) dlg.dismiss();
                    return;
                }
                if (!b.bestPlayUrl.isEmpty() && b.hasVerifiedPlayable()) {
                    if (dlg.isShowing()) dlg.dismiss();
                    onDone.accept(b);
                    return;
                }
                // Automatic Stage 2: Native WebView/V8/BotGuard session extraction directly inside YouTubeActivity
                msg.setText("Extrayendo stream directo con sesión de YouTube…");
                YouTubeWebResolver.resolve(this, b, null, resolved -> {
                    if (dlg.isShowing()) dlg.dismiss();
                    if (!cancelled[0] && !isFinishing() && !isDestroyed()) onDone.accept(resolved);
                });
            });
        });
    }

    private void renderLoginPromptCard(String message) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(roundedCard(0x1FFF2D55, 0x55FF2D55, dp(14)));
        card.addView(text("Conecta tu cuenta de YouTube", 14.5f, TEXT, true));
        TextView m = text(message, 12f, MUTED, false);
        m.setPadding(0, dp(3), 0, dp(8));
        card.addView(m);

        TextView btn = chip(v -> startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_YT_AUTH));
        btn.setText(R.string.yt_login_btn);
        btn.setTextColor(Color.WHITE);
        btn.setBackground(roundedCard(0xFFFF2D55, 0xFFFF2D55, dp(16)));
        focusable(btn, dp(16));
        card.addView(btn);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        resultsWrap.addView(card, lp);
    }

    private static String shortName(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
