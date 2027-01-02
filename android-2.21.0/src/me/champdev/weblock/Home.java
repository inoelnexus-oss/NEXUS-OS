package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Start screen: Continue watching, then the sources' streaming sites by category, then the user's own sites. */
public class Home extends Activity {
    // Modern midnight-slate & electric blue palette (dynamically themed by NexusVipEntitlements)
    static int BG = 0xFF070B14, CARD = 0xFF111A2E, CARD_HI = 0xFF1B2845, NAV = 0xFF0B1120,
        ACCENT = 0xFF2979FF, ACCENT_LIGHT = 0xFF38BDF8, BORDER = 0x1F38BDF8, TEXT = 0xFFF1F5F9, MUTED = 0xFF94A3B8;
    static final String USDT_BEP20_ADDR = NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET;
    static final String SUPPORT_WHATSAPP = "5354687353";
    static final String YT_CHANNEL = "https://www.youtube.com/@InoelNexus";
    // Decoded pictures: a sixth of the app's memory (it was a fixed 24 MB, about 17 posters, so scrolling back decoded them all again)
    static final LruCache<String, Bitmap> images = new LruCache<String, Bitmap>((int) Math.min(Runtime.getRuntime().maxMemory() / 6, 64L << 20)) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getAllocationByteCount(); }
    };
    // Pictures load on their own threads (the shared pool is busy with catalogs and WARP), one download per picture however many cards ask
    static final java.util.concurrent.ExecutorService imagePool = java.util.concurrent.Executors.newFixedThreadPool(8);
    static final Map<String, List<java.util.function.Consumer<Bitmap>>> loading = new HashMap<>();
    static final Map<String, Long> failed = new java.util.concurrent.ConcurrentHashMap<>();   // address -> when it failed: not asked again for a while
    static final long IMAGE_DISK_MAX = 200L << 20;

    ScrollView page;
    LinearLayout col;
    static final int GREEN = 0xFF34D399, AMBER = 0xFFFBBF24;
    int side, slack, cardW = 220, cardH = 92, gapDp = 14;

    /** TV value on a TV, tighter value on a phone (dp / sp). */
    int u(float tv, float phone) { return dp(App.tv ? tv : phone); }
    float sp(float tv, float phone) { return App.tv ? tv : phone; }
    TextView warpChip, multiWarpItem;
    View firstCard;
    final Runnable warpChanged = this::updateChips;
    final Runnable netSpeedChanged = () -> {
        if (tabs() && tab == SETTINGS) rebuild();
    };
    final Runnable dnsChanged = () -> {
        updateChips();
        refreshBottomBar();
        if (tabs() && tab == SETTINGS) rebuild();
    };

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    int dp(float v) {
        return dp(this, v);
    }

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(App.wrapContext(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        GifView.prefetch();   // the loading backdrop's pictures, fetched once
        android.view.ViewTreeObserver seen = getWindow().getDecorView().getViewTreeObserver();
        seen.addOnScrollChangedListener(this::scheduleLazy);
        seen.addOnGlobalLayoutListener(this::scheduleLazy);
        if (state == null && getClass() == Home.class) App.io.execute(Home::trimImages);
        NexusVipEntitlements.applyThemeToHomeConstants(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        ScrollView sv = page = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        // One margin on every side; rows get a little slack past it so the grown focus ring never clips
        side = u(16, 10);
        slack = u(10, 6);
        cardW = App.tv ? 220 : 156;
        cardH = App.tv ? 92 : 62;
        gapDp = App.tv ? 14 : 8;
        col.setPadding(side, App.tv ? (tabs() ? dp(18) : side) : dp(6), side, App.tv ? side : dp(12));
        col.setClipToPadding(false);
        col.setClipChildren(false);   // grown cards and their rings draw past their rows
        sv.addView(col);
        sv.setOnScrollChangeListener((v, x, y, ox, oy) -> nearEnd());
        if (!App.tv && tabs()) {
            // Pull down at the top of a tab to load it again, and horizontal swipe (outside carousels) to switch tabs
            final float[] from = {-1f};
            final boolean[] touchInCarousel = {false};
            final android.view.GestureDetector tabFling = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onFling(android.view.MotionEvent e1, android.view.MotionEvent e2, float vx, float vy) {
                        if (e1 == null || e2 == null || touchInCarousel[0]) return false;
                        float dx = e2.getRawX() - e1.getRawX();
                        float dy = e2.getRawY() - e1.getRawY();
                        if (Math.abs(dx) > dp(72) && Math.abs(dx) > Math.abs(dy) * 1.5f && Math.abs(vx) > 250f) {
                            int next = dx < 0 ? Math.min(SETTINGS - 1, tab + 1) : Math.max(0, tab - 1);
                            if (next != tab) {
                                AppAudioEngine.playSwipe(sv);
                                selectTab(next);
                                return true;
                            }
                        }
                        return false;
                    }
                });
            sv.setOnTouchListener((v, e) -> {
                int a = e.getActionMasked();
                if (a == android.view.MotionEvent.ACTION_DOWN) {
                    touchInCarousel[0] = isPointInHorizontalScroll(col, e.getRawX(), e.getRawY());
                }
                tabFling.onTouchEvent(e);
                if (a == android.view.MotionEvent.ACTION_MOVE && sv.getScrollY() == 0 && !refreshing) {
                    if (from[0] < 0) from[0] = e.getRawY();
                    col.setTranslationY(Math.max(0, Math.min((e.getRawY() - from[0]) / 3, dp(64))));
                } else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) {
                    boolean go = a == android.view.MotionEvent.ACTION_UP && col.getTranslationY() >= dp(48);
                    col.animate().translationY(0).setDuration(150).start();
                    from[0] = -1;
                    touchInCarousel[0] = false;
                    if (go) { AppAudioEngine.playSwipe(sv); refresh(); }
                } else from[0] = -1;
                return false;
            });
        }
        if (tabs() && state == null) tab = 0;
        setContentView(withNav(sv));
        Warp.listeners.add(warpChanged);
        DnsShieldManager.addListener(dnsChanged);
        NetSpeedGuard.addListener(netSpeedChanged);

        // Once per install: an update from a version with built-in sources gets them added (Sources.migrate), then a notice
        if (!App.prefs.contains("sourcesVersion")) Warp.whenSettled(() -> App.io.execute(() -> { if (Sources.migrate()) runOnUiThread(this::build); }));
        // The sources (sites, channels, title links) refresh whenever the app starts and they are older than 12 hours
        if (Sources.stale() || Iptv.stale()) Warp.whenSettled(() -> App.io.execute(() -> {
            boolean sources = Sources.stale() && Sources.refresh(null);
            boolean iptv = Iptv.stale() && Iptv.refresh();
            if (sources || iptv) runOnUiThread(this::build);
        }));
        Warp.whenSettled(() -> App.io.execute(Sources::refreshLinks));
        // Skip heavy background IPTV channel health sweeps when continuous monitor detects 50-100 KB/s link
        if (!NetSpeedGuard.isUltraSlow()) Warp.whenSettled(() -> App.io.execute(Iptv::sweep));

        if (tabs() && !launchHandled) {
            if (enforceMandatoryNexusAuthIfNeeded()) {
                pendingInitialPostAuth = true;
            } else {
                launchHandled = true;
                requestMissingPermissions(false);
                if (!NhostVipManager.hasSession(this)) {
                    Profiles.Profile curP = Profiles.current();
                    if (Profiles.promptOnLaunch()) page.post(() -> Profiles.showPicker(this, () -> { verifiedPinProfileId = Profiles.current().id; refreshBottomBar(); rebuild(); }));
                    else if (curP.hasProtection() && !curP.id.equals(verifiedPinProfileId)) page.post(() -> Profiles.requirePin(this, curP, () -> { verifiedPinProfileId = curP.id; refreshBottomBar(); rebuild(); }));
                    else page.postDelayed(this::maybeShowSupportPrompt, 2500);
                } else {
                    page.postDelayed(this::maybeShowSupportPrompt, 2500);
                }
            }
            NexusShortcutsHelper.registerDynamicShortcuts(this);
            handleQuickLaunchExtras(getIntent());
            page.postDelayed(() -> StorageUsageHelper.checkAndWarnIfHigh(this), 3200);
        }
    }

    private void handleQuickLaunchExtras(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra("toggle_floating", false)) {
            intent.removeExtra("toggle_floating");
            FloatingDownloadService.toggle(this);
        }
        int targetTab = intent.getIntExtra("open_tab", -1);
        if (targetTab >= 0 && targetTab <= SETTINGS && tabs()) {
            intent.removeExtra("open_tab");
            selectTab(targetTab);
        }
    }

    private static String verifiedPinProfileId = "";
    private static boolean pendingInitialPostAuth = false;
    private long lastAuthGateLaunchMs = 0L;

    private final NhostVipManager.SessionListener nhostSessionListener = () -> {
        if (!isFinishing() && tabs()) {
            refreshProfilePill();
            enforceMandatoryNexusAuthIfNeeded();
        }
    };

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        enforceMandatoryNexusAuthIfNeeded();
        handleQuickLaunchExtras(intent);
    }

    boolean enforceMandatoryNexusAuthIfNeeded() {
        if (!tabs() || NhostVipManager.hasSession(this)) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastAuthGateLaunchMs > 1200L) {
            lastAuthGateLaunchMs = now;
            startActivity(NexusComposeActivity.openAuthGate(this));
        }
        return true;
    }

    void applyVisualThemeColors() {
        NexusVipEntitlements.applyThemeToHomeConstants(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if (page != null) page.setBackgroundColor(BG);
        if (col != null) col.setBackgroundColor(BG);
        refreshBottomBar();
        rebuild();
    }

    @Override protected void onResume() {
        super.onResume();
        if (tabs()) {
            NhostVipManager.addSessionListener(nhostSessionListener);
            NhostVipManager.ensureAutoRefreshActive(this);
        }
        if (enforceMandatoryNexusAuthIfNeeded()) return;
        if (pendingInitialPostAuth && tabs() && !launchHandled) {
            pendingInitialPostAuth = false;
            launchHandled = true;
            requestMissingPermissions(false);
            if (!NhostVipManager.hasSession(this)) {
                Profiles.Profile curP = Profiles.current();
                if (Profiles.promptOnLaunch()) page.post(() -> Profiles.showPicker(this, () -> { verifiedPinProfileId = Profiles.current().id; refreshBottomBar(); rebuild(); }));
                else if (curP.hasProtection() && !curP.id.equals(verifiedPinProfileId)) page.post(() -> Profiles.requirePin(this, curP, () -> { verifiedPinProfileId = curP.id; refreshBottomBar(); rebuild(); }));
            }
        }
        if (tabs() && NhostVipManager.hasSession(this)) LocalTasteEngine.syncFromNhostAsync(this, false);
        NexusVipEntitlements.applyThemeToHomeConstants(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if (page != null) page.setBackgroundColor(BG);
        AppAudioEngine.syncBgmState();
        boolean back = App.tv && (focusKey != null || focusPath != null) && savedTab == tab;   // coming back from a video or a page
        skipFocus = back;
        if (back) {   // the page holds the focus (unseen) while it is redrawn, so it never flashes on the rail's first button
            col.setFocusable(true);
            col.setDefaultFocusHighlightEnabled(false);
            col.requestFocus();
        }
        build();
        skipFocus = false;
        if (back) restoreFocus(15);
        refreshProfilePill();
        refreshBottomBar();
        if (tabs() && App.consumeSupportPromptDue()) col.postDelayed(this::showSupportInviteDialog, 450);
        else if (tabs()) col.postDelayed(this::maybePromptSwipeBar, 650);
        if (tabs() || this instanceof YouTubeActivity) {
            col.postDelayed(this::maybeEnforceInoelNexusSubscription, 250);
        }
    }

    // ---- TV: the remote's place is kept. Coming back to a screen puts it on the card it left from, not on the first button ----

    String focusKey;   // the card's own key (a title, channel or site), when it has one
    int[] focusPath;   // where it sat in the page: child numbers from the page down to it
    int savedScroll, savedTab = -1;
    private android.view.ActionMode activeFloatingActionMode;

    @Override public void onActionModeStarted(android.view.ActionMode mode) {
        if (mode != null && mode.getType() == android.view.ActionMode.TYPE_FLOATING) {
            if (activeFloatingActionMode != null && activeFloatingActionMode != mode) {
                android.view.ActionMode prev = activeFloatingActionMode;
                activeFloatingActionMode = null;
                try { prev.finish(); } catch (Throwable ignored) { }
            }
            activeFloatingActionMode = mode;
        }
        super.onActionModeStarted(mode);
    }

    @Override public void onActionModeFinished(android.view.ActionMode mode) {
        if (mode == activeFloatingActionMode) {
            activeFloatingActionMode = null;
        }
        super.onActionModeFinished(mode);
    }

    protected void dismissFloatingActionMode() {
        android.view.ActionMode mode = activeFloatingActionMode;
        activeFloatingActionMode = null;
        if (mode != null) {
            try { mode.finish(); } catch (Throwable ignored) { }
        }
    }

    @Override public void finish() {
        dismissFloatingActionMode();
        super.finish();
    }

    @Override protected void onPause() {
        dismissFloatingActionMode();
        super.onPause();
        NhostVipManager.removeSessionListener(nhostSessionListener);
        col.removeCallbacks(heroTick);   // the picture stops changing while another screen is up (onResume draws Home again)
        if (page != null) page.removeCallbacks(lazyPump);
        lazyScheduled = false;
        View f = getCurrentFocus();
        focusKey = null;
        focusPath = null;
        if (!App.tv || f == null || !inside(f, col)) return;
        rememberPlace(f);
    }

    /** The card the remote is on (its key and its place in the page), with the scroll and the tab, for restoreFocus. */
    void rememberPlace(View f) {
        focusKey = f.getTag() instanceof String ? (String) f.getTag() : null;
        List<Integer> path = new ArrayList<>();
        for (View v = f; v != col; v = (View) v.getParent()) path.add(0, ((android.view.ViewGroup) v.getParent()).indexOfChild(v));
        focusPath = new int[path.size()];
        for (int i = 0; i < focusPath.length; i++) focusPath[i] = path.get(i);
        savedScroll = page.getScrollY();
        savedTab = tab;
    }

    /**
     * build() again with the scroll and the remote where they were: a setting changed, so the page is redrawn but the user stays on the
     * row (a plain build() starts at the top and the remote lands on the first card, so every change meant scrolling back down).
     */
    void rebuild() {
        refreshProfilePill();
        refreshBottomBar();
        maybePromptSwipeBar();
        View f = getCurrentFocus();
        int y = page.getScrollY();
        boolean keep = App.tv && f != null && inside(f, col);
        if (keep) {
            rememberPlace(f);
            col.setFocusable(true);   // the page holds the focus (unseen) while it is redrawn, as in onResume
            col.setDefaultFocusHighlightEnabled(false);
            col.requestFocus();
        }
        skipFocus = keep;
        build();
        skipFocus = false;
        if (keep) restoreFocus(15);
        else page.post(() -> page.scrollTo(0, y));
    }

    // ---- Infinite scroll: the next page of a long list arrives when the page is scrolled to within a screen of its end ----

    Runnable nextPage;   // loads it; run once, the page that arrives sets the next one
    boolean focusFirst;  // TV: the remote opens on the first poster when its list arrives

    void nearEnd() {
        View content = page.getChildAt(0);
        Runnable r = nextPage;
        if (r == null || content == null || page.getScrollY() + 3 * page.getHeight() < content.getBottom()) return;
        nextPage = null;
        r.run();
    }

    /** TV: when a list arrives, the remote opens on its first card (or the Retry button) unless it already moved into the page. */
    void focusContent(View first) {
        if (firstCard == null) firstCard = first;
        if (!focusFirst) return;
        focusFirst = false;
        if (!inside(getCurrentFocus(), col)) { firstCard.requestFocus(); col.setFocusable(false); }
    }

    static boolean inside(View v, View root) {
        for (android.view.ViewParent p = v == null ? null : v.getParent(); p != null; p = p.getParent()) if (p == root) return true;
        return false;
    }

    static boolean isPointInHorizontalScroll(View v, float rawX, float rawY) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        if (rawX < loc[0] || rawX > loc[0] + v.getWidth() || rawY < loc[1] || rawY > loc[1] + v.getHeight()) return false;
        if (v instanceof HorizontalScrollView && v.canScrollHorizontally(-1) || (v instanceof HorizontalScrollView && v.canScrollHorizontally(1))) {
            return true;
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup vg = (android.view.ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                if (isPointInHorizontalScroll(vg.getChildAt(i), rawX, rawY)) return true;
            }
        }
        return false;
    }

    /** The card at the remembered place if it is the same card, else the first card with its key, else whatever sits at the place. Rows that fill in late are waited for. */
    void restoreFocus(int tries) {
        if (focusKey == null && focusPath == null) return;
        View at = col;
        for (int i = 0; focusPath != null && at != null && i < focusPath.length; i++)
            at = at instanceof android.view.ViewGroup && focusPath[i] < ((android.view.ViewGroup) at).getChildCount() ? ((android.view.ViewGroup) at).getChildAt(focusPath[i]) : null;
        if (at == col || (at != null && !at.isFocusable())) at = null;
        View pick = at != null && (focusKey == null || focusKey.equals(at.getTag())) ? at : focusKey != null ? keyed(col, focusKey) : null;
        if (pick == null && tries <= 0) pick = at;   // the card is gone (watched to the end, removed): the same spot
        if (pick == null && tries > 0) { col.postDelayed(() -> restoreFocus(tries - 1), 100); return; }
        focusKey = null;
        focusPath = null;
        if (pick == null) pick = firstCard;
        if (pick != null) {
            page.scrollTo(0, savedScroll);
            pick.requestFocus();
        }
        col.setFocusable(false);
    }

    static View keyed(View v, String key) {
        if (v.isFocusable() && key.equals(v.getTag())) return v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            View hit = keyed(((android.view.ViewGroup) v).getChildAt(i), key);
            if (hit != null) return hit;
        }
        return null;
    }

    View railView;

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (holdBack(this, e)) return true;
        // TV: Up and Down stay where they are, in the page or in the rail. (Android picks the nearest button anywhere on screen,
        // so Down at the end of a page jumped into the rail.) Left and Right cross between the two.
        int k = e.getKeyCode();
        View f = getCurrentFocus();
        if (App.tv && f != null && !(f instanceof EditText)) {
            boolean inPage = inside(f, page);
            boolean inRail = railView != null && inside(f, railView);
            if (k == android.view.KeyEvent.KEYCODE_DPAD_UP || k == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                android.view.ViewGroup zone = inPage ? page : inRail ? (android.view.ViewGroup) railView : null;
                if (zone != null) {
                    if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                        int dir = k == android.view.KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN;
                        View n = android.view.FocusFinder.getInstance().findNextFocus(zone, f, dir);
                        if (n != null) n.requestFocus();
                        else if (zone == page) page.arrowScroll(dir);
                        else if (zone == railView && railView instanceof ScrollView) ((ScrollView) railView).arrowScroll(dir);
                    }
                    return true;
                }
            } else if (k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && inRail && page != null) {
                if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                    View next = firstFocusableIn(page);
                    if (next != null) {
                        next.requestFocus();
                        return true;
                    }
                } else {
                    return true;
                }
            } else if (k == android.view.KeyEvent.KEYCODE_DPAD_LEFT && inPage && railView != null) {
                View insideLeft = android.view.FocusFinder.getInstance().findNextFocus(page, f, View.FOCUS_LEFT);
                if (insideLeft == null) {
                    if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                        View target = (tabViews != null && tab >= 0 && tab < tabViews.size()) ? tabViews.get(tab) : firstFocusableIn(railView);
                        if (target != null) {
                            target.requestFocus();
                            return true;
                        }
                    } else {
                        return true;
                    }
                }
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private View firstFocusableIn(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) return null;
        if (root.isFocusable() && root.isShown() && root.getWidth() > 0 && root.getHeight() > 0) return root;
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = firstFocusableIn(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Override public boolean onKeyUp(int k, android.view.KeyEvent e) {
        View f = getCurrentFocus();
        if (k != android.view.KeyEvent.KEYCODE_MENU || f == null) return super.onKeyUp(k, e);
        f.performLongClick();
        return true;
    }

    @Override protected void onDestroy() {
        dismissFloatingActionMode();
        if (inoelSubGateDialog != null) {
            try { if (inoelSubGateDialog.isShowing()) inoelSubGateDialog.dismiss(); } catch (Throwable ignored) { }
            inoelSubGateDialog = null;
        }
        Warp.listeners.remove(warpChanged);
        DnsShieldManager.removeListener(dnsChanged);
        NetSpeedGuard.removeListener(netSpeedChanged);
        super.onDestroy();
    }

    boolean refreshing;

    /** Loads the open tab again: catalog lists from the network, and the site lists (Sports, Home) or the channels (IPTV). */
    void refresh() {
        if (refreshing) return;
        Catalog.expire();
        if (tab == TAB_MANGAS) MangaManager.expireCatalogCache();
        final int t = tab;
        if (t != 3 && t != TAB_IPTV) {   // poster rows show their placeholders while they load: that is the sign
            build();
            if (t == 0) App.io.execute(() -> Sources.refresh(Sources.SITES));
            return;
        }
        refreshing = true;
        LinearLayout refreshCard = inoelMascotCard(this, R.drawable.mascot_inoel_loading, App.t(R.string.home_loading), ACCENT, true, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(8));
        col.addView(refreshCard, 0, lp);
        App.io.execute(() -> {
            if (t == TAB_IPTV) Iptv.refresh(); else Sources.refresh(Sources.SITES);
            runOnUiThread(() -> { refreshing = false; if (tab == t) build(); });
        });
    }

    /**
     * A screen's content with the navigation around it, on every screen: a TV has the rail down the left side (one Left press from any row),
     * a phone the tabs along the bottom, and on the tab screens the top bar. A page on top of the tabs (title, search, a list) goes Home on a tab press.
     */
    FrameLayout bottomNavSlot;
    boolean swipeBarPromptShowing;
    static final int REQ_INOEL_SUB_GATE = 948;
    AlertDialog inoelSubGateDialog;
    boolean inoelSubChecking;

    View withNav(View content) {
        tabViews.clear();
        tabBar = tabBar();
        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(BG);
        if (App.tv) {
            root.addView(rail(), new LinearLayout.LayoutParams(dp(RAIL), -1));
            root.addView(content, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            root.setOrientation(LinearLayout.VERTICAL);
            if (tabs()) root.addView(topBar());
            root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
            View line = new View(this);
            line.setBackgroundColor(0x14FFFFFF);
            root.addView(line, new LinearLayout.LayoutParams(-1, 1));
            bottomNavSlot = new FrameLayout(this);
            bottomNavSlot.setBackgroundColor(NAV);
            root.addView(bottomNavSlot, new LinearLayout.LayoutParams(-1, -2));
            refreshBottomBar();
            getWindow().setNavigationBarColor(NAV);
        }
        styleTabs();
        return root;
    }

    void refreshBottomBar() {
        if (App.tv || bottomNavSlot == null) return;
        bottomNavSlot.removeAllViews();
        if (tabBar != null && tabBar.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) tabBar.getParent()).removeView(tabBar);
        }
        if (!LevelsRewards.isSwipeBarEnabled()) {
            bottomNavSlot.addView(tabBar, new FrameLayout.LayoutParams(-1, -2));
            return;
        }

        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setBackgroundColor(NAV);

        TextView swipeHint = text("• ◦  Desliza la barra hacia la derecha/izquierda  ›", 9.5f, ACCENT_LIGHT, true);
        swipeHint.setGravity(Gravity.CENTER);
        swipeHint.setPadding(dp(8), dp(3), dp(8), dp(1));

        android.widget.HorizontalScrollView pager = new android.widget.HorizontalScrollView(this);
        pager.setHorizontalScrollBarEnabled(false);
        pager.setOverScrollMode(View.OVER_SCROLL_NEVER);
        pager.setFillViewport(false);

        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        final int ITEMS_PER_BAR = 5;
        List<View> allMultiItems = buildAllMultifunctionItems();
        List<LinearLayout> multiBars = new ArrayList<>();
        for (int i = 0; i < allMultiItems.size(); i += ITEMS_PER_BAR) {
            LinearLayout pageBar = new LinearLayout(this);
            pageBar.setGravity(Gravity.CENTER_VERTICAL);
            pageBar.setBackgroundColor(NAV);
            pageBar.setPadding(dp(4), 0, dp(4), 0);
            int end = Math.min(i + ITEMS_PER_BAR, allMultiItems.size());
            for (int j = i; j < end; j++) {
                pageBar.addView(allMultiItems.get(j));
            }
            // Keep spacing even if the last page has fewer than 5 items
            for (int padIdx = end - i; padIdx < ITEMS_PER_BAR; padIdx++) {
                View spacer = new View(this);
                LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(0, 1, 1f);
                spLp.setMargins(dp(3), dp(2), dp(3), dp(3));
                pageBar.addView(spacer, spLp);
            }
            multiBars.add(pageBar);
        }

        final int totalPages = 1 + multiBars.size();
        track.addView(tabBar, new LinearLayout.LayoutParams(dp(360), -2));
        for (LinearLayout mb : multiBars) {
            track.addView(mb, new LinearLayout.LayoutParams(dp(360), -2));
        }
        pager.addView(track, new FrameLayout.LayoutParams(-2, -2));

        final int[] curPage = {0};
        final float[] downX = {0f};
        Runnable updateIndicator = () -> {
            StringBuilder dots = new StringBuilder();
            for (int p = 0; p < totalPages; p++) {
                if (p > 0) dots.append(' ');
                dots.append(p == curPage[0] ? '●' : '○');
            }
            String label;
            if (curPage[0] == 0) {
                label = dots + "  Desliza para ver más funciones ›";
                swipeHint.setTextColor(MUTED);
            } else {
                label = "‹ " + dots + "  Funciones (" + curPage[0] + "/" + multiBars.size() + ")"
                    + (curPage[0] < multiBars.size() ? " ›" : "");
                swipeHint.setTextColor(ACCENT_LIGHT);
            }
            swipeHint.setText(label);
        };
        updateIndicator.run();

        swipeHint.setOnClickListener(v -> {
            int w = pager.getWidth();
            if (w <= 0) return;
            AppAudioEngine.playTap(v);
            curPage[0] = (curPage[0] + 1) % totalPages;
            pager.smoothScrollTo(curPage[0] * w, 0);
            updateIndicator.run();
        });

        pager.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int w = r - l;
            if (w <= 0) return;
            boolean changed = tabBar.getLayoutParams().width != w;
            if (!changed) {
                for (LinearLayout mb : multiBars) {
                    if (mb.getLayoutParams().width != w) { changed = true; break; }
                }
            }
            if (changed) {
                tabBar.getLayoutParams().width = w;
                for (LinearLayout mb : multiBars) mb.getLayoutParams().width = w;
                track.requestLayout();
                pager.post(() -> pager.scrollTo(curPage[0] * w, 0));
            }
        });

        pager.setOnTouchListener((v, ev) -> {
            int act = ev.getActionMasked();
            if (act == android.view.MotionEvent.ACTION_DOWN) {
                downX[0] = ev.getRawX();
            } else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) {
                int w = pager.getWidth();
                if (w > 0) {
                    int sx = pager.getScrollX();
                    float dx = downX[0] - ev.getRawX();
                    int next = Math.round(sx / (float) w);
                    if (dx > dp(36)) next = Math.min(totalPages - 1, curPage[0] + 1);
                    else if (dx < -dp(36)) next = Math.max(0, curPage[0] - 1);
                    if (next != curPage[0]) AppAudioEngine.playSwipe(pager);
                    curPage[0] = Math.max(0, Math.min(totalPages - 1, next));
                    updateIndicator.run();
                    final int snapPage = curPage[0];
                    pager.post(() -> pager.smoothScrollTo(snapPage * w, 0));
                }
            }
            return false;
        });

        wrapper.addView(swipeHint, new LinearLayout.LayoutParams(-1, -2));
        wrapper.addView(pager, new LinearLayout.LayoutParams(-1, -2));
        bottomNavSlot.addView(wrapper, new FrameLayout.LayoutParams(-1, -2));
    }

    List<View> buildAllMultifunctionItems() {
        List<View> items = new ArrayList<>();

        // 1. Nexus-Tube · 2. Descargas · 3. Flotante · 4. Nexus Player · 5. Doramas · 6. VPN DNS
        items.add(multiBarItem(R.drawable.ic_movie, "Nexus-Tube", 0xFFEF4444, v -> {
            AppAudioEngine.playTap(v);
            startActivity(new Intent(this, YouTubeActivity.class));
        }));

        items.add(multiBarItem(R.drawable.ic_download, "Descargas", 0xFF34D399, v -> {
            AppAudioEngine.playTap(v);
            AnimUtil.startWithTransition(this, new Intent(this, DownloadsActivity.class));
        }));

        boolean floatOn = FloatingDownloadService.isRunning();
        items.add(multiBarItem(R.drawable.ic_download, floatOn ? "Flotante ON" : "Flotante", floatOn ? GREEN : 0xFF38BDF8, v -> {
            AppAudioEngine.playTap(v);
            FloatingDownloadService.toggle(this);
            toast(FloatingDownloadService.isRunning() ? "Botón Flotante desactivado" : "Botón Flotante listo");
            if (bottomNavSlot != null) bottomNavSlot.postDelayed(this::refreshBottomBar, 260);
        }));

        items.add(multiBarItem(R.drawable.ic_movie, "Nexus Player", 0xFF38BDF8, v -> {
            AppAudioEngine.playTap(v);
            startActivity(new Intent(this, NexusPlayerActivity.class));
        }));

        items.add(multiBarItem(R.drawable.ic_tv, App.t(R.string.swipe_bar_tab_doramas), 0xFFF472B6, v -> {
            AppAudioEngine.playTap(v);
            startActivity(new Intent(this, DoramasActivity.class));
        }));

        boolean dnsOn = DnsShieldManager.isVpnActive();
        items.add(multiBarItem(R.drawable.ic_shield_check, dnsOn ? "VPN ON" : "VPN DNS", dnsOn ? GREEN : ACCENT_LIGHT, v -> {
            AppAudioEngine.playTap(v);
            DnsShieldManager.showDialog(this, () -> {
                updateChips();
                refreshBottomBar();
                if (tabs() && tab == SETTINGS) rebuild();
            });
        }));

        // 6. VPN DNS · 7. WARP · 8. Launcher · 9. Google · 10. Extractores · 11. Debrid · 12. Compartir cercano
        multiWarpItem = multiBarItem(
            Warp.state == Warp.State.ON ? R.drawable.ic_shield_check : R.drawable.ic_shield,
            Warp.state == Warp.State.ON ? "WARP ON" : (Warp.isEnabled() ? "WARP..." : "WARP"),
            Warp.state == Warp.State.ON ? GREEN : (Warp.isEnabled() ? AMBER : MUTED),
            v -> {
                AppAudioEngine.playTap(v);
                toggleWarp();
            });
        items.add(multiWarpItem);

        items.add(multiBarItem(
            R.drawable.ic_launcher_home,
            "Launcher",
            0xFF38BDF8,
            v -> {
                AppAudioEngine.playTap(v);
                AnimUtil.startWithTransition(this, new Intent(this, GamerModeActivity.class));
            }));

        items.add(multiBarItem(R.drawable.ic_language, App.t(R.string.swipe_bar_tab_google), 0xFF38BDF8, v -> {
            AppAudioEngine.playTap(v);
            startActivity(WebActivity.open(this, "Google", "https://www.google.com/", "https://www.google.com/")
                .putExtra("showUrlBar", true)
                .putExtra("searchEngine", "google"));
        }));

        items.add(multiBarItem(R.drawable.ic_extension, "Extractores", 0xFFF472B6, v -> {
            AppAudioEngine.playTap(v);
            AnimUtil.startWithTransition(this, NexusComposeActivity.open(this, NexusComposeActivity.TAB_EXTRACTORS));
        }));

        items.add(multiBarItem(R.drawable.ic_p_speed, "Debrid", 0xFF34D399, v ->
            DebridManager.showSetupDialog(this, this::rebuild)));

        items.add(multiBarItem(R.drawable.ic_nearby, "Compartir cercano", 0xFF34D399, v -> {
            AppAudioEngine.playTap(v);
            startActivity(new Intent(this, NearbyShareActivity.class));
        }));

        // 11. Guía TV · 12. DVR · 13. Rastreadores · 14. Elenco de TV · 15. Chrome→NEXUS
        items.add(multiBarItem(R.drawable.ic_live, "Guía TV", 0xFF22D3EE, v ->
            EpgManager.showGuideDialog(this, null, DvrRecorder::scheduleProgram)));

        items.add(multiBarItem(R.drawable.ic_download, "DVR", 0xFFF87171, v ->
            DvrRecorder.showRecordingsDialog(this)));

        items.add(multiBarItem(R.drawable.ic_refresh, "Rastreadores", 0xFF60A5FA, v ->
            Trackers.showHubDialog(this, this::rebuild)));

        items.add(multiBarItem(R.drawable.ic_p_cast, "Elenco de TV", 0xFFFBBF24, v ->
            Cast.showCastDialog(this, "NEXUS OS", "", t -> toast("✓ TV lista: " + t[2] + ". Abre cualquier video y toca 📺 para enviar."))));

        items.add(multiBarItem(R.drawable.ic_language, "Chrome→NEXUS", 0xFF22D3EE, v ->
            ChromeVideoActivity.showConfigDialog(this)));

        // 16. Misiones · 17. Salas Party · 18. Nexus VIP · 19. Inteligente · 20. Centro
        int readyMissions = LevelsRewards.claimableMissionsCount();
        items.add(multiBarItem(R.drawable.ic_trophy,
            readyMissions > 0 ? ("Misiones (" + readyMissions + ")") : "Misiones",
            0xFFFACC15,
            v -> LevelsRewards.showMissions(this, () -> { refreshProfilePill(); rebuild(); })));

        items.add(multiBarItem(R.drawable.ic_nearby, "Salas Party", 0xFFA855F7, v -> {
            AppAudioEngine.playTap(v);
            AnimUtil.startWithTransition(this, new Intent(this, WatchPartyActivity.class));
        }));

        boolean isGodMode = NexusVipEntitlements.isGodModeActive(this);
        boolean isVipCached = NexusVipEntitlements.isVipUnlocked(this);
        String activeBadgeEmoji = isVipCached ? NexusVipEntitlements.activeBadgeEmoji(this, Profiles.current().vipBadgeId) : "";
        String vipBtnLabel = isGodMode ? "∞ VIP" : (isVipCached ? (activeBadgeEmoji + " VIP ✓").trim() : "Nexus VIP");
        items.add(multiBarItem(R.drawable.ic_sparkle, vipBtnLabel, isGodMode ? 0xFFFACC15 : 0xFFFBBF24, v -> {
            AppAudioEngine.playTap(v);
            AnimUtil.startWithTransition(this, NexusComposeActivity.open(this, NexusComposeActivity.TAB_VIP));
        }));

        items.add(multiBarItem(R.drawable.ic_sparkle, "Inteligente", 0xFF38BDF8, v ->
            showSmartFeaturesDialog()));

        items.add(multiBarItem(R.drawable.ic_sparkle, "Centro", 0xFF38BDF8, v -> {
            AppAudioEngine.playTap(v);
            AnimUtil.startWithTransition(this, NexusComposeActivity.open(this, NexusComposeActivity.TAB_OVERVIEW));
        }));

        // 21. Guía · 22. Módulos · 23. Donar
        items.add(multiBarItem(R.drawable.ic_info, "Guía", 0xFF34D399, v -> {
            AppAudioEngine.playTap(v);
            AnimUtil.startWithTransition(this, NexusComposeActivity.open(this, NexusComposeActivity.TAB_GUIDE));
        }));

        items.add(multiBarItem(R.drawable.ic_extension, "Módulos", 0xFF22D3EE, v -> {
            AppAudioEngine.playTap(v);
            AnimUtil.startWithTransition(this, NexusComposeActivity.open(this, NexusComposeActivity.TAB_MODULES));
        }));

        items.add(multiBarItem(R.drawable.ic_wallet, "Donar", 0xFFFBBF24, v -> {
            AppAudioEngine.playTap(v);
            showDonateUsdtDialog();
        }));

        return items;
    }

    void showSmartFeaturesDialog() {
        if (isFinishing()) return;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView head = text("⚡ Funciones Inteligentes", 15, Color.WHITE, true);
        head.setPadding(0, 0, 0, dp(8));
        root.addView(head);

        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            if (root.getChildCount() > 1) root.removeViews(1, root.getChildCount() - 1);
            boolean autoTr = SmartFeatures.isAutoTrailersEnabled();
            boolean smartDl = SmartFeatures.isSmartDownloadsEnabled();
            boolean wifiOnly = SmartFeatures.isWifiOnly();
            boolean autoDel = SmartFeatures.isAutoDeleteWatched();
            boolean chromeAuto = SmartFeatures.isChromeVideoAutoOpen();

            root.addView(smartRow("Auto-Tráilers sin anuncios", "Vista previa en ventana dentro de cada título", autoTr, () -> {
                SmartFeatures.setAutoTrailersEnabled(!autoTr);
                render[0].run();
            }));
            root.addView(smartRow("Smart Downloads", "Pre-descarga el siguiente episodio al 85%", smartDl, () -> {
                SmartFeatures.setSmartDownloadsEnabled(!smartDl);
                render[0].run();
            }));
            root.addView(smartRow("Solo en Wi-Fi", "Evita consumo de datos móviles", wifiOnly, () -> {
                SmartFeatures.setWifiOnly(!wifiOnly);
                render[0].run();
            }));
            root.addView(smartRow("Auto-borrar visto", "Opcional · desactivado por defecto", autoDel, () -> {
                SmartFeatures.setAutoDeleteWatched(!autoDel);
                render[0].run();
            }));
            root.addView(smartRow("Chrome → NEXUS", "Abre videos compartidos desde Chrome", chromeAuto, () -> {
                SmartFeatures.setChromeVideoAutoOpen(this, !chromeAuto);
                render[0].run();
            }));
        };
        render[0].run();

        new AlertDialog.Builder(this)
            .setView(root)
            .setPositiveButton("Listo", (d, w) -> { if (tab == SETTINGS) rebuild(); })
            .show();
    }

    private View smartRow(String title, String sub, boolean on, Runnable toggle) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(11), dp(9), dp(11), dp(9));
        row.setBackground(rounded(CARD, dp(10)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(7);
        row.setLayoutParams(lp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView tv = text(title, 13, Color.WHITE, true);
        info.addView(tv);
        TextView sv = text(sub, 11, MUTED, false);
        info.addView(sv);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView pill = text(on ? "ON" : "OFF", 11, on ? 0xFF042F2E : MUTED, true);
        pill.setPadding(dp(10), dp(5), dp(10), dp(5));
        pill.setBackground(rounded(on ? GREEN : CARD_HI, dp(8)));
        row.addView(pill);

        row.setOnClickListener(v -> toggle.run());
        focusable(row, dp(10));
        return row;
    }

    private TextView multiBarItem(int iconRes, String label, int tintColor, View.OnClickListener click) {
        TextView t = text(label, 9.5f, TEXT, true);
        t.setContentDescription(label);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setMinHeight(dp(50));
        t.setPadding(dp(3), dp(7), dp(3), dp(7));
        android.graphics.drawable.Drawable d = getDrawable(iconRes).mutate();
        int icSz = dp(19);
        d.setBounds(0, 0, icSz, icSz);
        d.setTint(tintColor);
        t.setCompoundDrawablesRelative(null, d, null, null);
        t.setCompoundDrawablePadding(dp(3));
        t.setBackground(roundedCard(0x16FFFFFF, 0x26FFFFFF, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(dp(3), dp(2), dp(3), dp(3));
        t.setLayoutParams(lp);
        AnimUtil.attachPressSpring(t, 0.93f, 1.02f);
        t.setOnClickListener(click);
        focusable(t, dp(12));
        return t;
    }

    void maybePromptSwipeBar() {
        if (!tabs() || App.tv || isFinishing() || isDestroyed() || swipeBarPromptShowing) return;
        if (!LevelsRewards.needsLevel10BarPrompt()) return;
        swipeBarPromptShowing = true;
        LevelsRewards.markLevel10BarPromptShown();
        int lv = Profiles.current().level();
        new AlertDialog.Builder(this)
            .setTitle(R.string.swipe_bar_unlock_title)
            .setMessage(App.t(R.string.swipe_bar_unlock_msg, lv))
            .setPositiveButton(R.string.swipe_bar_activate_now, (d, w) -> {
                LevelsRewards.setSwipeBarEnabled(true);
                refreshBottomBar();
                rebuild();
                toast("⚡ Barra Multifunciones activada: desliza la barra inferior");
            })
            .setNegativeButton(R.string.swipe_bar_later, null)
            .setOnDismissListener(d -> swipeBarPromptShowing = false)
            .show();
    }

    void maybeEnforceInoelNexusSubscription() {
        if (isFinishing() || isDestroyed()) return;
        if (!(tabs() || this instanceof YouTubeActivity)) return;
        if (YouTubeEngine.isInoelNexusSubscribed()) {
            if (inoelSubGateDialog != null) {
                try { if (inoelSubGateDialog.isShowing()) inoelSubGateDialog.dismiss(); } catch (Throwable ignored) { }
                inoelSubGateDialog = null;
            }
            return;
        }
        showMandatoryInoelNexusDialog();
    }

    private void showMandatoryInoelNexusDialog() {
        if (isFinishing() || isDestroyed() || YouTubeEngine.isInoelNexusSubscribed()) return;
        if (inoelSubGateDialog != null && inoelSubGateDialog.isShowing()) return;
        boolean logged = YouTubeEngine.isLoggedIn();
        AlertDialog.Builder b = new AlertDialog.Builder(this)
            .setCancelable(false)
            .setTitle(App.t(R.string.inoel_gate_title));
        LinearLayout gateWrap = new LinearLayout(this);
        gateWrap.setOrientation(LinearLayout.VERTICAL);
        gateWrap.setPadding(dp(16), dp(8), dp(16), dp(4));
        LinearLayout gateCard = inoelMascotCard(this, R.drawable.mascot_inoel_error, App.t(R.string.inoel_gate_msg), 0xFFF43F5E, false, false);
        gateWrap.addView(gateCard, new LinearLayout.LayoutParams(-1, -2));
        b.setView(gateWrap)
            .setPositiveButton(logged ? App.t(R.string.inoel_gate_btn_sub) : App.t(R.string.inoel_gate_btn), (d, w) -> {
                inoelSubGateDialog = null;
                if (YouTubeEngine.isLoggedIn()) {
                    App.io.execute(() -> {
                        boolean ok = YouTubeEngine.autoSubscribeInoelNexus();
                        runOnUiThread(() -> {
                            if (ok) {
                                toast("✓ ¡Suscripción a @InoelNexus confirmada!");
                            } else {
                                startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_INOEL_SUB_GATE);
                            }
                        });
                    });
                } else {
                    startActivityForResult(new Intent(this, YouTubeAuthActivity.class), REQ_INOEL_SUB_GATE);
                }
            })
            .setNegativeButton(App.t(R.string.inoel_gate_btn_exit), (d, w) -> {
                inoelSubGateDialog = null;
                finishAffinity();
            });
        inoelSubGateDialog = b.create();
        inoelSubGateDialog.setCancelable(false);
        inoelSubGateDialog.setCanceledOnTouchOutside(false);
        inoelSubGateDialog.show();
    }

    /** Draws the selected tab. Subclasses (search, category, title) replace this whole method. */
    void build() {
        col.removeAllViews();
        firstCard = null;
        nextPage = null;
        stepCards = 0;
        focusFirst = false;
        col.removeCallbacks(heroTick);
        heroBox = null;
        heroImg = heroPending = null;
        heroAt = 0;
        heroFilms.clear();
        heroShows.clear();
        heroItems.clear();
        built++;
        cardW = App.tv ? 220 : 156;   // a site grid on another tab resizes the shared card width
        cardH = App.tv ? 92 : 62;
        styleTabs();
        switch (tab) {
            case 0: buildHome(); sourcesNotice(); break;
            case 1: catalogTab("movie", Cats.MOVIES, ""); break;
            case 2: catalogTab("series", Cats.TV, ""); break;
            case 3: sportsTab(); break;
            case 4: catalogTab("series", Cats.ANIME, ""); break;
            case TAB_MANGAS: mangasTab(); break;
            case TAB_IPTV: iptvTab(); break;
            default: settingsTab();
        }
        View first = firstCard;
        // at once (a wait showed the focus on the rail for a moment), and again after layout in case it could not take it yet
        if (App.tv && first != null && !skipFocus) {
            if (!first.requestFocus()) col.post(first::requestFocus);
            col.setFocusable(false);   // it only held the focus while the page was empty (selectTab)
        }
    }

    void buildHome() {
        heroBox = new FrameLayout(this);   // filled by the first poster row that has titles
        heroBox.setVisibility(View.GONE);
        col.addView(heroBox);

        List<History.Entry> history = History.continueWatching();
        if (!history.isEmpty()) {
            col.addView(heading(App.t(R.string.home_continue_watching)));
            LinearLayout row = row();
            for (History.Entry e : history) row.addView(historyCard(e));
        }

        List<Sites.Site> favs = Sites.favorites();
        if (!favs.isEmpty()) {   // only once something is marked (Add a site is also in Settings, Sites)
            LinearLayout favHead = new LinearLayout(this);
            favHead.setGravity(Gravity.BOTTOM);
            favHead.addView(heading(App.t(R.string.home_favorites_heart)), new LinearLayout.LayoutParams(0, -2, 1));
            favHead.addView(iconButton(R.drawable.ic_delete, App.t(R.string.home_clear_all_favorites), v -> confirmClearFavorites(favs.size())));
            col.addView(favHead);
            LinearLayout favRow = row();
            for (Sites.Site s : favs) favRow.addView(siteCard(s, false));
            favRow.addView(addCard());
        }

        List<Catalog.Title> mine = new ArrayList<>();
        for (Catalog.Title t : Catalog.mine()) if (Profiles.isTitleAllowedForCurrent(t)) mine.add(t);
        if (!mine.isEmpty()) {
            col.addView(heading(App.t(R.string.home_my_list)));
            LinearLayout row = row();
            for (Catalog.Title t : mine) row.addView(posterCard(t, posterW()));
        }
        List<MangaManager.MangaEntry> favMangas = MangaManager.favorites();
        if (!favMangas.isEmpty()) {
            col.addView(heading(App.t(R.string.home_fav_mangas)));
            LinearLayout mRow = row();
            for (MangaManager.MangaEntry m : favMangas) mRow.addView(mangaCoverCard(m, m.sourceName, posterW()));
        }
        List<Iptv.Channel> favIptv = Iptv.favorites();
        if (!favIptv.isEmpty()) {
            channelRow(App.t(R.string.home_fav_iptv), favIptv, App.tv ? 8 : 3, "fav", 14,
                v -> openIptv("fav", "", App.t(R.string.home_favorites), false));
        }
        pinnedCatalogRows("home");
        String movies = App.t(R.string.home_tab_movies), shows = App.t(R.string.home_tab_tv), anime = App.t(R.string.home_tab_anime);
        // If user explicitly picked a country, pin it first; otherwise and always showcase international content across all countries
        String region = App.region();
        loadHero();
        personalizedRow("Para ti", "Basado en tus gustos", false);
        if (Catalog.languages(region).length > 0) {
            String country = new java.util.Locale("", region).getDisplayCountry();
            titleRow(movies, country, "movie", "local=" + region, 1);
            titleRow(shows, country, "series", "local=" + region, 2);
        } else {
            titleRow(movies, App.t(R.string.home_world_row), "movie", "genre=" + Catalog.GENRE_INTL, 1);
            titleRow(shows, App.t(R.string.home_world_row), "series", "genre=" + Catalog.GENRE_INTL, 2);
        }
        // The rows below the first screen are added a frame later, so Home shows up at once
        final int id = built;
        col.post(() -> { if (id == built && tab == 0) lowerHome(movies, shows, anime, region); });
    }

    void personalizedRow(String head, String sub, boolean exploreOffset) {
        final int id = built;
        View h = heading(head, sub);
        LinearLayout row = row();
        col.addView(h, col.indexOfChild((View) row.getParent()));
        skeleton(row, posterW());
        App.io.execute(() -> {
            List<Catalog.Title> pool = new ArrayList<>();
            List<Catalog.Title> m = Catalog.cachedStale("movie", "");
            if (m == null || m.isEmpty()) m = Catalog.list("movie", "");
            if (m != null) pool.addAll(m);
            List<Catalog.Title> s = Catalog.cachedStale("series", "");
            if (s == null || s.isEmpty()) s = Catalog.list("series", "");
            if (s != null) pool.addAll(s);
            List<Catalog.Title> filtered = new ArrayList<>();
            for (Catalog.Title t : pool) {
                if (Profiles.isTitleAllowedForCurrent(t)) filtered.add(t);
            }
            List<Catalog.Title> ranked = LocalTasteEngine.rankCatalogForHome(this, filtered, 14, exploreOffset);
            runOnUiThread(() -> {
                if (id != built) return;
                row.removeAllViews();
                if (ranked == null || ranked.isEmpty()) {
                    col.removeView(h);
                    col.removeView((View) row.getParent());
                    return;
                }
                for (Catalog.Title t : ranked) row.addView(posterCard(t, posterW()));
            });
        });
    }

    void lowerHome(String movies, String shows, String anime, String region) {
        personalizedRow("Recomendados", "Similitud local + popularidad", true);
        // Each kind: what just came out, what everyone watches, and world mix
        String fresh = App.t(R.string.home_new), popular = App.t(R.string.home_popular);
        titleRow(movies, fresh, "movie", "genre=" + Catalog.NEW, 1);
        titleRow(movies, popular, "movie", "", 1);
        if (!region.isEmpty()) titleRow(movies, App.t(R.string.home_world_row), "movie", "genre=" + Catalog.GENRE_INTL, 1);
        titleRow(shows, fresh, "series", "genre=" + Catalog.NEW, 2);
        titleRow(shows, popular, "series", "", 2);
        if (!region.isEmpty()) titleRow(shows, App.t(R.string.home_world_row), "series", "genre=" + Catalog.GENRE_INTL, 2);
        titleRow(anime, fresh, "series", Catalog.NEW_ANIME, 4);
        titleRow(anime, popular, "series", Catalog.TRENDING_ANIME, 4);

        sourcesNote(Sources.SITES);
        List<Sites.Site> more = Sites.load().get(Cats.MORE);
        if (more != null) {
            col.addView(heading(App.t(R.string.home_more)));
            siteRow(Cats.MORE, more);
        }

        Map<String, List<Sites.Site>> langs = Sites.languages();
        if (!langs.isEmpty()) {
            col.addView(heading(App.t(R.string.home_other_languages)));
            LinearLayout row = row();
            for (Map.Entry<String, List<Sites.Site>> l : langs.entrySet()) row.addView(languageCard(l.getKey(), l.getValue().size()));
        }
    }

    FrameLayout heroBox;

    // ---- Home's opening picture: the top 5 films and series, one after the other every 20 seconds ----

    static final long HERO_MS = 20000;
    final List<Catalog.Title> heroFilms = new ArrayList<>(), heroShows = new ArrayList<>(), heroItems = new ArrayList<>();
    int heroAt, heroPicW;
    ImageView heroImg, heroPending;
    LinearLayout heroInfo, heroDots;
    TextView heroName, heroLine, heroAbout;
    ImageView heroPlay;
    final Runnable heroTick = new Runnable() {
        @Override public void run() {
            if (heroItems.size() > 1 && heroBox != null && heroBox.getVisibility() == View.VISIBLE) showHero((heroAt + 1) % heroItems.size());
            col.postDelayed(this, HERO_MS);
        }
    };

    /** The picture's titles are the world's most popular films and series (not the viewer's country's): from disk at once, else when the catalog answers. */
    void loadHero() {
        final int id = built;
        for (String type : new String[]{"movie", "series"}) {
            boolean film = type.equals("movie");
            List<Catalog.Title> hit = Catalog.cachedStale(type, "");
            boolean fresh = Catalog.cached(type, "") != null;
            if (hit != null && !hit.isEmpty()) {
                addHero(hit, film);
                if (fresh) continue;
            }
            App.io.execute(() -> {
                List<Catalog.Title> list = Catalog.list(type, "");
                runOnUiThread(() -> { if (id == built && list != null && (hit == null || hit.isEmpty())) addHero(list, film); });
            });
        }
    }

    /**
     * The top films and the top series feed the picture, taken in turns, five in all. It opens on the first one
     * as soon as that has a picture; the rest join the rotation as their rows arrive. Shown once its picture is here.
     */
    void addHero(List<Catalog.Title> list, boolean film) {
        if (heroBox == null) return;
        List<Catalog.Title> into = film ? heroFilms : heroShows;
        for (Catalog.Title t : list) {
            if (into.size() >= 5) break;
            if (!Catalog.backdrop(t).isEmpty() && !into.contains(t)) into.add(t);
        }
        heroItems.clear();
        for (int i = 0; heroItems.size() < 5 && (i < heroFilms.size() || i < heroShows.size()); i++) {
            if (i < heroFilms.size() && heroItems.size() < 5) heroItems.add(heroFilms.get(i));
            if (i < heroShows.size() && heroItems.size() < 5) heroItems.add(heroShows.get(i));
        }
        if (heroItems.isEmpty()) return;
        if (heroBox.getChildCount() == 0) {
            buildHero();
            showHero(0);
            col.removeCallbacks(heroTick);
            col.postDelayed(heroTick, HERO_MS);
        } else {
            drawDots();
        }
    }

    /** The frame of the picture: band, fades, the words, the play button and the dots. What is in them is showHero's. */
    void buildHero() {
        FrameLayout box = heroBox;
        int heroH = u(205, 200);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, heroH);
        lp.setMargins(-side, -col.getPaddingTop(), -side, 0);   // edge to edge, up to the bar
        box.setLayoutParams(lp);
        // A wide screen is much wider than the picture (16:9): filling the band cropped most of it away. There the picture keeps its own
        // shape on the right, the words sit on the page's colour on the left and the picture's left edge melts into it.
        boolean wide = getResources().getDisplayMetrics().widthPixels > heroH * 2.4f;
        heroPicW = wide ? heroH * 16 / 9 : -1;
        int clear = BG & 0xFFFFFF;
        View fade = new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{clear | 0x66000000, clear | 0x33000000, BG}));
        box.addView(fade, new FrameLayout.LayoutParams(-1, -1));   // the pictures go under this, as they come
        if (wide || App.tv) {   // the words sit on a darker left side (wide: over the picture's faded edge)
            View left = new View(this);
            left.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, wide ? new int[]{BG, clear | 0x59000000, clear} : new int[]{clear | 0xD9000000, clear | 0x59000000, clear}));
            box.addView(left, wide ? new FrameLayout.LayoutParams(heroPicW, -1, Gravity.END) : new FrameLayout.LayoutParams(-1, -1));
        }
        heroInfo = new LinearLayout(this);
        heroInfo.setOrientation(LinearLayout.VERTICAL);
        heroInfo.setPadding(side, 0, side, u(10, 8));
        heroInfo.setClipToPadding(false);   // the play button grows and draws its ring when focused: not cut off at the padding or the edge
        heroInfo.setClipChildren(false);
        box.setClipChildren(false);
        heroName = text("", sp(30, 24), Color.WHITE, true);
        heroName.setMaxLines(2);
        heroName.setEllipsize(TextUtils.TruncateAt.END);
        heroName.setShadowLayer(dp(6), 0, dp(1), 0x99000000);
        heroInfo.addView(heroName);
        heroLine = text("", sp(14, 12), 0xFFCBD5E1, false);
        heroLine.setSingleLine();
        heroLine.setEllipsize(TextUtils.TruncateAt.END);
        heroLine.setPadding(0, dp(4), 0, 0);
        heroInfo.addView(heroLine);
        if (App.tv) {
            heroAbout = text("", 14, 0xFFCBD5E1, false);
            heroAbout.setMaxLines(2);
            heroAbout.setEllipsize(TextUtils.TruncateAt.END);
            heroAbout.setMaxWidth(dp(520));
            heroAbout.setPadding(0, dp(6), 0, 0);
            heroInfo.addView(heroAbout, new LinearLayout.LayoutParams(-2, -2));
        }
        heroPlay = new ImageView(this);
        heroPlay.setImageResource(R.drawable.ic_pb_play);
        heroPlay.setColorFilter(Color.WHITE);
        int pad = u(11, 10);
        heroPlay.setPadding(pad, pad, pad, pad);
        GradientDrawable heroBtnBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{ACCENT_LIGHT, ACCENT});
        heroBtnBg.setCornerRadius(dp(24));
        heroPlay.setBackground(heroBtnBg);
        heroPlay.setElevation(dp(6));
        focusable(heroPlay, dp(24));
        heroPlay.setOnClickListener(v -> openTitle(heroItems.get(heroAt)));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(u(46, 42), u(46, 42));
        pl.topMargin = u(12, 10);
        heroInfo.addView(heroPlay, pl);
        box.addView(heroInfo, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        box.setOnClickListener(v -> openTitle(heroItems.get(heroAt)));
        heroDots = new LinearLayout(this);   // which of the five this is
        heroDots.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        dl.setMargins(0, 0, side, u(14, 12));
        box.addView(heroDots, dl);
    }

    void drawDots() {
        if (heroDots == null) return;
        heroDots.removeAllViews();
        if (heroItems.size() < 2) return;
        for (int i = 0; i < heroItems.size(); i++) {
            View d = new View(this);
            d.setBackground(rounded(i == heroAt ? ACCENT : 0x66FFFFFF, dp(3)));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(i == heroAt ? 16 : 6), dp(6));
            p.leftMargin = dp(5);
            heroDots.addView(d, p);
        }
    }

    /** The picture and words of heroItems[i]: the new picture fades in over the old one once it is here, and the words change with it. */
    void showHero(int i) {
        Catalog.Title t = heroItems.get(i);
        String art = Catalog.backdrop(t);
        if (art.isEmpty()) return;
        FrameLayout box = heroBox;
        ImageView old = heroImg, next = new ImageView(this);
        next.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (heroPending != null) box.removeView(heroPending);   // a picture that never came: it is not waited for any more
        if (old != null) next.setAlpha(0f);
        heroPending = next;
        box.addView(next, old == null ? 0 : box.indexOfChild(old) + 1, new FrameLayout.LayoutParams(heroPicW, -1, Gravity.END));
        // shown once the picture is here (from memory at once): an empty band would only push the page down
        View arrived = new View(this) {
            @Override public void setVisibility(int v) {
                if (heroPending != next) return;
                heroPending = null;
                box.setVisibility(View.VISIBLE);
                heroImg = next;
                heroAt = i;
                if (old == null) {
                    words(t);
                    AnimUtil.animateHeroReveal(box);
                    return;
                }
                next.setScaleX(1.03f);
                next.setScaleY(1.03f);
                next.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(480).withEndAction(() -> box.removeView(old)).start();
                heroInfo.animate().alpha(0f).translationY(dp(6)).setDuration(190).withEndAction(() -> {
                    words(t);
                    heroInfo.animate().alpha(1f).translationY(0f).setDuration(300).start();
                }).start();
            }
        };
        // loaded at once, not when "near the screen": the box is hidden until this very picture is here
        String key = art + "@1280";
        next.setTag(key);
        Bitmap hit = images.get(key);
        if (hit != null) show(next, hit, arrived); else startLoad(next, art, arrived, 1280, key);
    }

    /** The words of one title in the picture's frame. */
    void words(Catalog.Title t) {
        heroName.setText(t.name);
        List<String> meta = new ArrayList<>();
        if (!t.year.isEmpty()) meta.add(t.year);
        if (!t.rating.isEmpty()) meta.add("\u2605 " + t.rating);
        if (!t.genres.isEmpty()) meta.add(t.genres);
        heroLine.setText(TextUtils.join("    ", meta));
        if (heroAbout != null) {
            heroAbout.setText(t.overview);
            heroAbout.setVisibility(t.overview.isEmpty() ? View.GONE : View.VISIBLE);
            if (!t.overview.isEmpty()) {
                final String wantId = t.id;
                Catalog.localizeHeroOverviewAsync(t, () -> {
                    if (heroAbout != null && heroAt >= 0 && heroAt < heroItems.size()
                        && wantId.equals(heroItems.get(heroAt).id)) {
                        heroAbout.setText(t.overview);
                    }
                });
            }
        }
        heroPlay.setContentDescription(t.name);
        drawDots();
    }

    void openTitle(Catalog.Title t) {
        if (t != null && ("manga".equals(t.type) || (t.id != null && t.id.startsWith("manga:")))) {
            AddonPlayHelper.openMangaFromCatalogTitle(this, t);
            return;
        }
        AnimUtil.startWithTransition(this, new Intent(this, TitleActivity.class).putExtra("id", t.id).putExtra("type", t.type).putExtra("name", t.name).putExtra("year", t.year)
            .putExtra("poster", t.poster).putExtra("anime", t.anime).putExtra("dorama", t.dorama).putExtra("adult", t.adult).putExtra("genres", t.genres)
            .putExtra("tmdb", t.tmdb).putExtra("altImdb", t.altImdb).putExtra("mdlSlug", t.mdlSlug).putExtra("addonUrl", t.addonUrl));
    }

    /** One row of site cards. Picks come first; a long category shows its first batch and an "All" card for the rest. */
    void siteRow(String category, List<Sites.Site> sites) {
        LinearLayout row = row();
        boolean more = sites.size() > Sites.ROW_MAX + 2;
        for (Sites.Site s : more ? sites.subList(0, Sites.ROW_MAX) : sites) row.addView(siteCard(s, true));
        if (more) row.addView(allCard(category, sites.size()));
    }

    void confirmClearFavorites(int n) {
        confirm(App.t(R.string.home_clear_favorites_title), App.t(n == 1 ? R.string.home_clear_favorites_msg_one : R.string.home_clear_favorites_msg_many, n),
            App.t(R.string.home_clear_all), () -> { Sites.clearFavorites(); build(); toast(App.t(R.string.home_favorites_cleared)); });
    }

    // ---- voice input: the device's own speech recognizer (Google TV voice on a TV, the Google app on a phone) ----

    static final int REQ_VOICE = 77;
    java.util.function.Consumer<String> voiceDone;

    void listen(java.util.function.Consumer<String> then) {
        Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, App.t(R.string.home_voice_prompt))
            .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        voiceDone = then;
        try {
            startActivityForResult(i, REQ_VOICE);
        } catch (android.content.ActivityNotFoundException e) {
            toast(App.t(R.string.home_no_voice));
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_INOEL_SUB_GATE) {
            if (inoelSubGateDialog != null) {
                try { if (inoelSubGateDialog.isShowing()) inoelSubGateDialog.dismiss(); } catch (Throwable ignored) { }
                inoelSubGateDialog = null;
            }
            maybeEnforceInoelNexusSubscription();
            if (tabs() || this instanceof YouTubeActivity) rebuild();
            return;
        }
        if (LocalWatchPartyUi.handleStandaloneResult(req, res, data)) return;
        if (DnsShieldManager.handleActivityResult(req, res)) return;
        if (req != REQ_VOICE || res != RESULT_OK || data == null || voiceDone == null) return;
        java.util.ArrayList<String> said = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
        if (said != null && !said.isEmpty()) voiceDone.accept(said.get(0));
    }

    void confirm(String title, String message, String yes, Runnable then) {
        Subs.ask(this, title, new int[]{R.drawable.ic_info}, new String[]{message}, R.drawable.ic_p_check, yes, then);
    }

    /** The words without the symbol some translations put in front of them ("▶  Watch on X", "+  My list"): the icon says it. */
    static String bare(String s) {
        return s.replaceFirst("^[\\u25B6\\u2713+]\\s*", "");
    }

    /** An icon before a chip's text, in the text's colour. */
    void icon(TextView t, int icon) {
        android.graphics.drawable.Drawable d = getDrawable(icon).mutate();
        d.setTint(t.getCurrentTextColor());
        d.setBounds(0, 0, dp(18), dp(18));
        t.setCompoundDrawablesRelative(d, null, null, null);
        t.setCompoundDrawablePadding(dp(8));
        t.setGravity(Gravity.CENTER_VERTICAL);
    }

    // ---- tabs ----

    static final int TAB_MOVIES = 1, TAB_SPORTS = 3, TAB_MANGAS = 5, TAB_IPTV = 6, SETTINGS = 7;
    static final int[] TABS = {R.string.home_tab_home, R.string.home_tab_movies, R.string.home_tab_tv, R.string.home_tab_sports, R.string.home_tab_anime,
        R.string.home_tab_mangas, R.string.home_tab_iptv, R.string.home_tab_settings};
    final List<TextView> tabViews = new ArrayList<>();
    static final int[] TAB_ICONS = {R.drawable.ic_home, R.drawable.ic_movie, R.drawable.ic_tv, R.drawable.ic_trophy, R.drawable.ic_sparkle,
        R.drawable.ic_book, R.drawable.ic_live, R.drawable.ic_settings};
    static int tab;
    static final Map<Integer, String> genres = new HashMap<>();
    static String focusGenre;
    LinearLayout tabBar;
    ImageView gear;
    int built;
    boolean skipFocus;
    private static boolean launchHandled;

    /** Search, category and title screens are pages on top of the tabs and have no tab bar. */
    boolean tabs() { return true; }

    /** Posters say Movie, TV Series or Anime (Search, where the kinds are mixed). */
    boolean kindBadges() { return false; }

    LinearLayout tabBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        if (App.tv) bar.setOrientation(LinearLayout.VERTICAL);
        else bar.setBackgroundColor(NAV);
        for (int i = 0; i < SETTINGS; i++) {   // Settings is the gear (top bar on a phone, foot of the rail on a TV)
            final int n = i;
            TextView t = text(App.t(TABS[i]), App.tv ? 11 : 9.5f, MUTED, true);
            t.setContentDescription(t.getText());
            tabViews.add(t);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(0, dp(App.tv ? 6 : 7), 0, dp(App.tv ? 5 : 6));
            LinearLayout.LayoutParams lp = App.tv ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1);
            if (App.tv) lp.setMargins(0, dp(1), 0, dp(1));
            t.setLayoutParams(lp);
            // One line: a long name ("Configuración") gets a smaller font instead of wrapping
            t.addOnLayoutChangeListener((v, l, top, r, b, ol, ot, or, ob) -> {
                float room = r - l - dp(App.tv ? 6 : 4);   // clear of the neighbours and of a rounded screen corner
                if (room > 0 && t.getPaint().measureText(t.getText().toString()) > room && t.getTextSize() > dp(7))
                    t.post(() -> t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, t.getTextSize() * room / t.getPaint().measureText(t.getText().toString())));
            });
            t.setBackground(rounded(0, dp(12)));
            focusable(t, dp(12));
            if (App.tv) t.setForeground(null);   // the focus ring is in the background (styleTabs): the shared one does not draw on these
            else AnimUtil.attachPressSpring(t, 0.93f, 1.02f);
            t.setOnClickListener(v -> selectTab(n));
            bar.addView(t);
        }
        return bar;
    }

    static final int RAIL = 72;   // dp

    /** The app's brand title: NEXUS in crisp white, OS in sky blue. */
    TextView brand(float size) {
        TextView name = text("", size, TEXT, true);
        android.text.SpannableString s = new android.text.SpannableString("NEXUS OS");
        s.setSpan(new android.text.style.ForegroundColorSpan(ACCENT_LIGHT), 6, 8, 0);
        name.setText(s);
        name.setSingleLine();
        return name;
    }

    /** TV: logo, Search, the tabs, and at the foot WARP's state and Settings, down the left edge of every tab. */
    View rail() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setGravity(Gravity.CENTER_HORIZONTAL);
        r.setPadding(dp(7), dp(14), dp(7), dp(10));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_logo);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(dp(30), dp(30));
        r.addView(logo, ll);
        TextView name = brand(10);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(2), 0, dp(8));
        r.addView(name);
        ImageView search = iconButton(R.drawable.ic_search, App.t(R.string.home_search), v -> startActivity(new Intent(this, SearchActivity.class)));
        search.setColorFilter(TEXT);
        search.setBackground(rounded(CARD, dp(22)));
        ((LinearLayout.LayoutParams) search.getLayoutParams()).setMargins(0, 0, 0, dp(6));
        r.addView(search);
        r.addView(tabBar, new LinearLayout.LayoutParams(-1, -2));
        r.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        warpChip = chip(v -> toggleWarp());
        warpChip.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        r.addView(warpChip);
        updateChips();
        r.addView(profilePill(true));
        ImageView ytRail = iconButton(R.drawable.ic_yt_logo_badge, "Nexus-Tube", v ->
            startActivity(new Intent(this, YouTubeActivity.class)));
        ytRail.clearColorFilter();
        ((LinearLayout.LayoutParams) ytRail.getLayoutParams()).setMargins(0, dp(4), 0, 0);
        r.addView(ytRail);
        ImageView dlRail = iconButton(R.drawable.ic_download, "Descargas", v ->
            AnimUtil.startWithTransition(this, new Intent(this, DownloadsActivity.class)));
        dlRail.setColorFilter(0xFF34D399);
        ((LinearLayout.LayoutParams) dlRail.getLayoutParams()).setMargins(0, dp(4), 0, 0);
        r.addView(dlRail);
        ImageView modulesRail = iconButton(R.drawable.ic_extension, "Módulos", v ->
            AnimUtil.startWithTransition(this, NexusComposeActivity.open(this, NexusComposeActivity.TAB_MODULES)));
        modulesRail.setColorFilter(0xFF38BDF8);
        ((LinearLayout.LayoutParams) modulesRail.getLayoutParams()).setMargins(0, dp(4), 0, 0);
        r.addView(modulesRail);
        ImageView partyRail = iconButton(R.drawable.ic_nearby, "Salas Party", v ->
            AnimUtil.startWithTransition(this, new Intent(this, WatchPartyActivity.class)));
        partyRail.setColorFilter(0xFFA78BFA);
        ((LinearLayout.LayoutParams) partyRail.getLayoutParams()).setMargins(0, dp(4), 0, 0);
        r.addView(partyRail);
        ImageView addonsRail = iconButton(R.drawable.ic_extension, App.t(R.string.addons_title), v -> openAddons());
        ((LinearLayout.LayoutParams) addonsRail.getLayoutParams()).setMargins(0, dp(4), 0, 0);
        r.addView(addonsRail);
        ImageView doramasRail = iconButton(R.drawable.ic_tv, App.t(R.string.swipe_bar_tab_doramas), v -> startActivity(new Intent(this, DoramasActivity.class)));
        doramasRail.setColorFilter(0xFFF472B6);
        ((LinearLayout.LayoutParams) doramasRail.getLayoutParams()).setMargins(0, dp(4), 0, 0);
        r.addView(doramasRail);
        gear = iconButton(R.drawable.ic_settings, App.t(R.string.home_tab_settings), v -> selectTab(SETTINGS));
        ((LinearLayout.LayoutParams) gear.getLayoutParams()).setMargins(0, dp(6), 0, 0);
        r.addView(gear);
        ScrollView fit = new ScrollView(this);   // a short screen or big fonts: the rail scrolls instead of losing its foot
        fit.setFillViewport(true);
        fit.setVerticalScrollBarEnabled(false);
        fit.setBackgroundColor(NAV);
        fit.addView(r);
        railView = fit;
        return fit;
    }

    /** Always-active WARP by default, with 1-tap manual ON/OFF control. */
    void toggleWarp() {
        boolean next = !Warp.isEnabled();
        Warp.setEnabled(next);
        updateChips();
        if (tabs() && tab == SETTINGS) rebuild();
        toast(next ? "⚡ WARP activado continuamente" : "🛡️ WARP desactivado manualmente");
    }

    /** Every site's cookies (so logins), saved data and cached pages. */
    void clearWebData() {
        android.webkit.CookieManager.getInstance().removeAllCookies(null);
        android.webkit.CookieManager.getInstance().flush();
        PasswordVault.clearSavedWebSessions(this);
        android.webkit.WebStorage.getInstance().deleteAllData();
        android.webkit.WebView w = new android.webkit.WebView(getApplicationContext());   // the cache is cleared through any WebView
        w.setWebViewClient(new WebActivity.SafeEmptyWebViewClient());
        w.clearCache(true);
        w.destroy();
        toast(App.t(R.string.home_web_cleared));
    }

    /** The open tab is bright; the others stay quiet. */
    void styleTabs() {
        if (tabBar == null) return;
        if (gear != null) {
            gear.setColorFilter(tab == SETTINGS ? ACCENT_LIGHT : MUTED);
            gear.setBackground(roundedCard(tab == SETTINGS ? CARD_HI : CARD, tab == SETTINGS ? BORDER : 0, dp(22)));
        }
        for (int i = 0; i < tabViews.size(); i++) {
            TextView t = tabViews.get(i);
            boolean on = i == tab;
            t.setTextColor(on ? ACCENT_LIGHT : MUTED);
            android.graphics.drawable.Drawable d = getDrawable(TAB_ICONS[i]).mutate();
            int icSz = dp(App.tv ? 22 : 20);
            d.setBounds(0, 0, icSz, icSz);
            d.setTint(on ? ACCENT_LIGHT : MUTED);
            t.setCompoundDrawablesRelative(null, d, null, null);
            t.setCompoundDrawablePadding(dp(2));
            if (App.tv) {
                GradientDrawable idle = roundedCard(on ? CARD_HI : 0, on ? BORDER : 0, dp(12)), focused = rounded(CARD_HI, dp(12));
                focused.setStroke(dp(2), Color.WHITE);
                StateListDrawable bg = new StateListDrawable();
                bg.addState(new int[]{android.R.attr.state_focused}, focused);
                bg.addState(new int[0], idle);
                t.setBackground(bg);
            } else {
                t.setBackground(on ? roundedCard(0x1F2979FF, 0x3338BDF8, dp(12)) : rounded(0, dp(12)));
            }
        }
    }

    void selectTab(int n) {
        if (!tabs()) {   // from a page on top of the tabs: Home, on that tab
            tab = n;
            goHome(this);
            return;
        }
        if (n == tab) {
            if (page != null && page.getScrollY() > 0) {
                page.smoothScrollTo(0, 0);
                AppAudioEngine.playSwipe(page);
            }
            return;
        }
        AppAudioEngine.playTap(col);
        final int prevTab = tab;
        tab = n;
        // The pressed tab lights up and the old page goes at once; the new page is drawn on the next frame
        styleTabs();
        col.removeAllViews();
        page.scrollTo(0, 0);
        if (App.tv) {   // the focus leaves the rail at this press: the page holds it, unseen, until its first card is there
            col.setFocusable(true);
            col.setDefaultFocusHighlightEnabled(false);
            col.requestFocus();
        }
        col.post(() -> {
            if (tab != n) return;
            build();   // on a TV the remote lands on the tab's first card (build does it), not left behind on the rail
            AnimUtil.animateTabSwitch(col, n >= prevTab);
        });
    }

    @Override public void onBackPressed() {
        if (tabs() && tab != 0) selectTab(0);
        else super.onBackPressed();
    }

    /** Poster width in dp for a row of posters. */
    int posterW() { return App.tv ? 122 : 108; }

    View note(String s) {
        TextView t = text(s, sp(15, 13), MUTED, false);
        t.setPadding(dp(4), dp(10), dp(4), dp(10));
        return t;
    }

    /** A poster-sized tile with Inoel Nexus, a spinner and "Loading...": it sits where the next titles will go. Not focusable, so the remote walks past it. */
    View loadingTile(Grid grid) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(8), dp(8), dp(8), dp(8));
        tile.setBackground(roundedCard(CARD, BORDER, dp(10)));
        tile.setLayoutParams(cardParams(grid.cell, grid.cell * 3 / 2));
        ImageView mascot = new ImageView(this);
        mascot.setImageResource(R.drawable.mascot_inoel_loading);
        mascot.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mascot.setContentDescription("Inoel Nexus");
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(44), dp(44));
        mlp.bottomMargin = dp(6);
        tile.addView(mascot, mlp);
        android.widget.ProgressBar spin = new android.widget.ProgressBar(this);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        tile.addView(spin, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView label = text(App.t(R.string.home_loading), sp(13, 11.5f), MUTED, false);
        label.setPadding(0, dp(6), 0, 0);
        label.setGravity(Gravity.CENTER);
        tile.addView(label);
        return tile;
    }

    /** A phone's top bar on every tab: the logo, Search filling the middle, WARP's state, Profile, Addons and Settings. Nothing in it can grow past the screen. */
    View topBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(BG);
        bar.setPadding(dp(10), 0, dp(4), 0);   // the status bar above already leaves room
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_logo);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(dp(28), dp(28));
        ll.rightMargin = dp(6);
        bar.addView(logo, ll);
        TextView name = brand(17);
        name.setPadding(0, 0, dp(10), 0);
        bar.addView(name);
        // One search for everything, from every tab: movies, series, IPTV channels and sites
        TextView search = chip(v -> AnimUtil.startWithTransition(this, new Intent(this, SearchActivity.class)));
        search.setText(App.t(R.string.home_search));
        search.setSingleLine(true);
        search.setEllipsize(TextUtils.TruncateAt.END);
        iconize(search, R.drawable.ic_search, MUTED);
        search.setBackground(roundedCard(CARD, BORDER, dp(22)));
        LinearLayout.LayoutParams sl = (LinearLayout.LayoutParams) search.getLayoutParams();
        sl.width = 0;
        sl.weight = 1;   // whatever the icons leave
        bar.addView(search);
        warpChip = chip(v -> { AppAudioEngine.playTap(v); toggleWarp(); });
        warpChip.setOnLongClickListener(v -> {
            AppAudioEngine.playTap(v);
            DnsShieldManager.showDialog(this, () -> {
                updateChips();
                refreshBottomBar();
                if (tabs() && tab == SETTINGS) rebuild();
            });
            return true;
        });
        bar.addView(warpChip);
        updateChips();
        bar.addView(profilePill(false));
        ImageView addonsBtn = iconButton(R.drawable.ic_extension, App.t(R.string.addons_title), v -> openAddons());
        addonsBtn.setColorFilter(ACCENT_LIGHT);
        bar.addView(addonsBtn);
        gear = iconButton(R.drawable.ic_settings, App.t(R.string.home_tab_settings), v -> selectTab(SETTINGS));
        ((LinearLayout.LayoutParams) gear.getLayoutParams()).setMargins(0, 0, dp(6), 0);
        bar.addView(gear);
        for (int i = 0; i < bar.getChildCount(); i++) {   // chips keep 2 dp above and below here, not their usual 4
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) bar.getChildAt(i).getLayoutParams();
            p.topMargin = p.bottomMargin = dp(2);
        }
        return bar;
    }

    /** A poster row that draws at once from disk (fresh or stale) and refreshes quietly in background if stale. */
    void titleRow(String head, String sub, String type, String extra, int moreTab) {
        View h = heading(head, sub);
        col.addView(h);
        LinearLayout row = row();
        final int id = built;
        boolean local = extra.startsWith("local=");   // a bonus row: gone when its source is down, no error line
        List<Catalog.Title> fresh = Catalog.cached(type, extra);
        if (fresh != null && !(local && fresh.isEmpty())) { fillPosters(row, fresh, extra, moreTab); return; }
        List<Catalog.Title> stale = Catalog.cachedStale(type, extra);
        if (stale != null && !stale.isEmpty()) {
            fillPosters(row, stale, extra, moreTab);
            App.io.execute(() -> Catalog.list(type, extra));   // silent background revalidate
            return;
        }
        skeleton(row, posterW());
        Runnable[] loadRow = new Runnable[1];
        loadRow[0] = () -> App.io.execute(() -> {
            List<Catalog.Title> list = Catalog.list(type, extra);
            runOnUiThread(() -> {
                if (id != built) return;
                row.removeAllViews();
                if (list != null && !list.isEmpty()) fillPosters(row, list, extra, moreTab);
                else if (local) {
                    col.removeView(h);
                    col.removeView((View) row.getParent());
                } else {
                    LinearLayout retry = inoelMascotCard(this, R.drawable.mascot_inoel_error, App.t(R.string.home_catalog_retry), ACCENT_LIGHT, false, true);
                    retry.setLayoutParams(new LinearLayout.LayoutParams(dp(260), -2));
                    focusable(retry, dp(14));
                    retry.setOnClickListener(v -> {
                        row.removeAllViews();
                        skeleton(row, posterW());
                        loadRow[0].run();
                    });
                    row.addView(retry);
                }
            });
        });
        loadRow[0].run();
    }

    /** Quiet blocks where a row's posters will be, so the page does not jump when they arrive. */
    void skeleton(LinearLayout row, int w) {
        for (int i = 0; i < 8; i++) {
            View v = new View(this);
            LinearLayout.LayoutParams lp = cardParams(w, w * 3 / 2);
            lp.bottomMargin = u(40, 36);   // the caption's room
            v.setLayoutParams(lp);
            v.setBackground(rounded(CARD, dp(10)));
            row.addView(v);
        }
    }

    /** `extra` "genre=X": More opens the tab on that genre chip. moreTab -1: no More (the row is on that tab already). */
    void fillPosters(LinearLayout row, List<Catalog.Title> list, String extra, int moreTab) {
        for (Catalog.Title t : list.subList(0, Math.min(14, list.size()))) row.addView(posterCard(t, posterW()));
        if (moreTab < 0) return;
        TextView more = text(App.t(R.string.home_more_arrow), sp(17, 15), TEXT, true);
        more.setGravity(Gravity.CENTER);
        more.setLayoutParams(cardParams(posterW(), posterW() * 3 / 2));
        more.setBackground(rounded(CARD, dp(10)));
        focusable(more, dp(10));
        more.setOnClickListener(v -> {
            if (extra.isEmpty() || extra.startsWith("genre=")) genres.put(moreTab, extra.replaceFirst("^genre=", ""));
            else if (extra.startsWith("local=")) genres.put(moreTab, Catalog.LANG + Catalog.languages(extra.substring(6))[0]);
            selectTab(moreTab);
        });
        row.addView(more);
    }

    /** Movies, TV and Anime: the sites that carry them, then the native catalog (genre chips, posters, load more). */
    void catalogTab(String type, String category, String fixedGenre) {
        List<Sites.Site> sites = Sites.load().get(category);
        sourcesNote(Sources.SITES);
        if (sites != null) {
            // One slim line of sites (icon, name and its tags: 4K, Dual Audio...), so the posters start high on the screen
            cardW = App.tv ? 210 : 150;
            cardH = App.tv ? 62 : 54;
            siteRow(category, sites);
            cardW = App.tv ? 220 : 156;
            cardH = App.tv ? 92 : 62;
        }
        firstCard = null;   // the remote opens on the first poster, not on a site or a language chip (focusContent)
        String pinKey = category.equals(Cats.MOVIES) ? "movies" : category.equals(Cats.TV) ? "tv" : category.equals(Cats.ANIME) ? "anime" : "";
        if (!pinKey.isEmpty()) pinnedCatalogRows(pinKey);
        if (category.equals(Cats.ANIME)) titleRow(App.t(R.string.home_new_anime), "", "series", Catalog.NEW_ANIME, -1);
        String genre;
        if (!fixedGenre.isEmpty()) {
            genre = fixedGenre;
            col.addView(heading(App.t(R.string.home_popular_animation)));
        } else if (category.equals(Cats.ANIME)) {
            String chosen = genres.getOrDefault(tab, Catalog.POPULAR_ANIME);
            if (Catalog.GENRE_HENTAI.equals(chosen)) {
                chosen = Catalog.POPULAR_ANIME;
                genres.put(tab, chosen);
            }
            genre = chosen;
            col.addView(animeChips(chosen));
        } else {
            genre = genres.getOrDefault(tab, firstList());
            col.addView(genreChips());
        }
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        col.addView(holder);
        loadPage(type, genre, 0, holder, new Grid(holder, App.tv ? 8 : 3), built);
        focusFirst = App.tv && firstCard == null && !skipFocus;   // the list is not here yet: showPage hands the remote over
    }

    View animeChips(String activeGenre) {
        LinearLayout chips = new LinearLayout(this);
        chips.setClipChildren(false);
        java.util.List<String[]> items = new java.util.ArrayList<>();
        items.add(new String[]{Catalog.POPULAR_ANIME, "🔥 " + App.t(R.string.home_popular_animation)});
        items.add(new String[]{Catalog.TRENDING_ANIME, "⚡ En Tendencia"});
        for (String[] pair : items) {
            final String g = pair[0];
            TextView c = chip(v -> {
                genres.put(tab, g);
                focusGenre = g;
                build();
            });
            c.setText(pair[1]);
            boolean active = g.equals(activeGenre);
            c.setTextColor(active ? Color.WHITE : TEXT);
            c.setBackground(roundedCard(active ? ACCENT : CARD,
                active ? 0x6638BDF8 : BORDER, dp(22)));
            focusable(c, dp(22));
            if (App.tv && g.equals(focusGenre)) { focusGenre = null; c.post(c::requestFocus); }
            chips.addView(c);
        }
        HorizontalScrollView sc = new HorizontalScrollView(this);
        sc.setHorizontalScrollBarEnabled(false);
        sc.setClipToPadding(false);
        sc.setClipChildren(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(-slack, 0, -slack, 0);
        sc.setLayoutParams(lp);
        sc.setPadding(slack, u(12, 6), slack, u(6, 4));
        sc.addView(chips);
        return sc;
    }

    /** Renders any Stremio addon catalogs pinned by the user to `tabKey` (home, movies, tv, anime). */
    void pinnedCatalogRows(String tabKey) {
        List<StremioAddons.PinnedCatalog> pins = StremioAddons.pinnedForTab(tabKey);
        if (pins.isEmpty()) return;
        for (StremioAddons.PinnedCatalog pc : pins) {
            pinnedCatalogRow(pc, tabKey);
        }
    }

    void pinnedCatalogRow(StremioAddons.PinnedCatalog pc, String tabKey) {
        LinearLayout headRow = new LinearLayout(this);
        headRow.setGravity(Gravity.BOTTOM);
        headRow.addView(heading("📌 " + pc.catalogName, pc.addonName), new LinearLayout.LayoutParams(0, -2, 1));
        headRow.addView(iconButton(R.drawable.ic_p_close, App.t(R.string.addons_pin_remove, AddonPlayHelper.tabDisplayName(tabKey)), v -> {
            StremioAddons.unpinCatalog(pc.addonManifestUrl, pc.catalogType, pc.catalogId, tabKey);
            toast(App.t(R.string.addons_unpin_ok, pc.catalogName, AddonPlayHelper.tabDisplayName(tabKey)));
            build();
        }));
        col.addView(headRow);
        LinearLayout row = row();
        final int id = built;
        Runnable renderList = new Runnable() {
            @Override public void run() {
                List<Catalog.Title> cached = StremioAddons.cachedPinnedCatalog(pc);
                if (cached != null) {
                    fillPinnedPosters(row, pc, cached);
                    return;
                }
                skeleton(row, posterW());
                App.io.execute(() -> {
                    List<Catalog.Title> list = null;
                    try { list = StremioAddons.fetchPinnedCatalog(pc); } catch (Exception ignored) { }
                    final List<Catalog.Title> out = list;
                    runOnUiThread(() -> {
                        if (id != built) return;
                        row.removeAllViews();
                        if (out != null && !out.isEmpty()) {
                            fillPinnedPosters(row, pc, out);
                        } else {
                            LinearLayout retry = inoelMascotCard(Home.this, R.drawable.mascot_inoel_error, App.t(R.string.home_catalog_retry), ACCENT_LIGHT, false, true);
                            retry.setLayoutParams(new LinearLayout.LayoutParams(dp(260), -2));
                            focusable(retry, dp(14));
                            retry.setOnClickListener(v -> {
                                row.removeAllViews();
                                skeleton(row, posterW());
                                run();
                            });
                            row.addView(retry);
                        }
                    });
                });
            }
        };
        renderList.run();
    }

    void fillPinnedPosters(LinearLayout row, StremioAddons.PinnedCatalog pc, List<Catalog.Title> list) {
        row.removeAllViews();
        for (Catalog.Title t : list.subList(0, Math.min(16, list.size()))) row.addView(posterCard(t, posterW()));
        if (pc.addonManifestUrl != null && pc.addonManifestUrl.startsWith("seanime:")) {
            String extId = pc.addonManifestUrl.substring("seanime:".length());
            SeanimeExtensions.Extension match = null;
            for (SeanimeExtensions.Extension e : SeanimeExtensions.list()) {
                if (extId.equals(e.id)) { match = e; break; }
            }
            if (match != null) {
                final SeanimeExtensions.Extension finalExt = match;
                TextView more = text(App.t(R.string.home_more_arrow), sp(17, 15), TEXT, true);
                more.setGravity(Gravity.CENTER);
                more.setLayoutParams(cardParams(posterW(), posterW() * 3 / 2));
                more.setBackground(rounded(CARD, dp(10)));
                focusable(more, dp(10));
                more.setOnClickListener(v -> AddonPlayHelper.exploreSeanimeExtension(this, finalExt));
                row.addView(more);
            }
            return;
        }
        StremioAddons.Addon ad = StremioAddons.findByManifestUrl(pc.addonManifestUrl);
        if (ad == null) return;
        StremioAddons.CatalogDef cd = StremioAddons.findCatalogDef(ad, pc.catalogType, pc.catalogId);
        if (cd == null) {
            cd = new StremioAddons.CatalogDef();
            cd.type = pc.catalogType;
            cd.id = pc.catalogId;
            cd.name = pc.catalogName;
        }
        final StremioAddons.CatalogDef finalCd = cd;
        TextView more = text(App.t(R.string.home_more_arrow), sp(17, 15), TEXT, true);
        more.setGravity(Gravity.CENTER);
        more.setLayoutParams(cardParams(posterW(), posterW() * 3 / 2));
        more.setBackground(rounded(CARD, dp(10)));
        focusable(more, dp(10));
        more.setOnClickListener(v -> AddonPlayHelper.browseStremioCatalog(this, ad, finalCd));
        row.addView(more);
    }

    /** What Movies and TV open on: New releases first (with Popular right next to it). */
    static String firstList() {
        return Catalog.NEW;
    }

    static boolean localDown;   // the language lists could not be reached: open on New until the app restarts

    View genreChips() {
        LinearLayout chips = new LinearLayout(this);
        chips.setClipChildren(false);
        String now = genres.getOrDefault(tab, firstList());
        // Order: New, Popular, All Countries worldwide mix, local languages, world languages, genres
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        set.add(Catalog.NEW);
        set.add("");
        for (String l : Catalog.languages(App.region())) set.add(Catalog.LANG + l);
        set.add(Catalog.GENRE_INTL);
        for (String wl : Catalog.WORLD_LANGUAGES) set.add(Catalog.LANG + wl);
        set.addAll(java.util.Arrays.asList(Catalog.GENRES));
        for (String g : set) {
            TextView c = chip(v -> { genres.put(tab, g); focusGenre = g; build(); });
            c.setText(g.isEmpty() ? App.t(R.string.home_popular)
                : g.equals(Catalog.NEW) ? App.t(R.string.home_new)
                : g.equals(Catalog.GENRE_INTL) ? App.t(R.string.home_all_countries_chip)
                : g.startsWith(Catalog.LANG) ? g.substring(Catalog.LANG.length())
                : g);
            boolean active = g.equals(now);
            c.setTextColor(active ? Color.WHITE : TEXT);
            c.setBackground(roundedCard(active ? ACCENT : CARD, active ? 0x6638BDF8 : BORDER, dp(22)));
            focusable(c, dp(22));
            if (App.tv && g.equals(focusGenre)) { focusGenre = null; c.post(c::requestFocus); }
            chips.addView(c);
        }
        HorizontalScrollView sc = new HorizontalScrollView(this);
        sc.setHorizontalScrollBarEnabled(false);
        sc.setClipToPadding(false);
        sc.setClipChildren(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(-slack, 0, -slack, 0);
        sc.setLayoutParams(lp);
        sc.setPadding(slack, u(12, 6), slack, u(6, 4));
        sc.addView(chips);
        return sc;
    }

    /** Adds one page of posters to the grid; uses fresh or stale disk copy at 0ms before hitting the network. */
    void loadPage(String type, String genre, int skip, LinearLayout holder, Grid grid, int id) {
        String extra = (genre.isEmpty() ? "" : "genre=" + genre) + (genre.isEmpty() || skip == 0 ? "" : "&") + (skip == 0 ? "" : "skip=" + skip);
        List<Catalog.Title> hit = Catalog.cached(type, extra);
        if (hit != null) { showPage(type, genre, skip, holder, grid, id, hit); return; }
        List<Catalog.Title> stale = skip == 0 ? Catalog.cachedStale(type, extra) : null;
        if (stale != null && !stale.isEmpty()) {
            showPage(type, genre, skip, holder, grid, id, stale);
            App.io.execute(() -> Catalog.list(type, extra));
            return;
        }
        View loading = loadingTile(grid);   // a tile at the end of the grid while the page is on its way
        grid.add(loading);
        App.io.execute(() -> {
            List<Catalog.Title> list = Catalog.list(type, extra);
            runOnUiThread(() -> {
                if (id != built) return;
                grid.remove(loading);
                if (list == null && (genre.startsWith(Catalog.LANG) || genre.equals(Catalog.GENRE_INTL)) && !genres.containsKey(tab) && !localDown) {
                    localDown = true;   // the default list is down: New instead of an error on the tab's first screen
                    build();
                    return;
                }
                if (list == null || list.isEmpty()) {
                    LinearLayout retry = inoelMascotCard(
                        this,
                        R.drawable.mascot_inoel_error,
                        App.t(list == null ? R.string.home_catalog_retry : R.string.home_nothing_here),
                        ACCENT_LIGHT,
                        false,
                        false
                    );
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.topMargin = dp(6);
                    rlp.bottomMargin = dp(6);
                    retry.setLayoutParams(rlp);
                    focusable(retry, dp(14));
                    retry.setOnClickListener(v -> { holder.removeView(retry); loadPage(type, genre, skip, holder, grid, id); });
                    holder.addView(retry);
                    focusContent(retry);
                } else showPage(type, genre, skip, holder, grid, id, list);
            });
        });
    }

    void showPage(String type, String genre, int skip, LinearLayout holder, Grid grid, int id, List<Catalog.Title> list) {
        // Kitsu lists each season on its own under one IMDb id: a page of 20 can come back shorter, and a show can come again
        boolean anime = genre.equals(Catalog.POPULAR_ANIME);
        @SuppressWarnings("unchecked") java.util.Set<String> seen = holder.getTag() instanceof java.util.Set ? (java.util.Set<String>) holder.getTag() : new java.util.HashSet<>();
        holder.setTag(seen);
        int batchIdx = 0;
        for (Catalog.Title t : list) if (seen.add(t.id)) {
            View card = posterCard(t, grid.cell);
            grid.add(card);
            if (skip == 0 && batchIdx < 12) AnimUtil.staggerIn(card, batchIdx);
            batchIdx++;
            stepCards++;
        }
        if (firstCard != null) focusContent(firstCard);
        if (list.isEmpty() || (!anime && list.size() < 20) || genre.equals(Catalog.NEW) || genre.equals(Catalog.GENRE_INTL)) return;   // single-page curated lists
        // No "Load more" button: pressing it removed the card the remote was on, so the focus went back to the tabs
        Runnable next = () -> loadPage(type, genre, skip + (anime ? 20 : list.size()), holder, grid, id);
        if (stepCards < STEP_CARDS) { next.run(); return; }   // a source with pages of 20: several at once, the grid is compact
        nextPage = () -> { stepCards = 0; next.run(); };
        page.postDelayed(this::nearEnd, 300);   // a first page shorter than the screen asks for the next one at once
    }

    static final int STEP_CARDS = 48;   // posters added per scroll step (a TV row is 8 across)
    int stepCards;                      // added in this step so far

    private static final java.util.concurrent.ExecutorService sportsLane = java.util.concurrent.Executors.newSingleThreadExecutor();
    private String activeSportFilter = "all";

    void sportsTab() {
        final int id = built;
        final LinearLayout eventsBox = new LinearLayout(this);
        eventsBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(eventsBox);

        final java.util.List<Sources.SportEvent> cachedHolder = new ArrayList<>();
        final Runnable[] renderRef = new Runnable[1];
        final java.util.function.Consumer<Boolean>[] loadRef = new java.util.function.Consumer[1];

        renderRef[0] = () -> {
            if (id != built || tab != TAB_SPORTS || isFinishing()) return;
            eventsBox.removeAllViews();
            long nowSec = System.currentTimeMillis() / 1000L;

            // Header with count + last-updated + refresh button
            LinearLayout headRow = new LinearLayout(this);
            headRow.setGravity(Gravity.CENTER_VERTICAL);
            headRow.setPadding(0, dp(2), 0, dp(4));
            int liveCount = 0;
            java.util.LinkedHashSet<String> sportsSet = new java.util.LinkedHashSet<>();
            for (Sources.SportEvent ev : cachedHolder) {
                if (ev.isLive(nowSec)) liveCount++;
                if (ev.sport != null && !ev.sport.isEmpty()) sportsSet.add(ev.sport);
            }
            String titleTxt = "Cartelera deportiva (" + cachedHolder.size() + ")"
                + (liveCount > 0 ? " · " + liveCount + " en vivo" : "");
            headRow.addView(heading(titleTxt), new LinearLayout.LayoutParams(0, -2, 1));
            TextView refreshBtn = AddonPlayHelper.pillBtn(this, "↻ Actualizar", ACCENT, v -> {
                if (loadRef[0] != null) loadRef[0].accept(true);
            });
            focusable(refreshBtn, dp(16));
            headRow.addView(refreshBtn);
            eventsBox.addView(headRow);

            long lastMs = Sources.lastEventsUpdatedMs();
            if (lastMs > 0L) {
                long mins = Math.max(0L, (System.currentTimeMillis() - lastMs) / 60000L);
                String ago = mins == 0 ? "ahora" : ("hace " + mins + " min");
                TextView sub = text("Actualizado " + ago + " · se renueva automáticamente cada 30 min", 11f, MUTED, false);
                sub.setPadding(dp(2), 0, dp(2), dp(6));
                eventsBox.addView(sub);
            }

            // Filter chips: Todos, En vivo, and each sport available
            HorizontalScrollView chipScroll = new HorizontalScrollView(this);
            chipScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout chipRow = new LinearLayout(this);
            chipRow.setPadding(0, 0, 0, dp(6));
            java.util.List<String[]> chips = new ArrayList<>();
            chips.add(new String[]{"all", "Todos (" + cachedHolder.size() + ")"});
            if (liveCount > 0) chips.add(new String[]{"live", "● En vivo (" + liveCount + ")"});
            for (String sp : sportsSet) chips.add(new String[]{sp, sp});
            for (String[] ch : chips) {
                boolean sel = activeSportFilter.equals(ch[0]);
                TextView c = chip(v -> {
                    activeSportFilter = ch[0];
                    renderRef[0].run();
                });
                c.setText(ch[1]);
                c.setTextColor(sel ? android.graphics.Color.WHITE : ("live".equals(ch[0]) ? 0xFFF87171 : TEXT));
                c.setBackground(roundedCard(sel ? ("live".equals(ch[0]) ? 0xFFDC2626 : ACCENT) : CARD, sel ? 0x8838BDF8 : BORDER, dp(18)));
                focusable(c, dp(18));
                chipRow.addView(c);
            }
            chipScroll.addView(chipRow);
            eventsBox.addView(chipScroll);

            java.util.List<Sources.SportEvent> filtered = new ArrayList<>();
            for (Sources.SportEvent ev : cachedHolder) {
                if ("all".equals(activeSportFilter)) filtered.add(ev);
                else if ("live".equals(activeSportFilter)) { if (ev.isLive(nowSec)) filtered.add(ev); }
                else if (activeSportFilter.equals(ev.sport)) filtered.add(ev);
            }
            if (filtered.isEmpty()) {
                TextView emptyTv = text("No hay eventos en esta categoría ahora mismo.", 12.5f, MUTED, false);
                emptyTv.setPadding(dp(4), dp(8), dp(4), dp(10));
                eventsBox.addView(emptyTv);
                return;
            }

            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(this);
            row.setPadding(0, dp(2), 0, dp(10));
            java.text.SimpleDateFormat tf = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault());
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.getDefault());
            java.util.Calendar calNow = java.util.Calendar.getInstance();
            int todayDay = calNow.get(java.util.Calendar.DAY_OF_YEAR);
            int todayYear = calNow.get(java.util.Calendar.YEAR);
            int shownCount = 0;
            for (Sources.SportEvent ev : filtered) {
                if (shownCount++ >= 60) break;
                boolean live = ev.isLive(nowSec);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(12), dp(10), dp(12), dp(10));
                card.setBackground(roundedCard(CARD_HI, live ? 0xCCEF4444 : BORDER, dp(12)));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(220), -2);
                lp.rightMargin = dp(8);
                card.setLayoutParams(lp);
                focusable(card, dp(12));

                String whenTxt = "";
                if (live) {
                    whenTxt = "● EN VIVO";
                } else if (ev.startSec > 0) {
                    java.util.Date dt = new java.util.Date(ev.startSec * 1000L);
                    java.util.Calendar cEv = java.util.Calendar.getInstance();
                    cEv.setTime(dt);
                    if (cEv.get(java.util.Calendar.YEAR) == todayYear && cEv.get(java.util.Calendar.DAY_OF_YEAR) == todayDay) {
                        whenTxt = "Hoy " + tf.format(dt);
                    } else if (cEv.get(java.util.Calendar.YEAR) == todayYear && cEv.get(java.util.Calendar.DAY_OF_YEAR) == todayDay + 1) {
                        whenTxt = "Mañana " + tf.format(dt);
                    } else {
                        whenTxt = df.format(dt);
                    }
                }
                TextView lg = text((ev.league.isEmpty() ? ev.sport : ev.league) + (whenTxt.isEmpty() ? "" : " · " + whenTxt), 10, live ? 0xFFF87171 : GREEN, true);
                lg.setSingleLine();
                lg.setEllipsize(android.text.TextUtils.TruncateAt.END);
                card.addView(lg);

                TextView title = text(ev.title, 12.5f, TEXT, true);
                title.setMaxLines(2);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                title.setPadding(0, dp(4), 0, dp(4));
                card.addView(title);

                TextView src = text(ev.sport + " · " + ev.links.size() + (ev.links.size() == 1 ? " enlace" : " enlaces"), 10.5f, ACCENT_LIGHT, false);
                src.setSingleLine();
                card.addView(src);

                card.setOnClickListener(v -> {
                    if (ev.links.size() == 1) {
                        Sources.EventLink lk = ev.links.get(0);
                        startActivity(WebActivity.open(this, ev.title, lk.url, lk.url));
                    } else {
                        String[] names = new String[ev.links.size()];
                        for (int i = 0; i < ev.links.size(); i++) names[i] = ev.links.get(i).name;
                        new android.app.AlertDialog.Builder(this)
                            .setTitle(ev.title)
                            .setItems(names, (d, idx) -> {
                                Sources.EventLink lk = ev.links.get(idx);
                                startActivity(WebActivity.open(this, ev.title, lk.url, lk.url));
                            })
                            .setNegativeButton(R.string.home_close, null)
                            .show();
                    }
                });
                row.addView(card);
            }
            hs.addView(row);
            eventsBox.addView(hs);
        };

        loadRef[0] = forceRefresh -> {
            if (id != built || tab != TAB_SPORTS || isFinishing()) return;
            if (cachedHolder.isEmpty() || forceRefresh) {
                if (cachedHolder.isEmpty()) {
                    eventsBox.removeAllViews();
                    eventsBox.addView(heading("Cartelera deportiva"));
                    LinearLayout loadingRow = new LinearLayout(this);
                    loadingRow.setGravity(Gravity.CENTER_VERTICAL);
                    loadingRow.setPadding(dp(12), dp(10), dp(12), dp(10));
                    loadingRow.setBackground(roundedCard(CARD_HI, 0x4438BDF8, dp(12)));
                    android.widget.ProgressBar pb = new android.widget.ProgressBar(this);
                    pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT_LIGHT));
                    loadingRow.addView(pb, new LinearLayout.LayoutParams(dp(20), dp(20)));
                    TextView lm = text("Cargando eventos deportivos en vivo y próximos…", 12f, TEXT, true);
                    lm.setPadding(dp(10), 0, 0, 0);
                    loadingRow.addView(lm);
                    eventsBox.addView(loadingRow);
                }
            }
            sportsLane.execute(() -> {
                // Show cached events immediately if we haven't rendered any yet
                if (cachedHolder.isEmpty() && !forceRefresh) {
                    List<Sources.SportEvent> cached = Sources.loadEvents(false, false);
                    if (cached != null && !cached.isEmpty()) {
                        runOnUiThread(() -> {
                            if (id != built || tab != TAB_SPORTS || isFinishing()) return;
                            cachedHolder.clear();
                            cachedHolder.addAll(cached);
                            renderRef[0].run();
                        });
                    }
                }
                List<Sources.SportEvent> fresh = Sources.loadEvents(true, forceRefresh);
                runOnUiThread(() -> {
                    if (id != built || tab != TAB_SPORTS || isFinishing()) return;
                    if (fresh != null && !fresh.isEmpty()) {
                        cachedHolder.clear();
                        cachedHolder.addAll(fresh);
                        renderRef[0].run();
                    } else if (cachedHolder.isEmpty()) {
                        eventsBox.removeAllViews();
                        eventsBox.addView(heading("Cartelera deportiva"));
                        LinearLayout errBox = new LinearLayout(this);
                        errBox.setGravity(Gravity.CENTER_VERTICAL);
                        errBox.setPadding(dp(12), dp(10), dp(12), dp(10));
                        errBox.setBackground(roundedCard(CARD, BORDER, dp(12)));
                        TextView em = text("No se pudo descargar la cartelera de eventos deportivos. Revisa tu conexión.", 12f, MUTED, false);
                        errBox.addView(em, new LinearLayout.LayoutParams(0, -2, 1));
                        TextView retryBtn = AddonPlayHelper.pillBtn(this, "↻ Reintentar", ACCENT, v -> loadRef[0].accept(true));
                        focusable(retryBtn, dp(16));
                        errBox.addView(retryBtn);
                        eventsBox.addView(errBox);
                    }
                });
            });
        };

        loadRef[0].accept(false);
        // Auto-refresh every 30 minutes while Deportes tab stays open
        eventsBox.postDelayed(new Runnable() {
            @Override public void run() {
                if (id != built || tab != TAB_SPORTS || isFinishing()) return;
                if (loadRef[0] != null) loadRef[0].accept(true);
                eventsBox.postDelayed(this, Sources.EVENTS_REFRESH);
            }
        }, Sources.EVENTS_REFRESH);

        LinearLayout scoresBox = new LinearLayout(this);
        scoresBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(scoresBox);
        App.io.execute(() -> {
            List<ApiDeposuProviders.MatchFixture> matches = ApiDeposuProviders.fetchOpenLigaMatches();
            if (matches == null || matches.isEmpty()) return;
            runOnUiThread(() -> {
                if (id != built || tab != TAB_SPORTS || isFinishing()) return;
                scoresBox.removeAllViews();
                TextView sh = heading(App.t(R.string.sports_live_scores));
                scoresBox.addView(sh);
                HorizontalScrollView hs = new HorizontalScrollView(this);
                hs.setHorizontalScrollBarEnabled(false);
                LinearLayout row = new LinearLayout(this);
                row.setPadding(0, dp(4), 0, dp(10));
                for (ApiDeposuProviders.MatchFixture m : matches) {
                    LinearLayout card = new LinearLayout(this);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setPadding(dp(12), dp(10), dp(12), dp(10));
                    card.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(178), -2);
                    lp.rightMargin = dp(8);
                    card.setLayoutParams(lp);
                    TextView lg = text(m.league + " · " + m.status, 10, m.finished ? MUTED : GREEN, true);
                    lg.setSingleLine();
                    card.addView(lg);
                    TextView teams = text(m.home + "  vs  " + m.away, 12, TEXT, true);
                    teams.setMaxLines(2);
                    teams.setPadding(0, dp(3), 0, dp(3));
                    card.addView(teams);
                    String scoreLine = (m.homeScore >= 0 && m.awayScore >= 0) ? (m.homeScore + " - " + m.awayScore) : m.kickoff;
                    TextView sc = text(scoreLine, 14, ACCENT_LIGHT, true);
                    card.addView(sc);
                    row.addView(card);
                }
                hs.addView(row);
                scoresBox.addView(hs);
            });
        });

        sourcesNote(Sources.SITES);
        for (String cat : new String[]{Cats.SPORTS, Cats.LIVE}) {
            List<Sites.Site> sites = Sites.load().get(cat);
            if (sites == null) continue;
            col.addView(heading(App.t(cat.equals(Cats.LIVE) ? R.string.home_live_tv_count : R.string.home_sports_sites_count, sites.size())));
            Grid grid = new Grid(col);
            for (Sites.Site s : sites) grid.add(s);
        }
    }

    /**
     * IPTV, in the order people reach for channels: what you watched, your stars, your own playlists and pins,
     * your country's channels, then every category and country as a compact list.
     */
    void iptvTab() {
        LinearLayout h = new LinearLayout(this);
        h.setGravity(Gravity.CENTER_VERTICAL);
        List<Iptv.Channel> all = Iptv.all();
        String status = all.isEmpty() ? App.t(Iptv.loading ? R.string.home_loading_channels : R.string.home_no_channels) : Iptv.statusLine();
        if (status.isEmpty() && App.tv && !Iptv.history().isEmpty()) status = App.t(R.string.home_hint_hold_channel);
        TextView note = text(status, sp(13, 12), MUTED, false);
        h.addView(note, new LinearLayout.LayoutParams(0, -2, 1));
        TextView epgChip = chip(v -> EpgManager.showGuideDialog(this, null, DvrRecorder::scheduleProgram));
        epgChip.setText("📡 Guía TV");
        epgChip.setBackground(rounded(CARD, dp(22)));
        h.addView(epgChip);
        TextView dvrChip = chip(v -> DvrRecorder.showRecordingsDialog(this));
        dvrChip.setText("⏺ DVR");
        dvrChip.setBackground(rounded(CARD, dp(22)));
        h.addView(dvrChip);
        TextView add = chip(v -> addPlaylistDialog());   // channels are in Search, with movies and sites
        add.setText(App.t(R.string.home_add_playlist_chip));
        add.setBackground(rounded(CARD, dp(22)));
        h.addView(add);
        col.addView(h);
        if (all.isEmpty() && Iptv.mine().isEmpty()) sourcesNote(Sources.PLAYLIST);
        if (all.isEmpty()) {
            LinearLayout iptvCard = inoelMascotCard(
                this,
                Iptv.loading ? R.drawable.mascot_inoel_loading : R.drawable.mascot_inoel_happy,
                App.t(Iptv.loading ? R.string.home_loading_channels : R.string.home_no_channels),
                ACCENT_LIGHT,
                Iptv.loading,
                false
            );
            LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(-1, -2);
            iclp.topMargin = dp(8);
            iptvCard.setLayoutParams(iclp);
            col.addView(iptvCard);
            if (!Iptv.loading) Warp.whenSettled(() -> App.io.execute(() -> {
                boolean ok = Iptv.refresh();
                runOnUiThread(() -> { if (ok && tab == TAB_IPTV) build(); });
            }));
            return;
        }
        int cols = App.tv ? 8 : 3;
        channelRow(App.t(R.string.home_continue_watching), Iptv.history(), cols, "history", 99, null);
        channelRow(App.t(R.string.home_favorites), Iptv.favorites(), cols, "fav", 14, v -> openIptv("fav", "", App.t(R.string.home_favorites), false));
        // What you added yourself: a row per playlist under the name you gave it, single stream links together
        List<String> keys = new ArrayList<>(Iptv.mine());
        keys.add(Iptv.STREAMS);
        for (String key : keys) {
            String title = key.equals(Iptv.STREAMS) ? groupName(key) : Iptv.playlistName(key);
            List<Iptv.Channel> own = Iptv.list("mine", key);
            if (!key.equals(Iptv.STREAMS)) own.removeIf(c -> c.group.equals(Iptv.STREAMS));
            channelRow(title, own, cols, "mine", 14, v -> openIptv("mine", key, title, false));
        }
        // Pinned lists (a country or category with its chips), each with an All tile that opens it filtered
        for (Iptv.Pin p : Iptv.pins()) {
            String title = p.title + (p.cat.isEmpty() ? "" : ", " + groupName(p.cat)) + (p.lang.isEmpty() ? "" : ", " + p.lang);
            channelRow("\uD83D\uDCCC  " + title, Iptv.filter(Iptv.list(p.type, p.key), p.cat, p.lang), cols, "pin", 0,
                v -> startActivity(new Intent(this, IptvActivity.class).putExtra("type", p.type).putExtra("key", p.key)
                    .putExtra("title", p.title).putExtra("cat", p.cat).putExtra("lang", p.lang)));
        }
        // If user picked a country show it first; in Global mode showcase diverse channels from countries worldwide
        String region = App.region(), country = region.isEmpty() ? "" : Iptv.country(region.toLowerCase(java.util.Locale.ROOT));
        if (!country.isEmpty()) {
            channelRow(Iptv.flag(country) + "  " + country, Iptv.list("country", country), cols, "country", 0, v -> openIptv("country", country, country, false));
        } else {
            Map<String, List<Iptv.Channel>> byCountry = Iptv.groups("country");
            List<Iptv.Channel> worldPick = new ArrayList<>();
            java.util.Set<String> seenUrl = new java.util.HashSet<>();
            for (int round = 0; round < 2 && worldPick.size() < 18; round++) {
                for (List<Iptv.Channel> cl : byCountry.values()) {
                    if (worldPick.size() >= 18) break;
                    if (round < cl.size() && seenUrl.add(cl.get(round).url)) worldPick.add(cl.get(round));
                }
            }
            channelRow("🌍  " + App.t(R.string.home_iptv_world), worldPick, cols, "world", 99, null);
        }
        // Categories and countries (a few hundred cards) come a frame later, so the tab shows up at once
        final int id = built;
        col.post(() -> { if (id == built && tab == TAB_IPTV) iptvGroups(country); });
    }

    static String mangaCategory = "popular", mangaSearchQuery = "";

    /** Dedicated Mangas & Manhwas tab: Search across providers, pre-configured Manga addons/catalogs, offline downloaded library, and live reader. */
    void mangasTab() {
        final int id = built;

        // Top Search Bar + Addons Quick Button
        LinearLayout searchBar = new LinearLayout(this);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(0, dp(2), 0, dp(8));
        EditText queryInput = new EditText(this);
        queryInput.setHint(App.t(R.string.manga_search_hint));
        queryInput.setText(mangaSearchQuery);
        queryInput.setTextColor(TEXT);
        queryInput.setHintTextColor(MUTED);
        queryInput.setTextSize(sp(14, 13));
        queryInput.setSingleLine();
        queryInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        queryInput.setBackground(roundedCard(CARD, BORDER, dp(18)));
        queryInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchBar.addView(queryInput, new LinearLayout.LayoutParams(0, -2, 1));

        TextView goSearch = chip(v -> {
            mangaSearchQuery = queryInput.getText().toString().trim();
            build();
        });
        goSearch.setText("🔍");
        goSearch.setTextColor(Color.WHITE);
        goSearch.setBackground(rounded(ACCENT, dp(18)));
        ((LinearLayout.LayoutParams) goSearch.getLayoutParams()).leftMargin = dp(6);
        searchBar.addView(goSearch);

        if (!mangaSearchQuery.isEmpty()) {
            TextView clr = chip(v -> { mangaSearchQuery = ""; build(); });
            clr.setText("✕");
            clr.setBackground(rounded(CARD_HI, dp(18)));
            searchBar.addView(clr);
        }
        queryInput.setOnEditorActionListener((v, actId, ev) -> {
            mangaSearchQuery = queryInput.getText().toString().trim();
            build();
            return true;
        });
        col.addView(searchBar);

        // Pre-configured Active Manga Addons & Catalogs Strip
        List<SeanimeExtensions.Extension> mangaExts = new ArrayList<>(SeanimeExtensions.byType(SeanimeExtensions.TYPE_MANGA));
        for (SeanimeExtensions.Extension ext : SeanimeExtensions.byType(SeanimeExtensions.TYPE_CUSTOM)) {
            if (ext.enabled && (ext.id.contains("manga") || ext.name.toLowerCase(java.util.Locale.ROOT).contains("manga"))) {
                mangaExts.add(ext);
            }
        }
        if (!mangaExts.isEmpty()) {
            col.addView(heading(App.t(R.string.manga_addons_active, mangaExts.size())));
            LinearLayout addonRow = row();
            for (SeanimeExtensions.Extension ext : mangaExts) {
                TextView ac = chip(v -> AddonPlayHelper.exploreSeanimeExtension(this, ext));
                ac.setText("📚 " + ext.name);
                ac.setTextColor(ACCENT_LIGHT);
                ac.setBackground(roundedCard(CARD_HI, BORDER, dp(18)));
                addonRow.addView(ac);
            }
            TextView mdAuthPill = chip(v -> MangaDexApi.showAuthDialog(this, this::build));
            boolean mdLogged = MangaDexApi.isSignedIn();
            mdAuthPill.setText(mdLogged
                ? App.t(R.string.mangadex_pill_ok, MangaDexApi.signedInUser().isEmpty() ? "OAuth2" : MangaDexApi.signedInUser())
                : App.t(R.string.mangadex_pill_guest));
            mdAuthPill.setTextColor(mdLogged ? GREEN : AMBER);
            mdAuthPill.setBackground(roundedCard(CARD_HI, mdLogged ? 0x5534D399 : 0x55FBBF24, dp(18)));
            addonRow.addView(mdAuthPill);

            TextView manage = chip(v -> openAddons());
            manage.setText("⚙ Addons");
            manage.setBackground(rounded(CARD, dp(18)));
            addonRow.addView(manage);
        }

        // Category & Offline Filter Pills
        List<MangaManager.OfflineManga> offlineAll = MangaManager.offlineMangas();
        List<MangaManager.MangaEntry> favMangas = MangaManager.favorites();
        String[][] cats = {
            {"popular", "🔥 Populares"},
            {"favorites", "♥ Favoritos (" + favMangas.size() + ")"},
            {"spanish", "🇪🇸 Español"},
            {"latest", "🆕 Recientes"},
            {"action", "⚔ Acción"},
            {"manhwa", "✨ Manhwa"},
            {"offline", "📥 Offline (" + offlineAll.size() + ")"}
        };
        LinearLayout catChips = new LinearLayout(this);
        for (String[] ct : cats) {
            boolean active = mangaSearchQuery.isEmpty() && ct[0].equals(mangaCategory);
            TextView c = chip(v -> {
                mangaSearchQuery = "";
                mangaCategory = ct[0];
                build();
            });
            c.setText(ct[1]);
            c.setTextColor(active ? Color.WHITE : TEXT);
            c.setBackground(roundedCard(active ? ACCENT : CARD, active ? 0x6638BDF8 : BORDER, dp(20)));
            catChips.addView(c);
        }
        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        catScroll.addView(catChips);
        col.addView(catScroll);

        // Pinned Manga Catalogs (includes pre-pinned AniList Manga Catálogo)
        if (mangaSearchQuery.isEmpty() && !"offline".equals(mangaCategory) && !"favorites".equals(mangaCategory)) {
            pinnedCatalogRows("manga");
        }

        if ("favorites".equals(mangaCategory) && mangaSearchQuery.isEmpty()) {
            col.addView(heading(App.t(R.string.home_fav_mangas)));
            if (favMangas.isEmpty()) {
                LinearLayout emptyFav = inoelMascotCard(this, R.drawable.mascot_inoel_happy, App.t(R.string.home_fav_mangas_empty), ACCENT_LIGHT, false, true);
                LinearLayout.LayoutParams eflp = new LinearLayout.LayoutParams(-1, -2);
                eflp.topMargin = dp(4);
                eflp.bottomMargin = dp(8);
                emptyFav.setLayoutParams(eflp);
                col.addView(emptyFav);
            } else {
                LinearLayout favHolder = new LinearLayout(this);
                favHolder.setOrientation(LinearLayout.VERTICAL);
                col.addView(favHolder);
                Grid favGrid = new Grid(favHolder, App.tv ? 8 : 3);
                for (MangaManager.MangaEntry m : favMangas) {
                    favGrid.add(mangaCoverCard(m, m.sourceName + (m.year.isEmpty() ? "" : " · " + m.year), favGrid.cell));
                }
            }
            return;
        }

        // Offline Library Section (shown on Offline filter or at top of Populares if non-empty)
        if ("offline".equals(mangaCategory) || (!offlineAll.isEmpty() && mangaSearchQuery.isEmpty() && "popular".equals(mangaCategory))) {
            col.addView(heading(App.t(R.string.manga_offline_title, offlineAll.size())));
            if (offlineAll.isEmpty()) {
                LinearLayout emptyOff = inoelMascotCard(this, R.drawable.mascot_inoel_cool, App.t(R.string.manga_offline_empty), ACCENT_LIGHT, false, true);
                LinearLayout.LayoutParams eolp = new LinearLayout.LayoutParams(-1, -2);
                eolp.topMargin = dp(4);
                eolp.bottomMargin = dp(8);
                emptyOff.setLayoutParams(eolp);
                col.addView(emptyOff);
                if ("offline".equals(mangaCategory)) return;
            } else {
                LinearLayout offRow = row();
                for (MangaManager.OfflineManga om : offlineAll) {
                    MangaManager.MangaEntry me = new MangaManager.MangaEntry();
                    me.id = om.mangaId;
                    me.extId = om.extId;
                    me.title = om.title;
                    me.coverUrl = (om.coverUrl != null && !om.coverUrl.isEmpty())
                        ? om.coverUrl
                        : (om.coverPath != null && !om.coverPath.isEmpty() ? "file://" + om.coverPath : "");
                    me.sourceName = "Offline (" + om.chapters.size() + " caps)";
                    offRow.addView(mangaCoverCard(me, om.chapters.size() + " caps ✓", posterW()));
                }
                if ("offline".equals(mangaCategory)) return;
            }
        }

        // Main Manga Catalog / Search Grid
        String gridTitle = mangaSearchQuery.isEmpty()
            ? ("Catalogo · " + ("spanish".equals(mangaCategory) ? "Español" : "latest".equals(mangaCategory) ? "Recientes" : "action".equals(mangaCategory) ? "Acción" : "manhwa".equals(mangaCategory) ? "Manhwa" : "Populares"))
            : ("Resultados: \"" + mangaSearchQuery + "\"");
        col.addView(heading(gridTitle));

        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        col.addView(holder);
        Grid grid = new Grid(holder, App.tv ? 8 : 3);

        List<MangaManager.MangaEntry> instant = mangaSearchQuery.isEmpty() ? MangaManager.cachedCategory(mangaCategory) : null;
        if (instant != null && !instant.isEmpty()) {
            for (MangaManager.MangaEntry m : instant) {
                grid.add(mangaCoverCard(m, m.sourceName, grid.cell));
            }
            return;
        }

        View loading = loadingTile(grid);
        grid.add(loading);
        final String curCat = mangaCategory, curQ = mangaSearchQuery;
        App.io.execute(() -> {
            List<MangaManager.MangaEntry> loaded = curQ.isEmpty()
                ? MangaManager.fetchCategory(curCat, false)
                : MangaManager.searchAllProviders(curQ);
            runOnUiThread(() -> {
                if (id != built || tab != TAB_MANGAS) return;
                grid.remove(loading);
                if (loaded == null || loaded.isEmpty()) {
                    holder.addView(note("No se encontraron mangas en este momento. Toca arriba un complemento o reintenta."));
                    return;
                }
                for (MangaManager.MangaEntry m : loaded) {
                    grid.add(mangaCoverCard(m, m.sourceName + (m.year.isEmpty() ? "" : " · " + m.year), grid.cell));
                }
            });
        });
    }

    View mangaCoverCard(MangaManager.MangaEntry m, String subLabel, int wDp) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipChildren(false);
        card.setLayoutParams(cardParams(wDp, 0));
        FrameLayout art = new FrameLayout(this);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(img, new FrameLayout.LayoutParams(-1, -1));
        TextView letter = text(m.title.isEmpty() ? "M" : m.title.substring(0, 1).toUpperCase(), sp(36, 28), 0x55FFFFFF, true);
        letter.setGravity(Gravity.CENTER);
        art.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        if (!m.coverUrl.isEmpty()) loadImage(img, m.coverUrl, letter, dp(wDp));
        if (MangaManager.isFavorite(m.id)) {
            TextView heart = text("♥", sp(11, 10), Color.WHITE, true);
            heart.setPadding(u(6, 5), u(2, 1), u(6, 5), u(2, 1));
            heart.setBackground(rounded(0xCCF43F5E, dp(8)));
            FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            hp.setMargins(0, u(6, 4), u(6, 4), 0);
            art.addView(heart, hp);
        }
        art.setBackground(rounded(colorFor(m.title), dp(10)));
        art.setClipToOutline(true);
        art.setContentDescription(m.title);
        focusable(art, dp(10));
        art.setOnClickListener(v -> AddonPlayHelper.openMangaDetailsAndChapters(this, m));
        art.setOnLongClickListener(v -> {
            toast(App.t(MangaManager.toggleFavorite(m) ? R.string.home_added_fav_manga : R.string.home_removed_fav_manga));
            if ((tab == 0 || tab == TAB_MANGAS) && tabs()) build();
            return true;
        });
        card.addView(art, new LinearLayout.LayoutParams(-1, dp(wDp * 3 / 2)));

        TextView nm = text(m.title, 12, TEXT, false);
        nm.setSingleLine();
        nm.setEllipsize(TextUtils.TruncateAt.END);
        nm.setPadding(dp(2), u(7, 5), dp(2), 0);
        card.addView(nm);

        TextView sb = text(subLabel, sp(11, 10), MUTED, false);
        sb.setSingleLine();
        sb.setEllipsize(TextUtils.TruncateAt.END);
        sb.setPadding(dp(2), dp(1), dp(2), 0);
        card.addView(sb);
        if (firstCard == null) firstCard = art;
        return card;
    }

    /** A row of channel tiles under its name and count. The All tile shows from `allFrom` channels up (0: always), when there is somewhere to go. */
    void channelRow(String title, List<Iptv.Channel> list, int cols, String kind, int allFrom, View.OnClickListener all) {
        if (list.isEmpty()) return;
        col.addView(heading(title, String.valueOf(list.size())));
        LinearLayout r = row();
        for (Iptv.Channel c : list.subList(0, Math.min(kind.equals("history") ? list.size() : 14, list.size()))) r.addView(channelCard(c, cols, kind));
        if (all == null || list.size() <= allFrom) return;
        TextView more = text(App.t(R.string.home_all_count, list.size()), sp(14, 13), TEXT, true);
        more.setGravity(Gravity.CENTER);
        more.setLayoutParams(cardParams(squareDp(cols), squareDp(cols)));
        more.setBackground(rounded(CARD, dp(14)));
        focusable(more, dp(14));
        more.setOnClickListener(all);
        r.addView(more);
    }

    /** The viewer's country by category (under its channel row), then every country, then every category, as slim cards: icon, name, how many. */
    void iptvGroups(String own) {
        int cols = App.tv ? 5 : 2;
        Map<String, List<Iptv.Channel>> byCat = Iptv.groups("cat"), by = Iptv.groups("country");
        List<Iptv.Channel> mine = by.get(own);
        if (mine != null) {
            Grid local = new Grid(col, cols);
            for (String cat : byCat.keySet()) {   // the categories' own order
                int n = 0;
                for (Iptv.Channel c : mine) if (java.util.Arrays.asList(c.cats).contains(cat)) n++;
                if (n == 0) continue;
                View card = groupCard(local.cell, Iptv.emoji(cat), groupName(cat), n, "country", own);
                card.setOnClickListener(v -> startActivity(new Intent(this, IptvActivity.class).putExtra("type", "country").putExtra("key", own)
                    .putExtra("title", own).putExtra("cat", cat)));
                local.add(card);
            }
        }
        col.addView(heading(App.t(R.string.home_countries)));
        Grid countries = new Grid(col, cols);
        if (mine != null) countries.add(groupCard(countries.cell, Iptv.flag(own), own, mine.size(), "country", own));
        for (Map.Entry<String, List<Iptv.Channel>> e : by.entrySet()) if (!e.getKey().equals(own)) countries.add(groupCard(countries.cell, Iptv.flag(e.getKey()), e.getKey(), e.getValue().size(), "country", e.getKey()));
        col.addView(heading(App.t(R.string.home_categories)));
        Grid cats = new Grid(col, cols);
        int working = Iptv.working().size();
        if (working > 0) cats.add(groupCard(cats.cell, "\u2705", App.t(R.string.home_working_channels), working, "working", ""));
        for (Map.Entry<String, List<Iptv.Channel>> e : byCat.entrySet()) cats.add(groupCard(cats.cell, Iptv.emoji(e.getKey()), groupName(e.getKey()), e.getValue().size(), "cat", e.getKey()));
    }

    View groupCard(int w, String icon, String label, int n, String type, String key) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setLayoutParams(cardParams(w, App.tv ? 48 : 46));
        card.setPadding(u(14, 12), 0, u(14, 12), 0);
        card.addView(text(icon, sp(19, 18), TEXT, false));
        TextView name = text(label, sp(14, 13), TEXT, true);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(u(12, 10), 0, dp(8), 0);
        card.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(text(String.valueOf(n), sp(12, 11), MUTED, false));
        card.setBackground(rounded(CARD, dp(12)));
        focusable(card, dp(12));
        card.setTag("g" + type + key);
        if (firstCard == null) firstCard = card;
        card.setOnClickListener(v -> openIptv(type, key, label, false));
        return card;
    }

    /** Tile edge in dp for a row of `cols` square tiles. */
    int squareDp(int cols) {
        int gap = dp(gapDp);
        return Math.round((winW() - 2 * side - gap * (cols - 1)) / (float) cols / getResources().getDisplayMetrics().density) - 1;
    }

    int builtW;   // the window width the tiles were last sized for

    /** The width the page has: the window's, less the rail on a TV. */
    int winW() {
        builtW = getResources().getDisplayMetrics().widthPixels;
        return builtW - (App.tv ? dp(RAIL) : 0);
    }

    /**
     * The phone turned (a fullscreen video, a page in landscape): tiles sized for the old width are drawn again. Coming back from a
     * landscape player, onResume can draw while the window is still landscape, and the turn back to portrait arrives after it.
     */
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (builtW != 0 && col != null && getResources().getDisplayMetrics().widthPixels != builtW) build();
    }

    /** Back to Home from any screen in one step: everything above it closes (the position is saved as each one stops). */
    static Runnable holdRun;
    static boolean held;   // a Back hold already sent us Home: the release must not go back one more screen

    /**
     * Holding Back for 3 seconds goes Home from any screen (a remote has no Home button on screen). Call it first in dispatchKeyEvent;
     * true means the key is used up (the release that ends a hold). A normal press is left to the screen.
     */
    static boolean holdBack(Activity a, android.view.KeyEvent e) {
        if (e.getKeyCode() != android.view.KeyEvent.KEYCODE_BACK) return false;
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0 && a.getClass() != Home.class) {
                App.main.removeCallbacks(holdRun);
                held = false;
                holdRun = () -> { held = true; Toast.makeText(App.app, App.t(R.string.home_going), Toast.LENGTH_SHORT).show(); goHome(a); };
                App.main.postDelayed(holdRun, 3000);
            }
            return held;
        }
        App.main.removeCallbacks(holdRun);
        boolean was = held;
        held = false;
        return was;
    }

    static void goHome(Activity a) {
        a.startActivity(new Intent(a, Home.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    View channelCard(Iptv.Channel c, int cols, String row) {
        int px = dp(squareDp(cols));
        View t = channelTile(c, null, px);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px, px);
        lp.setMargins(0, 0, dp(gapDp), 0);
        t.setLayoutParams(lp);
        focusable(t, dp(14));
        t.setTag("c" + c.url);
        if (firstCard == null) firstCard = t;
        t.setOnClickListener(v -> Iptv.play(this, c));
        // Hold OK (or press Menu): take it off this row, or star it
        t.setOnLongClickListener(v -> {
            List<String> items = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            if (row.equals("history")) { items.add(App.t(R.string.home_remove_continue)); actions.add(() -> Iptv.removeFromHistory(c.url)); }
            if (row.equals("working")) { items.add(App.t(R.string.home_remove_working)); actions.add(() -> Iptv.forgetWorking(c.url)); }
            items.add(App.t(Iptv.isFavorite(c) ? R.string.home_remove_favorite : R.string.home_add_favorite));
            actions.add(() -> Iptv.toggleFavorite(c));
            new AlertDialog.Builder(this).setTitle(c.name).setItems(items.toArray(new String[0]), (d, i) -> { actions.get(i).run(); build(); }).show();
            return true;
        });
        return t;
    }

    /** A square channel tile: logo (or its first letter) over the name and group. Reused by the channel grid. */
    View channelTile(Iptv.Channel c, View reuse, int size) {
        FrameLayout t, box;
        LinearLayout info;
        TextView letter, name, sub;
        ImageView logo;
        if (reuse == null) {
            t = new FrameLayout(this);
            t.setBackground(rounded(CARD, dp(14)));
            box = new FrameLayout(this);
            letter = text("", sp(26, 24), MUTED, true);
            letter.setGravity(Gravity.CENTER);
            box.addView(letter, new FrameLayout.LayoutParams(-1, -1));
            logo = new ImageView(this);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logo.setPadding(dp(14), dp(12), dp(14), dp(4));
            box.addView(logo, new FrameLayout.LayoutParams(-1, -1));
            t.addView(box, new FrameLayout.LayoutParams(-1, size * 11 / 20, Gravity.TOP));
            info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setGravity(Gravity.CENTER_HORIZONTAL);
            info.setPadding(dp(8), 0, dp(8), dp(8));
            name = text("", sp(14, 12), TEXT, true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setGravity(Gravity.CENTER);
            sub = text("", sp(11, 10), MUTED, false);
            sub.setSingleLine();
            sub.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(name);
            info.addView(sub);
            t.addView(info, new FrameLayout.LayoutParams(-1, size * 9 / 20, Gravity.BOTTOM));
        } else {
            t = (FrameLayout) reuse;
            box = (FrameLayout) t.getChildAt(0);
            letter = (TextView) box.getChildAt(0);
            logo = (ImageView) box.getChildAt(1);
            info = (LinearLayout) t.getChildAt(1);
            name = (TextView) info.getChildAt(0);
            sub = (TextView) info.getChildAt(1);
        }
        box.setBackground(rounded(CARD_HI, dp(14)));   // logos sit on one quiet tone, not a colour per channel
        letter.setText(c.name.substring(0, 1).toUpperCase(java.util.Locale.ROOT));
        letter.setVisibility(View.VISIBLE);
        logo.setImageDrawable(null);
        logo.setTag(null);
        if (c.logo.startsWith("http")) loadImage(logo, c.logo, letter, 200);
        name.setText((Iptv.isFavorite(c) ? "\u2665 " : "") + c.name);
        List<String> cats = new ArrayList<>();
        for (String k : c.cats) cats.add(groupName(k));
        StringBuilder s = new StringBuilder(TextUtils.join(", ", cats));
        if (c.adult && !c.source.isEmpty()) s = new StringBuilder(c.source);   // adult channels: which list they came from
        else if (c.cats[0].equals(Iptv.MINE) && !c.group.isEmpty()) s = new StringBuilder(groupName(c.group));   // your own playlists: their own group names
        else if (!c.country.isEmpty()) s.append("  \u00B7  ").append(c.country);
        sub.setText(s);
        return t;
    }

    /** IPTV group keys the app makes up itself, in the viewer's language (the key stays English); playlist group names pass through. */
    static String groupName(String key) {
        switch (key) {
            case Iptv.ADULT_NAME: return App.t(R.string.home_group_mature);
            case Iptv.MINE: return App.t(R.string.home_group_my_playlists);
            case Iptv.STREAMS: return App.t(R.string.home_my_streams);
            case "Other": return App.t(R.string.home_group_other);
            case "Live": return App.t(R.string.home_group_live);
            default: return key;
        }
    }

    /** Ask for an M3U link and a name, download it, and give its channels their own row on the IPTV tab. */
    void addPlaylistDialog() {
        EditText in = WebActivity.field(this, "https://example.com/playlist.m3u", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText name = WebActivity.field(this, App.t(R.string.home_playlist_name_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        TextView stalker = chip(null);   // the dialog's three buttons are taken: Stalker sits under the fields
        stalker.setText(App.t(R.string.stalker_button));
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle(App.t(R.string.home_add_playlist_title)).setMessage(App.t(R.string.home_add_playlist_msg)).setView(WebActivity.box(this, in, name, stalker))
            .setPositiveButton(App.t(R.string.home_add), (d, w) -> {
                String url = in.getText().toString().trim(), label = name.getText().toString();
                if (url.isEmpty()) return;
                toast(App.t(R.string.home_downloading_playlist));
                Warp.whenSettled(() -> App.io.execute(() -> {
                    String err = Iptv.addPlaylist(url, label);
                    runOnUiThread(() -> {
                        toast(err == null ? App.t(R.string.home_added_iptv) : err);
                        build();
                    });
                    if (err == null) Iptv.sweep();
                }));
            })
            .setNeutralButton(App.t(R.string.home_xtream_login), (d, w) -> xtreamDialog())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
        stalker.setOnClickListener(v -> { dlg.dismiss(); stalkerDialog(); });
    }

    /** A Stalker (Ministra) portal: its address and the MAC address the provider registered. Its live channels get their own row. */
    void stalkerDialog() {
        EditText name = WebActivity.field(this, App.t(R.string.home_xtream_name_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        EditText portal = WebActivity.field(this, App.t(R.string.stalker_portal_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText mac = WebActivity.field(this, App.t(R.string.stalker_mac_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        mac.setText("00:1A:79:");   // MAG boxes' prefix, which most providers register
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle(App.t(R.string.stalker_title)).setMessage(App.t(R.string.stalker_msg))
            .setView(WebActivity.box(this, name, portal, mac))
            .setPositiveButton(App.t(R.string.home_add), null)
            .setNegativeButton(android.R.string.cancel, null)
            .show();
        // Set here so a wrong MAC keeps the dialog (and what was typed) open
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (portal.getText().toString().trim().isEmpty()) { portal.requestFocus(); return; }
            String url = Stalker.account(portal.getText().toString(), mac.getText().toString());
            if (url == null) { mac.setError(App.t(R.string.stalker_bad_mac)); mac.requestFocus(); return; }
            dlg.dismiss();
            toast(App.t(R.string.home_signing_in));
            Warp.whenSettled(() -> App.io.execute(() -> {
                String err = Iptv.addPlaylist(url, name.getText().toString());
                runOnUiThread(() -> {
                    toast(err == null ? App.t(R.string.home_channels_added) : err);
                    build();
                });
            }));
        });
    }

    /** The DNS servers WARP asks first for Cloudflare's sign-up address (a network that blocks DNS: type your ISP's, from the router). */
    void warpDnsDialog() {
        EditText field = WebActivity.field(this, App.t(R.string.warp_dns_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setText(App.prefs.getString("warpDns", ""));
        new AlertDialog.Builder(this).setTitle(App.t(R.string.warp_dns_title)).setMessage(App.t(R.string.warp_dns_msg))
            .setView(WebActivity.box(this, field))
            .setPositiveButton(App.t(R.string.warp_dns_save), (d, w) -> saveWarpDns(field.getText().toString()))
            .setNeutralButton(App.t(R.string.warp_dns_auto), (d, w) -> saveWarpDns(""))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** Keeps only valid-looking IPv4/IPv6 addresses, then starts WARP again with them (when it is switched on). */
    void saveWarpDns(String typed) {
        StringBuilder ok = new StringBuilder();
        for (String ip : typed.split("[,;\\s]+")) if (ip.matches("[0-9a-fA-F:.]{3,45}") && (ip.contains(".") || ip.contains(":"))) ok.append(ok.length() > 0 ? "," : "").append(ip);
        App.prefs.edit().putString("warpDns", ok.toString()).apply();
        if (Warp.isEnabled()) { Warp.stop(); Warp.start(); }
        build();
    }

    /** Continuous low-bandwidth mode chooser (Auto monitor / Forced ON / Manual OFF). */
    void showSlowNetDialog() {
        String cur = NetSpeedGuard.mode();
        String[] modes = { NetSpeedGuard.MODE_AUTO, NetSpeedGuard.MODE_ON, NetSpeedGuard.MODE_OFF };
        String[] labels = {
            (NetSpeedGuard.MODE_AUTO.equals(cur) ? "✓ " : "○ ") + "Automático (Monitor continuo 24/7)",
            (NetSpeedGuard.MODE_ON.equals(cur) ? "✓ " : "○ ") + "Siempre Activo (Modo 50–100 KB/s)",
            (NetSpeedGuard.MODE_OFF.equals(cur) ? "✓ " : "○ ") + "Desactivado manualmente"
        };
        new AlertDialog.Builder(this)
            .setTitle("📶 Modo Conexión Lenta")
            .setMessage("Estado actual: " + NetSpeedGuard.statusSummary() + "\nÚltima lectura: " + NetSpeedGuard.lastReason())
            .setItems(labels, (d, w) -> {
                NetSpeedGuard.setMode(modes[w]);
                AppAudioEngine.playToggle(page, NetSpeedGuard.isUltraSlow());
                rebuild();
                toast("✓ " + NetSpeedGuard.statusSummary());
            })
            .setNegativeButton(App.t(R.string.home_close), null)
            .show();
    }

    /** An IPTV provider's Xtream Codes login (server, username, password): its live channels get their own row. */
    void xtreamDialog() {
        EditText name = WebActivity.field(this, App.t(R.string.home_xtream_name_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        EditText server = WebActivity.field(this, App.t(R.string.home_xtream_server_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText user = WebActivity.field(this, App.t(R.string.home_username), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText pass = WebActivity.field(this, App.t(R.string.home_password), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle(App.t(R.string.home_xtream_login)).setMessage(App.t(R.string.home_xtream_msg))
            .setView(WebActivity.box(this, name, server, user, pass))
            .setPositiveButton(App.t(R.string.home_add), (d, w) -> {
                if (server.getText().toString().trim().isEmpty() || user.getText().toString().trim().isEmpty()) return;
                String url = Iptv.xtreamUrl(server.getText().toString(), user.getText().toString(), pass.getText().toString());
                toast(App.t(R.string.home_signing_in));
                Warp.whenSettled(() -> App.io.execute(() -> {
                    String err = Iptv.addPlaylist(url, name.getText().toString());
                    runOnUiThread(() -> {
                        toast(err == null ? App.t(R.string.home_channels_added) : err);
                        build();
                    });
                }));
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    void openIptv(String type, String key, String title, boolean typing) {
        openIptv(type, key, title, typing, false);
    }

    void openIptv(String type, String key, String title, boolean typing, boolean voice) {
        startActivity(new Intent(this, IptvActivity.class).putExtra("type", type).putExtra("key", key).putExtra("title", title).putExtra("typing", typing).putExtra("voice", voice));
    }

    FrameLayout profileBadge;

    private String nhostTopName() {
        String d = NhostVipManager.cachedDisplayName(this);
        if (!d.isEmpty()) return d;
        String n = NhostVipManager.cachedNickname(this);
        if (!n.isEmpty()) return n;
        String u = NhostVipManager.cachedUsername(this);
        if (!u.isEmpty()) return "@" + u;
        return NhostVipManager.currentUserDisplayName(this);
    }

    void showLanguagePickerDialog(View anchor) {
        if (isFinishing()) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(8));

        EditText search = new EditText(this);
        search.setHint("Buscar en los 100 idiomas…");
        search.setSingleLine(true);
        search.setTextColor(TEXT);
        search.setHintTextColor(MUTED);
        search.setPadding(dp(12), dp(10), dp(12), dp(10));
        search.setBackground(roundedCard(CARD_HI, BORDER, dp(10)));
        box.addView(search, new LinearLayout.LayoutParams(-1, -2));

        android.widget.ListView lv = new android.widget.ListView(this);
        lv.setDividerHeight(1);
        final List<AppLanguages.LangInfo> shown = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        final android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
            this, android.R.layout.simple_list_item_1, labels);
        lv.setAdapter(adapter);

        Runnable[] refill = new Runnable[1];
        refill[0] = () -> {
            String q = search.getText() == null ? "" : search.getText().toString();
            shown.clear();
            labels.clear();
            if (q.trim().isEmpty()) {
                shown.add(null); // Auto option
                labels.add("Auto (Detectar idioma del dispositivo)"
                    + (AppLanguages.AUTO.equalsIgnoreCase(App.selectedLanguageTag()) ? "  ✓" : ""));
            }
            String cur = App.selectedLanguageTag();
            for (AppLanguages.LangInfo li : AppLanguages.filter(q)) {
                shown.add(li);
                boolean selected = li.bcp47.equalsIgnoreCase(cur);
                labels.add(li.displayLabel() + (selected ? "  ✓" : ""));
            }
            adapter.notifyDataSetChanged();
        };
        refill[0].run();

        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { refill[0].run(); }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });

        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, dp(380));
        llp.topMargin = dp(8);
        box.addView(lv, llp);

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle("🌐 Idioma de NEXUS OS (100)")
            .setView(box)
            .setNegativeButton(App.t(R.string.home_close), null)
            .create();

        lv.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < 0 || pos >= shown.size()) return;
            AppLanguages.LangInfo picked = shown.get(pos);
            String newTag = picked == null ? AppLanguages.AUTO : picked.bcp47;
            App.setSelectedLanguage(newTag);
            dlg.dismiss();
            toast("Idioma: " + (picked == null ? "Auto" : picked.nameEs));
            recreate();
        });
        dlg.show();
    }

    private String nhostAvatarSource() {
        String url = NhostVipManager.avatarUrl(this);
        if (url == null) return "";
        url = url.trim();
        if (url.isEmpty()) return "";
        if (url.startsWith("http://") || url.startsWith("https://")) {
            java.io.File out = new java.io.File(getCacheDir(), "nhost_avatar_" + Integer.toHexString(url.hashCode()) + ".img");
            if (out.isFile() && out.length() > 64L) return out.getAbsolutePath();
            final String fetchUrl = url;
            App.io.execute(() -> {
                try (java.io.InputStream in = Warp.openPublic(fetchUrl, 6000, 10000);
                     java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                    fos.flush();
                    if (out.isFile() && out.length() > 64L) {
                        runOnUiThread(this::refreshProfilePill);
                    }
                } catch (Throwable ignored) { }
            });
            return fetchUrl;
        }
        return url;
    }

    FrameLayout profilePill(boolean forRail) {
        boolean nhostOn = NhostVipManager.hasSession(this);
        Profiles.Profile p = Profiles.current();
        int sizeDp = forRail ? 38 : 34;
        String labelName = nhostOn ? nhostTopName() : p.name;
        int ringColor = nhostOn ? (NexusVipEntitlements.isVipUnlocked(this) ? 0xFFFACC15 : 0xFF38BDF8) : p.frameColor(true);
        FrameLayout badge = nhostOn
            ? Profiles.nhostCircularAvatar(this, nhostAvatarSource(), labelName, ringColor, sizeDp, 2)
            : Profiles.circularAvatar(this, p.photoPath, p.bundledRes(), ringColor, sizeDp, 2);
        badge.setContentDescription("Perfil: " + labelName);
        int sz = dp(sizeDp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
        if (forRail) lp.setMargins(0, dp(6), 0, 0);
        else lp.setMargins(dp(4), 0, 0, 0);
        badge.setLayoutParams(lp);
        badge.setFocusable(true);
        badge.setClickable(true);
        badge.setOnClickListener(v -> {
            if (NhostVipManager.hasSession(this)) {
                AnimUtil.startWithTransition(this, NexusComposeActivity.open(this, NexusComposeActivity.TAB_VIP));
            } else {
                startActivity(NexusComposeActivity.openAuthGate(this));
            }
        });
        profileBadge = badge;
        return badge;
    }

    void refreshProfilePill() {
        if (profileBadge == null) return;
        boolean nhostOn = NhostVipManager.hasSession(this);
        Profiles.Profile p = Profiles.current();
        String labelName = nhostOn ? nhostTopName() : p.name;
        int ringColor = nhostOn ? (NexusVipEntitlements.isVipUnlocked(this) ? 0xFFFACC15 : 0xFF38BDF8) : p.frameColor(true);
        profileBadge.setContentDescription("Perfil: " + labelName);
        if (nhostOn) {
            Profiles.updateNhostCircularAvatar(profileBadge, nhostAvatarSource(), labelName, ringColor, 2, dp(76));
        } else {
            Profiles.updateCircularAvatar(profileBadge, p.photoPath, p.bundledRes(), ringColor, 2, p.level(), dp(76));
        }
    }

    boolean hasNotifPerm() {
        return android.os.Build.VERSION.SDK_INT < 33
            || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    boolean hasStoragePerm() {
        if (android.os.Build.VERSION.SDK_INT >= 30) return android.os.Environment.isExternalStorageManager();
        return android.os.Build.VERSION.SDK_INT > 28
            || checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    boolean hasOverlayPerm() {
        return android.provider.Settings.canDrawOverlays(this);
    }

    boolean hasUnrestrictedDataPerm() {
        if (android.os.Build.VERSION.SDK_INT < 24) return true;
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        return cm == null || cm.getRestrictBackgroundStatus() != android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED;
    }

    boolean hasInstallUnknownPerm() {
        return android.os.Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
    }

    boolean hasExactAlarmPerm() {
        if (android.os.Build.VERSION.SDK_INT < 31) return true;
        android.app.AlarmManager am = (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
        return am == null || am.canScheduleExactAlarms();
    }

    boolean hasNearbyPerms() {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.NEARBY_WIFI_DEVICES) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
            if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    void openSpecialPermScreen(String action, String fallbackAction) {
        try {
            startActivity(new Intent(action, Uri.parse("package:" + getPackageName())));
        } catch (Exception e1) {
            if (fallbackAction != null) {
                try { startActivity(new Intent(fallbackAction)); return; } catch (Exception ignored) { }
            }
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) { }
        }
    }

    void openAllFilesPerm() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            openSpecialPermScreen(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
        } else {
            requestMissingPermissions(true);
        }
    }

    void showSpecialPermissionsDialog() {
        if (isFinishing()) return;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView hdr = text("🔐 Acceso especial · NEXUS OS", 16.5f, TEXT, true);
        root.addView(hdr);
        TextView sub = text("Activa estos permisos especiales en Ajustes para lectura total de archivos, transferencias en 2.º plano, instalación de APKs y grabaciones exactas:",
            12f, MUTED, false);
        sub.setPadding(0, dp(4), 0, dp(12));
        root.addView(sub);

        class PermItem {
            final String title, desc;
            final boolean ok;
            final Runnable act;
            PermItem(String t, String d, boolean o, Runnable a) { title = t; desc = d; ok = o; act = a; }
        }
        List<PermItem> list = new ArrayList<>();
        list.add(new PermItem("📂 Acceso a todos los archivos",
            "Permite leer fotos, videos, APKs y carpetas completas (MANAGE_EXTERNAL_STORAGE)",
            hasStoragePerm(), this::openAllFilesPerm));
        list.add(new PermItem("📶 Uso de datos en Ahorro de datos",
            "Mantiene descargas, catálogo y streaming sin cortes con Ahorro de datos activo",
            hasUnrestrictedDataPerm(),
            () -> openSpecialPermScreen(android.provider.Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, null)));
        list.add(new PermItem("📦 Instalar aplic. desconocidas",
            "Permite instalar actualizaciones de NEXUS y APKs recibidas por Wi-Fi/BT",
            hasInstallUnknownPerm(),
            () -> openSpecialPermScreen(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, null)));
        list.add(new PermItem("⏰ Alarmas y recordatorios",
            "Programa grabaciones DVR de TV en directo con precisión exacta",
            hasExactAlarmPerm(),
            () -> openSpecialPermScreen(android.os.Build.VERSION.SDK_INT >= 31
                ? android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM
                : android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, null)));
        list.add(new PermItem("🪟 Aparecer encima",
            "Necesario para recibir envíos Cast/TV cuando la pantalla está cerrada",
            hasOverlayPerm(),
            () -> openSpecialPermScreen(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, null)));

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setView(root)
            .setPositiveButton(android.R.string.ok, (d, w) -> { if (tabs() && tab == SETTINGS) rebuild(); })
            .create();

        for (PermItem it : list) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            row.setBackground(roundedCard(CARD, it.ok ? 0x3334D399 : BORDER, dp(12)));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = dp(8);

            LinearLayout inf = new LinearLayout(this);
            inf.setOrientation(LinearLayout.VERTICAL);
            inf.addView(text(it.title, 13f, TEXT, true));
            TextView ds = text(it.desc, 11f, MUTED, false);
            ds.setPadding(0, dp(2), 0, 0);
            inf.addView(ds);
            row.addView(inf, new LinearLayout.LayoutParams(0, -2, 1));

            TextView badge = text(it.ok ? "✓ Activo" : "Activar", 11.5f, it.ok ? 0xFF042F2E : Color.WHITE, true);
            badge.setPadding(dp(10), dp(6), dp(10), dp(6));
            badge.setBackground(rounded(it.ok ? GREEN : ACCENT, dp(10)));
            row.addView(badge, new LinearLayout.LayoutParams(-2, -2));

            row.setOnClickListener(v -> {
                AppAudioEngine.playTap(v);
                dlg.dismiss();
                it.act.run();
            });
            root.addView(row, rlp);
        }
        dlg.show();
    }

    void requestMissingPermissions(boolean explicit) {
        List<String> req = new ArrayList<>();
        if (android.os.Build.VERSION.SDK_INT >= 33 && !hasNotifPerm()) req.add(android.Manifest.permission.POST_NOTIFICATIONS);
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.NEARBY_WIFI_DEVICES) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            req.add(android.Manifest.permission.NEARBY_WIFI_DEVICES);
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                req.add(android.Manifest.permission.BLUETOOTH_SCAN);
            }
            if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                req.add(android.Manifest.permission.BLUETOOTH_CONNECT);
            }
        }
        if (android.os.Build.VERSION.SDK_INT <= 28 && !hasStoragePerm()) req.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
        if (!req.isEmpty()) {
            requestPermissions(req.toArray(new String[0]), 901);
            return;
        }
        if (explicit) {
            if (!hasStoragePerm() || !hasUnrestrictedDataPerm() || !hasInstallUnknownPerm() || !hasExactAlarmPerm() || !hasOverlayPerm()) {
                showSpecialPermissionsDialog();
            } else {
                toast(App.t(R.string.perms_all_ok));
            }
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (LocalWatchPartyUi.handleStandalonePermResult(code, results)) return;
        if (code == 901 && tabs() && tab == SETTINGS) rebuild();
    }

    void settingsTab() {
        refreshProfilePill();
        boolean nhostOn = NhostVipManager.hasSession(this);
        Profiles.Profile curProf = Profiles.current();
        section("Cuenta Nhost", R.drawable.ic_sparkle, true);
        int curRingColor = nhostOn ? (NexusVipEntitlements.isVipUnlocked(this) ? 0xFFFACC15 : 0xFF38BDF8) : curProf.frameColor(true);
        boolean godActive = NexusVipEntitlements.isGodModeActive(this);
        TextView profValue = new TextView(this);
        String nName = nhostOn ? nhostTopName() : curProf.name;
        String nHandle = nhostOn ? NhostVipManager.cachedUsername(this) : curProf.nickname;
        String nNick = nhostOn ? NhostVipManager.cachedNickname(this) : "";
        String subLine = nhostOn
            ? ((nHandle.isEmpty() ? "" : "@" + nHandle + " · ") + (nNick.isEmpty() ? "" : nNick + " · ") + "ID " + NhostVipManager.currentUserId(this))
            : ("ID " + curProf.userId);
        View profRow = settingRow(R.drawable.ic_sparkle,
            (godActive ? "∞ " : "") + nName,
            subLine,
            profValue,
            v -> AnimUtil.startWithTransition(this, nhostOn
                ? NexusComposeActivity.open(this, NexusComposeActivity.TAB_VIP)
                : NexusComposeActivity.openAuthGate(this)));
        try {
            LinearLayout innerRow = (LinearLayout) ((LinearLayout) profRow).getChildAt(1);
            FrameLayout circle = nhostOn
                ? Profiles.nhostCircularAvatar(this, nhostAvatarSource(), nName, curRingColor, 36, 2)
                : Profiles.circularAvatar(this, curProf.photoPath, curProf.bundledRes(), curRingColor, 36, 2, curProf.level());
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(36), dp(36));
            clp.rightMargin = dp(12);
            innerRow.removeViewAt(0);
            innerRow.addView(circle, 0, clp);
        } catch (Exception ignored) { }
        secBox.addView(profRow);
        profValue.setText(godActive ? "∞ VIP" : (NexusVipEntitlements.isVipUnlocked(this) ? "VIP" : "Cuenta"));
        profValue.setTextColor(godActive ? 0xFFFACC15 : (NexusVipEntitlements.isVipUnlocked(this) ? GREEN : ACCENT_LIGHT));

        TextView lvlValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_trophy, App.t(R.string.levels_title), App.t(R.string.levels_help), lvlValue,
            v -> LevelsRewards.show(this, () -> { refreshProfilePill(); rebuild(); })));
        lvlValue.setText("Nv." + curProf.level() + " · " + curProf.xpInLevel() + "/" + curProf.xpNextLevel() + " XP");
        lvlValue.setTextColor(LevelsRewards.rankColor(curProf.level()));

        TextView promptValue = new TextView(this);
        boolean askLaunch = Profiles.promptOnLaunch();
        secBox.addView(settingRow(R.drawable.ic_home, App.t(R.string.profiles_prompt_launch),
            App.t(R.string.profiles_prompt_launch_help), promptValue, v -> {
                Profiles.setPromptOnLaunch(!askLaunch);
                rebuild();
            }));
        promptValue.setText(App.t(askLaunch ? R.string.home_on : R.string.home_off));
        promptValue.setTextColor(askLaunch ? GREEN : MUTED);

        if (!App.tv) {
            boolean swipeOn = LevelsRewards.isSwipeBarEnabled();
            TextView swipeVal = new TextView(this);
            secBox.addView(settingRow(R.drawable.ic_p_more, App.t(R.string.swipe_bar_setting_title),
                App.t(R.string.swipe_bar_setting_help),
                swipeVal, v -> {
                    LevelsRewards.setSwipeBarEnabled(!swipeOn);
                    refreshBottomBar();
                    rebuild();
                }));
            swipeVal.setText(App.t(swipeOn ? R.string.home_on : R.string.home_off));
            swipeVal.setTextColor(swipeOn ? GREEN : MUTED);
        }

        TextView introVal = new TextView(this);
        boolean introOn = IntroActivity.isEnabled();
        secBox.addView(settingRow(R.drawable.ic_movie, "🎬 Video de presentación al iniciar",
            "Video animado de bienvenida al abrir NEXUS OS (puedes saltarlo en 1 toque)", introVal, v -> {
                IntroActivity.setEnabled(!introOn);
                rebuild();
            }));
        introVal.setText(App.t(introOn ? R.string.home_on : R.string.home_off));
        introVal.setTextColor(introOn ? GREEN : MUTED);

        secBox.addView(settingRow(R.drawable.ic_p_play, "▶ Ver video de presentación ahora",
            "Reproduce el intro cinematográfico de NEXUS OS en pantalla completa", null,
            v -> startActivity(IntroActivity.replayIntent(this))));

        String tvIp = Cast.localIpAddress();
        TextView castHubVal = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_p_cast, "📺 Transmitir / Conectar con TV",
            App.tv ? (tvIp.isEmpty() ? "Receptor TV activo en puerto 8765" : "IP para conectar desde móvil: " + tvIp + ":8765")
                   : "Buscar Chromecast, DLNA, Android TV o conectar por IP manual",
            castHubVal, v -> Cast.showCastDialog(this, "NEXUS OS", "", t -> toast("✓ TV lista: " + t[2]))));
        castHubVal.setText(App.tv ? (tvIp.isEmpty() ? "Receptor ON" : tvIp) : (Cast.any() ? Cast.targets().size() + " TV(s)" : "Buscar"));
        castHubVal.setTextColor(Cast.any() || App.tv ? GREEN : ACCENT_LIGHT);

        single(R.drawable.ic_folder);   // where the sites and channels come from
        TextView sourcesValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_folder, App.t(R.string.sources_title), App.t(R.string.sources_settings_help), sourcesValue, v -> openSources()));
        int nSources = 0;
        for (Sources.Source src : Sources.added()) if (!src.adult || App.prefs.getBoolean("adult", false)) nSources++;   // 18+ ones only count once they show
        sourcesValue.setText(nSources == 0 ? App.t(R.string.home_none) : App.t(R.string.sources_count, nSources));
        sourcesValue.setTextColor(nSources == 0 ? ACCENT : GREEN);
        single(R.drawable.ic_extension);
        TextView addonsValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_extension, App.t(R.string.addons_title), App.t(R.string.addons_settings_help), addonsValue, v -> openAddons()));
        int nAddons = StremioAddons.activeCount() + SeanimeExtensions.activeCount();
        addonsValue.setText(nAddons == 0 ? App.t(R.string.home_none) : App.t(R.string.addons_count, nAddons));
        addonsValue.setTextColor(nAddons == 0 ? ACCENT : GREEN);
        single(R.drawable.ic_home);
        TextView regionValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_home, App.t(R.string.home_region), App.t(R.string.home_region_help), regionValue, v -> regionDialog()));
        String region = App.region(), mode = App.regionMode();
        boolean local = Catalog.languages(region).length > 0;
        boolean globalMode = mode.isEmpty() || mode.equals("-") || mode.equalsIgnoreCase("all");
        regionValue.setText(local ? new java.util.Locale("", region).getDisplayCountry()
            : globalMode ? App.t(R.string.home_region_all)
            : App.t(R.string.warp_dns_auto));
        regionValue.setTextColor(local || globalMode ? GREEN : MUTED);

        TextView langValue = new TextView(this);
        String selLangTag = App.selectedLanguageTag();
        AppLanguages.LangInfo curLang = App.currentLanguageInfo();
        secBox.addView(settingRow(R.drawable.ic_language, "🌐 Idioma (100 idiomas)",
            "Cambia la interfaz y traduce sinopsis automáticamente",
            langValue, this::showLanguagePickerDialog));
        langValue.setText(AppLanguages.AUTO.equalsIgnoreCase(selLangTag) ? ("Auto · " + curLang.nameEs) : curLang.nameEs);
        langValue.setTextColor(GREEN);
        section(App.t(R.string.home_connection), R.drawable.ic_shield);
        warpValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_shield_check, "WARP", App.t(R.string.home_warp_help), warpValue, v -> toggleWarp()));
        TextView vpnDnsVal = new TextView(this);
        boolean vpnDnsOn = DnsShieldManager.isVpnActive();
        DnsShieldManager.DnsPreset dnsPreset = DnsShieldManager.selectedPreset();
        secBox.addView(settingRow(R.drawable.ic_shield_check, "Escudo VPN · DNS Anti-Anuncios",
            "AdGuard, Cloudflare, Google o Quad9 (UDP + DoH)",
            vpnDnsVal, v -> {
                AppAudioEngine.playTap(v);
                DnsShieldManager.showDialog(this, () -> {
                    updateChips();
                    refreshBottomBar();
                    rebuild();
                });
            }));
        vpnDnsVal.setText(vpnDnsOn ? dnsPreset.shortTitle : dnsPreset.shortTitle);
        vpnDnsVal.setTextColor(vpnDnsOn ? GREEN : ACCENT_LIGHT);

        TextView bgmVal = new TextView(this);
        boolean bgmOn = AppAudioEngine.isBgmEnabled();
        secBox.addView(settingRow(R.drawable.ic_p_volume, "Música de fondo",
            "Se pausa al reproducir video",
            bgmVal, v -> {
                boolean next = !bgmOn;
                AppAudioEngine.setBgmEnabled(next);
                AppAudioEngine.playToggle(v, next);
                rebuild();
            }));
        bgmVal.setText(App.t(bgmOn ? R.string.home_on : R.string.home_off));
        bgmVal.setTextColor(bgmOn ? GREEN : MUTED);

        TextView sfxVal = new TextView(this);
        boolean sfxOn = AppAudioEngine.isSfxEnabled();
        secBox.addView(settingRow(R.drawable.ic_sparkle, "Sonidos de interfaz",
            "Efectos en botones y pestañas",
            sfxVal, v -> {
                boolean next = !sfxOn;
                AppAudioEngine.setSfxEnabled(next);
                if (next) AppAudioEngine.playToggle(v, true);
                rebuild();
            }));
        sfxVal.setText(App.t(sfxOn ? R.string.home_on : R.string.home_off));
        sfxVal.setTextColor(sfxOn ? GREEN : MUTED);

        TextView dnsValue = new TextView(this);
        String savedDns = App.prefs.getString("warpDns", "");
        secBox.addView(settingRow(R.drawable.ic_p_servers, App.t(R.string.warp_dns_title), App.t(R.string.warp_dns_help), dnsValue, v -> warpDnsDialog()));
        dnsValue.setText(savedDns.isEmpty() ? App.t(R.string.warp_dns_auto) : savedDns);
        dnsValue.setTextColor(savedDns.isEmpty() ? MUTED : GREEN);
        adValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_block, App.t(R.string.home_ad_block), App.t(R.string.home_ad_block_help), adValue, v -> {
            App.prefs.edit().putBoolean("adblock", !AdBlock.enabled()).apply();
            updateChips();
        }));
        TextView slowValue = new TextView(this);
        String slowSub = NetSpeedGuard.statusSummary() + "\n" + NetSpeedGuard.lastReason();
        secBox.addView(settingRow(R.drawable.ic_p_speed, "📶 Modo Conexión Lenta (Monitor continuo)", slowSub, slowValue, v -> showSlowNetDialog()));
        String slowMode = NetSpeedGuard.mode();
        slowValue.setText(NetSpeedGuard.MODE_ON.equals(slowMode) ? "FORZADO ON"
            : NetSpeedGuard.MODE_OFF.equals(slowMode) ? "OFF manual"
            : (NetSpeedGuard.isUltraSlow() ? "⚡ AUTO ON" : "AUTO"));
        slowValue.setTextColor(NetSpeedGuard.isUltraSlow() ? GREEN : (NetSpeedGuard.MODE_AUTO.equals(slowMode) ? ACCENT_LIGHT : MUTED));

        TextView composeHubVal = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_sparkle, "✨ Centro Nexus",
            "Accesos rápidos, VIP, salas en vivo, conexión y guía",
            composeHubVal, v -> startActivity(NexusComposeActivity.open(this, NexusComposeActivity.TAB_OVERVIEW))));
        composeHubVal.setText("ABRIR ›");
        composeHubVal.setTextColor(ACCENT_LIGHT);

        TextView guideVal = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_info, "📖 Guía Completa de NEXUS OS y Nexus VIP",
            "Aprende cada función de la app, búsqueda multi-fuente, salas en vivo, 12 hilos y beneficios VIP",
            guideVal, v -> startActivity(NexusComposeActivity.open(this, NexusComposeActivity.TAB_GUIDE))));
        guideVal.setText("VER GUÍA");
        guideVal.setTextColor(GREEN);

        TextView themeVal = new TextView(this);
        NexusVipEntitlements.NexusVisualConfig curVis = NexusVipEntitlements.currentVisualConfig(this);
        NexusVipEntitlements.ThemePreset curPre = NexusVipEntitlements.activePreset(this);
        secBox.addView(settingRow(R.drawable.ic_sparkle, "🎨 Temas VIP & Personalización Visual",
            "Temas futuristas exclusivos y editor libre de colores, bordes y curvatura (Nexus VIP)",
            themeVal, v -> NexusVipEntitlements.showThemeCustomizerDialog(this, this::applyVisualThemeColors)));
        themeVal.setText(curVis.getCustomMode() ? "Personalizado 👑" : curPre.getName());
        themeVal.setTextColor(NexusVipEntitlements.isVipUnlocked(this) ? GREEN : AMBER);

        TextView modsHubVal = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_download, "📦 Módulos (VLC · FFmpeg · Traducción)",
            "Descarga integrada bajo demanda sin APK externas (" + OnDemandModules.primaryAbi() + ")",
            modsHubVal, v -> startActivity(NexusComposeActivity.open(this, NexusComposeActivity.TAB_MODULES))));
        modsHubVal.setText(OnDemandModules.summaryBadgeText(this));
        modsHubVal.setTextColor(OnDemandModules.totalInstalledBytes(this) > 0 ? GREEN : MUTED);

        TextView playerEngineVal = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_pb_play, "🎬 Reproductor predeterminado",
            PlayerChooser.isVlcInstalled(this)
                ? "Elige ExoPlayer, VLC o preguntar cada vez al reproducir"
                : "Descarga el módulo VLC para elegir entre ExoPlayer y VLC",
            playerEngineVal, v -> PlayerChooser.showDefaultEnginePrefDialog(this, this::rebuild)));
        playerEngineVal.setText(PlayerChooser.prefLabel(this));
        playerEngineVal.setTextColor(PlayerChooser.isVlcInstalled(this) ? GREEN : MUTED);

        TextView extHubVal = new TextView(this);
        int activeExtCount = ExternalExtractors.all(true).size();
        secBox.addView(settingRow(R.drawable.ic_extension, "🧩 Extractores Web Externos (JSON)",
            "Reglas actualizables por enlace remoto sin recompilar el APK (Doramas · Anime · Manga · Video)",
            extHubVal, v -> startActivity(NexusComposeActivity.open(this, NexusComposeActivity.TAB_EXTRACTORS))));
        extHubVal.setText(activeExtCount + " activos");
        extHubVal.setTextColor(GREEN);
        if (App.tv) {
            // Casts from phones open the player by themselves only with "Display over other apps" (Android blocks a closed app otherwise)
            TextView castValue = new TextView(this);
            boolean ready = Cast.canOpen(this);
            secBox.addView(settingRow(R.drawable.ic_p_cast, App.t(R.string.home_cast_title), App.t(ready ? R.string.home_cast_help_ready : R.string.home_cast_help_allow, Cast.tvName(this)), castValue, v -> {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                }
            }));
            castValue.setText(App.t(ready ? R.string.home_ready : R.string.home_allow));
            castValue.setTextColor(ready ? GREEN : ACCENT);
        }
        TextView urlValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_language, App.t(R.string.home_address_bar), App.t(App.tv ? R.string.home_address_bar_help_tv : R.string.home_address_bar_help_phone), urlValue, v -> {
            App.prefs.edit().putBoolean("urlbar", !App.prefs.getBoolean("urlbar", false)).apply();
            rebuild();
        }));
        urlValue.setText(App.t(App.prefs.getBoolean("urlbar", false) ? R.string.home_on : R.string.home_off));
        urlValue.setTextColor(App.prefs.getBoolean("urlbar", false) ? GREEN : MUTED);
        if (App.tv) {
            TextView cursor = new TextView(this);
            secBox.addView(settingRow(R.drawable.ic_cursor, App.t(R.string.home_cursor_on_sites), App.t(R.string.home_cursor_help), cursor, v -> {
                App.prefs.edit().putBoolean("pointer", !App.prefs.getBoolean("pointer", true)).apply();
                rebuild();
            }));
            boolean on = App.prefs.getBoolean("pointer", true);
            cursor.setText(App.t(on ? R.string.home_on : R.string.home_off));
            cursor.setTextColor(on ? GREEN : MUTED);
            TextView lookValue = new TextView(this);
            secBox.addView(settingRow(R.drawable.ic_sparkle, App.t(R.string.home_cursor_look), App.t(R.string.home_cursor_look_help), lookValue, v -> {
                String[] items = new String[Pointer.LOOKS.length];
                for (int i = 0; i < items.length; i++)
                    items[i] = Pointer.lookIcon(i) + "   " + Pointer.lookLabel(i) + (Pointer.LOOKS[i].equals(Pointer.look()) ? "  \u2713" : "");
                new AlertDialog.Builder(this).setTitle(App.t(R.string.home_cursor_look)).setItems(items, (d, i) -> {
                    App.prefs.edit().putString("cursorLook", Pointer.LOOKS[i]).apply();
                    rebuild();
                }).show();
            }));
            lookValue.setText(Pointer.lookName());
            lookValue.setTextColor(TEXT);
            TextView sizeValue = new TextView(this);
            secBox.addView(settingRow(R.drawable.ic_p_zoom, App.t(R.string.home_cursor_size), App.t(R.string.home_cursor_size_help), sizeValue, v -> {
                int next = Pointer.SIZES[0];
                for (int i = 0; i < Pointer.SIZES.length - 1; i++) if (Pointer.SIZES[i] == Pointer.size()) next = Pointer.SIZES[i + 1];
                App.prefs.edit().putInt("cursorSize", next).apply();
                sizeValue.setText(next + "%");
            }));
            sizeValue.setText(Pointer.size() + "%");
            sizeValue.setTextColor(TEXT);
        }
        secBox.addView(settingRow(R.drawable.ic_info, App.t(R.string.home_warp_log), App.t(R.string.home_warp_log_help), null, v -> warpLog()));

        section(App.t(R.string.home_your_data), R.drawable.ic_delete);
        List<Sites.Site> favs = Sites.favorites();
        secBox.addView(settingRow(R.drawable.ic_heart, App.t(R.string.home_clear_favorites), App.t(favs.size() == 1 ? R.string.home_sites_one : R.string.home_sites_many, favs.size()), null, v -> confirmClearFavorites(favs.size())));
        int seen = History.list().size();
        secBox.addView(settingRow(R.drawable.ic_p_replay, App.t(R.string.home_clear_history), App.t(seen == 1 ? R.string.home_history_count_one : R.string.home_history_count_many, seen), null, v ->
            confirm(App.t(R.string.home_clear_history_title), App.t(R.string.home_clear_history_msg), App.t(R.string.home_clear), () -> { History.save(new ArrayList<>()); rebuild(); toast(App.t(R.string.home_history_cleared)); })));
        int watched = Iptv.history().size();
        secBox.addView(settingRow(R.drawable.ic_live, App.t(R.string.home_clear_iptv_history), App.t(watched == 1 ? R.string.home_iptv_history_count_one : R.string.home_iptv_history_count_many, watched), null, v ->
            confirm(App.t(R.string.home_clear_iptv_history_title), App.t(R.string.home_clear_iptv_history_msg), App.t(R.string.home_clear), () -> { App.prefs.edit().remove("iptvhist").apply(); rebuild(); toast(App.t(R.string.home_iptv_history_cleared)); })));
        int pwCount = PasswordVault.count(this);
        int sessCount = PasswordVault.savedSessionDomainCount(this);
        secBox.addView(settingRow(R.drawable.ic_p_lock, "🔑 Gestor de Contraseñas y Sesiones Web",
            pwCount + " contraseñas cifradas · " + sessCount + " sitios con sesión permanente guardada", null, v ->
                startActivity(new Intent(this, PasswordManagerActivity.class))));
        secBox.addView(settingRow(R.drawable.ic_language, App.t(R.string.home_clear_web), App.t(R.string.home_clear_web_help), null, v ->
            confirm(App.t(R.string.home_clear_web) + "?", App.t(R.string.home_clear_web_help), App.t(R.string.home_clear), this::clearWebData)));
        int listed = Catalog.mine().size();
        secBox.addView(settingRow(R.drawable.ic_movie, App.t(R.string.home_clear_mylist), App.t(listed == 1 ? R.string.home_titles_one : R.string.home_titles_many, listed), null, v ->
            confirm(App.t(R.string.home_clear_mylist_title), App.t(R.string.home_clear_mylist_msg, listed), App.t(R.string.home_clear), () -> { App.prefs.edit().remove(Profiles.key("mylist")).apply(); rebuild(); toast(App.t(R.string.home_mylist_cleared)); })));
        long[] cacheStats = OfflineCache.stats();
        String cacheSz = android.text.format.Formatter.formatShortFileSize(this, cacheStats[1]);
        secBox.addView(StorageUsageHelper.buildSettingsCard(this, this::rebuild));
        secBox.addView(settingRow(R.drawable.ic_folder, App.t(R.string.home_clear_offline_cache), App.t(R.string.home_offline_cache_stats, (int) cacheStats[0], cacheSz), null, v ->
            confirm(App.t(R.string.home_clear_offline_cache) + "?", App.t(R.string.home_offline_cache_stats, (int) cacheStats[0], cacheSz), App.t(R.string.home_clear), () -> { OfflineCache.clearAll(); rebuild(); toast(App.t(R.string.home_offline_cache_cleared)); })));

        TextView floatVal = new TextView(this);
        boolean floatOn = FloatingDownloadService.isRunning();
        secBox.addView(settingRow(R.drawable.ic_download, "Botón Flotante de Descargas (Mod Menu)",
            "Gris en espera · se ilumina con color al detectar video o audio incluso en segundo plano",
            floatVal, v -> {
                FloatingDownloadService.toggle(this);
                v.postDelayed(this::rebuild, 250);
            }));
        floatVal.setText(floatOn ? "ON" : "OFF");
        floatVal.setTextColor(floatOn ? GREEN : MUTED);

        secBox.addView(settingRow(R.drawable.ic_sparkle, "Widgets y accesos directos",
            "Añade el panel NEXUS OS o accesos rápidos a tu pantalla de inicio",
            null, v -> NexusShortcutsHelper.showPinMenu(this)));

        section("IPTV", R.drawable.ic_live);
        if (Profiles.isKidActive()) {
            TextView kidLockVal = new TextView(this);
            secBox.addView(settingRow(R.drawable.ic_p_lock, "Modo Infantil activo",
                "Los canales para adultos (+18) están estrictamente bloqueados en este perfil.", kidLockVal,
                v -> toast("Cambia a un perfil estándar para gestionar canales +18")));
            kidLockVal.setText("🔒 Oculto");
            kidLockVal.setTextColor(AMBER);
        } else if (Iptv.adultAvailable()) {
            TextView adultValue = new TextView(this);
            secBox.addView(settingRow(R.drawable.ic_p_lock, App.t(R.string.home_adult), App.t(R.string.home_adult_help), adultValue, v -> {
                App.prefs.edit().putBoolean("adult", !Iptv.adultOn()).apply();
                Iptv.reloadExtras();
                rebuild();
            }));
            adultValue.setText(App.t(Iptv.adultOn() ? R.string.home_on : R.string.home_off));
            adultValue.setTextColor(Iptv.adultOn() ? GREEN : MUTED);
        }
        secBox.addView(settingRow(R.drawable.ic_live, "📡 Guía EPG XMLTV", "Configurar fuente XMLTV y ver programación en vivo", null,
            v -> EpgManager.showSourcePicker(this, this::rebuild)));
        secBox.addView(settingRow(R.drawable.ic_download, "⏺ Grabaciones DVR", "Ver o gestionar grabaciones guardadas en NEXUS_DVR", null,
            v -> DvrRecorder.showRecordingsDialog(this)));
        secBox.addView(settingRow(R.drawable.ic_add, App.t(R.string.home_add_playlist_title), App.t(R.string.home_add_playlist_help), null, v -> addPlaylistDialog()));
        for (String url : Iptv.mine()) {
            int n = Iptv.parse(Iptv.read(Iptv.mineFile(url)), false).size();
            String name = Iptv.playlistName(url);
            secBox.addView(settingRow(R.drawable.ic_live, name, App.t(n == 1 ? R.string.home_playlist_channels_one : R.string.home_playlist_channels_many, n), null, v ->
                confirm(App.t(R.string.home_remove_playlist_title), name, App.t(R.string.home_remove), () -> { Iptv.removePlaylist(url); rebuild(); toast(App.t(R.string.home_playlist_removed)); })));
        }
        TextView deadValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_p_close, App.t(R.string.home_hide_offline), App.t(R.string.home_hide_offline_help), deadValue, v -> {
            App.prefs.edit().putBoolean("hideDead", !Iptv.hideDead()).apply();
            rebuild();
        }));
        deadValue.setText(App.t(Iptv.hideDead() ? R.string.home_on : R.string.home_off));
        deadValue.setTextColor(Iptv.hideDead() ? GREEN : MUTED);
        secBox.addView(settingRow(R.drawable.ic_refresh, App.t(R.string.home_check_channels), Iptv.sweeping ? App.t(R.string.home_checking_progress, Iptv.sweepDone, Iptv.sweepTotal) : App.t(R.string.home_offline_now, Iptv.deadCount()), null, v -> {
            if (Iptv.sweeping) { toast(App.t(R.string.home_already_checking)); return; }
            Iptv.health.clear();
            toast(App.t(R.string.home_checking_background));
            Iptv.sweep();
        }));
        secBox.addView(settingRow(R.drawable.ic_download, App.t(R.string.home_refresh_iptv), App.t(R.string.home_refresh_iptv_help), null, v -> {
            toast(App.t(R.string.home_downloading_channels));
            App.io.execute(() -> {
                boolean ok = Iptv.refresh();
                runOnUiThread(() -> toast(App.t(ok ? R.string.home_channels_updated : R.string.home_github_offline_warp)));
            });
        }));

        section(App.t(R.string.home_player), R.drawable.ic_pb_play);
        TextView subValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_p_subs, App.t(R.string.home_subtitles), App.t(R.string.home_subtitles_help), subValue, v ->
            Subs.panel(this, false, () -> subValue.setText(Subs.sizeLabel() + " \u00B7 " + Subs.offsetLabel()), this::rebuild)));
        subValue.setText(Subs.sizeLabel() + " \u00B7 " + Subs.offsetLabel());
        subValue.setTextColor(Subs.size() == 100 && Subs.offset() == 0 && Subs.background() == 50 && Subs.colorIndex() == 0 ? MUTED : GREEN);
        TextView boostValue = new TextView(this);
        String boostHelp = LevelsRewards.isVolume300Unlocked()
            ? App.t(R.string.home_volume_boost_help) + " · 🔓 Hasta 300% desbloqueado (Nv. " + LevelsRewards.VOL_300_MIN_LEVEL + ")"
            : App.t(R.string.home_volume_boost_help) + " · 🔒 300% en Nv. " + LevelsRewards.VOL_300_MIN_LEVEL;
        secBox.addView(settingRow(R.drawable.ic_p_volume, App.t(R.string.home_volume_boost), boostHelp, boostValue, v -> audioPanel()));
        boostValue.setText(PlayerActivity.boostLabel(PlayerActivity.boostDb()));
        boostValue.setTextColor(PlayerActivity.boostDb() == 0 ? MUTED : GREEN);
        TextView voiceValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_p_voice, App.t(R.string.home_dialog_boost), App.t(R.string.home_dialog_boost_help), voiceValue, v -> audioPanel()));
        voiceValue.setText(PlayerActivity.dialogLevel() == 0 ? App.t(R.string.home_off) : String.valueOf(PlayerActivity.dialogLevel()));
        voiceValue.setTextColor(PlayerActivity.dialogLevel() == 0 ? MUTED : GREEN);
        TextView autoSub = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_p_language, App.t(R.string.home_auto_subs), App.t(R.string.home_auto_subs_help, Subs.language(Subs.preferred())), autoSub, v -> {
            App.prefs.edit().putBoolean("subAuto", !Subs.auto()).apply();
            rebuild();
        }));
        autoSub.setText(App.t(Subs.auto() ? R.string.home_on : R.string.home_off));
        autoSub.setTextColor(Subs.auto() ? GREEN : MUTED);
        TextView autoSkip = new TextView(this);
        boolean skipOn = App.prefs.getBoolean("autoSkip", true);
        secBox.addView(settingRow(R.drawable.ic_p_next, App.t(R.string.home_auto_skip), App.t(R.string.home_auto_skip_help), autoSkip, v -> {
            App.prefs.edit().putBoolean("autoSkip", !skipOn).apply();
            rebuild();
        }));
        autoSkip.setText(App.t(skipOn ? R.string.home_on : R.string.home_off));
        autoSkip.setTextColor(skipOn ? GREEN : MUTED);
        TextView simklValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_movie, "Simkl", App.t(R.string.home_simkl_help), simklValue, v -> {
            if (Simkl.signedIn()) confirm(App.t(R.string.home_simkl_disconnect_title), App.t(R.string.home_simkl_disconnect_msg), App.t(R.string.home_disconnect), () -> { Simkl.signOut(); rebuild(); });
            else simklDialog();
        }));
        simklValue.setText(App.t(Simkl.signedIn() ? R.string.home_connected : R.string.home_connect));
        simklValue.setTextColor(Simkl.signedIn() ? GREEN : ACCENT);
        TextView ppValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_tv, "PunchPlay", App.t(R.string.punchplay_help), ppValue, v -> {
            if (PunchPlay.signedIn()) confirm(App.t(R.string.punchplay_disconnect_title), App.t(R.string.punchplay_disconnect_msg), App.t(R.string.home_disconnect), () -> { PunchPlay.signOut(); rebuild(); });
            else punchPlayDialog();
        }));
        ppValue.setText(App.t(PunchPlay.signedIn() ? R.string.home_connected : R.string.home_connect));
        ppValue.setTextColor(PunchPlay.signedIn() ? GREEN : ACCENT);

        TextView trkValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_refresh, "Trackers Hub (Trakt · AniList · MAL)",
            "Sincronización bidireccional automática de series, películas, anime y manga", trkValue,
            v -> Trackers.showHubDialog(this, this::rebuild)));
        trkValue.setText(Trackers.summaryLabel());
        trkValue.setTextColor(Trackers.connectedCount() > 0 ? GREEN : ACCENT_LIGHT);

        TextView debValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_p_speed, "Debrid 4K (RD · AllDebrid · TorBox)",
            "Reproducción directa e instantánea de torrents sin buffering", debValue,
            v -> DebridManager.showSetupDialog(this, this::rebuild)));
        debValue.setText(DebridManager.activeSummary());
        debValue.setTextColor(DebridManager.hasAnyToken() ? GREEN : MUTED);

        section("Funciones Inteligentes", R.drawable.ic_sparkle);
        TextView trailerVal = new TextView(this);
        boolean autoTrailers = SmartFeatures.isAutoTrailersEnabled();
        secBox.addView(settingRow(R.drawable.ic_movie, "Auto-Tráilers sin anuncios",
            "Vista previa en ventana dentro de cada título", trailerVal, v -> {
                SmartFeatures.setAutoTrailersEnabled(!autoTrailers);
                rebuild();
            }));
        trailerVal.setText(App.t(autoTrailers ? R.string.home_on : R.string.home_off));
        trailerVal.setTextColor(autoTrailers ? GREEN : MUTED);

        TextView smartDlVal = new TextView(this);
        boolean smartDl = SmartFeatures.isSmartDownloadsEnabled();
        secBox.addView(settingRow(R.drawable.ic_download, "Smart Downloads",
            "Pre-descarga el siguiente episodio al 85%", smartDlVal, v -> {
                SmartFeatures.setSmartDownloadsEnabled(!smartDl);
                rebuild();
            }));
        smartDlVal.setText(App.t(smartDl ? R.string.home_on : R.string.home_off));
        smartDlVal.setTextColor(smartDl ? GREEN : MUTED);

        TextView wifiOnlyVal = new TextView(this);
        boolean wifiOnly = SmartFeatures.isWifiOnly();
        secBox.addView(settingRow(R.drawable.ic_shield_check, "Solo en Wi-Fi",
            "Evita consumo de datos móviles", wifiOnlyVal, v -> {
                SmartFeatures.setWifiOnly(!wifiOnly);
                rebuild();
            }));
        wifiOnlyVal.setText(App.t(wifiOnly ? R.string.home_on : R.string.home_off));
        wifiOnlyVal.setTextColor(wifiOnly ? GREEN : MUTED);

        TextView autoDelVal = new TextView(this);
        boolean autoDel = SmartFeatures.isAutoDeleteWatched();
        secBox.addView(settingRow(R.drawable.ic_delete, "Auto-borrar visto",
            "Opcional · desactivado por defecto", autoDelVal, v -> {
                SmartFeatures.setAutoDeleteWatched(!autoDel);
                rebuild();
            }));
        autoDelVal.setText(App.t(autoDel ? R.string.home_on : R.string.home_off));
        autoDelVal.setTextColor(autoDel ? GREEN : MUTED);

        TextView chromeAutoVal = new TextView(this);
        boolean chromeAuto = SmartFeatures.isChromeVideoAutoOpen();
        secBox.addView(settingRow(R.drawable.ic_language, "Chrome → NEXUS",
            "Abre videos compartidos desde Chrome", chromeAutoVal, v -> ChromeVideoActivity.showConfigDialog(this)));
        chromeAutoVal.setText(App.t(chromeAuto ? R.string.home_on : R.string.home_off));
        chromeAutoVal.setTextColor(chromeAuto ? GREEN : MUTED);

        section(App.t(R.string.dl_title), R.drawable.ic_download);
        TextView dlValue = new TextView(this);
        String speedSummary = NexusVipEntitlements.isVipUnlocked(this)
            ? App.t(R.string.dl_open_help) + " · 👑 Velocidad ilimitada (12 hilos)"
            : App.t(R.string.dl_open_help) + " · Free: máx 50 MB/s (2 hilos)";
        secBox.addView(settingRow(R.drawable.ic_download, App.t(R.string.dl_open_settings), speedSummary, dlValue, v -> {
            AnimUtil.startWithTransition(this, new Intent(this, DownloadsActivity.class));
        }));
        int dlRunning = Downloads.active();
        dlValue.setText(dlRunning > 0 ? App.t(R.string.dl_active_count, dlRunning) : String.valueOf(Downloads.list().size()));
        dlValue.setTextColor(dlRunning > 0 ? GREEN : MUTED);
        TextView connValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_p_speed, App.t(R.string.dl_connections), App.t(R.string.dl_connections_help), connValue, v -> connectionsPanel()));
        connValue.setText(String.valueOf(Downloads.connections()));
        connValue.setTextColor(TEXT);
        TextView folderValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_folder, App.t(R.string.dl_folder), App.t(R.string.dl_folder_help), folderValue, v -> folderDialog()));
        folderValue.setText(Downloads.folderPath());
        folderValue.setTextColor(TEXT);

        section("Launcher y Estabilidad (Móvil / TV)", R.drawable.ic_launcher_home, true);
        TextView gamerVal = new TextView(this);
        boolean isGamerHome = GamerModeRepository.isDefaultLauncher(this);
        secBox.addView(settingRow(R.drawable.ic_launcher_home,
            isGamerHome ? "Launcher (Activo por defecto)" : "Launcher (Inicio, Widgets y Consola)",
            "Personaliza iconos, fondos/video, widgets, bóveda oculta, enfoque y Modo Gamer PS5",
            gamerVal, v -> AnimUtil.startWithTransition(this, new Intent(this, GamerModeActivity.class))));
        gamerVal.setText(isGamerHome ? "HOME" : "ABRIR");
        gamerVal.setTextColor(isGamerHome ? GREEN : 0xFF38BDF8);

        secBox.addView(settingRow(R.drawable.ic_shield_check,
            "Optimización ADB y Batería",
            "Guía honesta sin root para evitar que Android cierre tus descargas y prioridad interna",
            null, v -> startActivity(new Intent(this, AdbHelperActivity.class))));

        section(App.t(R.string.perms_title), R.drawable.ic_p_lock);
        TextView notifVal = new TextView(this);
        boolean notifOk = hasNotifPerm();
        secBox.addView(settingRow(R.drawable.ic_info, App.t(R.string.perms_notif), App.t(R.string.perms_notif_help), notifVal,
            v -> requestMissingPermissions(true)));
        notifVal.setText(App.t(notifOk ? R.string.perms_granted : R.string.perms_pending));
        notifVal.setTextColor(notifOk ? GREEN : AMBER);
        TextView storVal = new TextView(this);
        boolean storOk = hasStoragePerm();
        secBox.addView(settingRow(R.drawable.ic_folder, "Acceso a todos los archivos",
            "Acceso especial para leer fotos, videos, APKs y descargas en todo el dispositivo", storVal,
            v -> { AppAudioEngine.playTap(v); openAllFilesPerm(); }));
        storVal.setText(App.t(storOk ? R.string.perms_granted : R.string.perms_pending));
        storVal.setTextColor(storOk ? GREEN : AMBER);

        TextView dataSaverVal = new TextView(this);
        boolean dataSaverOk = hasUnrestrictedDataPerm();
        secBox.addView(settingRow(R.drawable.ic_p_speed, "Permiso de uso de datos en Ahorro de datos",
            "Permite streaming y descargas sin cortes cuando Ahorro de datos está activado", dataSaverVal,
            v -> { AppAudioEngine.playTap(v); openSpecialPermScreen(android.provider.Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, null); }));
        dataSaverVal.setText(App.t(dataSaverOk ? R.string.perms_granted : R.string.perms_pending));
        dataSaverVal.setTextColor(dataSaverOk ? GREEN : AMBER);

        TextView unkSrcVal = new TextView(this);
        boolean unkOk = hasInstallUnknownPerm();
        secBox.addView(settingRow(R.drawable.ic_download, "Instalar aplic. desconocidas",
            "Necesario para instalar actualizaciones y APKs compartidas por Wi-Fi/BT", unkOk ? unkSrcVal : unkSrcVal,
            v -> { AppAudioEngine.playTap(v); openSpecialPermScreen(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, null); }));
        unkSrcVal.setText(App.t(unkOk ? R.string.perms_granted : R.string.perms_pending));
        unkSrcVal.setTextColor(unkOk ? GREEN : AMBER);

        TextView alarmVal = new TextView(this);
        boolean alarmOk = hasExactAlarmPerm();
        secBox.addView(settingRow(R.drawable.ic_live, "Alarmas y recordatorios",
            "Programa grabaciones DVR exactas aunque el teléfono esté en reposo", alarmVal,
            v -> { AppAudioEngine.playTap(v); openSpecialPermScreen(android.os.Build.VERSION.SDK_INT >= 31
                ? android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM
                : android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, null); }));
        alarmVal.setText(App.t(alarmOk ? R.string.perms_granted : R.string.perms_pending));
        alarmVal.setTextColor(alarmOk ? GREEN : AMBER);

        TextView nearbyVal = new TextView(this);
        boolean nearbyOk = hasNearbyPerms();
        secBox.addView(settingRow(R.drawable.ic_nearby, "Dispositivos cercanos (Wi-Fi / Bluetooth)",
            "Descubre teléfonos cercanos sin internet para envíos rápidos", nearbyVal,
            v -> requestMissingPermissions(true)));
        nearbyVal.setText(App.t(nearbyOk ? R.string.perms_granted : R.string.perms_pending));
        nearbyVal.setTextColor(nearbyOk ? GREEN : AMBER);

        TextView ovVal = new TextView(this);
        boolean ovOk = hasOverlayPerm();
        secBox.addView(settingRow(R.drawable.ic_p_cast, App.t(R.string.perms_overlay), App.t(R.string.perms_overlay_help), ovVal, v -> {
            openSpecialPermScreen(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, null);
        }));
        ovVal.setText(App.t(ovOk ? R.string.perms_granted : R.string.perms_pending));
        ovVal.setTextColor(ovOk ? GREEN : AMBER);
        secBox.addView(settingRow(R.drawable.ic_shield_check, App.t(R.string.perms_request_all), App.t(R.string.perms_request_all_help), null,
            v -> requestMissingPermissions(true)));

        section(App.t(R.string.home_sites), R.drawable.ic_language);
        secBox.addView(settingRow(R.drawable.ic_add, App.t(R.string.home_add_site), App.t(R.string.home_add_site_help), null, v -> addSiteDialog()));
        secBox.addView(settingRow(R.drawable.ic_refresh, App.t(R.string.sources_refresh), App.t(R.string.sources_refresh_help), null, v -> {
            toast(App.t(R.string.sources_checking));
            App.io.execute(() -> {
                boolean changed = Sources.refresh(null);
                runOnUiThread(() -> { toast(App.t(changed ? R.string.sources_updated : R.string.sources_current)); if (changed) build(); });
            });
        }));

        section(App.t(R.string.support_section_title), R.drawable.ic_wallet, true);
        TextView vipSettingVal = new TextView(this);
        boolean vipActive = NexusVipEntitlements.isVipUnlocked(this);
        boolean nexusSignedIn = NhostVipManager.hasSession(this);
        secBox.addView(settingRow(R.drawable.ic_sparkle,
            "👑 Cuenta Nexus OS y Plan VIP (10 USDT BEP-20/mes)",
            nexusSignedIn
                ? "Cuenta Nexus OS activa · 12 hilos, velocidad ilimitada, 4K+, Patrón/Huella y Temas VIP"
                : "Inicia sesión en Nexus OS · 12 hilos, velocidad ilimitada, 4K+, Patrón/Huella y Temas VIP",
            vipSettingVal,
            v -> AnimUtil.startWithTransition(this, NexusComposeActivity.open(this, NexusComposeActivity.TAB_VIP))));
        vipSettingVal.setText(vipActive ? "VIP ACTIVO" : (nexusSignedIn ? "OBTENER VIP" : "INICIAR SESIÓN"));
        vipSettingVal.setTextColor(vipActive ? GREEN : AMBER);
        secBox.addView(settingRow(R.drawable.ic_nearby, App.t(R.string.nearby_share_title), App.t(R.string.nearby_share_help), null,
            v -> startActivity(new Intent(this, NearbyShareActivity.class))));
        secBox.addView(settingRow(R.drawable.ic_wallet, App.t(R.string.donate_usdt_title), App.t(R.string.donate_usdt_help), null, v -> showDonateUsdtDialog()));
        secBox.addView(settingRow(R.drawable.ic_share, App.t(R.string.share_app_title), App.t(R.string.share_app_help), null, v -> shareAppApk()));
        secBox.addView(settingRow(R.drawable.ic_bug, App.t(R.string.bug_whatsapp_title), App.t(R.string.bug_whatsapp_help), null, v -> reportBugWhatsAppDialog()));

        section(App.t(R.string.home_about), R.drawable.ic_info, true);
        TextView verValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_sparkle, App.t(R.string.home_about_version_title), App.t(R.string.home_about_version_help), verValue, v ->
            toast("NEXUS OS " + App.t(R.string.home_about_version_badge))));
        verValue.setText(App.t(R.string.home_about_version_badge));
        verValue.setTextColor(GREEN);

        TextView creatorValue = new TextView(this);
        secBox.addView(settingRow(R.drawable.ic_movie, App.t(R.string.home_about_creator_title), App.t(R.string.home_about_creator_help), creatorValue, v ->
            toast("Inoel Nexus 💙")));
        creatorValue.setText("Inoel Nexus");
        creatorValue.setTextColor(ACCENT_LIGHT);

        TextView ytBtn = new TextView(this);
        ytBtn.setText(App.t(R.string.home_about_yt_btn));
        ytBtn.setTextColor(0xFFFFFFFF);
        ytBtn.setTextSize(12);
        ytBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        ytBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        ytBtn.setBackground(rounded(0xFFE11D48, dp(16)));
        View ytRow = settingRow(R.drawable.ic_pb_play, App.t(R.string.home_about_yt_title), App.t(R.string.home_about_yt_help), null, v ->
            openLink(YT_CHANNEL));
        // Attach the bright red comic YouTube subscribe pill inside the row
        LinearLayout ytInner = (LinearLayout) ((LinearLayout) ytRow).getChildAt(1);
        LinearLayout.LayoutParams ytLp = new LinearLayout.LayoutParams(-2, -2);
        ytLp.leftMargin = dp(10);
        ytInner.addView(ytBtn, ytLp);
        secBox.addView(ytRow);

        secBox.addView(settingRow(R.drawable.ic_sparkle, App.t(R.string.why_nexus_title), App.t(R.string.why_nexus_help), null,
            v -> showWhyNexusDialog()));

        secBox.addView(settingRow(R.drawable.ic_p_lock, App.t(R.string.home_legal_title), App.t(R.string.home_legal_help), null, v ->
            new AlertDialog.Builder(this)
                .setTitle(App.t(R.string.home_legal_title))
                .setMessage(App.t(R.string.home_legal_body))
                .setPositiveButton(android.R.string.ok, null)
                .show()));

        secOpen = true;
        updateChips();
    }

    void showWhyNexusDialog() {
        if (isFinishing() || isDestroyed()) return;
        ScrollView sv = new ScrollView(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(14));
        card.setBackground(roundedCard(0xFF0B1120, 0x6638BDF8, dp(18)));

        TextView badge = text(App.t(R.string.why_nexus_badge), sp(11, 10), 0xFF7DD3FC, true);
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        badge.setBackground(roundedCard(0x2838BDF8, 0x6638BDF8, dp(20)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.bottomMargin = dp(8);
        card.addView(badge, blp);

        TextView ttl = text(App.t(R.string.why_nexus_title), sp(20, 18), TEXT, true);
        ttl.setPadding(0, 0, 0, dp(6));
        card.addView(ttl);

        TextView lead = text(
            "Nexus OS reúne en una sola aplicación todo tu entretenimiento multimedia: sin anuncios, con descargas rápidas y optimizado incluso para conexiones lentas.",
            sp(13, 12), MUTED, false);
        lead.setPadding(0, 0, 0, dp(12));
        card.addView(lead);

        String[][] vsRows = {
            {"🔥 Anime y Manga en un solo lugar",
                "Catálogo completo de anime y lectura rápida de manga con caché offline para leer sin conexión."},
            {"🎬 Películas y Series en múltiples servidores",
                "Múltiples fuentes y P2P Torrents integrados: puedes reproducir mientras descarga o guardarlo offline."},
            {"⚡ IPTV, Deportes y Modo Ahorro 50-100 KB/s",
                "Canales de TV en vivo internacionales, deportes, modo offline y optimización automática para redes lentas."},
            {"🚀 Perfiles con foto URL y Envío Local",
                "Perfiles personalizables con foto por enlace URL, niveles, barra deslizable multi-función y envío cercano por Wi-Fi/Bluetooth."}
        };
        for (String[] row : vsRows) {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(12), dp(10), dp(12), dp(10));
            box.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = dp(8);
            box.addView(text(row[0], sp(13.5f, 12.5f), ACCENT_LIGHT, true));
            TextView desc = text(row[1], sp(12.5f, 11.5f), TEXT, false);
            desc.setPadding(0, dp(3), 0, 0);
            box.addView(desc);
            card.addView(box, rlp);
        }

        LinearLayout coming = new LinearLayout(this);
        coming.setOrientation(LinearLayout.VERTICAL);
        coming.setPadding(dp(12), dp(10), dp(12), dp(10));
        coming.setBackground(roundedCard(0x2034D399, 0x5534D399, dp(12)));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(12);
        coming.addView(text("✨ ¡Y vendrá mucho más!", sp(13.5f, 12.5f), GREEN, true));
        coming.addView(text(
            "Seguiremos añadiendo nuevos proveedores, mejoras de velocidad, más funciones al subir de nivel y parches rápidos. Si ves cualquier error o falla, repórtalo abajo para corregirlo de inmediato.",
            sp(12.5f, 11.5f), TEXT, false));
        card.addView(coming, clp);

        final AlertDialog dlg = new AlertDialog.Builder(this).setView(sv).create();

        TextView bugBtn = text(App.t(R.string.why_nexus_report_btn), sp(13.5f, 12.5f), 0xFFFFFFFF, true);
        bugBtn.setGravity(Gravity.CENTER);
        bugBtn.setPadding(dp(14), dp(11), dp(14), dp(11));
        bugBtn.setBackground(rounded(0xFFDC2626, dp(12)));
        focusable(bugBtn, dp(12));
        bugBtn.setOnClickListener(v -> {
            dlg.dismiss();
            reportBugWhatsAppDialog();
        });
        card.addView(bugBtn);

        TextView closeBtn = text(App.t(R.string.home_close), sp(13, 12), MUTED, true);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setPadding(dp(12), dp(12), dp(12), dp(4));
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        card.addView(closeBtn);

        sv.addView(card);
        dlg.show();
        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
    }

    void showDonateUsdtDialog() {
        if (isFinishing() || isDestroyed()) return;
        ScrollView sv = new ScrollView(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(14));
        card.setBackground(roundedCard(0xFF0B1120, 0x44FBBF24, dp(18)));

        ImageView hero = new ImageView(this);
        hero.setImageResource(R.drawable.img_donate_hero);
        hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.setClipToOutline(true);
        hero.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
            }
        });
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, u(180, 148));
        hlp.bottomMargin = dp(12);
        card.addView(hero, hlp);

        TextView badge = text(App.t(R.string.donate_hero_badge), sp(11.5f, 10.5f), 0xFFFDE68A, true);
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        badge.setBackground(roundedCard(0x28FBBF24, 0x66FBBF24, dp(20)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.bottomMargin = dp(8);
        card.addView(badge, blp);

        TextView ttl = text(App.t(R.string.donate_usdt_title), sp(19, 17), TEXT, true);
        ttl.setPadding(0, 0, 0, dp(6));
        card.addView(ttl);

        TextView msg = text(App.t(R.string.donate_usdt_dialog_msg), sp(13.5f, 12.5f), MUTED, false);
        msg.setPadding(0, 0, 0, dp(10));
        card.addView(msg);

        TextView addr = text(USDT_BEP20_ADDR, sp(13, 11.5f), ACCENT_LIGHT, true);
        addr.setTypeface(Typeface.MONOSPACE);
        addr.setTextIsSelectable(true);
        addr.setPadding(dp(12), dp(10), dp(12), dp(10));
        addr.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.bottomMargin = dp(12);
        card.addView(addr, alp);

        final AlertDialog dlg = new AlertDialog.Builder(this).setView(sv).create();
        dlg.setOnDismissListener(d -> {
            try { addr.clearFocus(); } catch (Throwable ignored) { }
            dismissFloatingActionMode();
        });
        LinearLayout row = new LinearLayout(this);
        TextView copyBtn = text("📋 " + App.t(R.string.donate_usdt_copy), sp(13.5f, 12.5f), 0xFF042F2E, true);
        copyBtn.setGravity(Gravity.CENTER);
        copyBtn.setPadding(dp(12), dp(11), dp(12), dp(11));
        copyBtn.setBackground(rounded(GREEN, dp(12)));
        focusable(copyBtn, dp(12));
        copyBtn.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("USDT BEP20", USDT_BEP20_ADDR));
            toast(App.t(R.string.donate_usdt_copied));
        });

        TextView walletBtn = text("💎 " + App.t(R.string.donate_usdt_wallet), sp(13.5f, 12.5f), 0xFFFFFFFF, true);
        walletBtn.setGravity(Gravity.CENTER);
        walletBtn.setPadding(dp(12), dp(11), dp(12), dp(11));
        walletBtn.setBackground(rounded(ACCENT, dp(12)));
        focusable(walletBtn, dp(12));
        walletBtn.setOnClickListener(v -> {
            String trustUrl = "https://link.trustwallet.com/send?asset=c20000714_t0x55d398326f99059fF775485246999027B3197955&address=" + USDT_BEP20_ADDR;
            String eip681 = "ethereum:0x55d398326f99059fF775485246999027B3197955@56/transfer?address=" + USDT_BEP20_ADDR;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(eip681)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                openLink(trustUrl);
            }
        });
        row.addView(copyBtn, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, -2, 1);
        wlp.leftMargin = dp(8);
        row.addView(walletBtn, wlp);
        card.addView(row);

        TextView closeBtn = text(App.t(R.string.home_close), sp(13, 12), MUTED, true);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setPadding(dp(12), dp(12), dp(12), dp(4));
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        card.addView(closeBtn);

        sv.addView(card);
        dlg.show();
        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
    }

    void shareAppApk() {
        new AlertDialog.Builder(this)
            .setTitle(R.string.share_app_title)
            .setItems(new String[]{
                "📡 " + App.t(R.string.nearby_share_title) + " (Wi-Fi / Bluetooth)",
                "📤 Compartir APK por WhatsApp / Otras apps"
            }, (d, which) -> {
                if (which == 0) {
                    startActivity(new Intent(this, NearbyShareActivity.class));
                    return;
                }
                LevelsRewards.recordStat("shared", 1);
                Profiles.awardXp(30, false);
                String shareMsg = App.t(R.string.share_app_text);
                try {
                    Uri uri = ApkProvider.apkUri();
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("application/vnd.android.package-archive");
                    i.putExtra(Intent.EXTRA_STREAM, uri);
                    i.putExtra(Intent.EXTRA_TEXT, shareMsg);
                    i.putExtra(Intent.EXTRA_SUBJECT, "Nexus OS");
                    i.setClipData(android.content.ClipData.newRawUri("Nexus_OS.apk", uri));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, App.t(R.string.share_app_title)));
                } catch (Exception e) {
                    try {
                        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareMsg), App.t(R.string.share_app_title)));
                    } catch (Exception ignored) {
                        toast(App.t(R.string.home_no_share_app));
                    }
                }
            })
            .show();
    }

    void reportBugWhatsAppDialog() {
        EditText input = WebActivity.field(this, App.t(R.string.bug_whatsapp_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(3);
        input.setSingleLine(false);
        new AlertDialog.Builder(this)
            .setTitle(R.string.bug_whatsapp_title)
            .setView(WebActivity.box(this, input))
            .setPositiveButton(R.string.bug_whatsapp_send, (d, w) -> {
                String details = input.getText().toString().trim();
                StringBuilder msg = new StringBuilder();
                msg.append("Reporte NEXUS OS ").append(App.t(R.string.home_about_version_badge)).append("\n");
                msg.append("Dispositivo: ").append(android.os.Build.MANUFACTURER).append(" ").append(android.os.Build.MODEL)
                    .append(" (Android ").append(android.os.Build.VERSION.RELEASE).append(")\n");
                msg.append("WARP: ").append(Warp.state).append(" | Red lenta: ").append(App.slowNet()).append("\n\n");
                msg.append(details.isEmpty() ? "Error reportado desde la aplicación." : details);
                String encoded = Uri.encode(msg.toString());
                String waApi = "https://api.whatsapp.com/send?phone=" + SUPPORT_WHATSAPP + "&text=" + encoded;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(waApi)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + SUPPORT_WHATSAPP + "?text=" + encoded)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ex) {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Reporte", msg.toString()));
                        toast(App.t(R.string.home_copied));
                    }
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    void maybeShowSupportPrompt() {
        if (isFinishing() || isDestroyed()) return;
        int launches = App.prefs.getInt("support_prompt_launches", 0) + 1;
        long lastShown = App.prefs.getLong("support_prompt_ts", 0L);
        long now = System.currentTimeMillis();
        App.prefs.edit().putInt("support_prompt_launches", launches).apply();
        boolean due = (launches == 2 && lastShown == 0L) || (now - lastShown >= 24L * 3600 * 1000 && launches % 3 == 0);
        if (!due) return;
        showSupportInviteDialog();
    }

    void showSupportInviteDialog() {
        if (isFinishing() || isDestroyed()) return;
        App.prefs.edit().putLong("support_prompt_ts", System.currentTimeMillis()).apply();

        ScrollView sv = new ScrollView(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(14));
        card.setBackground(roundedCard(0xFF0B1120, 0x5538BDF8, dp(18)));

        ImageView hero = new ImageView(this);
        hero.setImageResource(R.drawable.img_subscribe_hero);
        hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.setClipToOutline(true);
        hero.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
            }
        });
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, u(190, 156));
        hlp.bottomMargin = dp(12);
        card.addView(hero, hlp);

        TextView badge = text(App.t(R.string.support_hero_badge), sp(11.5f, 10.5f), 0xFFFCA5A5, true);
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        badge.setBackground(roundedCard(0x28E11D48, 0x66E11D48, dp(20)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.bottomMargin = dp(8);
        card.addView(badge, blp);

        TextView ttl = text(App.t(R.string.support_prompt_title), sp(19, 17), TEXT, true);
        ttl.setPadding(0, 0, 0, dp(6));
        card.addView(ttl);

        TextView msg = text(App.t(R.string.support_prompt_msg), sp(13.5f, 12.5f), MUTED, false);
        msg.setPadding(0, 0, 0, dp(10));
        card.addView(msg);

        TextView perks = text(App.t(R.string.support_perks_line), sp(12.5f, 11.5f), TEXT, false);
        perks.setPadding(dp(12), dp(10), dp(12), dp(10));
        perks.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.bottomMargin = dp(12);
        card.addView(perks, plp);

        final AlertDialog dlg = new AlertDialog.Builder(this).setView(sv).create();

        TextView ytBtn = text("▶  " + App.t(R.string.home_about_yt_btn), sp(14.5f, 13.5f), 0xFFFFFFFF, true);
        ytBtn.setGravity(Gravity.CENTER);
        ytBtn.setPadding(dp(14), dp(12), dp(14), dp(12));
        ytBtn.setBackground(rounded(0xFFE11D48, dp(12)));
        focusable(ytBtn, dp(12));
        ytBtn.setOnClickListener(v -> {
            dlg.dismiss();
            openLink(YT_CHANNEL);
        });
        LinearLayout.LayoutParams ylp = new LinearLayout.LayoutParams(-1, -2);
        ylp.bottomMargin = dp(8);
        card.addView(ytBtn, ylp);

        TextView donBtn = text("💎  " + App.t(R.string.donate_usdt_title), sp(13.5f, 12.5f), 0xFF042F2E, true);
        donBtn.setGravity(Gravity.CENTER);
        donBtn.setPadding(dp(14), dp(11), dp(14), dp(11));
        donBtn.setBackground(rounded(GREEN, dp(12)));
        focusable(donBtn, dp(12));
        donBtn.setOnClickListener(v -> {
            dlg.dismiss();
            showDonateUsdtDialog();
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.bottomMargin = dp(6);
        card.addView(donBtn, dlp);

        TextView closeBtn = text(App.t(R.string.home_close), sp(13, 12), MUTED, true);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setPadding(dp(12), dp(10), dp(12), dp(2));
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        card.addView(closeBtn);

        sv.addView(card);
        dlg.show();
        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
    }

    /** Settings, Downloads: how many connections a download uses (1-24). */
    void connectionsPanel() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        List<Runnable> refresh = new ArrayList<>();
        Runnable after = () -> { for (Runnable r : refresh) r.run(); };
        Subs.row(this, body, refresh, App.t(R.string.dl_connections), () -> String.valueOf(Downloads.connections()),
            by -> App.prefs.edit().putInt("dlConns", Math.max(1, Math.min(Downloads.MAX_CONNS, Downloads.connections() + by))).apply(), after);
        Subs.show(this, App.t(R.string.dl_connections_title), body, App.t(R.string.dl_connections_help), () -> { App.prefs.edit().remove("dlConns").apply(); after.run(); }, this::rebuild);
    }

    /** Settings, Downloads: the folder (under Download, Movies or Documents): a preset, or one of your own. */
    void folderDialog() {
        Subs.pickFolder(this, this::rebuild);
    }

    /** Settings: Volume boost and Dialog boost, 0-20 each; every video starts with them. */
    void audioPanel() {
        PlayerActivity.audioPanel(this, PlayerActivity::boostDb, v -> App.prefs.edit().putInt("boost", v).apply(),
            PlayerActivity::dialogLevel, v -> App.prefs.edit().putInt("dialogLevel", v).apply(), this::rebuild);
    }

    /** Whose movies and series lead Home: All countries worldwide by default, auto-detected, or a picked country. */
    void regionDialog() {
        List<String> codes = new ArrayList<>(), names = new ArrayList<>();
        for (String row : Catalog.LOCAL) codes.add(row.substring(0, 2));
        codes.sort(java.util.Comparator.comparing(c -> new java.util.Locale("", c).getDisplayCountry()));
        codes.add(0, "-");
        codes.add(1, "auto");
        for (String c : codes) {
            names.add(c.equals("-") ? App.t(R.string.home_region_all)
                : c.equals("auto") ? App.t(R.string.warp_dns_auto)
                : new java.util.Locale("", c).getDisplayCountry());
        }
        new AlertDialog.Builder(this).setTitle(App.t(R.string.home_region)).setItems(names.toArray(new String[0]), (d, i) -> {
            App.prefs.edit().putString("region", codes.get(i)).apply();
            localDown = false;
            genres.clear();
            build();
        }).show();
    }

    /** Shows a code to enter at simkl.com/pin (where you can also make the free account) and waits for it. */
    void simklDialog() {
        TextView steps = text(App.t(R.string.home_getting_code), sp(17, 15), TEXT, false), code = text("", sp(40, 32), TEXT, true);
        code.setLetterSpacing(0.15f);
        code.setPadding(0, dp(14), 0, dp(6));
        AlertDialog d = new AlertDialog.Builder(this).setTitle(App.t(R.string.home_connect_simkl)).setView(WebActivity.box(this, steps, code)).setNegativeButton(android.R.string.cancel, null).create();
        boolean[] open = {true};
        d.setOnDismissListener(x -> open[0] = false);
        d.show();
        App.io.execute(() -> {
            Simkl.Code c = Simkl.newCode();
            runOnUiThread(() -> {
                if (!open[0]) return;
                if (c == null) { steps.setText(App.t(R.string.home_simkl_offline)); return; }
                steps.setText(App.t(R.string.home_simkl_steps, c.page.replaceFirst("^https?://", "")));
                code.setText(c.user);
                waitForSimkl(c, c.interval, d, open, steps);
            });
        });
    }

    void waitForSimkl(Simkl.Code c, int every, AlertDialog d, boolean[] open, TextView steps) {
        App.main.postDelayed(() -> {
            if (!open[0]) return;
            App.io.execute(() -> {
                String r = Simkl.check(c);
                runOnUiThread(() -> {
                    if (!open[0]) return;
                    switch (r) {
                        case "ok": d.dismiss(); toast(App.t(R.string.home_simkl_connected)); rebuild(); break;
                        case "expired": steps.setText(App.t(R.string.home_simkl_expired)); break;
                        case "error": steps.setText(App.t(R.string.home_simkl_refused)); break;
                        default: waitForSimkl(c, r.equals("slow") ? every + 5 : every, d, open, steps);
                    }
                });
            });
        }, every * 1000L);
    }

    /** Shows a code to enter at punchplay.tv/link (where you can also make the free account) and waits for it, as for Simkl. */
    void punchPlayDialog() {
        TextView steps = text(App.t(R.string.home_getting_code), sp(17, 15), TEXT, false), code = text("", sp(40, 32), TEXT, true);
        code.setLetterSpacing(0.15f);
        code.setPadding(0, dp(14), 0, dp(6));
        AlertDialog d = new AlertDialog.Builder(this).setTitle(App.t(R.string.punchplay_connect)).setView(WebActivity.box(this, steps, code)).setNegativeButton(android.R.string.cancel, null).create();
        boolean[] open = {true};
        d.setOnDismissListener(x -> open[0] = false);
        d.show();
        App.io.execute(() -> {
            PunchPlay.Code c = PunchPlay.newCode();
            runOnUiThread(() -> {
                if (!open[0]) return;
                if (c == null) { steps.setText(App.t(R.string.punchplay_offline)); return; }
                steps.setText(App.t(R.string.home_simkl_steps, c.page.replaceFirst("^https?://", "")));
                code.setText(c.user);
                Runnable[] poll = new Runnable[1];
                poll[0] = () -> App.io.execute(() -> {
                    String r = PunchPlay.check(c);
                    runOnUiThread(() -> {
                        if (!open[0]) return;
                        switch (r) {
                            case "ok": d.dismiss(); toast(App.t(R.string.punchplay_connected)); rebuild(); break;
                            case "expired": steps.setText(App.t(R.string.punchplay_expired)); break;
                            case "error": steps.setText(App.t(R.string.punchplay_refused)); break;
                            default: App.main.postDelayed(poll[0], c.interval * 1000L);
                        }
                    });
                });
                App.main.postDelayed(poll[0], c.interval * 1000L);
            });
        });
    }

    /** The WARP log in a scrolling box, with Share and Copy. */
    void warpLog() {
        String log = Warp.logText();
        TextView body = text(log, sp(13, 12), TEXT, false);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        body.setPadding(dp(20), dp(8), dp(20), dp(8));
        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        sc.addView(body);
        new AlertDialog.Builder(this).setTitle(App.t(R.string.home_warp_log)).setView(sc)
            .setPositiveButton(App.t(R.string.home_share), (d, w) -> {
                try {
                    startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, log), App.t(R.string.home_share_warp_log)));
                } catch (android.content.ActivityNotFoundException e) {
                    toast(App.t(R.string.home_no_share_app));
                }
            })
            .setNeutralButton(android.R.string.copy, (d, w) -> {
                ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("WARP log", log));
                toast(App.t(R.string.home_copied));
            })
            .setNegativeButton(App.t(R.string.home_close), null).show();
    }

    TextView warpValue, adValue;

    /** A full-width settings row: title and a line of help on the left, current state on the right. */
    static final java.util.Set<String> openSections = new java.util.HashSet<>();
    static String focusSection;
    boolean secOpen = true;   // whether the rows being added now are shown

    /** A Settings group: one line that opens and closes its rows, so the tab starts as a short list. */
    void section(String title, int icon) {
        section(title, icon, false);
    }

    /** `fixed`: always open, its heading is a label and not a switch (Donate, About). */
    void section(String title, int icon, boolean fixed) {
        secOpen = fixed || openSections.contains(title);
        secBox = new LinearLayout(this);   // one card per group: its heading, then its rows with a hairline between them
        secBox.setOrientation(LinearLayout.VERTICAL);
        secBox.setBackground(roundedCard(CARD, BORDER, dp(16)));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
        bl.bottomMargin = dp(7);
        col.addView(secBox, bl);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(u(16, 14), u(9, 9), u(18, 16), u(9, 9));
        ImageView ic = new ImageView(this);
        ic.setImageResource(icon);
        ic.setColorFilter(secOpen ? ACCENT_LIGHT : MUTED);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(22), dp(22));
        il.rightMargin = dp(14);
        row.addView(ic, il);
        row.addView(text(title, sp(15, 14), TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        secBox.addView(row);
        if (fixed) return;
        row.addView(text(secOpen ? "\u2304" : "\u203A", sp(22, 21), secOpen ? ACCENT_LIGHT : MUTED, true));
        row.setBackground(rounded(0, dp(14)));
        focusable(row, dp(14));
        row.setOnClickListener(v -> {
            if (!openSections.remove(title)) openSections.add(title);
            focusSection = title;
            skipFocus = true;   // focus stays on this line, not back at the top
            build();
            skipFocus = false;
        });
        if (firstCard == null) firstCard = row;
        if (App.tv && title.equals(focusSection)) { focusSection = null; row.post(row::requestFocus); }
    }

    LinearLayout secBox;
    int rowIcon;   // the next setting row stands alone in its own card, with this icon

    /** A group of one: the setting itself is the card, nothing to open. */
    void single(int icon) {
        secOpen = true;
        rowIcon = icon;
        secBox = new LinearLayout(this);
        secBox.setOrientation(LinearLayout.VERTICAL);
        secBox.setBackground(roundedCard(CARD, BORDER, dp(16)));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
        bl.bottomMargin = dp(7);
        col.addView(secBox, bl);
    }

    /** A link: always the device's own browser, never the app's. A device with none (most TVs) shows the address to open elsewhere. */
    void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (android.content.ActivityNotFoundException e) {
            new AlertDialog.Builder(this).setMessage(url.replaceFirst("^https://", "")).setPositiveButton(android.R.string.ok, null).show();
        }
    }

    View settingRow(int icon, String title, String help, TextView value, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean alone = rowIcon != 0;   // a card of its own: the icon it was given with single()
        row.setPadding(u(16, 14), u(alone ? 8 : 5, alone ? 8 : 5), u(18, 14), u(alone ? 8 : 5, alone ? 8 : 5));
        ImageView ic = new ImageView(this);   // every row: its icon, then the text (the text lines up under the section's own heading)
        ic.setImageResource(alone ? rowIcon : icon);
        ic.setColorFilter(MUTED);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(22), dp(22));
        il.rightMargin = dp(14);
        row.addView(ic, il);
        rowIcon = 0;
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(text(title, sp(14, 14), TEXT, true));
        TextView h = text(help, sp(11, 11), MUTED, false);
        h.setPadding(0, dp(1), 0, 0);
        h.setMaxLines(2);   // compact: a long help is cut after two lines
        h.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(h);
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        if (value != null) {
            value.setTextSize(sp(14, 13));
            value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            value.setPadding(dp(12), 0, 0, 0);
            row.addView(value);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        row.setLayoutParams(lp);
        row.setBackground(rounded(0, dp(12)));
        focusable(row, dp(12));
        row.setOnClickListener(click);
        if (firstCard == null && secOpen) firstCard = row;
        // the row under a hairline that lines up with the text
        LinearLayout both = new LinearLayout(this);
        both.setOrientation(LinearLayout.VERTICAL);
        View line = new View(this);
        line.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, 1);
        dl.setMargins(u(52, 50), 0, u(18, 14), 0);
        if (!alone) both.addView(line, dl);
        both.addView(row);
        both.setVisibility(secOpen ? View.VISIBLE : View.GONE);
        return both;
    }

    /** A poster with its name and year under it. The picture is the part that takes focus and clicks. */
    View posterCard(Catalog.Title t, int w) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipChildren(false);
        card.setLayoutParams(cardParams(w, 0));
        FrameLayout art = new FrameLayout(this);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(img, new FrameLayout.LayoutParams(-1, -1));
        TextView letter = text(t.name.isEmpty() ? "?" : t.name.substring(0, 1).toUpperCase(), sp(40, 30), 0x55FFFFFF, true);
        letter.setGravity(Gravity.CENTER);
        art.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        if (!t.poster.isEmpty()) loadImage(img, t.poster, letter, dp(w));
        if (kindBadges()) {
            TextView kind = text(App.t(t.dorama ? R.string.home_kind_dorama : t.anime ? R.string.home_tab_anime : t.series() ? R.string.home_kind_series : R.string.home_kind_movie), sp(11, 10), Color.WHITE, true);
            kind.setPadding(u(8, 6), u(3, 2), u(8, 6), u(3, 2));
            kind.setBackground(rounded(0xCC070B14, dp(6)));
            FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            kp.setMargins(u(7, 5), u(7, 5), 0, 0);
            art.addView(kind, kp);
        }
        if (Catalog.isMine(t.id)) {
            TextView favMark = text("♥", sp(11, 10), Color.WHITE, true);
            favMark.setPadding(u(6, 5), u(2, 1), u(6, 5), u(2, 1));
            favMark.setBackground(rounded(0xCCF43F5E, dp(8)));
            FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            fp.setMargins(0, u(6, 4), u(6, 4), 0);
            art.addView(favMark, fp);
        }
        art.setBackground(rounded(colorFor(t.name), dp(10)));
        art.setClipToOutline(true);
        art.setContentDescription(t.name);
        art.setTag("t" + t.id);
        focusable(art, dp(10));
        art.setOnClickListener(v -> openTitle(t));
        art.setOnLongClickListener(v -> {
            toast(App.t(Catalog.toggleMine(t) ? R.string.home_added_mylist : R.string.home_removed_mylist));
            if (tab == 0 && tabs()) build();
            return true;
        });
        card.addView(art, new LinearLayout.LayoutParams(-1, dp(w * 3 / 2)));
        TextView name = text(t.name, 12, TEXT, false);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(2), u(8, 6), dp(2), 0);
        card.addView(name);
        // always there, also empty, so every card in a row is the same height
        card.addView(text((t.year.isEmpty() ? "" : t.year) + (t.rating.isEmpty() ? "" : (t.year.isEmpty() ? "" : "    ") + "\u2605 " + t.rating), sp(11, 10), MUTED, false));
        ((TextView) card.getChildAt(2)).setPadding(dp(2), dp(1), dp(2), 0);
        if (firstCard == null) firstCard = art;
        return card;
    }

    /** Refreshes the WARP and ad block state shown on the Home chips and in Settings (whichever is on screen). */
    void updateChips() {
        // Icon and text share one colour: green = working, amber = starting, red = failed, grey = off
        String label, word;   // the chip's "WARP on" and Settings' "On"
        int color, icon = R.drawable.ic_shield;
        switch (Warp.state) {
            case ON: label = App.t(R.string.home_warp_on); word = App.t(R.string.home_on); color = GREEN; icon = R.drawable.ic_shield_check; break;
            case CONNECTING: label = App.t(R.string.home_warp_connecting); word = App.t(R.string.home_connecting); color = AMBER; break;
            case FAILED: label = App.t(R.string.home_warp_failed); word = App.t(R.string.home_failed_retry); color = ACCENT; break;
            default: label = App.t(R.string.home_warp_off); word = App.t(R.string.home_off); color = MUTED;
        }
        boolean ads = AdBlock.enabled();
        if (warpChip != null) {
            warpChip.setText("");   // the icon's colour says it; words would push the bar's other buttons off the screen
            warpChip.setTooltipText(label);
            warpChip.setContentDescription(label);
            iconize(warpChip, icon, color);
            warpChip.setCompoundDrawablePadding(0);
            if (App.tv) warpChip.setPadding(dp(12), dp(10), dp(12), dp(10));
        }
        if (multiWarpItem != null) {
            String mLabel = Warp.state == Warp.State.ON ? "WARP ON"
                : Warp.state == Warp.State.CONNECTING ? "WARP..."
                : Warp.isEnabled() ? "WARP RE" : "WARP OFF";
            multiWarpItem.setText(mLabel);
            multiWarpItem.setContentDescription(label);
            android.graphics.drawable.Drawable md = getDrawable(icon).mutate();
            int icSz = dp(18);
            md.setBounds(0, 0, icSz, icSz);
            md.setTint(color);
            multiWarpItem.setCompoundDrawablesRelative(null, md, null, null);
        }
        if (warpValue != null) { warpValue.setText(word); warpValue.setTextColor(color); }
        if (adValue != null) { adValue.setText(App.t(ads ? R.string.home_on : R.string.home_off)); adValue.setTextColor(ads ? GREEN : MUTED); }
    }

    /** Puts a tinted icon in front of a chip's text and colours the text to match. */
    void iconize(TextView t, int res, int color) {
        android.graphics.drawable.Drawable d = getDrawable(res).mutate();
        int size = u(20, 17);
        d.setBounds(0, 0, size, size);
        d.setTint(color);
        t.setCompoundDrawablesRelative(d, null, null, null);
        t.setCompoundDrawablePadding(u(10, 7));
        t.setTextColor(color);
    }

    /** A round icon-only button (with a spoken label for screen readers). */
    ImageView iconButton(int res, String label, View.OnClickListener click) {
        ImageView b = new ImageView(this);
        b.setImageResource(res);
        b.setColorFilter(MUTED);
        b.setContentDescription(label);
        int pad = u(10, 8);
        b.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(u(44, 36), u(44, 36));
        lp.topMargin = u(14, 6);
        b.setLayoutParams(lp);
        focusable(b, dp(22));
        b.setOnClickListener(click);
        return b;
    }

    TextView chip(View.OnClickListener click) {
        TextView t = text("", sp(15, 13), TEXT, true);
        t.setPadding(u(16, 12), u(9, 6), u(16, 12), u(9, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, dp(4), u(10, 6), dp(4));
        t.setLayoutParams(lp);
        focusable(t, dp(22));
        t.setOnClickListener(click);
        return t;
    }

    TextView heading(String s) {
        return heading(s, "");
    }

    /** A row's name, with what narrows it ("Movies  New", "TV  India") quieter beside it. */
    TextView heading(String s, String sub) {
        TextView t = text(s, sp(18, 16), TEXT, true);
        if (!sub.isEmpty()) {
            android.text.SpannableString both = new android.text.SpannableString(s + "   " + sub);
            both.setSpan(new android.text.style.ForegroundColorSpan(MUTED), s.length(), both.length(), 0);
            both.setSpan(new android.text.style.RelativeSizeSpan(0.82f), s.length(), both.length(), 0);
            t.setText(both);
        }
        t.setPadding(0, u(12, 10), 0, u(2, 4));   // a gap before the cards, also on a phone (tile grids have none of their own)
        return t;
    }

    LinearLayout row() {
        return row(col);
    }

    LinearLayout row(LinearLayout parent) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        hs.setClipChildren(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(-slack, 0, -slack, 0);
        hs.setLayoutParams(lp);
        hs.setPadding(slack, u(8, 3), slack, u(8, 3));
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        hs.addView(row);
        parent.addView(hs);
        return row;
    }

    /** Site cards in whole rows across the screen (4 on a TV, 2 on a phone) inside `into`. */
    class Grid {
        final LinearLayout into;
        final int cols, gap = dp(gapDp), cell;   // cell = card width in dp
        LinearLayout row;
        int inRow;

        /** Site cards: 4 across on a TV, 2 on a phone. */
        Grid(LinearLayout into) {
            this(into, App.tv ? 5 : 2);
            cardW = cell;
        }

        Grid(LinearLayout into, int cols) {
            this.into = into;
            this.cols = cols;
            int width = winW() - 2 * side;
            cell = (int) Math.floor((width - gap * (cols - 1)) / (float) cols / getResources().getDisplayMetrics().density) - 1;
        }

        /** The next card starts a fresh row (after a heading). */
        void breakRow() {
            row = null;
            inRow = 0;
        }

        void add(Sites.Site s) {
            add(siteCard(s, true));
        }

        /** Takes the card added last (the loading tile) out again, so the next card fills its place. */
        void remove(View card) {
            if (card.getParent() != row) return;
            row.removeView(card);
            if (--inRow == 0) { into.removeView(row); row = null; }
        }

        void add(View card) {
            if (row == null || inRow == cols) {
                row = new LinearLayout(Home.this);
                row.setClipChildren(false);
                into.setClipChildren(false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = gap;
                row.setLayoutParams(lp);
                into.addView(row);
                inRow = 0;
            }
            ((LinearLayout.LayoutParams) card.getLayoutParams()).setMargins(0, 0, inRow == cols - 1 ? 0 : gap, 0);
            row.addView(card);
            inRow++;
        }
    }

    View historyCard(History.Entry e) {
        FrameLayout card = new FrameLayout(this);
        card.setLayoutParams(cardParams(App.tv ? 168 : 190, App.tv ? 94 : 108));
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(img, new FrameLayout.LayoutParams(-1, -1));
        TextView letter = text(e.title.isEmpty() ? "?" : e.title.substring(0, 1).toUpperCase(), sp(44, 32), 0x55FFFFFF, true);
        letter.setGravity(Gravity.CENTER);
        card.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        if (!e.image.isEmpty()) loadImage(img, e.image, letter, dp(196));

        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xE0000000}));
        card.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(u(12, 9), 0, u(12, 9), u(10, 7));
        TextView title = text(e.title, sp(14, 14), Color.WHITE, true);
        title.setMaxLines(App.tv ? 1 : 2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);
        long now = System.currentTimeMillis();   // under a minute reads "1 minute ago", not "0 minutes ago"
        String ago = DateUtils.getRelativeTimeSpanString(Math.min(e.time, now - 60000), now, DateUtils.MINUTE_IN_MILLIS).toString();
        info.addView(text((e.episode.isEmpty() ? "" : e.episode + "  ·  ") + e.site + "  ·  " + ago, 12, 0xFFCBD5E1, false));
        card.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        if (e.pos > 0 && e.dur > 0) {   // how much is watched: the player carries on from there
            info.setPadding(u(12, 9), 0, u(12, 9), u(18, 14));
            float done = (float) Math.min(1.0, (double) e.pos / e.dur);
            LinearLayout track = new LinearLayout(this);
            track.setBackground(rounded(0x55FFFFFF, dp(2)));
            track.setClipToOutline(true);
            View fill = new View(this);
            fill.setBackgroundColor(ACCENT_LIGHT);
            track.addView(fill, new LinearLayout.LayoutParams(0, -1, done));
            track.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1 - done));
            FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM);
            tp.setMargins(u(12, 9), 0, u(12, 9), u(9, 7));
            card.addView(track, tp);
        }

        card.setBackground(rounded(colorFor(e.site), dp(12)));
        card.setClipToOutline(true);
        card.setTag("h" + e.url);
        focusable(card, dp(12));
        // Resume: the episode's own page, with the backdrop up while the app presses play and hands over to the player
        card.setOnClickListener(v -> startActivity(WebActivity.open(this, e.site, e.siteUrl, e.url).putExtra("play", true).putExtra("name", e.title)));
        card.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this).setTitle(e.title)
                .setItems(new String[]{App.t(R.string.home_open_site_home, e.site), App.t(R.string.home_remove_continue)}, (d, i) -> {
                    if (i == 0) startActivity(WebActivity.open(this, e.site, e.siteUrl, e.siteUrl));
                    else { History.remove(e); build(); }
                }).show();
            return true;
        });
        if (firstCard == null) firstCard = card;
        return card;
    }

    View siteCard(Sites.Site s, boolean markFavorite) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setLayoutParams(cardParams(cardW, cardH));
        card.setPadding(u(16, 10), u(10, 6), u(16, 10), u(10, 6));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        // Letter tile until (or unless) the site's icon loads
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(rounded(colorFor(s.name), dp(6)));
        TextView letter = text(s.name.isEmpty() ? "?" : s.name.substring(0, 1).toUpperCase(), sp(14, 12), 0xCCFFFFFF, true);
        letter.setGravity(Gravity.CENTER);
        tile.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        ImageView icon = new ImageView(this);
        String host = String.valueOf(Uri.parse(s.url).getHost());
        tile.addView(icon, new FrameLayout.LayoutParams(-1, -1));
        loadImage(icon, "https://www.google.com/s2/favicons?domain=" + host + "&sz=64", letter);
        top.addView(tile, new LinearLayout.LayoutParams(u(26, 22), u(26, 22)));
        TextView name = text(s.name, sp(17, 15), TEXT, true);
        if (markFavorite && Sites.isFavorite(s.url)) {
            android.text.SpannableString star = new android.text.SpannableString("\u2665  " + s.name);
            star.setSpan(new android.text.style.ForegroundColorSpan(ACCENT), 0, 1, 0);
            name.setText(star);
        }
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(u(10, 8), 0, 0, 0);
        top.addView(name);
        card.addView(top);
        TextView tags = text(s.tags.isEmpty() ? host : s.tags, sp(12, 11), MUTED, false);
        tags.setSingleLine();
        tags.setEllipsize(TextUtils.TruncateAt.END);
        tags.setPadding(0, u(6, 2), 0, 0);
        if (cardH < 70) { tags.setTextSize(sp(11, 10)); tags.setPadding(0, u(2, 1), 0, 0); }   // the slim card: smaller, close under the name
        if (cardH >= 52) card.addView(tags);

        card.setBackground(roundedCard(CARD, BORDER, dp(16)));
        focusable(card, dp(16));
        card.setTag("s" + s.url);
        card.setOnClickListener(v -> openSite(s));
        // Hold OK (or press Menu) for: favorite, mirrors, remove
        card.setOnLongClickListener(v -> {
            List<String> items = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            items.add(App.t(Sites.isFavorite(s.url) ? R.string.home_remove_favorite : R.string.home_add_favorite));
            actions.add(() -> { Sites.toggleFavorite(s); build(); });
            for (String m : s.mirrors) {
                items.add(App.t(R.string.home_open_mirror, Uri.parse(m).getHost()));
                actions.add(() -> startActivity(WebActivity.open(this, s.name, m, m)));
            }
            new AlertDialog.Builder(this).setTitle(s.name)
                .setItems(items.toArray(new String[0]), (d, i) -> actions.get(i).run()).show();
            return true;
        });
        if (firstCard == null) firstCard = card;
        return card;
    }

    /** What tapping a site card does; the title page overrides it to search for the title there. */
    void openSite(Sites.Site s) {
        startActivity(WebActivity.open(this, s.name, s.url, s.url));
    }

    View languageCard(String language, int count) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setLayoutParams(cardParams(cardW, cardH));
        card.setPadding(u(16, 10), u(10, 6), u(16, 10), u(10, 6));
        TextView name = text(language, sp(17, 15), TEXT, true);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(name);
        TextView n = text(App.t(count == 1 ? R.string.home_sites_one : R.string.home_sites_many, count), sp(12, 11), MUTED, false);
        n.setPadding(0, u(6, 2), 0, 0);
        card.addView(n);
        card.setBackground(roundedCard(CARD, BORDER, dp(16)));
        focusable(card, dp(16));
        card.setOnClickListener(v -> startActivity(new Intent(this, CategoryActivity.class).putExtra("language", language)));
        return card;
    }

    View allCard(String category, int count) {
        TextView card = text(App.t(R.string.home_all_count, count), sp(17, 15), TEXT, true);
        card.setGravity(Gravity.CENTER);
        card.setLayoutParams(cardParams(cardW, cardH));
        card.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
        focusable(card, dp(16));
        card.setOnClickListener(v -> startActivity(new Intent(this, CategoryActivity.class).putExtra("category", category)));
        return card;
    }

    View addCard() {
        TextView card = text(App.t(R.string.home_add_site_card), sp(17, 15), TEXT, true);
        card.setGravity(Gravity.CENTER);
        card.setLayoutParams(cardParams(cardW, cardH));
        card.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
        focusable(card, dp(16));
        card.setOnClickListener(v -> addSiteDialog());
        return card;
    }

    void openSources() {
        startActivity(new android.content.Intent(this, SourcesActivity.class));
    }

    void openAddons() {
        startActivity(new android.content.Intent(this, AddonsActivity.class));
    }

    /** Where sites or channels would be while no source of that kind is added: a line and a button to Settings, Sources. */
    void sourcesNote(String type) {
        if (!Sources.added(type).isEmpty()) return;
        LinearLayout h = new LinearLayout(this);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(0, dp(4), 0, dp(10));
        h.addView(text(App.t(R.string.sources_none), sp(13, 12), MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
        TextView add = chip(v -> openSources());
        add.setText(App.t(R.string.sources_add_chip));
        add.setTextColor(0xFFFFFFFF);
        add.setBackground(rounded(ACCENT, dp(22)));
        focusable(add, dp(22));
        h.addView(add);
        col.addView(h);
    }

    /** Once, after an update from AnantPlay: the new name, and where the sites and channels went. */
    void sourcesNotice() {
        if (!App.prefs.getBoolean("sourcesNotice", false)) return;
        App.prefs.edit().putBoolean("sourcesNotice", false).apply();
        new AlertDialog.Builder(this).setTitle(App.t(R.string.sources_notice_title)).setMessage(App.t(R.string.sources_notice_msg))
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(App.t(R.string.sources_notice_open), (d, w) -> openSources())
            .show();
    }

    void addSiteDialog() {
        EditText in = WebActivity.field(this, "https://example.com", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this).setTitle(App.t(R.string.home_add_site)).setView(WebActivity.box(this, in))
            .setPositiveButton(App.t(R.string.home_add), (d, w) -> {
                if (in.getText().toString().trim().isEmpty()) return;
                Sites.addCustom(in.getText().toString());
                build();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    LinearLayout.LayoutParams cardParams(int w, int h) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(w), h > 0 ? dp(h) : -2);   // h 0: as tall as its content
        lp.setMargins(0, 0, dp(gapDp), 0);
        return lp;
    }

    // Focus = crisp dual-stroke luminous ring, subtle elevation lift (keeps LinearLayout order intact), and smooth reveal on Android TV
    void focusable(View v, int radius) {
        v.setFocusable(true);
        v.setClickable(true);
        v.setDefaultFocusHighlightEnabled(false);

        GradientDrawable outerGlow = new GradientDrawable();
        outerGlow.setCornerRadius(radius);
        outerGlow.setColor(App.tv ? 0x1838BDF8 : 0x00000000);
        outerGlow.setStroke(dp(App.tv ? 4 : 2), App.tv ? ACCENT_LIGHT : Color.WHITE);

        GradientDrawable innerCrisp = new GradientDrawable();
        innerCrisp.setCornerRadius(Math.max(0, radius - dp(1)));
        innerCrisp.setColor(Color.TRANSPARENT);
        innerCrisp.setStroke(dp(App.tv ? 2 : 1), Color.WHITE);

        android.graphics.drawable.Drawable ring = App.tv
            ? new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{outerGlow, innerCrisp})
            : outerGlow;
        if (ring instanceof android.graphics.drawable.LayerDrawable) {
            int inset = dp(2);
            ((android.graphics.drawable.LayerDrawable) ring).setLayerInset(1, inset, inset, inset, inset);
        }

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, ring);
        states.addState(new int[]{android.R.attr.state_selected}, innerCrisp);
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(0x3338BDF8), states, rounded(Color.WHITE, radius)));
        v.setOnFocusChangeListener((view, has) -> {
            // Only cards on the page grow (avoid clipping rail icons or expanding EditTexts before layout)
            boolean card = false;
            for (android.view.ViewParent q = view.getParent(); q != null && !card; q = q.getParent()) card = q == col;
            boolean canScale = has && card && !(view instanceof EditText) && view.getWidth() > 0 && view.getWidth() < dp(360);
            float targetScale = canScale ? (App.tv ? 1.07f : 1.04f) : 1f;
            float targetZ = has ? dp(App.tv ? 12 : 8) : 0f;
            view.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .translationZ(targetZ)
                .setDuration(has ? 140 : 100)
                .setInterpolator(has
                    ? new android.view.animation.OvershootInterpolator(1.1f)
                    : new android.view.animation.DecelerateInterpolator())
                .start();
            if (has) view.post(() -> reveal(view));
        });
        if (!(v.getBackground() instanceof GradientDrawable) && !(v instanceof FrameLayout)) v.setBackground(rounded(CARD, radius));
    }

    // Keep the focused card (grown + luminous ring) fully visible with generous TV breathing room and row heading on screen
    void reveal(View v) {
        // A delayed focus callback can outlive its card when rows are rebuilt; top bar is not part of the page
        View up = v;
        HorizontalScrollView hs = null;
        while (up != null && up != page) {
            up = up.getParent() instanceof View ? (View) up.getParent() : null;
            if (hs == null && up instanceof HorizontalScrollView) hs = (HorizontalScrollView) up;
        }
        if (up == null) return;
        Rect r = new Rect();
        int hMargin = App.tv ? Math.max(slack, dp(32)) : slack;
        if (hs != null) {
            v.getDrawingRect(r);
            hs.offsetDescendantRectToMyCoords(v, r);
            int x = hs.getScrollX(), w = hs.getWidth();
            if (r.left - x < hMargin) hs.smoothScrollTo(Math.max(0, r.left - hMargin), 0);
            else if (r.right - x > w - hMargin) hs.smoothScrollTo(Math.max(0, r.right - w + hMargin), 0);
        }
        v.getDrawingRect(r);
        page.offsetDescendantRectToMyCoords(v, r);
        int y = page.getScrollY(), h = page.getHeight();
        int topPad = dp(App.tv ? 84 : 64);
        int botPad = dp(App.tv ? 64 : 48);
        if (r.top - topPad < y) page.smoothScrollTo(0, Math.max(0, r.top - topPad));
        else if (r.bottom + botPad > y + h) page.smoothScrollTo(0, r.bottom + botPad - h);
    }

    static GradientDrawable rounded(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    static GradientDrawable roundedCard(int color, int strokeColor, int radius) {
        GradientDrawable g = rounded(color, radius);
        if (strokeColor != 0) g.setStroke(Math.max(1, App.app != null ? dp(App.app, 1) : 2), strokeColor);
        return g;
    }

    /** Clean, non-overlapping status banner featuring Inoel Nexus alongside loading, empty, or error states. */
    static LinearLayout inoelMascotCard(Context ctx, int drawableRes, String msg, int accentColor, boolean withSpinner, boolean compact) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(dp(ctx, 48));
        card.setPadding(dp(ctx, 12), dp(ctx, compact ? 8 : 10), dp(ctx, 12), dp(ctx, compact ? 8 : 10));
        int stroke = (accentColor & 0x00FFFFFF) | 0x44000000;
        card.setBackground(roundedCard(CARD, stroke, dp(ctx, 14)));

        int boxSize = dp(ctx, compact ? 40 : 48);
        ImageView mascot = new ImageView(ctx);
        mascot.setImageResource(drawableRes);
        mascot.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mascot.setContentDescription("Inoel Nexus");
        mascot.setPadding(dp(ctx, 3), dp(ctx, 3), dp(ctx, 3), dp(ctx, 3));
        mascot.setBackground(rounded((accentColor & 0x00FFFFFF) | 0x1E000000, dp(ctx, 12)));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(boxSize, boxSize);
        mlp.rightMargin = dp(ctx, 10);
        card.addView(mascot, mlp);

        if (withSpinner) {
            android.widget.ProgressBar pb = new android.widget.ProgressBar(ctx);
            pb.setIndeterminateTintList(ColorStateList.valueOf(accentColor));
            LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18));
            pblp.rightMargin = dp(ctx, 8);
            card.addView(pb, pblp);
        }

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tag = new TextView(ctx);
        tag.setText("Inoel Nexus");
        tag.setTextSize(10.5f);
        tag.setTextColor(accentColor);
        tag.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textCol.addView(tag);

        TextView body = new TextView(ctx);
        body.setText(msg);
        body.setTextSize(compact ? 12.5f : 13.5f);
        body.setTextColor(TEXT);
        body.setMaxLines(3);
        body.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(body);

        card.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));
        return card;
    }

    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    static int colorFor(String s) {
        float[] hsv = {Math.abs(s.hashCode()) % 360, 0.45f, 0.35f};
        return Color.HSVToColor(hsv);
    }

    // Small image loader: memory + disk cache, fetched through WARP
    void loadImage(ImageView into, String url, View placeholder) {
        loadImage(into, url, placeholder, 480);
    }

    /** Immediate loader bypassing lazy scroll queue — used inside dialogs and popups. */
    void loadImageNow(ImageView into, String url, View placeholder, int min) {
        String norm = Warp.normalizeUrl(url);
        if (norm.isEmpty()) return;
        String key = norm + "@" + min;
        into.setTag(key);
        Bitmap hit = images.get(key);
        if (hit != null) { show(into, hit, placeholder); return; }
        startLoad(into, norm, placeholder, min, key);
    }

    /** `min`: the least width in pixels the picture is kept at (the card's own width; backdrops more). Decoded once per size, shared by every card that shows it. */
    void loadImage(ImageView into, String url, View placeholder, int min) {
        String norm = Warp.normalizeUrl(url);
        if (norm.isEmpty()) return;
        String key = norm + "@" + min;
        into.setTag(key);
        Bitmap hit = images.get(key);
        if (hit != null) { show(into, hit, placeholder); return; }
        if (lazyImages()) {   // fetched and decoded when the card is on screen or close to it, not for a whole page of rows at once
            lazy.add(new Object[]{into, (Runnable) () -> startLoad(into, norm, placeholder, min, key)});
            scheduleLazy();
            return;
        }
        startLoad(into, norm, placeholder, min, key);
    }

    /** Whether this screen loads pictures as they come near the screen (a recycling grid loads its own way). */
    boolean lazyImages() { return true; }

    final List<Object[]> lazy = new ArrayList<>();   // {the picture's view, what starts its load}
    private boolean lazyScheduled;
    private boolean lazyRetryQueued;
    private final Runnable lazyPump = () -> { lazyScheduled = false; checkLazyNow(); };
    private final Runnable lazyRetry = () -> { lazyRetryQueued = false; scheduleLazy(); };

    /** Coalesces layout/scroll bursts into a single check per animation frame to save CPU and battery. */
    void scheduleLazy() {
        if (lazy.isEmpty() || lazyScheduled || page == null) return;
        lazyScheduled = true;
        page.postOnAnimation(lazyPump);
    }

    void checkLazy() { scheduleLazy(); }

    /** Starts the pictures whose views are on screen or within half a screen of it. Runs once per frame when scheduled. */
    void checkLazyNow() {
        if (lazy.isEmpty()) return;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int[] at = new int[2];
        boolean pendingLayout = false;
        for (java.util.Iterator<Object[]> it = lazy.iterator(); it.hasNext(); ) {
            Object[] o = it.next();
            ImageView v = (ImageView) o[0];
            if (!v.isAttachedToWindow()) { it.remove(); continue; }   // its card is gone (the page was rebuilt)
            if (v.getWidth() == 0 || !v.isShown()) {
                pendingLayout = true;
                continue;
            }
            v.getLocationOnScreen(at);
            if (at[0] > dm.widthPixels * 3 / 2 || at[0] + v.getWidth() < -dm.widthPixels / 2
                || at[1] > dm.heightPixels * 3 / 2 || at[1] + v.getHeight() < -dm.heightPixels / 2) continue;
            it.remove();
            ((Runnable) o[1]).run();
        }
        if (pendingLayout && page != null && !lazyRetryQueued && !lazy.isEmpty()) {
            lazyRetryQueued = true;
            page.postDelayed(lazyRetry, 220L);
        }
    }

    void startLoad(ImageView into, String url, View placeholder, int min, String key) {
        java.util.function.Consumer<Bitmap> done = b -> {
            if (b == null || !key.equals(into.getTag())) return;   // failed, or the view shows something else by now
            show(into, b, placeholder);
            into.setAlpha(0f);
            into.animate().alpha(1).setDuration(180).start();
        };
        synchronized (loading) {
            List<java.util.function.Consumer<Bitmap>> waiting = loading.get(key);
            if (waiting != null) { waiting.add(done); return; }   // already on its way
            loading.put(key, new ArrayList<>(java.util.Collections.singletonList(done)));
        }
        imagePool.execute(() -> {
            Bitmap b = fetch(url, min);
            if (b != null) images.put(key, b);
            List<java.util.function.Consumer<Bitmap>> waiting;
            synchronized (loading) { waiting = loading.remove(key); }
            for (java.util.function.Consumer<Bitmap> c : waiting) App.main.post(() -> c.accept(b));
        });
    }

    void show(ImageView into, Bitmap b, View placeholder) {
        into.setImageBitmap(b);
        if (placeholder != null) placeholder.setVisibility(View.GONE);
    }

    static Bitmap fetch(String url) {
        return fetch(url, 480);
    }

    /** Pictures nobody has looked at for 60 days leave the disk (reading one counts as looking), and the oldest go first when the folder passes 200 MB. */
    static void trimImages() {
        File[] all = new File(App.app.getFilesDir(), "img").listFiles();
        if (all == null) return;
        long old = System.currentTimeMillis() - 60L * 24 * 3600 * 1000, total = 0;
        java.util.Arrays.sort(all, java.util.Comparator.comparingLong(File::lastModified).reversed());   // newest first
        for (File f : all) {
            total += f.length();
            boolean stale = f.getName().endsWith(".tmp") && System.currentTimeMillis() - f.lastModified() > 3600000;   // not one being written now
            if (f.lastModified() < old || total > IMAGE_DISK_MAX || stale) f.delete();
        }
    }

    /** Rewrites high-res Metahub/TMDB image URLs into fast, compact thumbnails to load seamlessly even on 50–100 KB/s links. */
    static String optimizeImageUrl(String url, int min) {
        String clean = Warp.normalizeUrl(url);
        if (clean.isEmpty()) return "";
        boolean slow = NetSpeedGuard.isUltraSlow();
        if (clean.contains("images.metahub.space/poster/") && (min <= 380 || slow)) {
            return clean.replace("/poster/large/", "/poster/small/").replace("/poster/medium/", "/poster/small/");
        }
        if (clean.contains("images.metahub.space/background/") && (slow || min <= 700)) {
            return clean.replace("/background/large/", "/background/small/").replace("/background/medium/", "/background/small/");
        }
        if (clean.contains("image.tmdb.org/t/p/") && (min <= 380 || slow)) {
            String tmdbSize = slow ? "/t/p/w154/" : "/t/p/w185/";
            return clean.replace("/t/p/original/", tmdbSize)
                .replace("/t/p/w780/", tmdbSize)
                .replace("/t/p/w500/", tmdbSize)
                .replace("/t/p/w342/", tmdbSize)
                .replace("/t/p/w185/", tmdbSize);
        }
        return clean;
    }

    private static List<String> imageFallbacks(String targetUrl) {
        List<String> list = new ArrayList<>();
        list.add(targetUrl);
        if (targetUrl.contains("uploads.mangadex.org/covers/")) {
            if (targetUrl.endsWith(".256.jpg")) {
                list.add(targetUrl.substring(0, targetUrl.length() - 8) + ".512.jpg");
                list.add(targetUrl.substring(0, targetUrl.length() - 8));
            } else if (targetUrl.endsWith(".512.jpg")) {
                list.add(targetUrl.substring(0, targetUrl.length() - 8) + ".256.jpg");
                list.add(targetUrl.substring(0, targetUrl.length() - 8));
            }
        }
        return list;
    }

    private static Bitmap decodeScaledFile(File f, int min) {
        if (f == null || !f.exists() || f.length() == 0) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int safeMin = Math.max(48, min);
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= safeMin) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        int w = o.outWidth / o.inSampleSize;
        if (w > safeMin * 1.2f) { o.inScaled = true; o.inDensity = w; o.inTargetDensity = safeMin; }
        if (safeMin <= 400 && "image/jpeg".equals(o.outMimeType)) o.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
        if (b != null) b.setDensity(Bitmap.DENSITY_NONE);
        return b;
    }

    static Bitmap fetch(String url, int min) {
        String targetUrl = optimizeImageUrl(url, min);
        if (targetUrl.isEmpty()) return null;

        // Fast local file:// or filesystem cover path (offline manga & local covers)
        if (targetUrl.startsWith("file://") || targetUrl.startsWith("/")) {
            try {
                File local = targetUrl.startsWith("file://") ? new File(android.net.Uri.parse(targetUrl).getPath()) : new File(targetUrl);
                return decodeScaledFile(local, min);
            } catch (Exception ignored) {
                return null;
            }
        }

        Long bad = failed.get(targetUrl);
        if (bad != null && System.currentTimeMillis() - bad < 25_000L) return null;   // brief cooldown so 50 KB/s glitches recover rapidly
        try {
            byte[] sha = MessageDigest.getInstance("SHA-1").digest(targetUrl.getBytes("UTF-8"));
            StringBuilder name = new StringBuilder();
            for (byte x : sha) name.append(String.format("%02x", x));
            // Kept in app storage (not cache) so Continue watching posters survive cache clears
            File dir = new File(App.app.getFilesDir(), "img");
            dir.mkdirs();
            File f = new File(dir, name.toString());
            if (!f.exists() || f.length() == 0) {
                File tmp = new File(dir, name + "." + Thread.currentThread().getId() + ".tmp");   // two sizes of one picture can load at once
                boolean downloaded = false;
                for (String candidate : imageFallbacks(targetUrl)) {
                    final boolean slowSlot = NetSpeedGuard.acquireImageSlot();
                    long dlStart = android.os.SystemClock.elapsedRealtime();
                    long dlBytes = 0L;
                    try {
                        try (InputStream in = Warp.openPublic(candidate, 9000, 20000, "image/avif,image/webp,image/apng,image/jpeg,image/png,image/*,*/*;q=0.8");
                             FileOutputStream out = new FileOutputStream(tmp)) {
                            byte[] buf = new byte[16384];
                            for (int n; (n = in.read(buf)) > 0; ) {
                                out.write(buf, 0, n);
                                dlBytes += n;
                            }
                        }
                        long elapsed = Math.max(1L, android.os.SystemClock.elapsedRealtime() - dlStart);
                        NetSpeedGuard.recordTransfer(dlBytes, elapsed);
                        if (dlBytes > 0) {
                            downloaded = true;
                            break;
                        }
                    } catch (Exception ignored) {
                        if (tmp.exists()) tmp.delete();
                    } finally {
                        NetSpeedGuard.releaseImageSlot(slowSlot);
                    }
                }
                if (!downloaded || !tmp.exists() || tmp.length() == 0 || !tmp.renameTo(f)) {
                    if (tmp.exists()) tmp.delete();
                    failed.put(targetUrl, System.currentTimeMillis());
                    return null;
                }
            } else if (System.currentTimeMillis() - f.lastModified() > 24L * 3600 * 1000) {
                f.setLastModified(System.currentTimeMillis());
            }
            Bitmap b = decodeScaledFile(f, min);
            if (b == null) { f.delete(); failed.put(targetUrl, System.currentTimeMillis()); }   // not a picture (an error page): don't keep it
            return b;
        } catch (Exception e) {
            failed.put(targetUrl, System.currentTimeMillis());
            return null;
        } catch (OutOfMemoryError e) {
            images.evictAll();
            return null;
        }
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
