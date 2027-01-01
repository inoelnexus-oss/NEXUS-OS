package me.champdev.weblock;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Inicio de sesión oficial en Google / YouTube dentro de un WebView limpio con User-Agent de Chrome
 * (sin token '; wv') para capturar cookies de sesión reales y habilitar Suscripciones, Canales,
 * Historial, Ver Más Tarde y Para Ti sin anuncios dentro de NEXUS Tube.
 */
public class YouTubeAuthActivity extends Activity {

    private static final String LOGIN_URL =
        "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true&continue=https%3A%2F%2Fm.youtube.com%2F";
    static final String CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private WebView web;
    private ProgressBar progress;
    private TextView saveBtn, statusTv;
    private boolean finishedAuth;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Home.BG);
        getWindow().setNavigationBarColor(Home.BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(
                insets.getSystemWindowInsetLeft(),
                insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),
                insets.getSystemWindowInsetBottom()
            );
            return insets.consumeSystemWindowInsets();
        });

        // Header bar
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(Home.NAV);
        top.setPadding(dp(8), dp(8), dp(10), dp(8));

        ImageView closeBtn = new ImageView(this);
        closeBtn.setImageResource(R.drawable.ic_p_close);
        closeBtn.setColorFilter(Color.WHITE);
        closeBtn.setContentDescription(App.t(R.string.home_close));
        closeBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        closeBtn.setMinimumWidth(dp(48));
        closeBtn.setMinimumHeight(dp(48));
        closeBtn.setBackground(cardBg(Home.CARD, Home.BORDER, dp(20)));
        closeBtn.setOnClickListener(v -> {
            setResult(RESULT_CANCELED);
            finish();
        });
        top.addView(closeBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(dp(10), 0, dp(8), 0);
        TextView title = new TextView(this);
        title.setText(R.string.yt_login_title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(15f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        titleCol.addView(title);

        statusTv = new TextView(this);
        statusTv.setText("Inicia sesión en Google/YouTube para sincronizar suscripciones");
        statusTv.setTextColor(Home.MUTED);
        statusTv.setTextSize(11f);
        titleCol.addView(statusTv);
        top.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));

        saveBtn = new TextView(this);
        saveBtn.setText("Guardar Sesión");
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setTextSize(12f);
        saveBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        saveBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        saveBtn.setMinHeight(dp(48));
        saveBtn.setGravity(Gravity.CENTER);
        saveBtn.setBackground(cardBg(0xFF16A34A, 0xFF4ADE80, dp(16)));
        saveBtn.setOnClickListener(v -> completeIfReady(true));
        top.addView(saveBtn);

        root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setIndeterminate(false);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setUserAgentString(CHROME_UA);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);
        PasswordVault.restoreWebCookiesIfNeeded(this, false);

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progress.setProgress(newProgress);
                progress.setVisibility(newProgress < 100 ? View.VISIBLE : View.GONE);
            }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = request.getUrl() != null ? request.getUrl().toString() : "";
                if (u.startsWith("http://") || u.startsWith("https://")) return false;
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url != null) checkAuthState(url, false);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                CookieManager.getInstance().flush();
                if (url != null) {
                    PasswordVault.snapshotWebCookies(YouTubeAuthActivity.this, url);
                    checkAuthState(url, true);
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                if (url != null) checkAuthState(url, false);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                if (view == web) {
                    try {
                        ViewGroup parent = (ViewGroup) view.getParent();
                        if (parent != null) parent.removeView(view);
                        view.setWebViewClient(new WebActivity.SafeEmptyWebViewClient());
                        view.destroy();
                    } catch (Throwable ignored) { }
                    web = null;
                }
                if (!isFinishing()) {
                    setResult(RESULT_CANCELED);
                    finish();
                }
                return true;
            }
        });

        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        web.loadUrl(LOGIN_URL);
    }

    private void checkAuthState(String url, boolean onFinish) {
        if (finishedAuth) return;
        boolean onYt = url.contains("://m.youtube.com") || url.contains("://www.youtube.com");
        boolean logged = YouTubeEngine.isLoggedIn();
        if (logged) {
            statusTv.setText("✓ Sesión detectada — pulsa Guardar o espera un instante");
            statusTv.setTextColor(0xFF4ADE80);
            if (onYt && onFinish) {
                completeIfReady(false);
            }
        }
    }

    private void completeIfReady(boolean manualTap) {
        if (finishedAuth) return;
        CookieManager.getInstance().flush();
        PasswordVault.snapshotWebCookies(this, "https://www.youtube.com/");
        PasswordVault.snapshotWebCookies(this, "https://accounts.google.com/");
        if (!YouTubeEngine.isLoggedIn()) {
            if (manualTap) {
                Toast.makeText(this, "Completa el inicio de sesión en Google primero", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        finishedAuth = true;
        statusTv.setText("Sincronizando perfil y suscribiendo a @InoelNexus…");
        App.io.execute(() -> {
            YouTubeEngine.AccountInfo info = YouTubeEngine.fetchAccountInfo(true);
            boolean inoelSub = YouTubeEngine.autoSubscribeInoelNexus();
            try {
                YouTubeEngine.fetchInoelNexusVideos(false);
                YouTubeEngine.fetchInoelNexusVideos(true);
            } catch (Throwable ignored) { }
            runOnUiThread(() -> {
                String who = info.name.isEmpty() ? "" : " (" + info.name + ")";
                String suffix = inoelSub ? " · ✓ Suscrito a @InoelNexus" : "";
                Toast.makeText(this, App.t(R.string.yt_login_done) + who + suffix, Toast.LENGTH_LONG).show();
                setResult(RESULT_OK);
                finish();
            });
        });
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        try {
            CookieManager.getInstance().flush();
            PasswordVault.snapshotWebCookies(this, "https://www.youtube.com/");
        } catch (Throwable ignored) { }
        if (web != null) {
            try {
                web.stopLoading();
                web.setWebViewClient(new WebActivity.SafeEmptyWebViewClient());
                web.setWebChromeClient(null);
                ViewGroup parent = (ViewGroup) web.getParent();
                if (parent != null) parent.removeView(web);
                web.destroy();
            } catch (Throwable ignored) { }
            web = null;
        }
        super.onDestroy();
    }

    private android.graphics.drawable.GradientDrawable cardBg(int color, int stroke, int rad) {
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(color);
        gd.setStroke(dp(1), stroke);
        gd.setCornerRadius(rad);
        return gd;
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }
}
