package me.champdev.weblock;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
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
import android.widget.TextView;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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

    private static final String[][] MAIN_TABS = {
        {"for_you", "Para Ti"},
        {"recent", "Más Recientes"},
        {"subscriptions", "Suscripciones"},
        {"channels", "Canales"},
        {"history", "Historial"},
        {"account", "Cuenta y Addons"}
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

    private EditText searchBox;
    private LinearLayout resultsWrap;
    private int gen = 0;
    private YouTubeEngine.AccountInfo account = new YouTubeEngine.AccountInfo();

    private final Runnable runSearch = () -> {
        openChannelId = "";
        loadFeedOrSearch("");
    };

    @Override boolean tabs() { return false; }

    @Override boolean kindBadges() { return false; }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        account = YouTubeEngine.cachedAccount();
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
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (!openChannelId.isEmpty()) {
            openChannelId = "";
            build();
            return;
        }
        super.onBackPressed();
    }

    private void refreshAccountAsync() {
        App.io.execute(() -> {
            YouTubeEngine.AccountInfo fresh = YouTubeEngine.fetchAccountInfo(false);
            runOnUiThread(() -> {
                if (isFinishing()) return;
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
        TextView sub = text(App.t(R.string.yt_hub_sub), 11f, 0xFFFCA5A5, false);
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
        acctBtn.setText(account.loggedIn ? ("✓ " + shortName(account.name, 14)) : App.t(R.string.yt_login_btn));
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

        // Quick Web Ad-Free button on same row
        TextView webYt = chip(v -> startActivity(WebActivity.open(this, "YouTube Sin Anuncios",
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
            TextView lt = text(isSearch ? ("Buscando \"" + q + "\" sin anuncios…") : "Cargando YouTube sin anuncios…", 13.5f, MUTED, false);
            lt.setPadding(dp(10), 0, 0, 0);
            spinRow.addView(lt);
            resultsWrap.addView(spinRow);
        }

        App.io.execute(() -> {
            YouTubeEngine.FeedResult res = isSearch
                ? YouTubeEngine.search(q, filterKey, continuation)
                : YouTubeEngine.fetchFeed(tabKey, catKey, regKey, continuation);
            runOnUiThread(() -> {
                if (runId != gen || isFinishing()) return;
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

                if (!appending && res.videos.isEmpty() && res.channels.isEmpty()) {
                    String msg = !res.error.isEmpty() ? res.error
                        : (isSearch ? ("Sin resultados para \"" + q + "\".") : "No hay elementos disponibles aquí todavía.");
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

                if (!res.videos.isEmpty()) {
                    if (!appending && !res.channels.isEmpty()) {
                        resultsWrap.addView(heading("Últimos Videos", res.videos.size() + " videos"));
                    }
                    renderVideosIntoResults(res.videos);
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

    private void renderVideosIntoResults(List<YouTubeEngine.VideoItem> videos) {
        int cols = App.tv ? 3 : (getResources().getDisplayMetrics().widthPixels >= dp(700) ? 2 : 1);
        if (cols == 1) {
            for (YouTubeEngine.VideoItem v : videos) {
                resultsWrap.addView(videoCard(v));
            }
            return;
        }
        LinearLayout row = null;
        for (int i = 0; i < videos.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                resultsWrap.addView(row, new LinearLayout.LayoutParams(-1, -2));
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
                if (runId != gen || isFinishing()) return;
                resultsWrap.removeAllViews();

                // Back to list pill
                TextView backPill = chip(v -> {
                    openChannelId = "";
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
                subBtn.setOnClickListener(v -> {
                    boolean next = !isSub[0];
                    isSub[0] = next;
                    styleSub.run();
                    App.io.execute(() -> {
                        YouTubeEngine.toggleSubscribeChannel(cd.info, next);
                        runOnUiThread(() -> toast(next
                            ? (account.loggedIn ? "✓ Suscrito en tu cuenta YouTube" : "✓ Canal seguido en NEXUS")
                            : "Suscripción cancelada"));
                    });
                });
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
                clp.bottomMargin = dp(12);
                resultsWrap.addView(card, clp);

                resultsWrap.addView(heading("Últimos Videos Subidos", cd.latest.size() + " videos"));
                if (cd.latest.isEmpty()) {
                    resultsWrap.addView(text("No se encontraron videos públicos recientes en este canal.", 13f, MUTED, false));
                } else {
                    renderVideosIntoResults(cd.latest);
                }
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
            ? ((account.handle.isEmpty() ? "Sesión activa vía cookies Google/YouTube" : account.handle) + " · Suscripciones, Historial y Para Ti activos")
            : "Inicia sesión para controlar suscripciones, historial, Ver Más Tarde y recomendaciones personales 100% sin anuncios.",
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
        resultsWrap.addView(heading("Motor NewPipe & Addons de YouTube", "NewPipeExtractor · Stremio · Seanime · Kodi · CloudStream"));
        addAddonStatusRow(
            "TeamNewPipe · NewPipeExtractor v0.27.1",
            "Motor principal sin anuncios para reproducción HD/4K, HLS y descargas MP4/M4A (con failover InnerTube/Piped/Invidious/yt-dlp)",
            true,
            () -> toast("✓ Motor NewPipeExtractor v0.27.1 activo en YouTube")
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

        TextView st = text(enabled ? "ACTIVO" : "PAUSADO", 11f, enabled ? 0xFF4ADE80 : MUTED, true);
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
        card.setBackground(roundedCard(CARD, BORDER, dp(14)));
        card.setPadding(0, 0, 0, dp(10));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.bottomMargin = dp(10);
        card.setLayoutParams(cardLp);
        card.setContentDescription(v.title);

        // 16:9 Thumbnail box + Duration/LIVE overlay
        FrameLayout thumbBox = new FrameLayout(this);
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setContentDescription(v.title);
        thumb.setBackgroundColor(0xFF0F172A);
        int thumbH = App.tv ? dp(156) : dp(196);
        thumbBox.addView(thumb, new FrameLayout.LayoutParams(-1, thumbH));
        loadImage(thumb, v.bestThumb(), null, 540);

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

        // Quick Actions Row (Play, Download, Open Channel, Watch Later)
        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        acts.setPadding(dp(10), dp(2), dp(10), 0);

        TextView playBtn = miniAction("▶ Ver", 0xFFFF2D55, true, btn -> playVideo(v));
        acts.addView(playBtn);

        TextView tvBtn = miniAction("📺 TV", 0xFF818CF8, false, btn -> castVideo(v));
        tvBtn.setContentDescription("Transmitir a la TV");
        acts.addView(tvBtn);

        TextView dlBtn = miniAction("⬇", 0xFF38BDF8, false, btn -> downloadVideoDialog(v));
        dlBtn.setContentDescription("Descargar video");
        acts.addView(dlBtn);

        if (!v.channelId.isEmpty()) {
            TextView chBtn = miniAction("📺 Canal", TEXT, false, btn -> {
                openChannelId = v.channelId;
                build();
            });
            acts.addView(chBtn);
        }

        final boolean[] inWl = {YouTubeEngine.isInWatchLater(v.videoId)};
        TextView wlBtn = miniAction(inWl[0] ? "✓" : "⏰", inWl[0] ? 0xFF4ADE80 : MUTED, false, btn -> {
            inWl[0] = YouTubeEngine.toggleWatchLater(v);
            ((TextView) btn).setText(inWl[0] ? "✓" : "⏰");
            ((TextView) btn).setTextColor(inWl[0] ? 0xFF4ADE80 : MUTED);
            toast(inWl[0] ? "Guardado en Ver Más Tarde" : "Quitado de Ver Más Tarde");
        });
        wlBtn.setContentDescription("Ver más tarde");
        acts.addView(wlBtn);

        card.addView(acts);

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
                else if (sel.startsWith("📡")) castVideo(v);
                else if (sel.startsWith("⬇")) downloadVideoDialog(v);
                else if (sel.startsWith("📺")) { openChannelId = v.channelId; build(); }
                else if (sel.startsWith("🌐")) {
                    startActivity(WebActivity.open(this, "YouTube",
                        "https://m.youtube.com/watch?v=" + v.videoId,
                        "https://m.youtube.com/watch?v=" + v.videoId));
                } else {
                    YouTubeEngine.toggleWatchLater(v);
                    toast("Lista actualizada");
                }
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private void castVideo(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        YouTubeEngine.recordLocalHistory(v);
        resolveWithProgress(v.videoId, "Preparando transmisión a TV…", bundle -> {
            String title = !bundle.title.isEmpty() ? bundle.title : v.title;
            String playUrl = !bundle.bestPlayUrl.isEmpty() ? bundle.bestPlayUrl : "";
            Cast.castDirect(this, title, playUrl, "{}", false, null, null);
        });
    }

    private void playVideo(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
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
            Intent in = new Intent(this, PlayerActivity.class);
            in.putExtra("url", bundle.bestPlayUrl);
            in.putExtra("mime", bundle.bestPlayMime);
            if (!bundle.bestPlayAudioUrl.isEmpty()) {
                in.putExtra("ytAudioUrl", bundle.bestPlayAudioUrl);
            }
            in.putExtra("ytId", v.videoId);
            in.putExtra("title", !bundle.title.isEmpty() ? bundle.title : v.title);
            in.putExtra("pageTitle", !bundle.title.isEmpty() ? bundle.title : v.title);
            in.putExtra("site", bundle.sourceUsed.isEmpty() ? "YouTube" : bundle.sourceUsed);
            in.putExtra("siteUrl", "https://www.youtube.com");
            in.putExtra("pageUrl", "https://www.youtube.com/watch?v=" + v.videoId);
            in.putExtra("image", !bundle.thumbnail.isEmpty() ? bundle.thumbnail : v.bestThumb());
            String bestHeaders = "{}";
            for (YouTubeEngine.StreamOption so : bundle.streams) {
                if (bundle.bestPlayUrl.equals(so.url) && so.headersJson != null && !so.headersJson.isEmpty()) {
                    bestHeaders = so.headersJson;
                    break;
                }
            }
            in.putExtra("headers", bestHeaders);
            ArrayList<String> subs = new ArrayList<>();
            for (YouTubeEngine.SubTrack st : bundle.subtitles) {
                if (!st.url.isEmpty()) subs.add(st.url);
            }
            in.putStringArrayListExtra("subs", subs);
            startActivity(in);
        });
    }

    private void downloadVideoDialog(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        resolveWithProgress(v.videoId, "Extrayendo calidades con NewPipe…", bundle -> {
            if (bundle.streams.isEmpty()) {
                toast("No se encontraron enlaces descargables para este video.");
                return;
            }
            List<YouTubeEngine.StreamOption> picks = new ArrayList<>(bundle.streams);
            String[] labels = new String[picks.size()];
            for (int i = 0; i < picks.size(); i++) labels[i] = picks.get(i).label;

            String srcTag = bundle.sourceUsed.isEmpty() ? "" : " [" + bundle.sourceUsed + "]";
            new AlertDialog.Builder(this)
                .setTitle(App.t(R.string.yt_download_title) + srcTag + ": " + shortName(v.title, 30))
                .setItems(labels, (d, idx) -> {
                    YouTubeEngine.StreamOption opt = picks.get(idx);
                    String baseName = v.title.isEmpty() ? ("YouTube_" + v.videoId) : v.title;
                    Downloads.Item dl;
                    if (!opt.audioUrl.isEmpty()) {
                        dl = Downloads.enqueueAv(opt.url, opt.audioUrl, opt.headersJson, baseName, opt.height > 0 ? opt.height : 1080, opt.ext);
                    } else {
                        Downloads.Plan plan = new Downloads.Plan();
                        plan.ext = opt.ext;
                        plan.kind = opt.isHls ? "hls" : "file";
                        plan.height = opt.height > 0 ? opt.height : 720;
                        dl = Downloads.enqueue(opt.url, opt.headersJson, baseName, false, plan);
                    }
                    if (dl != null) {
                        toast("⬇ Descargando (" + opt.label + ") → " + Downloads.folder());
                    } else {
                        toast("No se pudo iniciar la descarga.");
                    }
                })
                .setNegativeButton(R.string.home_close, null)
                .show();
        });
    }

    private void resolveWithProgress(String videoId, String message, java.util.function.Consumer<YouTubeEngine.PlaybackBundle> onDone) {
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
                if (dlg.isShowing()) dlg.dismiss();
                if (!cancelled[0] && !isFinishing()) onDone.accept(b);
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
