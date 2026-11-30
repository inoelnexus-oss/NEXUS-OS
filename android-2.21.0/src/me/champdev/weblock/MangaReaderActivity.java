package me.champdev.weblock;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Full-screen Manga & Manhwa Reader with Online + Offline chapter support,
 * Cascade (Webtoon) vs Page-by-Page modes, Pinch Zoom, Page SeekBar,
 * Chapter Switching, and instant 1-tap Offline Chapter Download.
 */
public class MangaReaderActivity extends Activity {

    static Intent open(Context c, MangaManager.MangaEntry manga, MangaManager.ChapterEntry chap, List<MangaManager.ChapterEntry> allChaps) {
        Intent in = new Intent(c, MangaReaderActivity.class);
        in.putExtra("extId", chap.extId.isEmpty() ? manga.extId : chap.extId);
        in.putExtra("mangaId", manga.id);
        in.putExtra("mangaTitle", manga.title);
        in.putExtra("coverUrl", manga.coverUrl);
        in.putExtra("chapterId", chap.id);
        in.putExtra("chapterNum", chap.chapterNum);
        in.putExtra("chapterTitle", chap.title);
        if (allChaps != null && !allChaps.isEmpty()) {
            in.putExtra("chaptersJson", MangaManager.serializeChapters(allChaps).toString());
        }
        return in;
    }

    private String extId = "", mangaId = "", mangaTitle = "", coverUrl = "", chapterId = "", chapterNum = "1", chapterTitle = "";
    private final List<MangaManager.ChapterEntry> chapters = new ArrayList<>();
    private final List<MangaManager.PageEntry> currentPages = new ArrayList<>();
    private final Map<String, Map<String, String>> pageHeadersMap = new HashMap<>();
    private final Map<String, Integer> pageUrlToIdx = new HashMap<>();
    private final Set<Integer> inFlightPages = Collections.synchronizedSet(new HashSet<>());
    private final Set<Integer> donePages = Collections.synchronizedSet(new HashSet<>());
    private final Map<Integer, byte[]> pageBytesCache = Collections.synchronizedMap(
        new java.util.LinkedHashMap<Integer, byte[]>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer, byte[]> eldest) {
                return size() > 18;
            }
        }
    );

    private FrameLayout rootLayout;
    private int renderCrashCount;
    private volatile boolean activityDestroyed;
    private WebView webView;
    private LinearLayout topBar, bottomBar;
    private ProgressBar loadingSpin;
    private TextView titleTv, subTv, dlBtn, modeBtn, trBtn, scriptBtn, packsBtn, pageCounter, prevChapBtn, nextChapBtn;
    private ImageView favBtn;
    private SeekBar pageSeek;
    private boolean hudVisible = true;
    private boolean pagedMode;
    private boolean promptedMissingPacks;
    private int currentPageIdx;
    private volatile int loadGen;
    private volatile int totalTranslatedBubbles;

    private final Runnable dlListener = this::refreshDlButton;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF000000);
        getWindow().setNavigationBarColor(0xFF000000);

        Intent in = getIntent();
        extId = nz(in.getStringExtra("extId"), "nexus-mangadex");
        mangaId = nz(in.getStringExtra("mangaId"), "");
        mangaTitle = nz(in.getStringExtra("mangaTitle"), "Manga");
        coverUrl = nz(in.getStringExtra("coverUrl"), "");
        chapterId = nz(in.getStringExtra("chapterId"), "");
        chapterNum = nz(in.getStringExtra("chapterNum"), "1");
        chapterTitle = nz(in.getStringExtra("chapterTitle"), "");
        chapters.addAll(MangaManager.parseChapters(in.getStringExtra("chaptersJson")));
        pagedMode = App.prefs.getBoolean("manga_paged_mode", false);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        rootLayout = root;

        webView = new WebView(this);
        configureWebView(webView);
        root.addView(webView, new FrameLayout.LayoutParams(-1, -1));

        loadingSpin = new ProgressBar(this);
        loadingSpin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Home.ACCENT_LIGHT));
        root.addView(loadingSpin, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));

        // Top Floating Control Bar
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.VERTICAL);
        topBar.setBackgroundColor(0xD9070B14);
        topBar.setPadding(dp(10), dp(10), dp(10), dp(8));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_p_back);
        back.setColorFilter(Color.WHITE);
        back.setPadding(dp(8), dp(8), dp(8), dp(8));
        back.setBackground(Home.rounded(0x26FFFFFF, dp(20)));
        back.setContentDescription(App.t(R.string.home_close));
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(38), dp(38));
        blp.rightMargin = dp(10);
        topRow.addView(back, blp);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titleTv = pillText(mangaTitle, 15, Color.WHITE, true);
        titleTv.setSingleLine();
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleTv);
        subTv = pillText("", 11, Home.ACCENT_LIGHT, false);
        subTv.setSingleLine();
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(subTv);
        topRow.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        favBtn = new ImageView(this);
        favBtn.setImageResource(R.drawable.ic_heart);
        boolean isFav = MangaManager.isFavorite(mangaId);
        favBtn.setColorFilter(isFav ? 0xFFF43F5E : Color.WHITE);
        favBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        favBtn.setBackground(Home.rounded(isFav ? 0x33F43F5E : 0x26FFFFFF, dp(20)));
        favBtn.setContentDescription(App.t(isFav ? R.string.manga_fav_in : R.string.manga_fav_add));
        favBtn.setOnClickListener(v -> {
            MangaManager.MangaEntry me = new MangaManager.MangaEntry();
            me.id = mangaId;
            me.extId = extId;
            me.title = mangaTitle;
            me.coverUrl = coverUrl;
            me.sourceName = "MangaDex".equalsIgnoreCase(extId) || extId.contains("mangadex") ? "MangaDex" : extId;
            boolean nowFav = MangaManager.toggleFavorite(me);
            favBtn.setColorFilter(nowFav ? 0xFFF43F5E : Color.WHITE);
            favBtn.setBackground(Home.rounded(nowFav ? 0x33F43F5E : 0x26FFFFFF, dp(20)));
            favBtn.setContentDescription(App.t(nowFav ? R.string.manga_fav_in : R.string.manga_fav_add));
            Toast.makeText(this, App.t(nowFav ? R.string.home_added_fav_manga : R.string.home_removed_fav_manga), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams fblp = new LinearLayout.LayoutParams(dp(38), dp(38));
        fblp.leftMargin = dp(6);
        topRow.addView(favBtn, fblp);

        ImageView chapListBtn = new ImageView(this);
        chapListBtn.setImageResource(R.drawable.ic_book);
        chapListBtn.setColorFilter(Color.WHITE);
        chapListBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        chapListBtn.setBackground(Home.rounded(0x26FFFFFF, dp(20)));
        chapListBtn.setContentDescription("Capítulos");
        chapListBtn.setOnClickListener(v -> showChapterPicker());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(38), dp(38));
        clp.leftMargin = dp(8);
        topRow.addView(chapListBtn, clp);
        topBar.addView(topRow);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        actionRow.setPadding(0, dp(8), 0, 0);

        dlBtn = actionChip(App.t(R.string.manga_dl_chapter), Home.ACCENT, v -> triggerChapterDownload());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, -2, 1f);
        dlp.rightMargin = dp(6);
        actionRow.addView(dlBtn, dlp);

        modeBtn = actionChip(App.t(pagedMode ? R.string.manga_mode_paged : R.string.manga_mode_cascade), Home.CARD_HI, v -> {
            pagedMode = !pagedMode;
            App.prefs.edit().putBoolean("manga_paged_mode", pagedMode).apply();
            modeBtn.setText(App.t(pagedMode ? R.string.manga_mode_paged : R.string.manga_mode_cascade));
            renderPagesHtml();
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, -2, 1f);
        mlp.rightMargin = dp(6);
        actionRow.addView(modeBtn, mlp);

        trBtn = actionChip("", MangaTranslator.isEnabled() ? Home.ACCENT : Home.CARD_HI, v -> {
            boolean on = !MangaTranslator.isEnabled();
            MangaTranslator.setEnabled(on);
            refreshTranslateButtons();
            if (webView != null) webView.evaluateJavascript("window.setTrEnabled && window.setTrEnabled(" + on + ");", null);
            if (on) {
                promptedMissingPacks = false;
                Toast.makeText(this, App.t(R.string.manga_tr_toggle, TextTranslator.deviceTargetLang().toUpperCase(Locale.ROOT)) + ": ON (" + TextTranslator.engineModeLabel(TextTranslator.mangaEngineMode()) + ")", Toast.LENGTH_SHORT).show();
                triggerTranslateForLoadedPages();
            }
        });
        trBtn.setOnLongClickListener(v -> {
            MangaTranslator.setEnabled(true);
            MangaTranslator.clearChapterCache(chapterBaseKey());
            inFlightPages.clear();
            donePages.clear();
            totalTranslatedBubbles = 0;
            refreshTranslateButtons();
            Toast.makeText(this, "↻ Retraduciendo capítulo…", Toast.LENGTH_SHORT).show();
            triggerTranslateForLoadedPages();
            return true;
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 0.9f);
        tlp.rightMargin = dp(6);
        actionRow.addView(trBtn, tlp);

        scriptBtn = actionChip("", Home.CARD_HI, v -> pickSourceScript());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, -2, 0.65f);
        slp.rightMargin = dp(6);
        actionRow.addView(scriptBtn, slp);

        packsBtn = actionChip("📦", Home.CARD_HI, v -> openPacksAndServerSetup());
        packsBtn.setContentDescription("Paquetes de idiomas ML Kit y Servidor GPU");
        actionRow.addView(packsBtn, new LinearLayout.LayoutParams(dp(44), -2));
        refreshTranslateButtons();

        topBar.addView(actionRow);
        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // Bottom Floating Bar (Prev Chap / Page Slider / Next Chap)
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(0xD9070B14);
        bottomBar.setPadding(dp(12), dp(8), dp(12), dp(12));

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        pageCounter = pillText("0 / 0", 12, Color.WHITE, true);
        pageCounter.setPadding(0, 0, dp(10), 0);
        seekRow.addView(pageCounter);

        pageSeek = new SeekBar(this);
        pageSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && !currentPages.isEmpty()) {
                    currentPageIdx = Math.max(0, Math.min(progress, currentPages.size() - 1));
                    pageCounter.setText((currentPageIdx + 1) + " / " + currentPages.size());
                    webView.evaluateJavascript("window.goToPage && window.goToPage(" + currentPageIdx + ");", null);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        seekRow.addView(pageSeek, new LinearLayout.LayoutParams(0, -2, 1));
        bottomBar.addView(seekRow);

        LinearLayout navRow = new LinearLayout(this);
        navRow.setPadding(0, dp(6), 0, 0);
        prevChapBtn = actionChip(App.t(R.string.manga_prev_cap), Home.CARD_HI, v -> switchChapter(-1));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -2, 1);
        plp.rightMargin = dp(8);
        navRow.addView(prevChapBtn, plp);

        nextChapBtn = actionChip(App.t(R.string.manga_next_cap), Home.ACCENT, v -> switchChapter(1));
        navRow.addView(nextChapBtn, new LinearLayout.LayoutParams(0, -2, 1));
        bottomBar.addView(navRow);
        root.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        setContentView(root);
        MangaManager.addDlListener(dlListener);
        loadCurrentChapter(true);
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void configureWebView(WebView target) {
        if (target == null) return;
        target.setBackgroundColor(Color.BLACK);
        WebSettings ws = target.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowFileAccessFromFileURLs(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            target.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true);
        }
        target.addJavascriptInterface(new Bridge(), "NexusManga");
        target.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String url = req != null && req.getUrl() != null ? req.getUrl().toString() : "";
                if (url.startsWith("https://nexus-tr.local/tr/")) {
                    return serveTranslatedImageUrl(url);
                }
                if (!url.startsWith("http")) return super.shouldInterceptRequest(view, req);
                Map<String, String> hdrs = pageHeadersMap.get(url);
                if (hdrs == null) {
                    Integer pIdxHdr = resolvePageIdx(url);
                    if (pIdxHdr != null && pIdxHdr >= 0 && pIdxHdr < currentPages.size()) {
                        hdrs = currentPages.get(pIdxHdr).headers;
                    }
                }
                WebResourceResponse resp = fetchPageImageResponse(url, hdrs);
                if (resp == null && url.contains("/data/") && url.contains("mangadex")) {
                    String saverUrl = url.replace("/data/", "/data-saver/");
                    resp = fetchPageImageResponse(saverUrl, hdrs);
                }
                if (resp != null) {
                    byte[] bytes = readAllBytes(resp.getData());
                    if (bytes != null && bytes.length > 0) {
                        Integer pIdx = resolvePageIdx(url);
                        if (pIdx != null) {
                            pageBytesCache.put(pIdx, bytes);
                            if (MangaTranslator.isEnabled()) {
                                triggerPageTranslation(loadGen, pIdx, bytes);
                            }
                        }
                        return new WebResourceResponse(resp.getMimeType(), resp.getEncoding(),
                            resp.getStatusCode(), resp.getReasonPhrase(), resp.getResponseHeaders(),
                            new ByteArrayInputStream(bytes));
                    }
                    return resp;
                }
                return super.shouldInterceptRequest(view, req);
            }

            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                recoverWebView(view);
                return true;
            }
        });
    }

    private void recoverWebView(WebView dead) {
        if (activityDestroyed || isFinishing() || isDestroyed() || dead != webView || rootLayout == null) return;
        try {
            dead.stopLoading();
            dead.removeJavascriptInterface("NexusManga");
            dead.setWebViewClient(new WebActivity.SafeEmptyWebViewClient());
            android.view.ViewGroup p = (android.view.ViewGroup) dead.getParent();
            if (p != null) p.removeView(dead);
            dead.destroy();
        } catch (Throwable ignored) { }
        if (++renderCrashCount > 3) {
            webView = null;
            finish();
            return;
        }
        webView = new WebView(this);
        configureWebView(webView);
        rootLayout.addView(webView, 0, new FrameLayout.LayoutParams(-1, -1));
        if (currentPages.isEmpty()) renderEmptyChapterHtml();
        else renderPagesHtml();
    }

    @Override protected void onDestroy() {
        activityDestroyed = true;
        MangaManager.removeDlListener(dlListener);
        if (webView != null) {
            try {
                webView.stopLoading();
                webView.removeJavascriptInterface("NexusManga");
                webView.setWebViewClient(new WebActivity.SafeEmptyWebViewClient());
                android.view.ViewGroup p = (android.view.ViewGroup) webView.getParent();
                if (p != null) p.removeView(webView);
                webView.destroy();
            } catch (Throwable ignored) { }
            webView = null;
        }
        super.onDestroy();
    }

    @Override protected void onPause() {
        super.onPause();
        if (webView != null) {
            webView.onPause();
            webView.pauseTimers();
        }
        MangaManager.saveReadProgress(mangaId, chapterId, chapterNum, currentPageIdx);
    }

    @Override protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
            webView.resumeTimers();
        }
    }

    private WebResourceResponse fetchPageImageResponse(String startUrl, Map<String, String> hdrs) {
        String cur = Warp.normalizeUrl(startUrl);
        if (cur.isEmpty()) return null;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = null;
            try {
                c = Warp.connect(cur, Warp.state == Warp.State.ON ? Warp.proxyFor(Uri.parse(cur).getHost()) : java.net.Proxy.NO_PROXY, 10000, 24000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", cur.contains("mangadex.org") ? MangaDexApi.USER_AGENT
                    : "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/130.0 Mobile Safari/537.36");
                c.setRequestProperty("Accept", "image/jpeg,image/png,image/webp,image/*;q=0.8");
                if (hdrs != null) {
                    for (Map.Entry<String, String> e : hdrs.entrySet()) {
                        if ("authorization".equalsIgnoreCase(e.getKey()) && !MangaDexApi.isAuthAllowedHost(cur)) continue;
                        c.setRequestProperty(e.getKey(), e.getValue());
                    }
                }
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null || loc.isEmpty()) break;
                    cur = new java.net.URL(new java.net.URL(cur), loc).toString();
                    continue;
                }
                if (code >= 200 && code < 300) {
                    String ct = c.getContentType();
                    String mime = ct != null && ct.contains("/") ? ct.split(";")[0].trim() : guessImageMime(cur);
                    Map<String, String> respHdrs = new HashMap<>();
                    respHdrs.put("Access-Control-Allow-Origin", "*");
                    respHdrs.put("Cache-Control", "public, max-age=86400");
                    return new WebResourceResponse(mime, null, 200, "OK", respHdrs, NetSpeedGuard.openDecodedStream(c));
                }
                c.disconnect();
                break;
            } catch (Exception e) {
                if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
                break;
            }
        }
        return null;
    }

    private static String guessImageMime(String url) {
        String low = url.toLowerCase(Locale.ROOT);
        if (low.contains(".png")) return "image/png";
        if (low.contains(".webp")) return "image/webp";
        if (low.contains(".gif")) return "image/gif";
        return "image/jpeg";
    }

    private void loadCurrentChapter(boolean checkResumePage) {
        final int gen = ++loadGen;
        App.recordInteraction();
        currentPages.clear();
        pageHeadersMap.clear();
        pageUrlToIdx.clear();
        inFlightPages.clear();
        donePages.clear();
        pageBytesCache.clear();
        totalTranslatedBubbles = 0;
        refreshTranslateButtons();
        loadingSpin.setVisibility(View.VISIBLE);
        boolean isOffline = MangaManager.isChapterDownloaded(mangaId, chapterId);
        subTv.setText("Cap. " + chapterNum + (chapterTitle.isEmpty() ? "" : " · " + chapterTitle) + (isOffline ? "  ·  ✓ OFFLINE" : "  ·  ONLINE"));
        refreshDlButton();
        updateChapNavButtons();

        if (checkResumePage) {
            MangaManager.ReadProgress rp = MangaManager.getReadProgress(mangaId);
            currentPageIdx = (rp != null && rp.chapterId.equals(chapterId)) ? rp.pageIndex : 0;
        } else {
            currentPageIdx = 0;
        }

        App.io.execute(() -> {
            try {
                List<MangaManager.PageEntry> pages = MangaManager.fetchPagesWithFallback(extId, mangaId, chapterId, mangaTitle, chapterNum);
                runOnUiThread(() -> {
                    if (isFinishing() || gen != loadGen) return;
                    loadingSpin.setVisibility(View.GONE);
                    if (pages.isEmpty()) {
                        renderEmptyChapterHtml();
                        Toast.makeText(this, App.t(R.string.addons_no_pages), Toast.LENGTH_LONG).show();
                        return;
                    }
                    currentPages.addAll(pages);
                    for (int i = 0; i < pages.size(); i++) {
                        MangaManager.PageEntry pe = pages.get(i);
                        pageUrlToIdx.put(pe.url, i);
                        if (!pe.headers.isEmpty()) pageHeadersMap.put(pe.url, pe.headers);
                    }
                    pageSeek.setMax(Math.max(0, currentPages.size() - 1));
                    currentPageIdx = Math.max(0, Math.min(currentPageIdx, currentPages.size() - 1));
                    pageSeek.setProgress(currentPageIdx);
                    pageCounter.setText((currentPageIdx + 1) + " / " + currentPages.size());
                    LevelsRewards.recordStat("manga_read", 1);
                    Profiles.awardXp(15, false);
                    Trackers.scrobbleMangaChapter(mangaTitle, chapterNum);
                    renderPagesHtml();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || gen != loadGen) return;
                    loadingSpin.setVisibility(View.GONE);
                    renderEmptyChapterHtml();
                    Toast.makeText(this, "Error cargando capítulo: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void renderEmptyChapterHtml() {
        String html = "<!doctype html><html><body style='margin:0;background:#070B14;color:#E2E8F0;font-family:sans-serif;"
            + "display:flex;flex-direction:column;align-items:center;justify-content:center;min-height:100vh;padding:24px;text-align:center;'>"
            + "<div style='font-size:40px;margin-bottom:12px;'>📖</div>"
            + "<div style='font-size:17px;font-weight:700;margin-bottom:8px;'>Este capítulo no devolvió páginas visibles</div>"
            + "<div style='font-size:13px;color:#94A3B8;max-width:340px;line-height:1.5;margin-bottom:20px;'>"
            + "Algunos capítulos de MangaDex tienen límite diario para invitados (10/día) o enlaces externos. Toca Reintentar o conecta tu cuenta MangaDex.</div>"
            + "<button onclick='NexusManga.onRetryChapter()' style='background:#2979FF;color:#fff;border:none;border-radius:12px;padding:12px 22px;font-size:14px;font-weight:700;margin-bottom:10px;'>↻ Reintentar</button>"
            + "<button onclick='NexusManga.onOpenAuth()' style='background:#1E293B;color:#38BDF8;border:1px solid #38BDF8;border-radius:12px;padding:10px 18px;font-size:13px;font-weight:700;'>🔑 Cuenta MangaDex (OAuth2)</button>"
            + "</body></html>";
        webView.loadDataWithBaseURL("https://mangadex.org/", html, "text/html", "utf-8", null);
    }

    private void renderPagesHtml() {
        if (currentPages.isEmpty()) return;
        StringBuilder urlsJson = new StringBuilder("[");
        for (int i = 0; i < currentPages.size(); i++) {
            if (i > 0) urlsJson.append(',');
            urlsJson.append('"').append(escapeJs(currentPages.get(i).url)).append('"');
        }
        urlsJson.append(']');

        StringBuilder preTrJson = new StringBuilder("{");
        StringBuilder preTrImgJson = new StringBuilder("{");
        boolean firstPre = true;
        boolean firstPreImg = true;
        String chKey = chapterTrKey();
        String srcScript = MangaTranslator.sourceScript();
        for (int i = 0; i < currentPages.size(); i++) {
            String cached = MangaTranslator.getCached(chKey, i, srcScript);
            if (cached != null && !cached.equals("[]")) {
                if (!firstPre) preTrJson.append(',');
                firstPre = false;
                preTrJson.append(i).append(':').append(cached);
            }
            File imgF = MangaTranslator.getTranslatedImageFile(chKey, i);
            if (imgF.exists() && imgF.length() > 512) {
                if (!firstPreImg) preTrImgJson.append(',');
                firstPreImg = false;
                preTrImgJson.append(i).append(":\"").append(escapeJs(buildTrVirtualUrl(chKey, i))).append('"');
            }
        }
        preTrJson.append('}');
        preTrImgJson.append('}');

        String html = "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=4,user-scalable=yes'>"
            + "<style>"
            + "html,body{margin:0;padding:0;background:#000;color:#fff;font-family:sans-serif;}"
            + ".pg-box{position:relative;width:100%;max-width:960px;margin:0 auto 3px auto;min-height:180px;background:#0B1220;}"
            + ".pg-img-wrap{position:relative;width:100%;display:block;}"
            + ".cascade img{width:100%;height:auto;display:block;min-height:80px;}"
            + ".paged{width:100vw;min-height:100vh;display:flex;align-items:center;justify-content:center;}"
            + ".paged .pg-box{width:100%;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#000;margin:0;}"
            + ".paged .pg-img-wrap{position:relative;width:auto;max-width:100vw;max-height:100vh;display:inline-block;}"
            + ".paged img{max-width:100vw;max-height:100vh;width:auto;height:auto;display:block;margin:0 auto;}"
            + ".retry{display:none;padding:36px 16px;text-align:center;color:#94A3B8;font-size:13px;}"
            + ".retry button{margin-top:10px;background:#1E293B;color:#38BDF8;border:1px solid #38BDF8;border-radius:10px;padding:8px 16px;font-weight:700;}"
            + ".tr-layer{position:absolute;inset:0;pointer-events:none;z-index:5;overflow:hidden;}"
            + ".tr-b{position:absolute;background:rgba(255,255,255,0.95);color:#0B1120;border:1px solid rgba(15,23,42,0.32);border-radius:6px;padding:2px 4px;font-weight:700;text-align:center;line-height:1.08;box-sizing:border-box;display:flex;align-items:center;justify-content:center;word-break:break-word;overflow-wrap:anywhere;overflow:hidden;box-shadow:0 1px 4px rgba(0,0,0,0.4);}"
            + "</style></head><body>"
            + "<div id='wrap'></div>"
            + "<script>"
            + "var pages=" + urlsJson + ";"
            + "var paged=" + (pagedMode ? "true" : "false") + ";"
            + "var idx=" + currentPageIdx + ";"
            + "var wrap=document.getElementById('wrap');"
            + "window.trData=" + preTrJson + ";"
            + "window.trImgUrl=" + preTrImgJson + ";"
            + "window.trOn=" + (MangaTranslator.isEnabled() ? "true" : "false") + ";"
            + "function drawLayer(i){"
            + "  var layer=document.getElementById('tl'+i);if(!layer)return;"
            + "  layer.innerHTML='';"
            + "  if(!window.trOn||window.trImgUrl[i])return;"
            + "  var arr=window.trData[i];if(!arr||!arr.length)return;"
            + "  var lw=Math.max(layer.clientWidth||window.innerWidth,220);"
            + "  var lh=Math.max(layer.clientHeight||Math.round(lw*1.4),280);"
            + "  arr.forEach(function(b){"
            + "    if(!b||!b.t)return;"
            + "    var d=document.createElement('div');d.className='tr-b';"
            + "    d.style.left=b.x+'%';d.style.top=b.y+'%';d.style.width=b.w+'%';d.style.height=b.h+'%';"
            + "    var bw=lw*(b.w||10)/100,bh=lh*(b.h||4)/100;"
            + "    var fs=Math.max(8,Math.min(15,Math.floor(Math.sqrt((bw*bh)/Math.max(3,b.t.length))*1.05)));"
            + "    d.style.fontSize=fs+'px';"
            + "    d.textContent=b.t;"
            + "    layer.appendChild(d);"
            + "  });"
            + "}"
            + "window.applyTranslation=function(i,arr){window.trData[i]=arr||[];drawLayer(i);};"
            + "window.applyTranslatedImage=function(i,trUrl){window.trImgUrl[i]=trUrl;var im=document.getElementById('im'+i);if(im&&window.trOn){im.dataset.origSrc=im.dataset.origSrc||pages[i];im.src=trUrl;}drawLayer(i);};"
            + "window.setTrEnabled=function(on){"
            + "  window.trOn=!!on;"
            + "  pages.forEach(function(u,i){"
            + "    var im=document.getElementById('im'+i);"
            + "    if(im){var target=(window.trOn&&window.trImgUrl[i])?window.trImgUrl[i]:(im.dataset.origSrc||u);if(im.src!==target)im.src=target;}"
            + "    drawLayer(i);"
            + "  });"
            + "};"
            + "window.addEventListener('resize',function(){Object.keys(window.trData).forEach(function(k){drawLayer(parseInt(k,10));});});"
            + "function makeImg(u,i){"
            + "  var box=document.createElement('div');box.className='pg-box';box.id='p'+i;"
            + "  var imgWrap=document.createElement('div');imgWrap.className='pg-img-wrap';"
            + "  var im=document.createElement('img');im.id='im'+i;im.decoding='async';im.dataset.origSrc=u||'';"
            + "  var tl=document.createElement('div');tl.className='tr-layer';tl.id='tl'+i;"
            + "  var rt=document.createElement('div');rt.className='retry';"
            + "  rt.innerHTML='<div>Página '+(i+1)+' no cargó</div><button>↻ Reintentar</button>';"
            + "  rt.querySelector('button').onclick=function(ev){ev.stopPropagation();rt.style.display='none';im.style.display='block';var baseU=(window.trOn&&window.trImgUrl[i])?window.trImgUrl[i]:u;im.src=baseU+(baseU.indexOf('?')>=0?'&':'?')+'t='+Date.now();};"
            + "  im.onload=function(){box.style.minHeight='auto';rt.style.display='none';requestAnimationFrame(function(){if(window.trData[i])drawLayer(i);});if(!(im.src||'').startsWith('https://nexus-tr.local/')){NexusManga.onPageLoaded(i);}};"
            + "  im.onerror=function(){if((im.src||'').startsWith('https://nexus-tr.local/')){im.src=u||'';return;}if(!im.dataset.retried){im.dataset.retried='1';setTimeout(function(){im.src=u+(u.indexOf('?')>=0?'&':'?')+'r=1';},600);return;}im.style.display='none';rt.style.display='block';};"
            + "  im.src=(window.trOn&&window.trImgUrl[i])?window.trImgUrl[i]:(u||'');"
            + "  imgWrap.appendChild(im);imgWrap.appendChild(tl);box.appendChild(imgWrap);box.appendChild(rt);return box;"
            + "}"
            + "function render(){"
            + "  wrap.innerHTML='';"
            + "  if(paged){"
            + "    wrap.className='paged';"
            + "    wrap.appendChild(makeImg(pages[idx]||'',idx));"
            + "    window.scrollTo(0,0);"
            + "  }else{"
            + "    wrap.className='cascade';"
            + "    pages.forEach(function(u,i){wrap.appendChild(makeImg(u,i));});"
            + "    if(idx>0){setTimeout(function(){goToPage(idx);},140);}"
            + "  }"
            + "}"
            + "window.goToPage=function(i){"
            + "  idx=Math.max(0,Math.min(i,pages.length-1));"
            + "  if(paged){render();}else{var el=document.getElementById('p'+idx);if(el)el.scrollIntoView({behavior:'auto'});}"
            + "  NexusManga.onPageChanged(idx);"
            + "};"
            + "if(!paged){"
            + "  var timer=null;"
            + "  window.addEventListener('scroll',function(){"
            + "    if(timer)clearTimeout(timer);"
            + "    timer=setTimeout(function(){"
            + "      var mid=window.scrollY+window.innerHeight*0.45;"
            + "      var boxes=wrap.querySelectorAll('.pg-box');"
            + "      for(var i=0;i<boxes.length;i++){"
            + "        var r=boxes[i].offsetTop+boxes[i].offsetHeight;"
            + "        if(r>=mid){idx=i;NexusManga.onPageChanged(i);break;}"
            + "      }"
            + "    },140);"
            + "  });"
            + "}"
            + "document.body.addEventListener('click',function(e){"
            + "  if(e.target&&e.target.tagName==='BUTTON')return;"
            + "  var x=e.clientX/Math.max(1,window.innerWidth);"
            + "  if(paged&&x<0.28){goToPage(idx-1);return;}"
            + "  if(paged&&x>0.72){goToPage(idx+1);return;}"
            + "  NexusManga.onTapCenter();"
            + "});"
            + "render();"
            + "</script></body></html>";

        String base = "file:///";
        if (!currentPages.get(0).localFile) {
            String ref = currentPages.get(0).headers.get("Referer");
            if (ref == null) ref = currentPages.get(0).headers.get("referer");
            base = ref != null ? ref : "https://mangadex.org/";
        }
        webView.loadDataWithBaseURL(base, html, "text/html", "utf-8", null);
    }

    private void triggerChapterDownload() {
        if (MangaManager.isChapterDownloaded(mangaId, chapterId)) {
            Toast.makeText(this, "Este capítulo ya está guardado para leer sin internet", Toast.LENGTH_SHORT).show();
            return;
        }
        MangaManager.MangaEntry m = new MangaManager.MangaEntry();
        m.id = mangaId;
        m.extId = extId;
        m.title = mangaTitle;
        m.coverUrl = coverUrl;
        MangaManager.ChapterEntry c = new MangaManager.ChapterEntry();
        c.id = chapterId;
        c.extId = extId;
        c.mangaId = mangaId;
        c.chapterNum = chapterNum;
        c.title = chapterTitle;
        MangaManager.downloadChapter(m, c);
        Toast.makeText(this, "Guardando Cap. " + chapterNum + " offline…", Toast.LENGTH_SHORT).show();
    }

    private void refreshDlButton() {
        if (dlBtn == null) return;
        if (MangaManager.isChapterDownloaded(mangaId, chapterId)) {
            dlBtn.setText(App.t(R.string.manga_dl_done, Math.max(currentPages.size(), MangaManager.offlinePageFiles(mangaId, chapterId).size())));
            dlBtn.setBackground(Home.rounded(Home.GREEN, dp(10)));
            dlBtn.setTextColor(0xFF042F2E);
            return;
        }
        MangaManager.ActiveDl ad = MangaManager.activeDownloads.get(chapterId);
        if (ad != null && "running".equals(ad.status)) {
            dlBtn.setText(ad.total > 0 ? App.t(R.string.manga_dl_progress, ad.done, ad.total) : "Descargando…");
            dlBtn.setBackground(Home.rounded(Home.AMBER, dp(10)));
            dlBtn.setTextColor(0xFF070B14);
        } else {
            dlBtn.setText(App.t(R.string.manga_dl_chapter));
            dlBtn.setBackground(Home.rounded(Home.ACCENT, dp(10)));
            dlBtn.setTextColor(Color.WHITE);
        }
    }

    private int currentChapterPosition() {
        for (int i = 0; i < chapters.size(); i++) {
            if (chapterId.equals(chapters.get(i).id)) return i;
        }
        return -1;
    }

    private void updateChapNavButtons() {
        int pos = currentChapterPosition();
        boolean hasPrev = pos > 0;
        boolean hasNext = pos >= 0 && pos < chapters.size() - 1;
        prevChapBtn.setAlpha(hasPrev ? 1f : 0.4f);
        nextChapBtn.setAlpha(hasNext ? 1f : 0.4f);
    }

    private void switchChapter(int delta) {
        int pos = currentChapterPosition();
        if (pos < 0) return;
        int next = pos + delta;
        if (next < 0 || next >= chapters.size()) {
            Toast.makeText(this, delta < 0 ? "Ya estás en el primer capítulo" : "Ya estás en el último capítulo disponible", Toast.LENGTH_SHORT).show();
            return;
        }
        MangaManager.saveReadProgress(mangaId, chapterId, chapterNum, currentPageIdx);
        MangaManager.ChapterEntry ch = chapters.get(next);
        chapterId = ch.id;
        if (!ch.extId.isEmpty()) extId = ch.extId;
        chapterNum = ch.chapterNum;
        chapterTitle = ch.title;
        loadCurrentChapter(false);
    }

    private void showChapterPicker() {
        if (chapters.isEmpty()) {
            Toast.makeText(this, "Sin lista de capítulos cargada", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[chapters.size()];
        for (int i = 0; i < chapters.size(); i++) {
            MangaManager.ChapterEntry c = chapters.get(i);
            boolean off = MangaManager.isChapterDownloaded(mangaId, c.id);
            labels[i] = (c.id.equals(chapterId) ? "▶ " : "")
                + "Cap. " + c.chapterNum
                + (c.title.isEmpty() ? "" : " · " + c.title)
                + (off ? " [OFFLINE ✓]" : "");
        }
        new AlertDialog.Builder(this)
            .setTitle(mangaTitle + " (" + chapters.size() + ")")
            .setItems(labels, (d, i) -> {
                MangaManager.ChapterEntry c = chapters.get(i);
                chapterId = c.id;
                if (!c.extId.isEmpty()) extId = c.extId;
                chapterNum = c.chapterNum;
                chapterTitle = c.title;
                loadCurrentChapter(false);
            })
            .setNegativeButton(App.t(R.string.home_close), null)
            .show();
    }

    private void toggleHud() {
        hudVisible = !hudVisible;
        int vis = hudVisible ? View.VISIBLE : View.GONE;
        topBar.setVisibility(vis);
        bottomBar.setVisibility(vis);
    }

    private final class Bridge {
        @JavascriptInterface public void onTapCenter() {
            runOnUiThread(MangaReaderActivity.this::toggleHud);
        }

        @JavascriptInterface public void onRetryChapter() {
            runOnUiThread(() -> loadCurrentChapter(false));
        }

        @JavascriptInterface public void onOpenAuth() {
            runOnUiThread(() -> MangaDexApi.showAuthDialog(MangaReaderActivity.this, () -> loadCurrentChapter(false)));
        }

        @JavascriptInterface public void onPageChanged(int idx) {
            runOnUiThread(() -> {
                if (currentPages.isEmpty()) return;
                currentPageIdx = Math.max(0, Math.min(idx, currentPages.size() - 1));
                pageSeek.setProgress(currentPageIdx);
                pageCounter.setText((currentPageIdx + 1) + " / " + currentPages.size());
            });
        }

        @JavascriptInterface public void onPageLoaded(int idx) {
            if (!MangaTranslator.isEnabled() || idx < 0 || idx >= currentPages.size()) return;
            final int gen = loadGen;
            final MangaManager.PageEntry pe = currentPages.get(idx);
            String chKey = chapterTrKey();
            File trImg = MangaTranslator.getTranslatedImageFile(chKey, idx);
            String cached = MangaTranslator.getCached(chKey, idx, MangaTranslator.sourceScript());
            if (trImg.exists() && trImg.length() > 512 && cached != null) {
                donePages.add(idx);
                String vUrl = buildTrVirtualUrl(chKey, idx);
                runOnUiThread(() -> {
                    if (isFinishing() || gen != loadGen || webView == null) return;
                    webView.evaluateJavascript("window.applyTranslatedImage && window.applyTranslatedImage(" + idx + ",\"" + escapeJs(vUrl) + "\");", null);
                });
                return;
            }
            if (donePages.contains(idx) || inFlightPages.contains(idx)) return;
            App.io.execute(() -> {
                if (gen != loadGen || donePages.contains(idx) || inFlightPages.contains(idx)) return;
                byte[] bytes = pageBytesCache.get(idx);
                if (bytes == null && pe.localFile) {
                    bytes = readLocalFileBytes(pe.url);
                } else if (bytes == null && !pe.localFile && pe.url.startsWith("http")) {
                    WebResourceResponse resp = fetchPageImageResponse(pe.url, pe.headers);
                    if (resp == null && pe.url.contains("/data/") && pe.url.contains("mangadex")) {
                        resp = fetchPageImageResponse(pe.url.replace("/data/", "/data-saver/"), pe.headers);
                    }
                    if (resp != null) bytes = readAllBytes(resp.getData());
                    if (bytes != null) pageBytesCache.put(idx, bytes);
                }
                if (bytes != null) triggerPageTranslation(gen, idx, bytes);
            });
        }
    }

    private String chapterBaseKey() {
        return chapterId.isEmpty() ? mangaId : chapterId;
    }

    private String chapterTrKey() {
        return chapterBaseKey() + "_" + MangaTranslator.sourceScript() + "_" + TextTranslator.deviceTargetLang();
    }

    private String buildTrVirtualUrl(String chKey, int idx) {
        return "https://nexus-tr.local/tr/" + Uri.encode(chKey) + "/" + idx + "?v=" + System.currentTimeMillis();
    }

    private WebResourceResponse serveTranslatedImageUrl(String url) {
        try {
            Uri uri = Uri.parse(url);
            List<String> segs = uri.getPathSegments();
            if (segs != null && segs.size() >= 3 && "tr".equals(segs.get(0))) {
                String chKey = segs.get(1);
                int idx = Integer.parseInt(segs.get(2));
                File f = MangaTranslator.getTranslatedImageFile(chKey, idx);
                if (f.exists() && f.length() > 256) {
                    Map<String, String> hdrs = new HashMap<>();
                    hdrs.put("Access-Control-Allow-Origin", "*");
                    hdrs.put("Cache-Control", "no-store");
                    return new WebResourceResponse("image/jpeg", null, 200, "OK", hdrs, new FileInputStream(f));
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private void refreshTranslateButtons() {
        if (trBtn != null) {
            boolean on = MangaTranslator.isEnabled();
            String tgt = TextTranslator.deviceTargetLang().toUpperCase(Locale.ROOT);
            String label = !on ? ("🌐 " + tgt + " OFF")
                : !inFlightPages.isEmpty() ? ("🌐 " + tgt + " ⏳")
                : totalTranslatedBubbles > 0 ? ("🌐 " + tgt + " · " + totalTranslatedBubbles)
                : ("🌐 " + tgt + " ✓");
            trBtn.setText(label);
            trBtn.setBackground(Home.rounded(on ? Home.ACCENT : Home.CARD_HI, dp(10)));
        }
        if (scriptBtn != null) {
            scriptBtn.setText("🔤 " + TextTranslator.scriptLabel(MangaTranslator.sourceScript()));
        }
        if (packsBtn != null) {
            String mode = TextTranslator.mangaEngineMode();
            packsBtn.setBackground(Home.rounded(TextTranslator.MODE_SERVER.equals(mode) ? Home.GREEN : Home.CARD_HI, dp(10)));
            packsBtn.setTextColor(TextTranslator.MODE_SERVER.equals(mode) ? 0xFF042F2E : Color.WHITE);
        }
    }

    private void openPacksAndServerSetup() {
        MangaTranslator.showSetupDialog(this, () -> {
            MangaTranslator.clearChapterCache(chapterBaseKey());
            inFlightPages.clear();
            donePages.clear();
            totalTranslatedBubbles = 0;
            refreshTranslateButtons();
            if (MangaTranslator.isEnabled() && !currentPages.isEmpty()) {
                triggerTranslateForLoadedPages();
            }
        });
    }

    private void promptDownloadMissingPacks(Set<String> missing) {
        if (promptedMissingPacks || isFinishing() || missing == null || missing.isEmpty()) return;
        promptedMissingPacks = true;
        StringBuilder names = new StringBuilder();
        for (String code : missing) {
            if (names.length() > 0) names.append(", ");
            names.append(TextTranslator.packDisplayName(code));
        }
        new AlertDialog.Builder(this)
            .setTitle("Descargar paquetes offline (ML Kit)")
            .setMessage("Para traducir este manga directamente en tu teléfono sin límites de peticiones, descarga los paquetes necesarios:\n\n• Faltan: " + names + "\n\nTambién puedes usar Modo Híbrido o tu Servidor GPU (manga-image-translator).")
            .setPositiveButton("⬇ Descargar ahora", (d, w) -> {
                Toast.makeText(this, "Descargando paquetes ML Kit al teléfono…", Toast.LENGTH_SHORT).show();
                App.io.execute(() -> {
                    boolean allOk = true;
                    for (String code : missing) {
                        final boolean[] okFlag = {false};
                        final Object lock = new Object();
                        TextTranslator.downloadMlKitPack(code, ok -> {
                            synchronized (lock) { okFlag[0] = ok; lock.notifyAll(); }
                        });
                        synchronized (lock) {
                            try { lock.wait(90000); } catch (InterruptedException ignored) { }
                        }
                        if (!okFlag[0]) allOk = false;
                    }
                    final boolean finalOk = allOk;
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        Toast.makeText(this, finalOk ? "✓ Paquetes descargados. Traduciendo capítulo…" : "Revisa los paquetes en 📦", Toast.LENGTH_SHORT).show();
                        inFlightPages.clear();
                        donePages.clear();
                        triggerTranslateForLoadedPages();
                    });
                });
            })
            .setNeutralButton("📦 Packs / GPU", (d, w) -> openPacksAndServerSetup())
            .setNegativeButton("Modo Híbrido", (d, w) -> {
                TextTranslator.setMangaEngineMode(TextTranslator.MODE_HYBRID);
                inFlightPages.clear();
                donePages.clear();
                refreshTranslateButtons();
                triggerTranslateForLoadedPages();
            })
            .show();
    }

    private void pickSourceScript() {
        final String[] codes = {"auto", "ja", "ko", "zh", "en"};
        String[] labels = new String[codes.length];
        String cur = MangaTranslator.sourceScript();
        for (int i = 0; i < codes.length; i++) {
            labels[i] = (codes[i].equals(cur) ? "▶ " : "") + TextTranslator.scriptLabel(codes[i]);
        }
        new AlertDialog.Builder(this)
            .setTitle(App.t(R.string.manga_tr_script))
            .setItems(labels, (d, i) -> {
                MangaTranslator.setSourceScript(codes[i]);
                inFlightPages.clear();
                donePages.clear();
                totalTranslatedBubbles = 0;
                refreshTranslateButtons();
                if (MangaTranslator.isEnabled() && !currentPages.isEmpty()) triggerTranslateForLoadedPages();
            })
            .setNegativeButton(App.t(R.string.home_close), null)
            .show();
    }

    private Integer resolvePageIdx(String url) {
        if (url == null || url.isEmpty()) return null;
        Integer pIdx = pageUrlToIdx.get(url);
        if (pIdx != null) return pIdx;
        String noQuery = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
        pIdx = pageUrlToIdx.get(noQuery);
        if (pIdx != null) return pIdx;
        String alt = noQuery.replace("/data-saver/", "/data/");
        pIdx = pageUrlToIdx.get(alt);
        if (pIdx != null) return pIdx;
        for (int i = 0; i < currentPages.size(); i++) {
            String base = currentPages.get(i).url;
            String baseNoQ = base.contains("?") ? base.substring(0, base.indexOf('?')) : base;
            if (noQuery.equals(baseNoQ) || alt.equals(baseNoQ) || url.startsWith(baseNoQ)) return i;
        }
        return null;
    }

    private void triggerTranslateForLoadedPages() {
        if (!MangaTranslator.isEnabled() || currentPages.isEmpty()) return;
        final int gen = loadGen;
        App.io.execute(() -> {
            for (int i = 0; i < currentPages.size(); i++) {
                if (gen != loadGen || !MangaTranslator.isEnabled()) return;
                if (donePages.contains(i) || inFlightPages.contains(i)) continue;
                byte[] bytes = pageBytesCache.get(i);
                MangaManager.PageEntry pe = currentPages.get(i);
                if (bytes == null && pe.localFile) {
                    bytes = readLocalFileBytes(pe.url);
                } else if (bytes == null && !pe.localFile && pe.url.startsWith("http")) {
                    WebResourceResponse resp = fetchPageImageResponse(pe.url, pe.headers);
                    if (resp != null) bytes = readAllBytes(resp.getData());
                    if (bytes != null) pageBytesCache.put(i, bytes);
                }
                if (bytes != null) triggerPageTranslation(gen, i, bytes);
            }
        });
    }

    private void triggerPageTranslation(int gen, int pageIdx, byte[] imageBytes) {
        if (!MangaTranslator.isEnabled() || imageBytes == null || imageBytes.length == 0) return;
        if (donePages.contains(pageIdx) || !inFlightPages.add(pageIdx)) return;
        runOnUiThread(this::refreshTranslateButtons);
        final String key = chapterTrKey();
        MangaTranslator.translateAsync(key, pageIdx, imageBytes, MangaTranslator.sourceScript(), "", res -> runOnUiThread(() -> {
            inFlightPages.remove(pageIdx);
            if (isFinishing() || gen != loadGen || webView == null) return;
            if (res == null) {
                refreshTranslateButtons();
                return;
            }
            if (!res.missingPacks.isEmpty() && res.bubbleCount == 0) {
                promptDownloadMissingPacks(res.missingPacks);
                refreshTranslateButtons();
                return;
            }
            if (res.netFailed) {
                refreshTranslateButtons();
                return;
            }
            donePages.add(pageIdx);
            if (!res.imagePath.isEmpty()) {
                totalTranslatedBubbles += Math.max(1, res.bubbleCount);
                String vUrl = buildTrVirtualUrl(key, pageIdx);
                webView.evaluateJavascript("window.applyTranslatedImage && window.applyTranslatedImage(" + pageIdx + ",\"" + escapeJs(vUrl) + "\");", null);
            } else if (res.bubbleCount > 0) {
                totalTranslatedBubbles += res.bubbleCount;
                webView.evaluateJavascript("window.applyTranslation && window.applyTranslation(" + pageIdx + "," + res.json + ");", null);
            }
            refreshTranslateButtons();
        }));
    }

    private static byte[] readAllBytes(InputStream is) {
        if (is == null) return null;
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 15 * 1024 * 1024) return null;
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readLocalFileBytes(String uriStr) {
        try {
            String path = uriStr.startsWith("file://") ? Uri.parse(uriStr).getPath() : uriStr;
            if (path == null) return null;
            File f = new File(path);
            if (!f.exists() || f.length() == 0 || f.length() > 15 * 1024 * 1024) return null;
            try (FileInputStream fis = new FileInputStream(f)) {
                return readAllBytes(fis);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private TextView pillText(String s, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return tv;
    }

    private TextView actionChip(String label, int bg, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(12);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine();
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setPadding(dp(10), dp(8), dp(10), dp(8));
        tv.setBackground(Home.rounded(bg, dp(10)));
        tv.setFocusable(true);
        tv.setClickable(true);
        tv.setOnClickListener(click);
        return tv;
    }

    private int dp(float v) { return Home.dp(this, v); }

    private static String nz(String s, String def) { return s == null || s.isEmpty() ? def : s; }

    private static String escapeJs(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"").replace("'", "\\'");
    }
}
