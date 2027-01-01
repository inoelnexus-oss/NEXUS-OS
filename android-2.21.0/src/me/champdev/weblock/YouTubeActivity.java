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
import android.view.ViewGroup;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * NEXUS YouTube: dark mobile YouTube UI matching the reference flow with
 * vector SVG icons (zero emojis), skeleton loaders, 2x2 Shorts grid,
 * edge-to-edge 16:9 cards, in-app Watch overlay + floating mini-player,
 * fixed 4-tab bottom navigation, "Tú" account hub, and Channel Detail view.
 */
public class YouTubeActivity extends Home {

    private static final int REQ_YT_AUTH = 945;
    private static final int DEBOUNCE_MS = 450;

    static final int YT_BG = YouTubeWatchOverlay.YT_BG;
    static final int YT_SURFACE = YouTubeWatchOverlay.YT_SURFACE;
    static final int YT_CHIP = YouTubeWatchOverlay.YT_CHIP;
    static final int YT_CHIP_HI = YouTubeWatchOverlay.YT_CHIP_HI;
    static final int YT_TEXT = YouTubeWatchOverlay.YT_TEXT;
    static final int YT_MUTED = YouTubeWatchOverlay.YT_MUTED;
    static final int YT_RED = YouTubeWatchOverlay.YT_RED;

    static Intent openTab(android.content.Context ctx, String tab) {
        return new Intent(ctx, YouTubeActivity.class).putExtra("tab", tab);
    }

    private static final String[][] NAV_TABS = {
        {"for_you", "Inicio"},
        {"shorts", "Shorts"},
        {"subscriptions", "Suscripciones"},
        {"account", "Tú"}
    };

    private static final String[][] FILTER_CHIPS = {
        {"principal", "Principal"},
        {"subscriptions", "Suscripciones"},
        {"music", "Música"},
        {"live", "En tiempo real"},
        {"podcasts", "Podcasts"},
        {"more", "Más"}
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
        {"recent", "Recientes"},
        {"shorts", "Shorts"},
        {"channels", "Canales"},
        {"live", "En vivo"}
    };

    private String activeTab = "for_you";
    private String activeChip = "principal";
    private String activeCat = "all";
    private String activeRegion = "LOCAL";
    private String searchQuery = "";
    private String searchFilter = "all";
    private boolean searchOpen = false;
    private String openChannelId = "";
    private String channelSubTab = "principal";

    // Dark YouTube shell views
    private FrameLayout ytRoot;
    private LinearLayout topBar;
    private LinearLayout searchBarWrap;
    private EditText searchBox;
    private ImageView searchClearBtn;
    private LinearLayout vpnBannerWrap;
    private HorizontalScrollView chipScroll;
    private LinearLayout chipRow;
    private ScrollView feedScroll;
    private LinearLayout resultsWrap;
    private LinearLayout bottomNav;
    private final LinearLayout[] navItems = new LinearLayout[4];
    private final ImageView[] navIcons = new ImageView[4];
    private final TextView[] navLabels = new TextView[4];
    private YouTubeWatchOverlay watchOverlay;

    private int gen = 0;
    private YouTubeEngine.AccountInfo account = new YouTubeEngine.AccountInfo();
    private YouTubeEngine.VideoItem pendingAuthVideo;
    private String pendingAuthAction = "";
    private final java.util.ArrayDeque<Runnable> pendingPostAuthQueue = new java.util.ArrayDeque<>();

    private final Runnable runSearch = () -> {
        openChannelId = "";
        channelSubTab = "principal";
        loadFeedOrSearch("");
    };

    @Override boolean tabs() { return false; }

    @Override boolean kindBadges() { return false; }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        account = YouTubeEngine.cachedAccount();
        String initialTab = getIntent() != null ? getIntent().getStringExtra("tab") : null;
        if (initialTab != null && !initialTab.isEmpty()) {
            switch (initialTab) {
                case "shorts":
                    activeTab = "shorts";
                    break;
                case "subscriptions":
                    activeTab = "subscriptions";
                    activeChip = "subscriptions";
                    break;
                case "account":
                case "history":
                case "watch_later":
                    activeTab = "account";
                    break;
                case "recent":
                case "for_you":
                    activeTab = "for_you";
                    activeChip = "principal";
                    break;
                case "posts":
                case "channels":
                    activeTab = initialTab;
                    break;
                default:
                    activeTab = "for_you";
                    break;
            }
        }
        super.onCreate(savedInstanceState);
        buildYtShell();
        setContentView(ytRoot);
        build();
        refreshAccountAsync();
    }

    static boolean isAnyVpnActive(android.content.Context ctx) {
        if (ctx == null) return false;
        try {
            android.net.ConnectivityManager cm =
                (android.net.ConnectivityManager) ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.Network active = cm.getActiveNetwork();
            if (active != null) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(active);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
            for (android.net.Network net : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(net);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    @Override
    protected void onPause() {
        if (watchOverlay != null) watchOverlay.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        App.main.removeCallbacks(runSearch);
        if (watchOverlay != null) watchOverlay.onDestroy();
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
        if (watchOverlay != null && watchOverlay.isExpanded()) {
            if (watchOverlay.closeCommentsIfOpen()) return;
            watchOverlay.minimize();
            return;
        }
        if (searchOpen || (searchQuery != null && !searchQuery.isEmpty())) {
            closeSearchBar();
            return;
        }
        if (!openChannelId.isEmpty()) {
            openChannelId = "";
            channelSubTab = "principal";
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
                if (changed && ytRoot != null) build();
            });
        });
    }

    // ---- Shell Construction (Pure Dark YouTube Mobile UI) ----

    private void buildYtShell() {
        ytRoot = new FrameLayout(this);
        ytRoot.setBackgroundColor(YT_BG);
        ytRoot.setFitsSystemWindows(true);

        LinearLayout mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setBackgroundColor(YT_BG);

        // 1) Fixed Top App Bar
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(YT_BG);
        topBar.setPadding(dp(4), dp(4), dp(4), dp(4));

        if (!App.tv) {
            ImageView backBtn = ytIconBtn(R.drawable.ic_p_back, App.t(R.string.home_close), v -> onBackPressed());
            topBar.addView(backBtn);
        }

        ImageView logoBadge = new ImageView(this);
        logoBadge.setImageResource(R.drawable.ic_yt_logo_badge);
        logoBadge.setContentDescription("Nexus-Tube");
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(dp(28), dp(20));
        lbLp.leftMargin = dp(4);
        lbLp.rightMargin = dp(6);
        topBar.addView(logoBadge, lbLp);

        TextView brandTv = new TextView(this);
        brandTv.setText("Nexus-Tube");
        brandTv.setTextColor(YT_TEXT);
        brandTv.setTextSize(19f);
        brandTv.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        brandTv.setLetterSpacing(-0.02f);
        topBar.addView(brandTv, new LinearLayout.LayoutParams(0, -2, 1f));

        topBar.addView(ytIconBtn(R.drawable.ic_yt_bell, "Notificaciones", v -> {
            openChannelId = "";
            closeSearchBarQuiet();
            activeTab = "subscriptions";
            activeChip = "subscriptions";
            build();
        }));
        topBar.addView(ytIconBtn(R.drawable.ic_search, "Buscar", v -> openSearchBar()));
        topBar.addView(ytIconBtn(R.drawable.ic_download, App.t(R.string.player_downloads),
            v -> startActivity(new Intent(this, DownloadsActivity.class))));

        mainCol.addView(topBar, new LinearLayout.LayoutParams(-1, dp(52)));

        // 2) Expandable Inline Search Bar
        searchBarWrap = new LinearLayout(this);
        searchBarWrap.setOrientation(LinearLayout.HORIZONTAL);
        searchBarWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchBarWrap.setBackgroundColor(YT_BG);
        searchBarWrap.setPadding(dp(4), dp(4), dp(6), dp(6));
        searchBarWrap.setVisibility(View.GONE);

        searchBarWrap.addView(ytIconBtn(R.drawable.ic_p_back, "Cerrar búsqueda", v -> closeSearchBar()));

        LinearLayout fieldPill = new LinearLayout(this);
        fieldPill.setOrientation(LinearLayout.HORIZONTAL);
        fieldPill.setGravity(Gravity.CENTER_VERTICAL);
        fieldPill.setBackground(roundBg(YT_CHIP, dp(22)));
        fieldPill.setPadding(dp(14), 0, dp(4), 0);

        searchBox = new EditText(this);
        searchBox.setHint(App.t(R.string.yt_search_hint));
        searchBox.setHintTextColor(YT_MUTED);
        searchBox.setTextColor(YT_TEXT);
        searchBox.setTextSize(15f);
        searchBox.setSingleLine(true);
        searchBox.setBackground(null);
        searchBox.setInputType(InputType.TYPE_CLASS_TEXT);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchBox.setPadding(0, dp(10), dp(4), dp(10));
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) {
                String next = e.toString();
                if (searchClearBtn != null) {
                    searchClearBtn.setVisibility(next.isEmpty() ? View.GONE : View.VISIBLE);
                }
                if (next.equals(searchQuery)) return;
                searchQuery = next;
                App.main.removeCallbacks(runSearch);
                if (next.trim().length() >= 2) {
                    App.main.postDelayed(runSearch, DEBOUNCE_MS);
                }
            }
        });
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            App.main.removeCallbacks(runSearch);
            openChannelId = "";
            loadFeedOrSearch("");
            hideKeyboard();
            return true;
        });
        fieldPill.addView(searchBox, new LinearLayout.LayoutParams(0, -2, 1f));

        searchClearBtn = ytIconBtn(R.drawable.ic_p_close, App.t(R.string.home_clear), v -> {
            searchQuery = "";
            searchBox.setText("");
            searchClearBtn.setVisibility(View.GONE);
            openChannelId = "";
            loadFeedOrSearch("");
        });
        searchClearBtn.setVisibility(View.GONE);
        fieldPill.addView(searchClearBtn);

        searchBarWrap.addView(fieldPill, new LinearLayout.LayoutParams(0, dp(48), 1f));

        ImageView micBtn = ytIconBtn(R.drawable.ic_mic, App.t(R.string.search_voice), v -> listen(said -> {
            searchQuery = said;
            searchBox.setText(said);
            searchBox.setSelection(said.length());
            openChannelId = "";
            loadFeedOrSearch("");
        }));
        micBtn.setBackground(circleBg(YT_CHIP));
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        micLp.leftMargin = dp(6);
        searchBarWrap.addView(micBtn, micLp);

        mainCol.addView(searchBarWrap, new LinearLayout.LayoutParams(-1, -2));

        // 3) Slim VPN Warning Banner (only shown if a VPN is detected)
        vpnBannerWrap = new LinearLayout(this);
        vpnBannerWrap.setOrientation(LinearLayout.HORIZONTAL);
        vpnBannerWrap.setGravity(Gravity.CENTER_VERTICAL);
        vpnBannerWrap.setPadding(dp(12), dp(6), dp(10), dp(6));
        vpnBannerWrap.setBackgroundColor(0xFF2B200B);
        vpnBannerWrap.setVisibility(View.GONE);
        ImageView vi = new ImageView(this);
        vi.setImageResource(R.drawable.ic_shield);
        vi.setColorFilter(0xFFFBBF24);
        vi.setContentDescription("VPN");
        LinearLayout.LayoutParams viLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        viLp.rightMargin = dp(8);
        vpnBannerWrap.addView(vi, viLp);
        TextView vt = new TextView(this);
        vt.setText("Desactiva cualquier VPN para reproducir YouTube");
        vt.setTextColor(0xFFFDE68A);
        vt.setTextSize(12f);
        vt.setTypeface(Typeface.DEFAULT_BOLD);
        vpnBannerWrap.addView(vt, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView vBtn = new TextView(this);
        vBtn.setText("Ajustes");
        vBtn.setTextColor(0xFF0F0F0F);
        vBtn.setTextSize(11.5f);
        vBtn.setTypeface(Typeface.DEFAULT_BOLD);
        vBtn.setGravity(Gravity.CENTER);
        vBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        vBtn.setMinHeight(dp(48));
        vBtn.setBackground(roundBg(0xFFFBBF24, dp(16)));
        vBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_VPN_SETTINGS));
            } catch (Throwable ignored) {
                try { startActivity(new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)); } catch (Throwable ignored2) { }
            }
        });
        vpnBannerWrap.addView(vBtn);
        mainCol.addView(vpnBannerWrap, new LinearLayout.LayoutParams(-1, -2));

        // 4) Horizontal Filter Chips Row
        chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setBackgroundColor(YT_BG);
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        chipRow.setPadding(dp(12), dp(6), dp(12), dp(10));
        chipScroll.addView(chipRow);
        mainCol.addView(chipScroll, new LinearLayout.LayoutParams(-1, -2));

        // 5) Scrollable Feed Container
        feedScroll = new ScrollView(this);
        feedScroll.setBackgroundColor(YT_BG);
        feedScroll.setFillViewport(true);
        resultsWrap = new LinearLayout(this);
        resultsWrap.setOrientation(LinearLayout.VERTICAL);
        resultsWrap.setBackgroundColor(YT_BG);
        resultsWrap.setPadding(0, 0, 0, dp(24));
        feedScroll.addView(resultsWrap);
        mainCol.addView(feedScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 6) Fixed Bottom Navigation Bar (4 SVG Tabs)
        View navDivider = new View(this);
        navDivider.setBackgroundColor(0x1FFFFFFF);
        mainCol.addView(navDivider, new LinearLayout.LayoutParams(-1, dp(1)));

        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setGravity(Gravity.CENTER_VERTICAL);
        bottomNav.setBackgroundColor(YT_BG);
        int[] navIconRes = {
            R.drawable.ic_yt_home,
            R.drawable.ic_yt_shorts,
            R.drawable.ic_yt_subs,
            R.drawable.ic_yt_account
        };
        for (int i = 0; i < NAV_TABS.length; i++) {
            final String key = NAV_TABS[i][0];
            final String lbl = NAV_TABS[i][1];
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(56));
            item.setPadding(0, dp(6), 0, dp(6));

            ImageView iv = new ImageView(this);
            iv.setImageResource(navIconRes[i]);
            iv.setContentDescription(lbl);
            item.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));

            TextView tv = new TextView(this);
            tv.setText(lbl);
            tv.setTextSize(10.5f);
            tv.setPadding(0, dp(3), 0, 0);
            item.addView(tv);

            item.setOnClickListener(v -> {
                openChannelId = "";
                channelSubTab = "principal";
                closeSearchBarQuiet();
                activeTab = key;
                if ("for_you".equals(key)) {
                    activeChip = "principal";
                    activeCat = "all";
                } else if ("subscriptions".equals(key)) {
                    activeChip = "subscriptions";
                }
                build();
            });
            focusable(item, dp(8));
            navItems[i] = item;
            navIcons[i] = iv;
            navLabels[i] = tv;
            bottomNav.addView(item, new LinearLayout.LayoutParams(0, dp(58), 1f));
        }
        mainCol.addView(bottomNav, new LinearLayout.LayoutParams(-1, dp(58)));

        ytRoot.addView(mainCol, new FrameLayout.LayoutParams(-1, -1));

        // 7) Full Watch Overlay + Persistent Bottom-Right Floating Mini-Player
        watchOverlay = new YouTubeWatchOverlay(this, ytRoot, new YouTubeWatchOverlay.Host() {
            @Override public void onDownload(YouTubeEngine.VideoItem v) {
                downloadVideoDialog(v);
            }
            @Override public void onOpenChannel(String channelId) {
                if (channelId == null || channelId.isEmpty()) return;
                openChannelId = channelId;
                channelSubTab = "principal";
                build();
            }
            @Override public void onRequireLogin(String reason, Runnable onAuthed) {
                requireLoginForAction(reason, onAuthed);
            }
            @Override public void onLoadImage(ImageView iv, String url, int maxPx) {
                loadImageNow(iv, url, null, maxPx);
            }
            @Override public void onMinimizeStateChanged(boolean minimized) {
                // Keep bottom nav visible and accessible while mini-player floats above it
                if (bottomNav != null) bottomNav.setVisibility(View.VISIBLE);
            }
        });
    }

    private void openSearchBar() {
        searchOpen = true;
        topBar.setVisibility(View.GONE);
        searchBarWrap.setVisibility(View.VISIBLE);
        if (searchBox != null) {
            searchBox.setText(searchQuery);
            searchBox.setSelection(searchQuery.length());
            searchBox.requestFocus();
            searchBox.postDelayed(() -> {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(searchBox, InputMethodManager.SHOW_IMPLICIT);
            }, 80);
        }
        renderFilterChips();
    }

    private void closeSearchBarQuiet() {
        searchOpen = false;
        searchQuery = "";
        if (searchBox != null) searchBox.setText("");
        if (searchClearBtn != null) searchClearBtn.setVisibility(View.GONE);
        if (searchBarWrap != null) searchBarWrap.setVisibility(View.GONE);
        if (topBar != null) topBar.setVisibility(View.VISIBLE);
        hideKeyboard();
    }

    private void closeSearchBar() {
        closeSearchBarQuiet();
        build();
    }

    private void hideKeyboard() {
        if (searchBox == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
    }

    @Override
    void build() {
        if (ytRoot == null || resultsWrap == null) return;
        firstCard = null;
        nextPage = null;
        gen++;
        account = YouTubeEngine.cachedAccount();

        vpnBannerWrap.setVisibility(isAnyVpnActive(this) ? View.VISIBLE : View.GONE);
        renderBottomNavState();
        renderFilterChips();

        boolean showChips = openChannelId.isEmpty()
            && ((searchQuery != null && searchQuery.trim().length() >= 2)
            || "for_you".equals(activeTab)
            || "subscriptions".equals(activeTab)
            || "posts".equals(activeTab)
            || "channels".equals(activeTab));
        chipScroll.setVisibility(showChips ? View.VISIBLE : View.GONE);

        feedScroll.scrollTo(0, 0);
        if (!openChannelId.isEmpty()) {
            loadChannelDetailView(openChannelId);
        } else if ("account".equals(activeTab) && (searchQuery == null || searchQuery.trim().length() < 2)) {
            renderYouTab();
        } else {
            loadFeedOrSearch("");
        }
    }

    private void renderBottomNavState() {
        for (int i = 0; i < NAV_TABS.length; i++) {
            String key = NAV_TABS[i][0];
            boolean on = openChannelId.isEmpty() && key.equals(activeTab);
            if ("posts".equals(activeTab) || "channels".equals(activeTab)) {
                on = "for_you".equals(key);
            }
            int col = on ? YT_TEXT : YT_MUTED;
            if (navIcons[i] != null) navIcons[i].setColorFilter(col);
            if (navLabels[i] != null) {
                navLabels[i].setTextColor(col);
                navLabels[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        }
    }

    private void renderFilterChips() {
        if (chipRow == null) return;
        chipRow.removeAllViews();

        if (searchQuery != null && searchQuery.trim().length() >= 2 && openChannelId.isEmpty()) {
            for (String[] o : SEARCH_FILTERS) {
                boolean on = o[0].equals(searchFilter);
                TextView p = ytChipPill(o[1], on, v -> {
                    searchFilter = o[0];
                    renderFilterChips();
                    loadFeedOrSearch("");
                });
                chipRow.addView(p);
            }
            return;
        }

        for (String[] c : FILTER_CHIPS) {
            final String key = c[0];
            boolean on = key.equals(activeChip)
                || ("subscriptions".equals(key) && "subscriptions".equals(activeTab));
            TextView pill = ytChipPill(c[1], on, v -> onFilterChipClick(key));
            chipRow.addView(pill);
            if (firstCard == null && on) firstCard = pill;
        }
    }

    private void onFilterChipClick(String key) {
        if ("more".equals(key)) {
            showMoreFiltersDialog();
            return;
        }
        openChannelId = "";
        channelSubTab = "principal";
        closeSearchBarQuiet();
        activeChip = key;
        switch (key) {
            case "principal":
                activeTab = "for_you";
                activeCat = "all";
                break;
            case "subscriptions":
                activeTab = "subscriptions";
                activeCat = "all";
                break;
            case "music":
                activeTab = "for_you";
                activeCat = "music";
                break;
            case "live":
                activeTab = "for_you";
                activeCat = "live";
                break;
            case "podcasts":
                activeTab = "for_you";
                activeCat = "podcasts";
                break;
            default:
                activeTab = "for_you";
                activeCat = "all";
                break;
        }
        build();
    }

    private void showMoreFiltersDialog() {
        String[] opts = {
            "Gaming",
            "Cine / Trailers",
            "Noticias",
            "Publicaciones de la comunidad",
            "Canales",
            "Región: " + regionLabel(activeRegion),
            "Abrir YouTube Web"
        };
        new AlertDialog.Builder(this)
            .setTitle("Explorar más")
            .setItems(opts, (d, which) -> {
                switch (which) {
                    case 0: activeChip = "more"; activeTab = "for_you"; activeCat = "gaming"; build(); break;
                    case 1: activeChip = "more"; activeTab = "for_you"; activeCat = "movies"; build(); break;
                    case 2: activeChip = "more"; activeTab = "for_you"; activeCat = "news"; build(); break;
                    case 3: activeChip = "more"; activeTab = "posts"; activeCat = "all"; build(); break;
                    case 4: activeChip = "more"; activeTab = "channels"; activeCat = "all"; build(); break;
                    case 5: showRegionDialog(); break;
                    case 6:
                        startActivity(WebActivity.open(this, "YouTube Web",
                            "https://m.youtube.com/", "https://m.youtube.com/").putExtra("showUrlBar", true));
                        break;
                }
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private void showRegionDialog() {
        String[] labels = new String[REGIONS.length];
        for (int i = 0; i < REGIONS.length; i++) labels[i] = REGIONS[i][1];
        new AlertDialog.Builder(this)
            .setTitle("Región de contenido")
            .setItems(labels, (d, w) -> {
                activeRegion = REGIONS[w][0];
                build();
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private String regionLabel(String code) {
        for (String[] r : REGIONS) if (r[0].equals(code)) return r[1];
        return code;
    }

    // ---- Skeleton Loading Placeholders (00:01–00:23 in reference video) ----

    private void renderFeedSkeleton() {
        resultsWrap.removeAllViews();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int thumbH = Math.round(screenW * 9f / 16f);
        int count = "shorts".equals(activeTab) ? 1 : 3;
        if ("shorts".equals(activeTab)) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(dp(12), dp(6), dp(12), dp(10));
            for (int r = 0; r < 2; r++) {
                LinearLayout pair = new LinearLayout(this);
                pair.setOrientation(LinearLayout.HORIZONTAL);
                pair.setPadding(dp(12), dp(4), dp(12), dp(8));
                for (int c = 0; c < 2; c++) {
                    View card = new View(this);
                    card.setBackground(roundBg(YT_CHIP, dp(12)));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(260), 1f);
                    if (c == 0) lp.rightMargin = dp(8);
                    pair.addView(card, lp);
                }
                resultsWrap.addView(pair);
            }
            return;
        }
        for (int i = 0; i < count; i++) {
            LinearLayout sk = new LinearLayout(this);
            sk.setOrientation(LinearLayout.VERTICAL);
            sk.setPadding(0, 0, 0, dp(16));

            View thumb = new View(this);
            thumb.setBackgroundColor(YT_CHIP);
            sk.addView(thumb, new LinearLayout.LayoutParams(-1, thumbH));

            LinearLayout meta = new LinearLayout(this);
            meta.setOrientation(LinearLayout.HORIZONTAL);
            meta.setPadding(dp(12), dp(10), dp(12), 0);

            View av = new View(this);
            av.setBackground(circleBg(YT_CHIP));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(36), dp(36));
            alp.rightMargin = dp(12);
            meta.addView(av, alp);

            LinearLayout bars = new LinearLayout(this);
            bars.setOrientation(LinearLayout.VERTICAL);
            View b1 = new View(this);
            b1.setBackground(roundBg(YT_CHIP, dp(4)));
            bars.addView(b1, new LinearLayout.LayoutParams(-1, dp(14)));
            View b2 = new View(this);
            b2.setBackground(roundBg(YT_CHIP, dp(4)));
            LinearLayout.LayoutParams b2lp = new LinearLayout.LayoutParams(dp(180), dp(12));
            b2lp.topMargin = dp(8);
            bars.addView(b2, b2lp);
            meta.addView(bars, new LinearLayout.LayoutParams(0, -2, 1f));

            sk.addView(meta);
            resultsWrap.addView(sk);
        }
    }

    // ---- Feed & Search ----

    private void loadFeedOrSearch(String continuation) {
        if (resultsWrap == null || isFinishing()) return;
        final int runId = ++gen;
        final String q = searchQuery == null ? "" : searchQuery.trim();
        final boolean isSearch = q.length() >= 2;
        final String tabKey = activeTab;
        final String catKey = activeCat;
        final String regKey = "LOCAL".equals(activeRegion) ? YouTubeEngine.defaultRegionCode() : activeRegion;
        final String filterKey = searchFilter;
        final boolean appending = continuation != null && !continuation.isEmpty();

        if (!appending) {
            nextPage = null;
            renderFeedSkeleton();
        }

        App.io.execute(() -> {
            YouTubeEngine.FeedResult res;
            if (isSearch) {
                res = YouTubeEngine.search(q, filterKey, continuation);
            } else if ("podcasts".equals(catKey)) {
                res = YouTubeEngine.search("podcast español", "all", continuation);
            } else if (!"all".equals(catKey) && "for_you".equals(tabKey)) {
                res = YouTubeEngine.fetchFeed("recent", catKey, regKey, continuation);
            } else {
                res = YouTubeEngine.fetchFeed(tabKey, catKey, regKey, continuation);
            }

            runOnUiThread(() -> {
                if (runId != gen || isFinishing() || isDestroyed()) return;
                if (!appending) {
                    resultsWrap.removeAllViews();
                    if ("subscriptions".equals(tabKey) && !isSearch && !account.loggedIn) {
                        renderLoginPromptCard("Enlaza tu cuenta de YouTube para ver las últimas subidas de tus suscripciones reales.");
                    }
                }

                if (!appending && res.videos.isEmpty() && res.channels.isEmpty() && res.posts.isEmpty()) {
                    String msg = !res.error.isEmpty() ? res.error
                        : (isSearch ? ("Sin resultados para \"" + q + "\".")
                        : "posts".equals(tabKey) ? "Aún no hay publicaciones recientes de la comunidad."
                        : "No hay elementos disponibles aquí todavía.");
                    TextView empty = new TextView(this);
                    empty.setText(msg);
                    empty.setTextColor(YT_MUTED);
                    empty.setTextSize(13.5f);
                    empty.setPadding(dp(16), dp(18), dp(16), dp(18));
                    empty.setBackground(roundBg(YT_SURFACE, dp(12)));
                    LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2);
                    elp.setMargins(dp(12), dp(8), dp(12), dp(8));
                    empty.setOnClickListener(v -> loadFeedOrSearch(""));
                    resultsWrap.addView(empty, elp);
                    return;
                }

                // Channels strip/list
                if (!res.channels.isEmpty() && (!appending || "channels".equals(tabKey) || "channels".equals(filterKey))) {
                    if ("channels".equals(tabKey) || "channels".equals(filterKey)) {
                        for (YouTubeEngine.ChannelItem ch : res.channels) {
                            resultsWrap.addView(channelCard(ch));
                        }
                    } else {
                        HorizontalScrollView csv = new HorizontalScrollView(this);
                        csv.setHorizontalScrollBarEnabled(false);
                        LinearLayout crow = new LinearLayout(this);
                        crow.setPadding(dp(12), dp(4), dp(12), dp(10));
                        for (YouTubeEngine.ChannelItem ch : res.channels) {
                            crow.addView(channelPillCard(ch));
                        }
                        csv.addView(crow);
                        resultsWrap.addView(csv);
                    }
                }

                // Community posts
                if (!res.posts.isEmpty()) {
                    renderPostsIntoResults(resultsWrap, res.posts);
                }

                // Separate Shorts vs standard 16:9 videos
                if (!res.videos.isEmpty()) {
                    if ("shorts".equals(tabKey) && !isSearch) {
                        renderShortsGrid(resultsWrap, res.videos, 0);
                    } else if (!appending && "for_you".equals(tabKey) && "all".equals(catKey) && !isSearch) {
                        List<YouTubeEngine.VideoItem> shorts = new ArrayList<>();
                        List<YouTubeEngine.VideoItem> longs = new ArrayList<>();
                        for (YouTubeEngine.VideoItem vi : res.videos) {
                            if (vi.isShort) shorts.add(vi);
                            else longs.add(vi);
                        }
                        if (!shorts.isEmpty()) {
                            addShortsSectionHeader();
                            renderShortsGrid(resultsWrap, shorts, 4);
                        }
                        renderEdgeToEdgeVideos(resultsWrap, longs);
                    } else {
                        renderEdgeToEdgeVideos(resultsWrap, res.videos);
                    }
                }

                if (!res.continuation.isEmpty()) {
                    final String nextCont = res.continuation;
                    TextView more = new TextView(this);
                    more.setText("Cargar más videos");
                    more.setGravity(Gravity.CENTER);
                    more.setTextColor(YT_TEXT);
                    more.setTextSize(13.5f);
                    more.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    more.setBackground(roundBg(YT_CHIP, dp(22)));
                    more.setMinimumHeight(dp(48));
                    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, dp(48));
                    mlp.setMargins(dp(12), dp(6), dp(12), dp(16));
                    more.setLayoutParams(mlp);
                    more.setOnClickListener(v -> {
                        if (v.getParent() instanceof LinearLayout) ((LinearLayout) v.getParent()).removeView(v);
                        loadFeedOrSearch(nextCont);
                    });
                    focusable(more, dp(22));
                    resultsWrap.addView(more);
                }
            });
        });
    }

    private void addShortsSectionHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(6), dp(12), dp(8));

        ImageView ic = new ImageView(this);
        ic.setImageResource(R.drawable.ic_yt_shorts);
        ic.setColorFilter(YT_RED);
        ic.setContentDescription("Shorts");
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
        ilp.rightMargin = dp(8);
        row.addView(ic, ilp);

        TextView t = new TextView(this);
        t.setText("Shorts");
        t.setTextColor(YT_TEXT);
        t.setTextSize(17f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        row.addView(t);
        resultsWrap.addView(row);
    }

    /** 2x2 Shorts grid (or full 2-column grid when limit == 0) matching the reference video. */
    private void renderShortsGrid(LinearLayout target, List<YouTubeEngine.VideoItem> shorts, int limit) {
        if (target == null || shorts.isEmpty()) return;
        int n = (limit > 0 && shorts.size() > limit) ? limit : shorts.size();
        LinearLayout row = null;
        for (int i = 0; i < n; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(dp(12), 0, dp(12), dp(10));
                target.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            View card = shortGridCard(shorts.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(264), 1f);
            if (i % 2 == 0) lp.rightMargin = dp(8);
            row.addView(card, lp);
        }
        if (row != null && n % 2 == 1) {
            row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        }
    }

    private View shortGridCard(YouTubeEngine.VideoItem v) {
        FrameLayout card = new FrameLayout(this);
        card.setBackground(roundBg(YT_CHIP, dp(12)));
        card.setClipToOutline(true);
        card.setContentDescription(v.title);

        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackgroundColor(0xFF181818);
        card.addView(thumb, new FrameLayout.LayoutParams(-1, -1));
        loadImageNow(thumb, v.bestThumb(), null, 420);

        // Subtle bottom gradient scrim for readable title
        View scrim = new View(this);
        GradientDrawable grad = new GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            new int[]{0xDD000000, 0x00000000});
        scrim.setBackground(grad);
        card.addView(scrim, new FrameLayout.LayoutParams(-1, dp(96), Gravity.BOTTOM));

        // 3-dot SVG menu top-right
        ImageView more = new ImageView(this);
        more.setImageResource(R.drawable.ic_yt_more_vert);
        more.setColorFilter(Color.WHITE);
        more.setPadding(dp(12), dp(12), dp(12), dp(12));
        more.setContentDescription("Más opciones");
        more.setMinimumWidth(dp(48));
        more.setMinimumHeight(dp(48));
        more.setOnClickListener(x -> showVideoActionSheet(v));
        card.addView(more, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END));

        // Bottom-left title + views
        LinearLayout txtCol = new LinearLayout(this);
        txtCol.setOrientation(LinearLayout.VERTICAL);
        txtCol.setPadding(dp(10), dp(4), dp(10), dp(10));
        TextView title = new TextView(this);
        title.setText(v.title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(13f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        txtCol.addView(title);
        if (!v.viewsText.isEmpty()) {
            TextView vw = new TextView(this);
            vw.setText(v.viewsText);
            vw.setTextColor(0xFFDDDDDD);
            vw.setTextSize(11f);
            vw.setPadding(0, dp(2), 0, 0);
            txtCol.addView(vw);
        }
        card.addView(txtCol, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        card.setOnClickListener(x -> playVideo(v));
        card.setOnLongClickListener(x -> { showVideoActionSheet(v); return true; });
        focusable(card, dp(12));
        return card;
    }

    private void renderEdgeToEdgeVideos(LinearLayout target, List<YouTubeEngine.VideoItem> videos) {
        if (target == null) return;
        for (YouTubeEngine.VideoItem v : videos) {
            target.addView(buildCompactFeedCard(v, x -> playVideo(v)));
        }
    }

    /**
     * Edge-to-edge 16:9 video card matching the reference mobile YouTube UI:
     * duration badge bottom-right, circular avatar left, 2-line white title,
     * metadata line, and 3-dot SVG menu right (no cluttered emoji action row).
     * Package-private so YouTubeWatchOverlay reuses it for related videos.
     */
    View buildCompactFeedCard(YouTubeEngine.VideoItem v, View.OnClickListener onOpen) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(YT_BG);
        card.setPadding(0, 0, 0, dp(16));
        card.setContentDescription(v.title);

        FrameLayout thumbBox = new FrameLayout(this);
        int vw = getResources().getDisplayMetrics().widthPixels;
        int vh = Math.round(vw * 9f / 16f);

        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackgroundColor(0xFF181818);
        thumb.setContentDescription(v.title);
        thumbBox.addView(thumb, new FrameLayout.LayoutParams(-1, vh));
        loadImageNow(thumb, v.bestThumb(), null, 640);

        if (v.isLive || !v.durationText.isEmpty()) {
            TextView dur = new TextView(this);
            dur.setText(v.isLive ? "EN VIVO" : v.durationText);
            dur.setTextColor(Color.WHITE);
            dur.setTextSize(11f);
            dur.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            dur.setPadding(dp(6), dp(2), dp(6), dp(2));
            dur.setBackground(roundBg(v.isLive ? YT_RED : 0xCC000000, dp(4)));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            dlp.setMargins(dp(8), dp(8), dp(8), dp(8));
            thumbBox.addView(dur, dlp);
        }
        card.addView(thumbBox, new LinearLayout.LayoutParams(-1, vh));

        LinearLayout infoRow = new LinearLayout(this);
        infoRow.setOrientation(LinearLayout.HORIZONTAL);
        infoRow.setGravity(Gravity.TOP);
        infoRow.setPadding(dp(12), dp(10), dp(4), 0);

        ImageView av = new ImageView(this);
        av.setScaleType(ImageView.ScaleType.CENTER_CROP);
        av.setBackground(circleBg(YT_CHIP));
        av.setClipToOutline(true);
        av.setContentDescription(v.channelName);
        if (!v.channelAvatar.isEmpty()) {
            loadImageNow(av, v.channelAvatar, null, 96);
        }
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(36), dp(36));
        alp.rightMargin = dp(12);
        av.setOnClickListener(x -> {
            if (!v.channelId.isEmpty()) {
                openChannelId = v.channelId;
                channelSubTab = "principal";
                build();
            }
        });
        infoRow.addView(av, alp);

        LinearLayout txtCol = new LinearLayout(this);
        txtCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText(v.title);
        titleTv.setTextColor(YT_TEXT);
        titleTv.setTextSize(15f);
        titleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleTv.setLineSpacing(dp(1), 1f);
        txtCol.addView(titleTv);

        StringBuilder metaSb = new StringBuilder();
        if (!v.channelName.isEmpty()) metaSb.append(v.channelName);
        if (!v.viewsText.isEmpty()) metaSb.append(metaSb.length() > 0 ? " · " : "").append(v.viewsText);
        if (!v.publishedText.isEmpty()) metaSb.append(metaSb.length() > 0 ? " · " : "").append(v.publishedText);
        if (metaSb.length() > 0) {
            TextView metaTv = new TextView(this);
            metaTv.setText(metaSb.toString());
            metaTv.setTextColor(YT_MUTED);
            metaTv.setTextSize(12f);
            metaTv.setMaxLines(2);
            metaTv.setEllipsize(TextUtils.TruncateAt.END);
            metaTv.setPadding(0, dp(2), 0, 0);
            txtCol.addView(metaTv);
        }
        infoRow.addView(txtCol, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageView moreBtn = ytIconBtn(R.drawable.ic_yt_more_vert, "Opciones del video", x -> showVideoActionSheet(v));
        moreBtn.setColorFilter(YT_MUTED);
        infoRow.addView(moreBtn);

        card.addView(infoRow);
        card.setOnClickListener(onOpen);
        card.setOnLongClickListener(x -> { showVideoActionSheet(v); return true; });
        focusable(card, 0);
        if (firstCard == null && App.tv) firstCard = card;
        return card;
    }

    // ---- Channel Detail View (03:41–04:00 in reference video) ----

    private void loadChannelDetailView(String channelId) {
        if (resultsWrap == null || isFinishing()) return;
        final int runId = ++gen;
        resultsWrap.removeAllViews();

        LinearLayout spinRow = new LinearLayout(this);
        spinRow.setGravity(Gravity.CENTER_VERTICAL);
        spinRow.setPadding(dp(16), dp(20), dp(16), dp(20));
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(YT_TEXT));
        spinRow.addView(pb, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView lt = new TextView(this);
        lt.setText("Cargando canal...");
        lt.setTextColor(YT_MUTED);
        lt.setTextSize(13.5f);
        lt.setPadding(dp(12), 0, 0, 0);
        spinRow.addView(lt);
        resultsWrap.addView(spinRow);

        App.io.execute(() -> {
            YouTubeEngine.ChannelDetail cd = YouTubeEngine.fetchChannelDetail(channelId);
            runOnUiThread(() -> {
                if (runId != gen || isFinishing() || isDestroyed()) return;
                resultsWrap.removeAllViews();

                // Banner
                if (!cd.info.bannerUrl.isEmpty()) {
                    ImageView banner = new ImageView(this);
                    banner.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    banner.setBackgroundColor(YT_SURFACE);
                    banner.setContentDescription(cd.info.name);
                    resultsWrap.addView(banner, new LinearLayout.LayoutParams(-1, dp(104)));
                    loadImageNow(banner, cd.info.bannerUrl, null, 720);
                }

                LinearLayout head = new LinearLayout(this);
                head.setOrientation(LinearLayout.VERTICAL);
                head.setPadding(dp(16), dp(14), dp(16), dp(10));

                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);

                ImageView av = new ImageView(this);
                av.setScaleType(ImageView.ScaleType.CENTER_CROP);
                av.setBackground(circleBg(YT_CHIP));
                av.setClipToOutline(true);
                av.setContentDescription(cd.info.name);
                row.addView(av, new LinearLayout.LayoutParams(dp(64), dp(64)));
                if (!cd.info.avatarUrl.isEmpty()) loadImageNow(av, cd.info.avatarUrl, null, 180);

                LinearLayout meta = new LinearLayout(this);
                meta.setOrientation(LinearLayout.VERTICAL);
                meta.setPadding(dp(14), 0, 0, 0);
                TextView nameTv = new TextView(this);
                nameTv.setText(cd.info.name.isEmpty() ? channelId : cd.info.name);
                nameTv.setTextColor(YT_TEXT);
                nameTv.setTextSize(20f);
                nameTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                meta.addView(nameTv);
                if (!cd.info.handle.isEmpty()) {
                    TextView hTv = new TextView(this);
                    hTv.setText(cd.info.handle);
                    hTv.setTextColor(YT_TEXT);
                    hTv.setTextSize(12.5f);
                    meta.addView(hTv);
                }
                if (!cd.info.subscribersText.isEmpty()) {
                    TextView sTv = new TextView(this);
                    sTv.setText(cd.info.subscribersText);
                    sTv.setTextColor(YT_MUTED);
                    sTv.setTextSize(12f);
                    meta.addView(sTv);
                }
                row.addView(meta, new LinearLayout.LayoutParams(0, -2, 1f));
                head.addView(row);

                if (!cd.info.description.isEmpty()) {
                    TextView desc = new TextView(this);
                    desc.setText(cd.info.description);
                    desc.setTextColor(YT_MUTED);
                    desc.setTextSize(12.5f);
                    desc.setMaxLines(2);
                    desc.setEllipsize(TextUtils.TruncateAt.END);
                    desc.setPadding(0, dp(10), 0, dp(10));
                    head.addView(desc);
                }

                // Full-width white Subscribe pill (matching reference video)
                final boolean[] isSub = {cd.info.subscribed};
                TextView subBtn = new TextView(this);
                subBtn.setGravity(Gravity.CENTER);
                subBtn.setTextSize(13.5f);
                subBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                subBtn.setMinimumHeight(dp(44));
                Runnable styleSub = () -> {
                    subBtn.setText(isSub[0] ? "Suscrito" : "Suscribirse");
                    subBtn.setTextColor(isSub[0] ? YT_TEXT : 0xFF0F0F0F);
                    subBtn.setBackground(roundBg(isSub[0] ? YT_CHIP : YT_TEXT, dp(22)));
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
                            toast(ok ? (next ? "Suscrito al canal" : "Suscripción cancelada") : "Estado actualizado");
                        });
                    });
                }));
                LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-1, dp(48));
                sblp.topMargin = dp(4);
                head.addView(subBtn, sblp);
                resultsWrap.addView(head);

                // Channel Tabs: Principal | Videos | Shorts | Comunidad
                String[][] chTabs = {
                    {"principal", "Principal"},
                    {"videos", "Videos"},
                    {"shorts", "Shorts"},
                    {"posts", "Comunidad"}
                };
                LinearLayout tabRow = new LinearLayout(this);
                tabRow.setOrientation(LinearLayout.HORIZONTAL);
                tabRow.setPadding(dp(8), 0, dp(8), 0);
                View div = new View(this);
                div.setBackgroundColor(0x22FFFFFF);

                LinearLayout bodySlot = new LinearLayout(this);
                bodySlot.setOrientation(LinearLayout.VERTICAL);
                bodySlot.setPadding(0, dp(8), 0, dp(16));

                Runnable renderSubTab = new Runnable() {
                    @Override public void run() {
                        tabRow.removeAllViews();
                        for (String[] ct : chTabs) {
                            boolean sel = ct[0].equals(channelSubTab);
                            LinearLayout tabCell = new LinearLayout(YouTubeActivity.this);
                            tabCell.setOrientation(LinearLayout.VERTICAL);
                            tabCell.setGravity(Gravity.CENTER);
                            tabCell.setMinimumHeight(dp(48));
                            TextView lbl = new TextView(YouTubeActivity.this);
                            lbl.setText(ct[1]);
                            lbl.setTextSize(13.5f);
                            lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                            lbl.setTextColor(sel ? YT_TEXT : YT_MUTED);
                            lbl.setPadding(dp(12), dp(12), dp(12), dp(10));
                            tabCell.addView(lbl);
                            View ind = new View(YouTubeActivity.this);
                            ind.setBackgroundColor(sel ? YT_TEXT : Color.TRANSPARENT);
                            tabCell.addView(ind, new LinearLayout.LayoutParams(-1, dp(2)));
                            tabCell.setOnClickListener(v -> {
                                channelSubTab = ct[0];
                                run();
                            });
                            tabRow.addView(tabCell, new LinearLayout.LayoutParams(0, -2, 1f));
                        }
                        bodySlot.removeAllViews();
                        if ("shorts".equals(channelSubTab)) {
                            if (cd.shorts.isEmpty()) bodySlot.addView(emptyLine("Este canal no tiene Shorts recientes."));
                            else renderShortsGrid(bodySlot, cd.shorts, 0);
                        } else if ("posts".equals(channelSubTab)) {
                            if (cd.posts.isEmpty()) bodySlot.addView(emptyLine("Este canal no tiene publicaciones visibles."));
                            else renderPostsIntoResults(bodySlot, cd.posts);
                        } else {
                            if (cd.latest.isEmpty()) bodySlot.addView(emptyLine("No se encontraron videos públicos recientes."));
                            else renderEdgeToEdgeVideos(bodySlot, cd.latest);
                        }
                    }
                };
                resultsWrap.addView(tabRow);
                resultsWrap.addView(div, new LinearLayout.LayoutParams(-1, dp(1)));
                resultsWrap.addView(bodySlot, new LinearLayout.LayoutParams(-1, -2));
                renderSubTab.run();
            });
        });
    }

    private TextView emptyLine(String msg) {
        TextView t = new TextView(this);
        t.setText(msg);
        t.setTextColor(YT_MUTED);
        t.setTextSize(13f);
        t.setPadding(dp(16), dp(16), dp(16), dp(16));
        return t;
    }

    // ---- "Tú" Tab (03:06–03:35 in reference video) ----

    private void renderYouTab() {
        resultsWrap.removeAllViews();

        // 1) Profile Header
        LinearLayout profRow = new LinearLayout(this);
        profRow.setOrientation(LinearLayout.HORIZONTAL);
        profRow.setGravity(Gravity.CENTER_VERTICAL);
        profRow.setPadding(dp(16), dp(14), dp(16), dp(10));

        ImageView av = new ImageView(this);
        av.setScaleType(ImageView.ScaleType.CENTER_CROP);
        av.setBackground(circleBg(YT_CHIP));
        av.setClipToOutline(true);
        av.setContentDescription(account.loggedIn ? account.name : "Cuenta");
        if (!account.avatarUrl.isEmpty()) {
            loadImageNow(av, account.avatarUrl, null, 160);
        } else {
            av.setImageResource(R.drawable.ic_yt_account);
            av.setColorFilter(YT_MUTED);
            av.setPadding(dp(14), dp(14), dp(14), dp(14));
        }
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(64), dp(64));
        alp.rightMargin = dp(14);
        profRow.addView(av, alp);

        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        TextView nm = new TextView(this);
        nm.setText(account.loggedIn ? account.name : "Tu cuenta de YouTube");
        nm.setTextColor(YT_TEXT);
        nm.setTextSize(20f);
        nm.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        infoCol.addView(nm);

        TextView sub = new TextView(this);
        sub.setText(account.loggedIn
            ? (account.handle.isEmpty() ? "Sesión activa · Ver canal" : account.handle + " · Ver canal")
            : "Inicia sesión para likes, comentarios y suscripciones");
        sub.setTextColor(YT_MUTED);
        sub.setTextSize(12.5f);
        infoCol.addView(sub);
        profRow.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1f));
        resultsWrap.addView(profRow);

        // Quick action pills row
        HorizontalScrollView actSv = new HorizontalScrollView(this);
        actSv.setHorizontalScrollBarEnabled(false);
        LinearLayout actRow = new LinearLayout(this);
        actRow.setPadding(dp(16), dp(2), dp(16), dp(14));

        actRow.addView(youActionPill(R.drawable.ic_yt_account,
            account.loggedIn ? "Ver canal" : "Iniciar sesión",
            v -> {
                if (account.loggedIn) {
                    startActivity(WebActivity.open(this, "Mi canal",
                        "https://m.youtube.com/feed/you", "https://m.youtube.com/feed/you").putExtra("showUrlBar", true));
                } else {
                    startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_YT_AUTH);
                }
            }));

        if (account.loggedIn) {
            actRow.addView(youActionPill(R.drawable.ic_refresh, "Cambiar cuenta",
                v -> startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_YT_AUTH)));
            actRow.addView(youActionPill(R.drawable.ic_p_close, App.t(R.string.yt_login_unlink), v -> {
                YouTubeEngine.signOut();
                toast(App.t(R.string.yt_login_unlink));
                build();
            }));
        }
        actRow.addView(youActionPill(R.drawable.ic_settings, "YouTubio", v -> {
            String cookiesTxt = YouTubeEngine.exportNetscapeCookies();
            if (!cookiesTxt.isEmpty()) {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("youtube_cookies.txt", cookiesTxt));
                toast("cookies.txt copiado al portapapeles");
            }
            startActivity(WebActivity.open(this, "YouTubio ElfHosted",
                "https://youtubio.elfhosted.com/", "https://youtubio.elfhosted.com/").putExtra("showUrlBar", true));
        }));
        actSv.addView(actRow);
        resultsWrap.addView(actSv);

        // 2) Historial horizontal strip (loaded asynchronously)
        addSectionHeaderWithChevron(R.drawable.ic_yt_history, "Historial", () -> {
            activeTab = "history";
            build();
        });
        LinearLayout histStripHost = new LinearLayout(this);
        histStripHost.setOrientation(LinearLayout.VERTICAL);
        resultsWrap.addView(histStripHost);

        // 3) Ver más tarde / Biblioteca section
        addSectionHeaderWithChevron(R.drawable.ic_yt_playlist, "Ver más tarde", () -> {
            activeTab = "watch_later";
            build();
        });
        LinearLayout wlHost = new LinearLayout(this);
        wlHost.setOrientation(LinearLayout.VERTICAL);
        resultsWrap.addView(wlHost);

        final int runId = gen;
        App.io.execute(() -> {
            YouTubeEngine.FeedResult hist = YouTubeEngine.fetchFeed("history", "all", YouTubeEngine.defaultRegionCode(), "");
            YouTubeEngine.FeedResult wl = YouTubeEngine.fetchFeed("watch_later", "all", YouTubeEngine.defaultRegionCode(), "");
            runOnUiThread(() -> {
                if (runId != gen || isFinishing() || isDestroyed()) return;
                renderMiniHorizontalStrip(histStripHost, hist.videos, "Sin videos en tu historial todavía.");
                renderMiniHorizontalStrip(wlHost, wl.videos, "Aún no guardaste videos en Ver más tarde.");
            });
        });

        // 4) Account & Studio Portals (clean list with SVG chevrons)
        View d1 = new View(this);
        d1.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams d1lp = new LinearLayout.LayoutParams(-1, dp(1));
        d1lp.setMargins(0, dp(10), 0, dp(6));
        resultsWrap.addView(d1, d1lp);

        String[][] portals = {
            {"Mi cuenta Google", "https://myaccount.google.com/"},
            {"YouTube Studio", "https://studio.youtube.com/"},
            {"Mis suscripciones", "https://m.youtube.com/feed/subscriptions"},
            {"Videos que me gustaron", "https://m.youtube.com/playlist?list=LL"},
            {"YouTube completo", "https://m.youtube.com/"}
        };
        for (String[] portal : portals) {
            final String pTitle = portal[0];
            final String pUrl = portal[1];
            addSimpleNavRow(R.drawable.ic_language, pTitle, "", () ->
                startActivity(WebActivity.open(this, pTitle, pUrl, pUrl).putExtra("showUrlBar", true)));
        }

        // 5) SponsorBlock Toggle
        final boolean[] sbOn = {App.prefs.getBoolean("ytSponsorBlock", true)};
        LinearLayout sbRow = addSimpleNavRow(R.drawable.ic_shield_check, "SponsorBlock Auto-Skip",
            sbOn[0] ? "ACTIVO" : "MANUAL", null);
        TextView badge = (TextView) sbRow.getChildAt(2);
        badge.setTextColor(sbOn[0] ? 0xFF4ADE80 : YT_MUTED);
        sbRow.setOnClickListener(v -> {
            sbOn[0] = !sbOn[0];
            App.prefs.edit().putBoolean("ytSponsorBlock", sbOn[0]).apply();
            badge.setText(sbOn[0] ? "ACTIVO" : "MANUAL");
            badge.setTextColor(sbOn[0] ? 0xFF4ADE80 : YT_MUTED);
            toast(sbOn[0] ? "SponsorBlock auto-skip activado" : "SponsorBlock en modo manual");
        });

        // 6) Addons shortcut
        addSimpleNavRow(R.drawable.ic_extension, "Centro de Addons de YouTube", "ABRIR", this::openAddons);
    }

    private void renderMiniHorizontalStrip(LinearLayout host, List<YouTubeEngine.VideoItem> list, String emptyMsg) {
        host.removeAllViews();
        if (list == null || list.isEmpty()) {
            host.addView(emptyLine(emptyMsg));
            return;
        }
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(16), dp(2), dp(16), dp(10));
        int max = Math.min(list.size(), 10);
        for (int i = 0; i < max; i++) {
            YouTubeEngine.VideoItem v = list.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(156), -2);
            lp.rightMargin = dp(10);
            card.setLayoutParams(lp);

            FrameLayout tBox = new FrameLayout(this);
            tBox.setBackground(roundBg(YT_CHIP, dp(8)));
            tBox.setClipToOutline(true);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tBox.addView(iv, new FrameLayout.LayoutParams(-1, dp(88)));
            loadImageNow(iv, v.bestThumb(), null, 320);
            if (!v.durationText.isEmpty()) {
                TextView dur = new TextView(this);
                dur.setText(v.durationText);
                dur.setTextColor(Color.WHITE);
                dur.setTextSize(10f);
                dur.setPadding(dp(5), dp(1), dp(5), dp(1));
                dur.setBackground(roundBg(0xCC000000, dp(3)));
                FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
                dlp.setMargins(dp(4), dp(4), dp(4), dp(4));
                tBox.addView(dur, dlp);
            }
            card.addView(tBox, new LinearLayout.LayoutParams(-1, dp(88)));

            TextView t = new TextView(this);
            t.setText(v.title);
            t.setTextColor(YT_TEXT);
            t.setTextSize(12.5f);
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(0, dp(6), 0, 0);
            card.addView(t);

            if (!v.channelName.isEmpty()) {
                TextView ch = new TextView(this);
                ch.setText(v.channelName);
                ch.setTextColor(YT_MUTED);
                ch.setTextSize(11f);
                ch.setMaxLines(1);
                ch.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(ch);
            }
            card.setOnClickListener(x -> playVideo(v));
            row.addView(card);
        }
        hsv.addView(row);
        host.addView(hsv);
    }

    private void addSectionHeaderWithChevron(int iconRes, String title, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(12), dp(6));
        row.setMinimumHeight(dp(48));

        ImageView ic = new ImageView(this);
        ic.setImageResource(iconRes);
        ic.setColorFilter(YT_TEXT);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(20), dp(20));
        ilp.rightMargin = dp(10);
        row.addView(ic, ilp);

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(YT_TEXT);
        tv.setTextSize(17f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageView ch = new ImageView(this);
        ch.setImageResource(R.drawable.ic_yt_chevron_right);
        ch.setColorFilter(YT_MUTED);
        row.addView(ch, new LinearLayout.LayoutParams(dp(20), dp(20)));

        row.setOnClickListener(v -> onClick.run());
        resultsWrap.addView(row);
    }

    private LinearLayout addSimpleNavRow(int iconRes, String title, String badgeText, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setMinimumHeight(dp(52));

        ImageView ic = new ImageView(this);
        ic.setImageResource(iconRes);
        ic.setColorFilter(YT_TEXT);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
        ilp.rightMargin = dp(16);
        row.addView(ic, ilp);

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(YT_TEXT);
        tv.setTextSize(14.5f);
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView b = new TextView(this);
        b.setText(badgeText);
        b.setTextColor(YT_MUTED);
        b.setTextSize(11.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(b);

        if (onClick != null) row.setOnClickListener(v -> onClick.run());
        resultsWrap.addView(row);
        return row;
    }

    private LinearLayout youActionPill(int iconRes, String label, View.OnClickListener click) {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.HORIZONTAL);
        p.setGravity(Gravity.CENTER_VERTICAL);
        p.setBackground(roundBg(YT_CHIP, dp(20)));
        p.setPadding(dp(12), dp(8), dp(14), dp(8));
        p.setMinimumHeight(dp(48));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40));
        lp.rightMargin = dp(8);
        p.setLayoutParams(lp);
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(YT_TEXT);
        p.addView(iv, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(YT_TEXT);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setPadding(dp(6), 0, 0, 0);
        p.addView(tv);
        p.setOnClickListener(click);
        return p;
    }

    // ---- Channels & Community Posts ----

    private View channelCard(YouTubeEngine.ChannelItem c) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(10), dp(16), dp(10));
        card.setBackgroundColor(YT_BG);

        ImageView av = new ImageView(this);
        av.setScaleType(ImageView.ScaleType.CENTER_CROP);
        av.setContentDescription(c.name);
        av.setBackground(circleBg(YT_CHIP));
        av.setClipToOutline(true);
        card.addView(av, new LinearLayout.LayoutParams(dp(52), dp(52)));
        if (!c.avatarUrl.isEmpty()) loadImageNow(av, c.avatarUrl, null, 128);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(14), 0, dp(8), 0);
        TextView n = new TextView(this);
        n.setText(c.name);
        n.setTextColor(YT_TEXT);
        n.setTextSize(15f);
        n.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        info.addView(n);
        String sub = (!c.subscribersText.isEmpty() ? c.subscribersText : c.handle)
            + (!c.videoCountText.isEmpty() ? " · " + c.videoCountText : "");
        if (!sub.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextColor(YT_MUTED);
            s.setTextSize(12f);
            info.addView(s);
        }
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageView ch = new ImageView(this);
        ch.setImageResource(R.drawable.ic_yt_chevron_right);
        ch.setColorFilter(YT_MUTED);
        card.addView(ch, new LinearLayout.LayoutParams(dp(20), dp(20)));

        card.setOnClickListener(v -> {
            openChannelId = c.channelId;
            channelSubTab = "principal";
            build();
        });
        focusable(card, 0);
        return card;
    }

    private View channelPillCard(YouTubeEngine.ChannelItem c) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(76), -2);
        lp.rightMargin = dp(4);
        card.setLayoutParams(lp);

        ImageView av = new ImageView(this);
        av.setScaleType(ImageView.ScaleType.CENTER_CROP);
        av.setContentDescription(c.name);
        av.setBackground(circleBg(YT_CHIP));
        av.setClipToOutline(true);
        card.addView(av, new LinearLayout.LayoutParams(dp(48), dp(48)));
        if (!c.avatarUrl.isEmpty()) loadImageNow(av, c.avatarUrl, null, 128);

        TextView nm = new TextView(this);
        nm.setText(c.name);
        nm.setTextColor(YT_MUTED);
        nm.setTextSize(11f);
        nm.setGravity(Gravity.CENTER);
        nm.setMaxLines(1);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        nm.setPadding(0, dp(4), 0, 0);
        card.addView(nm);

        card.setOnClickListener(v -> {
            openChannelId = c.channelId;
            channelSubTab = "principal";
            build();
        });
        return card;
    }

    private void renderPostsIntoResults(LinearLayout target, List<YouTubeEngine.CommunityPost> posts) {
        if (target == null) return;
        for (YouTubeEngine.CommunityPost p : posts) {
            target.addView(postCard(p));
        }
    }

    private View postCard(YouTubeEngine.CommunityPost p) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(YT_BG);
        card.setPadding(dp(12), dp(12), dp(12), dp(14));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        if (!p.channelAvatar.isEmpty()) {
            ImageView av = new ImageView(this);
            av.setScaleType(ImageView.ScaleType.CENTER_CROP);
            av.setContentDescription(p.channelName);
            av.setBackground(circleBg(YT_CHIP));
            av.setClipToOutline(true);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(36), dp(36));
            alp.rightMargin = dp(10);
            top.addView(av, alp);
            loadImageNow(av, p.channelAvatar, null, 96);
        }
        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        TextView cn = new TextView(this);
        cn.setText(p.channelName.isEmpty() ? "Comunidad" : p.channelName);
        cn.setTextColor(YT_TEXT);
        cn.setTextSize(14f);
        cn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        meta.addView(cn);
        if (!p.publishedText.isEmpty()) {
            TextView pt = new TextView(this);
            pt.setText(p.publishedText);
            pt.setTextColor(YT_MUTED);
            pt.setTextSize(11.5f);
            meta.addView(pt);
        }
        top.addView(meta, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(top);

        if (!p.text.isEmpty()) {
            TextView body = new TextView(this);
            body.setText(p.text);
            body.setTextColor(YT_TEXT);
            body.setTextSize(14f);
            body.setPadding(0, dp(8), 0, dp(8));
            card.addView(body);
        }
        if (!p.imageUrl.isEmpty()) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(roundBg(YT_CHIP, dp(10)));
            img.setClipToOutline(true);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, dp(220));
            ilp.bottomMargin = dp(8);
            card.addView(img, ilp);
            loadImageNow(img, p.imageUrl, null, 720);
        }
        if (!p.pollChoices.isEmpty()) {
            LinearLayout pollBox = new LinearLayout(this);
            pollBox.setOrientation(LinearLayout.VERTICAL);
            pollBox.setPadding(dp(10), dp(8), dp(10), dp(8));
            pollBox.setBackground(roundBg(YT_SURFACE, dp(12)));
            Runnable[] redraw = new Runnable[1];
            redraw[0] = () -> {
                pollBox.removeAllViews();
                for (YouTubeEngine.PollChoice c : p.pollChoices) {
                    LinearLayout row = new LinearLayout(this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(dp(48));
                    row.setPadding(dp(12), dp(6), dp(12), dp(6));
                    row.setBackground(roundBg(c.selected ? YT_CHIP_HI : YT_CHIP, dp(8)));
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.topMargin = dp(6);
                    row.setLayoutParams(rlp);
                    TextView ct = new TextView(this);
                    ct.setText(c.text);
                    ct.setTextColor(YT_TEXT);
                    ct.setTextSize(13f);
                    row.addView(ct, new LinearLayout.LayoutParams(0, -2, 1f));
                    if (!c.voteRatio.isEmpty()) {
                        TextView vr = new TextView(this);
                        vr.setText(c.voteRatio);
                        vr.setTextColor(YT_MUTED);
                        vr.setTextSize(12f);
                        row.addView(vr);
                    }
                    row.setOnClickListener(v -> requireLoginForAction("votar en esta encuesta", () -> {
                        for (YouTubeEngine.PollChoice o : p.pollChoices) o.selected = false;
                        c.selected = true;
                        redraw[0].run();
                        App.io.execute(() -> YouTubeEngine.voteCommunityPoll(c.voteParams));
                    }));
                    pollBox.addView(row);
                }
            };
            redraw[0].run();
            card.addView(pollBox);
        }

        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, dp(8), 0, 0);
        ImageView tu = new ImageView(this);
        tu.setImageResource(R.drawable.ic_thumb_up_outline);
        tu.setColorFilter(YT_MUTED);
        foot.addView(tu, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView lk = new TextView(this);
        lk.setText(p.likesText.isEmpty() ? "" : ("  " + p.likesText));
        lk.setTextColor(YT_MUTED);
        lk.setTextSize(12f);
        foot.addView(lk, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageView cm = new ImageView(this);
        cm.setImageResource(R.drawable.ic_yt_comment);
        cm.setColorFilter(YT_MUTED);
        foot.addView(cm, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView ct = new TextView(this);
        ct.setText(p.commentsCountText.isEmpty() ? "  Comentar" : ("  " + p.commentsCountText));
        ct.setTextColor(YT_MUTED);
        ct.setTextSize(12f);
        foot.addView(ct);
        card.addView(foot);

        View sep = new View(this);
        sep.setBackgroundColor(0x18FFFFFF);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, dp(4));
        slp.topMargin = dp(12);
        card.addView(sep, slp);
        return card;
    }

    // ---- Playback Routing (Inline Watch Overlay + Pro Player Handoff) ----

    private void playVideo(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        if (YouTubeEngine.requiresLoginForOpenVideo()) {
            requireLoginThen(v, "play", () -> playVideo(v));
            return;
        }
        if (watchOverlay != null) {
            watchOverlay.openVideo(v);
        } else {
            playVideoInProPlayer(v);
        }
    }

    /** Called by YouTubeWatchOverlay when switching to fullscreen/advanced Nexus Player. */
    void playVideoInProPlayer(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        if (YouTubeEngine.requiresLoginForOpenVideo()) {
            requireLoginThen(v, "play", () -> playVideoInProPlayer(v));
            return;
        }
        YouTubeEngine.recordLocalHistory(v);
        resolveWithProgress(v.videoId, "Preparando reproductor avanzado...", bundle -> {
            if (bundle.bestPlayUrl.isEmpty()) {
                new AlertDialog.Builder(this)
                    .setTitle(v.title)
                    .setMessage(bundle.error.isEmpty() ? "No se pudo extraer el video directo." : bundle.error)
                    .setPositiveButton("Abrir en YouTube Web", (d, w) -> startActivity(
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

    private void showVideoActionSheet(YouTubeEngine.VideoItem v) {
        List<String> opts = new ArrayList<>();
        opts.add("Reproducir");
        opts.add("Abrir en Nexus Player");
        opts.add("Transmitir a la TV");
        opts.add("Descargar video o audio");
        if (!v.channelId.isEmpty()) opts.add("Ver canal (" + v.channelName + ")");
        opts.add(YouTubeEngine.isInWatchLater(v.videoId) ? "Quitar de Ver más tarde" : "Guardar en Ver más tarde");
        opts.add("Abrir en Web YouTube");
        new AlertDialog.Builder(this)
            .setTitle(v.title)
            .setItems(opts.toArray(new String[0]), (d, which) -> {
                String sel = opts.get(which);
                if ("Reproducir".equals(sel)) playVideo(v);
                else if ("Abrir en Nexus Player".equals(sel)) playVideoInProPlayer(v);
                else if ("Transmitir a la TV".equals(sel)) castVideo(v);
                else if ("Descargar video o audio".equals(sel)) downloadVideoDialog(v);
                else if (sel.startsWith("Ver canal")) {
                    openChannelId = v.channelId;
                    channelSubTab = "principal";
                    build();
                } else if ("Abrir en Web YouTube".equals(sel)) {
                    startActivity(WebActivity.open(this, "YouTube",
                        "https://m.youtube.com/watch?v=" + v.videoId,
                        "https://m.youtube.com/watch?v=" + v.videoId));
                } else {
                    boolean added = YouTubeEngine.toggleWatchLater(v);
                    toast(added ? "Guardado en Ver más tarde" : "Quitado de Ver más tarde");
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
            .setTitle("Inicia sesión en YouTube")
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
            .setTitle("Inicio de sesión requerido")
            .setMessage("Para abrir videos de YouTube sin bloqueos ni errores, inicia sesión con tu cuenta de Google/YouTube. Tu sesión quedará guardada.")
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
        resolveWithProgress(v.videoId, "Preparando transmisión a TV...", bundle -> {
            String title = !bundle.title.isEmpty() ? bundle.title : v.title;
            String playUrl = !bundle.bestPlayUrl.isEmpty() ? bundle.bestPlayUrl : "";
            Cast.castDirect(this, title, playUrl, "{}", false, null, null);
        });
    }

    static Intent buildPlayIntent(android.content.Context ctx, YouTubeEngine.VideoItem v, YouTubeEngine.PlaybackBundle bundle) {
        Intent in = new Intent(ctx, PlayerActivity.class);
        String vid = !bundle.videoId.isEmpty() ? bundle.videoId : (v != null ? v.videoId : "");
        String title = !bundle.title.isEmpty() ? bundle.title : (v != null ? v.title : "Nexus-Tube");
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
        in.putExtra("site", bundle.sourceUsed.isEmpty() ? "Nexus-Tube" : bundle.sourceUsed);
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

    // ---- Multi-Quality Downloads ----

    private void downloadVideoDialog(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        if (YouTubeEngine.requiresLoginForOpenVideo()) {
            requireLoginForAction("descargar este video de Nexus-Tube", () -> downloadVideoDialog(v));
            return;
        }
        resolveWithProgress(v.videoId, "Extrayendo calidades, idiomas de audio y subtítulos...", bundle -> {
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
            String srcTag = bundle.sourceUsed.isEmpty() ? "Nexus-Tube" : bundle.sourceUsed;
            String baseName = v.title.isEmpty() ? ("NexusTube_" + v.videoId) : v.title;

            LinearLayout container = new LinearLayout(this);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setBackgroundColor(YT_BG);
            container.setPadding(dp(14), dp(12), dp(14), dp(8));

            TextView metaInfo = new TextView(this);
            metaInfo.setText("Fuente: " + srcTag + " · " + maxThreads + " hilos · " + speedLabel);
            metaInfo.setTextColor(YT_MUTED);
            metaInfo.setTextSize(12f);
            metaInfo.setPadding(dp(2), 0, dp(2), dp(10));
            container.addView(metaInfo);

            LinearLayout tabRow = new LinearLayout(this);
            tabRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams tabRowLp = new LinearLayout.LayoutParams(-1, -2);
            tabRowLp.bottomMargin = dp(10);
            container.addView(tabRow, tabRowLp);

            TextView tabVideo = new TextView(this);
            TextView tabAudio = new TextView(this);
            TextView tabSubs = new TextView(this);
            tabVideo.setText("Video (" + videoOpts.size() + ")");
            tabAudio.setText("Audio (" + audioOpts.size() + ")");
            tabSubs.setText("Subs (" + subOpts.size() + ")");
            TextView[] dTabs = new TextView[]{tabVideo, tabAudio, tabSubs};
            for (int i = 0; i < dTabs.length; i++) {
                TextView tb = dTabs[i];
                tb.setGravity(Gravity.CENTER);
                tb.setTextSize(12.5f);
                tb.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tb.setPadding(dp(6), dp(10), dp(6), dp(10));
                tb.setMinimumHeight(dp(48));
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (i < dTabs.length - 1) tlp.rightMargin = dp(6);
                tabRow.addView(tb, tlp);
                focusable(tb, dp(10));
            }

            ScrollView sv = new ScrollView(this);
            LinearLayout listBox = new LinearLayout(this);
            listBox.setOrientation(LinearLayout.VERTICAL);
            sv.addView(listBox);
            container.addView(sv, new LinearLayout.LayoutParams(-1, dp(320)));

            final AlertDialog[] dlgRef = new AlertDialog[1];
            final int[] activeDlCat = new int[]{ !videoOpts.isEmpty() ? 0 : (!audioOpts.isEmpty() ? 1 : 2) };

            Runnable renderCategory = new Runnable() {
                @Override public void run() {
                    for (int i = 0; i < dTabs.length; i++) {
                        boolean sel = i == activeDlCat[0];
                        dTabs[i].setBackground(roundBg(sel ? YT_TEXT : YT_CHIP, dp(10)));
                        dTabs[i].setTextColor(sel ? 0xFF0F0F0F : YT_TEXT);
                    }
                    listBox.removeAllViews();

                    if (activeDlCat[0] == 0) {
                        if (videoOpts.isEmpty()) {
                            listBox.addView(emptyLine("No hay pistas de video directas disponibles."));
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
                                + (locked4k ? " · VIP 4K" : "");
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
                                    String transBase = YouTubeEngine.findTranslatableBaseUrl(subOpts);
                                    if (dubs.size() > 1 || !transBase.isEmpty() || !subOpts.isEmpty()) {
                                        showVideoLanguageDownloadPicker(v.videoId, opt, dubs, subOpts, transBase, baseName);
                                        return;
                                    }
                                }
                                startStreamDownload(v.videoId, opt, null, baseName);
                            });
                            listBox.addView(row);
                        }
                    } else if (activeDlCat[0] == 1) {
                        if (audioOpts.isEmpty()) {
                            listBox.addView(emptyLine("No hay pistas solo-audio disponibles."));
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
                                YouTubeEngine.AudioTrackOption matchingTrack = YouTubeEngine.selectAudioTrackForDownload(
                                    bundle.audioTracks, opt.audioLangCode, opt.audioTrackId, opt.audioTrackType, opt.ext);
                                startStreamDownload(v.videoId, opt, matchingTrack, baseName);
                            });
                            listBox.addView(row);
                        }
                    } else {
                        String transBase = YouTubeEngine.findTranslatableBaseUrl(subOpts);
                        if (!transBase.isEmpty()) {
                            View autoRow = buildDownloadOptionCard(
                                "Auto-traducir subtítulos a otro idioma",
                                "Genera y descarga .SRT / .VTT traducido automáticamente por Nexus-Tube",
                                false,
                                () -> {
                                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                                    pickAutoTranslateSubtitleLang(baseName, transBase);
                                }
                            );
                            listBox.addView(autoRow);
                        }
                        if (subOpts.isEmpty()) {
                            listBox.addView(emptyLine("Este video no incluye pistas de subtítulos."));
                            return;
                        }
                        for (YouTubeEngine.SubTrack st : subOpts) {
                            String sizeText = st.sizeBytes > 0L ? Downloads.formatSize(st.sizeBytes) : "~15 KB";
                            String kind = st.isAutoTranslated ? "Auto-traducido" : (st.isAutoGenerated ? "Auto-generado" : "Manual");
                            String subtitle = kind + " · VTT / SRT · " + sizeText;
                            View row = buildDownloadOptionCard(st.label, subtitle, false, () -> {
                                if (dlgRef[0] != null) dlgRef[0].dismiss();
                                chooseSubtitleFormatAndDownload(baseName, st);
                            });
                            listBox.addView(row);
                        }
                    }
                }
            };

            tabVideo.setOnClickListener(x -> { activeDlCat[0] = 0; renderCategory.run(); });
            tabAudio.setOnClickListener(x -> { activeDlCat[0] = 1; renderCategory.run(); });
            tabSubs.setOnClickListener(x -> { activeDlCat[0] = 2; renderCategory.run(); });
            renderCategory.run();

            dlgRef[0] = new AlertDialog.Builder(this)
                .setTitle("Descargar · " + shortName(v.title, 28))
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
        card.setBackground(roundedCard(YT_SURFACE, highlightVip ? 0x88FBBF24 : 0x22FFFFFF, dp(10)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);
        card.setMinimumHeight(dp(48));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(highlightVip ? 0xFFFDE68A : YT_TEXT);
        tvTitle.setTextSize(13.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        card.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText(subtitle);
        tvSub.setTextColor(YT_MUTED);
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
            .setTitle(st.label)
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
                    ? ("Subtítulo ." + fmt.toUpperCase(Locale.US) + " (" + st.label + ") en " + Downloads.folder())
                    : "No se pudo descargar el subtítulo.");
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private void pickAutoTranslateSubtitleLang(String baseName, String transBaseUrl) {
        String[] labels = new String[YouTubeEngine.AUTO_TRANSLATE_LANGS.length];
        for (int i = 0; i < YouTubeEngine.AUTO_TRANSLATE_LANGS.length; i++) {
            labels[i] = YouTubeEngine.AUTO_TRANSLATE_LANGS[i][1] + " (" + YouTubeEngine.AUTO_TRANSLATE_LANGS[i][0] + ")";
        }
        new AlertDialog.Builder(this)
            .setTitle("Idioma de subtítulo auto-traducido")
            .setItems(labels, (d, idx) -> {
                String code = YouTubeEngine.AUTO_TRANSLATE_LANGS[idx][0];
                String lbl = YouTubeEngine.AUTO_TRANSLATE_LANGS[idx][1];
                YouTubeEngine.SubTrack tr = YouTubeEngine.makeTranslatedSubTrack(transBaseUrl, code, lbl);
                if (tr != null) chooseSubtitleFormatAndDownload(baseName, tr);
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private void showVideoLanguageDownloadPicker(
            String videoId,
            YouTubeEngine.StreamOption opt,
            List<YouTubeEngine.AudioTrackOption> dubs,
            List<YouTubeEngine.SubTrack> subOpts,
            String transBaseUrl,
            String baseName) {
        final YouTubeEngine.AudioTrackOption[] chosenAudio = { null };
        final String[] chosenAudioLabel = { "Audio original" };
        final YouTubeEngine.SubTrack[] chosenSub = { null };
        if (dubs != null && !dubs.isEmpty()) {
            // Never blindly pick dubs.get(0); explicitly prefer AudioTrackType.ORIGINAL and avoid DUBBED/DESCRIPTIVE.
            YouTubeEngine.AudioTrackOption defaultOrig = YouTubeEngine.selectAudioTrackForDownload(
                dubs, opt.audioLangCode, "", YouTubeEngine.TRACK_TYPE_ORIGINAL, opt.ext);
            if (defaultOrig == null) {
                defaultOrig = YouTubeEngine.selectAudioTrackForDownload(dubs, "", "", "", opt.ext);
            }
            if (defaultOrig != null) {
                chosenAudio[0] = defaultOrig;
                chosenAudioLabel[0] = defaultOrig.label;
            }
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(YT_BG);
        box.setPadding(dp(16), dp(12), dp(16), dp(8));

        TextView aBtn = new TextView(this);
        aBtn.setTextColor(YT_TEXT);
        aBtn.setTextSize(13.5f);
        aBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        aBtn.setBackground(roundedCard(YT_SURFACE, 0x33FFFFFF, dp(10)));
        aBtn.setMinimumHeight(dp(48));
        focusable(aBtn, dp(10));

        TextView sBtn = new TextView(this);
        sBtn.setTextColor(YT_TEXT);
        sBtn.setTextSize(13.5f);
        sBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        sBtn.setBackground(roundedCard(YT_SURFACE, 0x33FFFFFF, dp(10)));
        sBtn.setMinimumHeight(dp(48));
        focusable(sBtn, dp(10));

        Runnable refreshLabels = () -> {
            aBtn.setText("Audio: " + chosenAudioLabel[0] + (dubs != null && dubs.size() > 1 ? "  ▾" : ""));
            sBtn.setText("Subtítulos: " + (chosenSub[0] == null ? "Ninguno (solo video)" : chosenSub[0].label) + "  ▾");
        };
        refreshLabels.run();

        if (dubs != null && dubs.size() > 1) {
            aBtn.setOnClickListener(v -> {
                String[] dLabels = new String[dubs.size()];
                for (int k = 0; k < dubs.size(); k++) {
                    YouTubeEngine.AudioTrackOption ao = dubs.get(k);
                    String sz = ao.sizeBytes > 0L ? (" · " + Downloads.formatSize(ao.sizeBytes)) : "";
                    dLabels[k] = ao.label + sz;
                }
                new AlertDialog.Builder(this)
                    .setTitle("Idioma del audio")
                    .setItems(dLabels, (d2, k) -> {
                        chosenAudio[0] = dubs.get(k);
                        chosenAudioLabel[0] = dubs.get(k).label;
                        refreshLabels.run();
                    })
                    .setNegativeButton(R.string.home_close, null)
                    .show();
            });
        }

        sBtn.setOnClickListener(v -> {
            List<String> items = new ArrayList<>();
            List<YouTubeEngine.SubTrack> tracks = new ArrayList<>();
            items.add("Ninguno (solo video)");
            tracks.add(null);
            if (subOpts != null) {
                for (YouTubeEngine.SubTrack st : subOpts) {
                    if (st == null) continue;
                    String kind = st.isAutoTranslated ? " · Auto-trad." : (st.isAutoGenerated ? " · Auto-gen." : "");
                    items.add(st.label + kind);
                    tracks.add(st);
                }
            }
            if (transBaseUrl != null && !transBaseUrl.isEmpty()) {
                for (String[] pair : YouTubeEngine.AUTO_TRANSLATE_LANGS) {
                    YouTubeEngine.SubTrack tr = YouTubeEngine.makeTranslatedSubTrack(transBaseUrl, pair[0], pair[1]);
                    if (tr != null) {
                        items.add("Traducir a " + pair[1] + " (" + pair[0] + ")");
                        tracks.add(tr);
                    }
                }
            }
            new AlertDialog.Builder(this)
                .setTitle("Idioma de subtítulos (incluye auto-traducción)")
                .setItems(items.toArray(new String[0]), (d2, k) -> {
                    chosenSub[0] = tracks.get(k);
                    refreshLabels.run();
                })
                .setNegativeButton(R.string.home_close, null)
                .show();
        });

        TextView hint = new TextView(this);
        hint.setText("El video se descarga con la pista de audio elegida. Si eliges subtítulos, se guardan traducidos (.srt) en la sección Subtítulos.");
        hint.setTextColor(YT_MUTED);
        hint.setTextSize(11.5f);
        hint.setPadding(dp(2), dp(8), dp(2), 0);

        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-1, -2);
        lp1.bottomMargin = dp(8);
        box.addView(aBtn, lp1);
        box.addView(sBtn, new LinearLayout.LayoutParams(-1, -2));
        box.addView(hint);

        new AlertDialog.Builder(this)
            .setTitle("Idioma de descarga · " + opt.label)
            .setView(box)
            .setPositiveButton("Descargar", (d, w) -> {
                startStreamDownload(videoId, opt, chosenAudio[0], baseName);
                if (chosenSub[0] != null) {
                    Downloads.Plan sp = new Downloads.Plan();
                    sp.ext = "srt";
                    sp.kind = "file";
                    sp.height = 0;
                    sp.total = chosenSub[0].sizeBytes;
                    String tag = chosenSub[0].langCode != null && !chosenSub[0].langCode.isEmpty() ? ("_" + chosenSub[0].langCode) : "";
                    String subUrl = YouTubeEngine.ensureSubtitleUrlFormat(chosenSub[0].url, "srt");
                    Downloads.Item subDl = Downloads.enqueue(subUrl, "{}", baseName + tag + "_subs", false, sp);
                    if (subDl != null) {
                        subDl.category = Downloads.CAT_SUBTITLES;
                        App.io.execute(Downloads::save);
                    }
                }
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

    private void startStreamDownload(String videoId, YouTubeEngine.StreamOption opt, YouTubeEngine.AudioTrackOption chosenAudio, String baseName) {
        String effAudio = (chosenAudio != null && chosenAudio.url != null && !chosenAudio.url.isEmpty())
            ? chosenAudio.url : opt.audioUrl;
        String trackId = (chosenAudio != null && chosenAudio.trackId != null && !chosenAudio.trackId.isEmpty())
            ? chosenAudio.trackId : opt.audioTrackId;
        String trackLocale = (chosenAudio != null && chosenAudio.langCode != null && !chosenAudio.langCode.isEmpty())
            ? chosenAudio.langCode : opt.audioLangCode;
        String trackType = (chosenAudio != null && chosenAudio.trackType != null && !chosenAudio.trackType.isEmpty())
            ? chosenAudio.trackType : opt.audioTrackType;
        String trackLabel = (chosenAudio != null && chosenAudio.label != null && !chosenAudio.label.isEmpty())
            ? chosenAudio.label : opt.audioTrackLabel;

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
            Downloads.applyYouTubeAudioMeta(dl, videoId, trackId, trackLocale, trackType, trackLabel);
            if (opt.sizeBytes > 0L && dl.total <= 0L) dl.total = opt.sizeBytes;
            App.io.execute(Downloads::save);
            String langTag = (trackLabel != null && !trackLabel.isEmpty()) ? (" · " + trackLabel) : "";
            toast("Descargando (" + opt.label + langTag + ") en " + Downloads.folder());
        } else {
            toast("No se pudo iniciar la descarga.");
        }
    }

    private void resolveWithProgress(String videoId, String message, java.util.function.Consumer<YouTubeEngine.PlaybackBundle> onDone) {
        if (isFinishing() || isDestroyed()) return;
        final boolean[] cancelled = {false};
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(22), dp(18), dp(22), dp(18));
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(YT_RED));
        box.addView(pb, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView msg = new TextView(this);
        msg.setText(message);
        msg.setTextColor(YT_TEXT);
        msg.setTextSize(14f);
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
                msg.setText("Extrayendo stream directo con sesión de YouTube...");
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
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(roundBg(YT_SURFACE, dp(12)));

        TextView t = new TextView(this);
        t.setText("Conecta tu cuenta de YouTube");
        t.setTextColor(YT_TEXT);
        t.setTextSize(15f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        card.addView(t);

        TextView m = new TextView(this);
        m.setText(message);
        m.setTextColor(YT_MUTED);
        m.setTextSize(12.5f);
        m.setPadding(0, dp(4), 0, dp(10));
        card.addView(m);

        TextView btn = new TextView(this);
        btn.setText(R.string.yt_login_btn);
        btn.setTextColor(0xFF0F0F0F);
        btn.setTextSize(13f);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(roundBg(YT_TEXT, dp(20)));
        btn.setPadding(dp(18), dp(10), dp(18), dp(10));
        btn.setMinimumHeight(dp(48));
        btn.setOnClickListener(v -> startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_YT_AUTH));
        card.addView(btn, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(12), dp(8), dp(12), dp(10));
        resultsWrap.addView(card, lp);
    }

    // ---- Styling Helpers ----

    private ImageView ytIconBtn(int iconRes, String desc, View.OnClickListener click) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(YT_TEXT);
        iv.setContentDescription(desc);
        iv.setPadding(dp(12), dp(12), dp(12), dp(12));
        iv.setMinimumWidth(dp(48));
        iv.setMinimumHeight(dp(48));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        iv.setOnClickListener(click);
        focusable(iv, dp(24));
        return iv;
    }

    private TextView ytChipPill(String label, boolean active, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setTextColor(active ? 0xFF0F0F0F : YT_TEXT);
        tv.setBackground(roundBg(active ? YT_TEXT : YT_CHIP, dp(8)));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        tv.setMinimumHeight(dp(36));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(36));
        lp.rightMargin = dp(8);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(click);
        focusable(tv, dp(8));
        return tv;
    }

    private GradientDrawable roundBg(int color, int radius) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(radius);
        return gd;
    }

    private GradientDrawable circleBg(int color) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(color);
        return gd;
    }

    private static String shortName(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
