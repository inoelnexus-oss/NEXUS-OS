package me.champdev.weblock;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

/**
 * Headless Chromium WebView JavaScript/TypeScript sandbox implementing the Seanime Goja runtime
 * contract (`fetch` via CORS-free native HTTP, `LoadDoc`/`Doc` goquery + cheerio `:contains` DOM API,
 * `CryptoJS`, `$store`, `$getUserPreference`, `$toString`, `$isOffline`, `$clone`, `Buffer`,
 * `FormData`, `URLSearchParams`, `console`, and bundled TypeScript compiler).
 */
final class SeanimeRuntime {
    private static final String TAG = "SeanimeRuntime";
    private static WebView web;
    private static volatile CompletableFuture<Void> readyFuture;
    private static volatile boolean tsLoaded;
    private static final AtomicInteger seq = new AtomicInteger(1);
    private static final ConcurrentHashMap<Integer, CompletableFuture<String>> pendingCalls = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ArrayDeque<String>> logs = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ConcurrentHashMap<String, String>> cookieJar = new ConcurrentHashMap<>();

    static void clearCookies() {
        cookieJar.clear();
    }

    static void storeCookiesFromHeaders(String urlStr, Map<String, List<String>> hdrs) {
        if (urlStr == null || hdrs == null) return;
        try {
            String host = new URL(urlStr).getHost();
            if (host == null || host.isEmpty()) return;
            host = host.toLowerCase(java.util.Locale.ROOT);
            for (Map.Entry<String, List<String>> e : hdrs.entrySet()) {
                if (e.getKey() == null || !"Set-Cookie".equalsIgnoreCase(e.getKey()) || e.getValue() == null) continue;
                ConcurrentHashMap<String, String> hostMap = cookieJar.computeIfAbsent(host, k -> new ConcurrentHashMap<>());
                for (String raw : e.getValue()) {
                    if (raw == null || raw.isEmpty()) continue;
                    int semi = raw.indexOf(';');
                    String nv = (semi >= 0 ? raw.substring(0, semi) : raw).trim();
                    int eq = nv.indexOf('=');
                    if (eq > 0) {
                        String name = nv.substring(0, eq).trim();
                        String val = nv.substring(eq + 1).trim();
                        if (val.isEmpty() || "deleted".equalsIgnoreCase(val)) hostMap.remove(name);
                        else hostMap.put(name, val);
                    }
                }
            }
        } catch (Throwable ignored) { }
    }

    static String cookieHeaderForUrl(String urlStr) {
        if (urlStr == null) return "";
        try {
            String host = new URL(urlStr).getHost();
            if (host == null || host.isEmpty()) return "";
            host = host.toLowerCase(java.util.Locale.ROOT);
            ConcurrentHashMap<String, String> hostMap = cookieJar.get(host);
            if (hostMap == null || hostMap.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : hostMap.entrySet()) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** De-obfuscates Dean Edwards P.A.C.K.E.R. JS snippets (`eval(function(p,a,c,k,e,d){...})`). */
    static String unpackPacker(String packedSource) {
        if (packedSource == null || packedSource.isEmpty()) return "";
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "\\}\\('(.*?)',\\s*(\\d+),\\s*(\\d+),\\s*'([^']*)'\\.split\\('\\|'\\)",
                java.util.regex.Pattern.DOTALL).matcher(packedSource);
            if (!m.find()) return "";
            String payload = m.group(1).replace("\\'", "'").replace("\\\\", "\\");
            int radix = Integer.parseInt(m.group(2));
            int count = Integer.parseInt(m.group(3));
            String[] sym = m.group(4).split("\\|", -1);
            if (radix <= 1 || count <= 0) return payload;
            java.util.regex.Matcher wordM = java.util.regex.Pattern.compile("\\b\\w+\\b").matcher(payload);
            StringBuffer out = new StringBuffer();
            while (wordM.find()) {
                String token = wordM.group();
                int idx = parseBaseN(token, radix);
                String rep = (idx >= 0 && idx < sym.length && idx < count && !sym[idx].isEmpty()) ? sym[idx] : token;
                wordM.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(rep));
            }
            wordM.appendTail(out);
            return out.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static int parseBaseN(String s, int radix) {
        if (s == null || s.isEmpty()) return -1;
        int val = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            int d;
            if (ch >= '0' && ch <= '9') d = ch - '0';
            else if (ch >= 'a' && ch <= 'z') d = 10 + (ch - 'a');
            else if (ch >= 'A' && ch <= 'Z') d = 36 + (ch - 'A');
            else return -1;
            if (d >= radix) return -1;
            val = val * radix + d;
        }
        return val;
    }

    static List<String> logsFor(String extId) {
        ArrayDeque<String> q = logs.get(extId);
        if (q == null) return java.util.Collections.emptyList();
        synchronized (q) { return new ArrayList<>(q); }
    }

    static void clearLogs(String extId) {
        ArrayDeque<String> q = logs.get(extId);
        if (q != null) synchronized (q) { q.clear(); }
    }

    private static void addLog(String extId, String level, String msg) {
        if (extId == null || extId.isEmpty()) extId = "_global";
        ArrayDeque<String> q = logs.computeIfAbsent(extId, k -> new ArrayDeque<>());
        String stamp = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date());
        synchronized (q) {
            q.addLast(stamp + " [" + level + "] " + msg);
            while (q.size() > 150) q.removeFirst();
        }
    }

    /** Ensures the headless WebView + Seanime compatibility layer is initialized. Safe to call off main thread. */
    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    static void ensureReady() throws Exception {
        CompletableFuture<Void> f;
        synchronized (SeanimeRuntime.class) {
            if (readyFuture != null && !readyFuture.isCompletedExceptionally()) {
                f = readyFuture;
            } else {
                f = new CompletableFuture<>();
                readyFuture = f;
                App.main.post(() -> {
                    try {
                        if (web == null) {
                            web = new WebView(new ContextThemeWrapper(App.app.getApplicationContext(), R.style.AppTheme));
                            WebSettings s = web.getSettings();
                            s.setJavaScriptEnabled(true);
                            s.setDomStorageEnabled(true);
                            s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
                            s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replace(" Version/4.0", ""));
                            web.addJavascriptInterface(new Bridge(), "SeanimeBridge");
                            web.setWebViewClient(new WebViewClient() {
                                @Override public void onPageFinished(WebView view, String url) {
                                    try {
                                        String crypto = readAsset("crypto-js.min.js");
                                        String shim = buildShimJs();
                                        view.evaluateJavascript(crypto + "\n" + shim, val -> f.complete(null));
                                    } catch (Throwable t) {
                                        f.completeExceptionally(t);
                                    }
                                }

                                @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                                    synchronized (SeanimeRuntime.class) {
                                        if (view == web) {
                                            web = null;
                                            tsLoaded = false;
                                            readyFuture = null;
                                        }
                                    }
                                    try {
                                        view.stopLoading();
                                        view.removeJavascriptInterface("SeanimeBridge");
                                        view.setWebViewClient(new WebActivity.SafeEmptyWebViewClient());
                                        view.destroy();
                                    } catch (Throwable ignored) { }
                                    f.completeExceptionally(new IllegalStateException("Seanime WebView renderer reset"));
                                    return true;
                                }
                            });
                            web.loadDataWithBaseURL("https://seanime.local/", "<!doctype html><html><head><meta charset='utf-8'></head><body></body></html>", "text/html", "utf-8", null);
                        } else {
                            f.complete(null);
                        }
                    } catch (Throwable t) {
                        f.completeExceptionally(t);
                    }
                });
            }
        }
        f.get(15, TimeUnit.SECONDS);
    }

    /** Transpiles TypeScript extension source into ES2020 JavaScript using bundled typescript.js.gz. */
    static String transpileTypeScript(String tsSource) throws Exception {
        ensureReady();
        if (!tsLoaded) {
            CompletableFuture<Void> loadTs = new CompletableFuture<>();
            String tsCode = readGzipAsset("typescript.js.gz");
            App.main.post(() -> web.evaluateJavascript(tsCode + "\ntrue;", val -> {
                tsLoaded = true;
                loadTs.complete(null);
            }));
            loadTs.get(25, TimeUnit.SECONDS);
        }
        String wrapped = "JSON.stringify((function(){"
            + "var out = ts.transpileModule(" + JSONObject.quote(tsSource) + ", {"
            + "compilerOptions: { target: 7, module: 1, allowJs: true, esModuleInterop: true, removeComments: false }"
            + "});"
            + "return { js: out.outputText };"
            + "})())";
        CompletableFuture<String> res = new CompletableFuture<>();
        App.main.post(() -> web.evaluateJavascript(wrapped, raw -> {
            try {
                String unquoted = new org.json.JSONTokener(raw).nextValue().toString();
                String js = new JSONObject(unquoted).getString("js");
                res.complete(js);
            } catch (Throwable t) {
                res.completeExceptionally(t);
            }
        }));
        return res.get(20, TimeUnit.SECONDS);
    }

    private static String normalizeJsExports(String js) {
        if (js == null) return "";
        return js
            .replaceAll("(?m)^\\s*export\\s+default\\s+", "module.exports = ")
            .replaceAll("(?m)^\\s*export\\s+(?=(async\\s+)?(class|function|const|let|var)\\b)", "");
    }

    /** Loads (or reloads) an extension's compiled JavaScript into its isolated `window.__snProviders[extId]` slot. */
    static void loadExtension(String extId, String compiledJs) throws Exception {
        ensureReady();
        String safeJs = normalizeJsExports(compiledJs);
        String code = "(function(){"
            + "var extId = " + JSONObject.quote(extId) + ";"
            + "var console = __snMakeConsole(extId);"
            + "var $store = __snMakeStore(extId);"
            + "var $getUserPreference = function(k){ return __snGetPref(extId, k); };"
            + "var module = { exports: {} };"
            + "var exports = module.exports;"
            + "try {\n" + safeJs + "\n"
            + "var inst = null;"
            + "if (typeof Provider === 'function') inst = new Provider();"
            + "else if (typeof Provider === 'object' && Provider) inst = Provider;"
            + "else if (module.exports && typeof module.exports.Provider === 'function') inst = new module.exports.Provider();"
            + "else if (module.exports && typeof module.exports.default === 'function') inst = new module.exports.default();"
            + "else if (module.exports && typeof module.exports.getStreams === 'function' && !module.exports.search && !module.exports.listAnime && !module.exports.listManga) inst = __snWrapNuvio(module.exports, {});"
            + "else if (typeof getStreams === 'function' && typeof Provider === 'undefined' && typeof DefaultExtension === 'undefined') inst = __snWrapNuvio({ getStreams: getStreams }, {});"
            + "else if (typeof module.exports === 'function') inst = new module.exports();"
            + "else if (module.exports && typeof module.exports === 'object' && Object.keys(module.exports).length) inst = module.exports;"
            + "else if (typeof DefaultExtension === 'function') inst = __snWrapMangayomi(DefaultExtension, {});"
            + "if (!inst) throw new Error('Provider class/export not found');"
            + "window.__snProviders[extId] = inst;"
            + "return 'OK';"
            + "} catch(e) { console.error(String(e && e.stack ? e.stack : e)); throw e; }"
            + "})();";
        CompletableFuture<String> fut = new CompletableFuture<>();
        int callId = seq.getAndIncrement();
        pendingCalls.put(callId, fut);
        String driver = "(function(){"
            + "try { var r = (function(){ return " + code + " })(); SeanimeBridge.onCallDone(" + callId + ", true, JSON.stringify({ok:true})); }"
            + "catch(e) { SeanimeBridge.onCallDone(" + callId + ", false, String(e && e.message ? e.message : e)); }"
            + "})();";
        App.main.post(() -> web.evaluateJavascript(driver, null));
        String out = fut.get(15, TimeUnit.SECONDS);
        if (out != null && out.startsWith("__ERR__:")) throw new RuntimeException(out.substring(8));
    }

    /** Calls any sync or async method on an extension's Provider instance and returns serialized JSON string result. */
    static String callProvider(SeanimeExtensions.Extension ext, String method, JSONArray args, long timeoutMs) throws Exception {
        ensureReady();
        if (ext == null || !ext.enabled) throw new IllegalStateException("Extensión desactivada");
        // Ensure extension is loaded into the WebView instance
        String js = normalizeJsExports(SeanimeExtensions.compiledJs(ext));
        if (js.isEmpty()) throw new IllegalStateException("Código de extensión vacío");

        int callId = seq.getAndIncrement();
        CompletableFuture<String> fut = new CompletableFuture<>();
        pendingCalls.put(callId, fut);

        String ensureLoaded = "if (!window.__snProviders[" + JSONObject.quote(ext.id) + "]) {"
            + "var extId = " + JSONObject.quote(ext.id) + ";"
            + "var console = __snMakeConsole(extId);"
            + "var $store = __snMakeStore(extId);"
            + "var $getUserPreference = function(k){ return __snGetPref(extId, k); };"
            + "var module = { exports: {} }; var exports = module.exports;\n"
            + js + "\n"
            + "var inst = null;"
            + "if (typeof Provider === 'function') inst = new Provider();"
            + "else if (typeof Provider === 'object' && Provider) inst = Provider;"
            + "else if (module.exports && typeof module.exports.Provider === 'function') inst = new module.exports.Provider();"
            + "else if (module.exports && typeof module.exports.default === 'function') inst = new module.exports.default();"
            + "else if (module.exports && typeof module.exports.getStreams === 'function' && !module.exports.search && !module.exports.listAnime && !module.exports.listManga) inst = __snWrapNuvio(module.exports, {});"
            + "else if (typeof getStreams === 'function' && typeof Provider === 'undefined' && typeof DefaultExtension === 'undefined') inst = __snWrapNuvio({ getStreams: getStreams }, {});"
            + "else if (typeof module.exports === 'function') inst = new module.exports();"
            + "else if (module.exports && typeof module.exports === 'object' && Object.keys(module.exports).length) inst = module.exports;"
            + "else if (typeof DefaultExtension === 'function') inst = __snWrapMangayomi(DefaultExtension, {});"
            + "window.__snProviders[extId] = inst;"
            + "}";

        String driver = "(async function(){"
            + "var cid = " + callId + ";"
            + "var extId = " + JSONObject.quote(ext.id) + ";"
            + "try {"
            + ensureLoaded
            + "var p = window.__snProviders[extId];"
            + "if (!p || typeof p[" + JSONObject.quote(method) + "] !== 'function') throw new Error('Método no disponible: " + method + "');"
            + "var args = " + (args == null ? "[]" : args.toString()) + ";"
            + "var out = await Promise.resolve(p[" + JSONObject.quote(method) + "].apply(p, args));"
            + "SeanimeBridge.onCallDone(cid, true, JSON.stringify(out === undefined ? null : out));"
            + "} catch(e) {"
            + "var msg = e && e.stack ? e.stack : String(e);"
            + "__snMakeConsole(extId).error('" + method + ": ' + msg);"
            + "SeanimeBridge.onCallDone(cid, false, String(e && e.message ? e.message : e));"
            + "}"
            + "})();";

        App.main.post(() -> web.evaluateJavascript(driver, null));
        String result = fut.get(timeoutMs, TimeUnit.MILLISECONDS);
        if (result != null && result.startsWith("__ERR__:")) throw new RuntimeException(result.substring(8));
        return result;
    }

    /** Executes Nuvio-compatible JS scraper `getStreams(tmdbId, mediaType, season, episode)`. */
    static String callNuvioStreams(SeanimeExtensions.Extension ext, String tmdbId, String mediaType, int season, int episode, long timeoutMs) throws Exception {
        JSONArray args = new JSONArray()
            .put(tmdbId == null ? "" : tmdbId)
            .put(mediaType == null || mediaType.isEmpty() ? "movie" : mediaType)
            .put(Math.max(1, season))
            .put(Math.max(1, episode));
        return callProvider(ext, "getStreams", args, timeoutMs);
    }

    public static final class Bridge {
        @JavascriptInterface
        public void onCallDone(int callId, boolean ok, String payload) {
            CompletableFuture<String> fut = pendingCalls.remove(callId);
            if (fut == null) return;
            fut.complete(ok ? payload : "__ERR__:" + payload);
        }

        @JavascriptInterface
        public void log(String extId, String level, String msg) {
            addLog(extId, level, msg);
        }

        @JavascriptInterface
        public String getUserPreference(String extId, String key) {
            return SeanimeExtensions.getPref(extId, key);
        }

        @JavascriptInterface
        public String storeGet(String extId, String key) {
            SharedPreferences p = App.app.getSharedPreferences("sn_store_" + safeKey(extId), Context.MODE_PRIVATE);
            return p.getString(key, null);
        }

        @JavascriptInterface
        public void storeSet(String extId, String key, String val) {
            SharedPreferences p = App.app.getSharedPreferences("sn_store_" + safeKey(extId), Context.MODE_PRIVATE);
            p.edit().putString(key, val).apply();
        }

        @JavascriptInterface
        public boolean storeHas(String extId, String key) {
            SharedPreferences p = App.app.getSharedPreferences("sn_store_" + safeKey(extId), Context.MODE_PRIVATE);
            return p.contains(key);
        }

        @JavascriptInterface
        public void storeDelete(String extId, String key) {
            SharedPreferences p = App.app.getSharedPreferences("sn_store_" + safeKey(extId), Context.MODE_PRIVATE);
            p.edit().remove(key).apply();
        }

        @JavascriptInterface
        public void storeClear(String extId) {
            SharedPreferences p = App.app.getSharedPreferences("sn_store_" + safeKey(extId), Context.MODE_PRIVATE);
            p.edit().clear().apply();
        }

        @JavascriptInterface
        public void httpRequest(int reqId, String urlStr, String method, String headersJson, String body, int timeoutMs) {
            final int effTimeout = timeoutMs <= 0 ? 15000 : timeoutMs;
            App.io.execute(() -> {
                JSONObject res = new JSONObject();
                try {
                    if (MangaDexApi.isAuthAllowedHost(urlStr)) {
                        MangaDexApi.throttle();
                    }
                    String curUrl = urlStr;
                    String curMethod = (method == null || method.isEmpty()) ? "GET" : method.toUpperCase(java.util.Locale.ROOT);
                    String curBody = body;
                    HttpURLConnection c = null;
                    int code = 0;
                    // Follow redirects manually too (handles http <-> https redirects + cookie jar)
                    for (int hops = 0; hops < 6; hops++) {
                        Proxy proxy = Proxy.NO_PROXY;
                        c = (HttpURLConnection) new URL(curUrl).openConnection(proxy);
                        c.setInstanceFollowRedirects(false);
                        c.setConnectTimeout(Math.min(effTimeout, 15000));
                        c.setReadTimeout(effTimeout);
                        c.setRequestMethod(curMethod);
                        boolean hasUa = false;
                        boolean hasCookie = false;
                        if (headersJson != null && !headersJson.isEmpty()) {
                            JSONObject h = new JSONObject(headersJson);
                            for (Iterator<String> it = h.keys(); it.hasNext(); ) {
                                String k = it.next();
                                String v = h.optString(k);
                                if ("Authorization".equalsIgnoreCase(k) && !MangaDexApi.isAuthAllowedHost(curUrl)) continue;
                                if (k.equalsIgnoreCase("User-Agent")) hasUa = true;
                                if (k.equalsIgnoreCase("Cookie")) hasCookie = true;
                                c.setRequestProperty(k, v);
                            }
                        }
                        if (!hasCookie) {
                            String jarCookie = cookieHeaderForUrl(curUrl);
                            if (!jarCookie.isEmpty()) c.setRequestProperty("Cookie", jarCookie);
                        }
                        if (!hasUa) {
                            if (curUrl != null && curUrl.contains("mangadex.org")) {
                                c.setRequestProperty("User-Agent", MangaDexApi.USER_AGENT);
                            } else {
                                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
                            }
                        }
                        c.setRequestProperty("Accept-Encoding", "gzip");
                        if (curBody != null && !curBody.isEmpty() && !"GET".equalsIgnoreCase(curMethod) && !"HEAD".equalsIgnoreCase(curMethod)) {
                            c.setDoOutput(true);
                            try (OutputStream os = c.getOutputStream()) {
                                os.write(curBody.getBytes(StandardCharsets.UTF_8));
                            }
                        }
                        code = c.getResponseCode();
                        storeCookiesFromHeaders(curUrl, c.getHeaderFields());
                        if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                            String loc = c.getHeaderField("Location");
                            if (loc == null || loc.isEmpty()) break;
                            curUrl = new URL(new URL(curUrl), loc).toString();
                            if (code == 301 || code == 302 || code == 303) {
                                curMethod = "GET";
                                curBody = null;
                            }
                            c.disconnect();
                            continue;
                        }
                        break;
                    }
                    InputStream rawIs = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    String ce = c.getHeaderField("Content-Encoding");
                    InputStream is = (rawIs != null && ce != null && ce.toLowerCase(java.util.Locale.ROOT).contains("gzip"))
                        ? new GZIPInputStream(rawIs) : rawIs;
                    byte[] rawBytes = is == null ? new byte[0] : readBytes(is);
                    String b64 = Base64.encodeToString(rawBytes, Base64.NO_WRAP);
                    JSONObject hdrs = new JSONObject();
                    Map<String, List<String>> hf = c.getHeaderFields();
                    if (hf != null) {
                        for (Map.Entry<String, List<String>> e : hf.entrySet()) {
                            if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty()) {
                                hdrs.put(e.getKey().toLowerCase(java.util.Locale.ROOT), String.join(", ", e.getValue()));
                            }
                        }
                    }
                    res.put("ok", code >= 200 && code < 300);
                    res.put("status", code);
                    res.put("statusText", String.valueOf(c.getResponseMessage()));
                    res.put("url", curUrl);
                    res.put("headers", hdrs);
                    res.put("bodyB64", b64);
                } catch (Exception e) {
                    // Fallback through WARP if direct failed and WARP is on
                    try {
                        if (Warp.state == Warp.State.ON && Warp.port > 0) {
                            HttpURLConnection c = Warp.open(urlStr);
                            c.setRequestMethod(method == null || method.isEmpty() ? "GET" : method.toUpperCase(java.util.Locale.ROOT));
                            if (headersJson != null && !headersJson.isEmpty()) {
                                JSONObject h = new JSONObject(headersJson);
                                for (Iterator<String> it = h.keys(); it.hasNext(); ) { String k = it.next(); c.setRequestProperty(k, h.optString(k)); }
                            }
                            if (body != null && !body.isEmpty() && !"GET".equalsIgnoreCase(c.getRequestMethod())) {
                                c.setDoOutput(true);
                                try (OutputStream os = c.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
                            }
                            int code = c.getResponseCode();
                            InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
                            byte[] rawBytes = is == null ? new byte[0] : readBytes(is);
                            res.put("ok", code >= 200 && code < 300);
                            res.put("status", code);
                            res.put("statusText", String.valueOf(c.getResponseMessage()));
                            res.put("url", urlStr);
                            res.put("headers", new JSONObject());
                            res.put("bodyB64", Base64.encodeToString(rawBytes, Base64.NO_WRAP));
                        } else {
                            res.put("error", String.valueOf(e.getMessage()));
                        }
                    } catch (Exception e2) {
                        try { res.put("error", String.valueOf(e2.getMessage())); } catch (Exception ignored) { }
                    }
                }
                final String payload = res.toString();
                App.main.post(() -> {
                    if (web != null) web.evaluateJavascript("window.__snFetchDone(" + reqId + "," + payload + ")", null);
                });
            });
        }
    }

    private static String safeKey(String s) {
        return s == null ? "def" : s.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private static byte[] readBytes(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static String readAsset(String name) throws Exception {
        try (InputStream in = App.app.getAssets().open(name)) {
            return new String(readBytes(in), StandardCharsets.UTF_8);
        }
    }

    private static String readGzipAsset(String name) throws Exception {
        try (InputStream in = new GZIPInputStream(App.app.getAssets().open(name))) {
            return new String(readBytes(in), StandardCharsets.UTF_8);
        }
    }

    private static String buildShimJs() {
        return ""
            + "window.__snProviders = {};\n"
            + "window.__snFetchMap = {};\n"
            + "window.__snReqSeq = 1;\n"
            + "window.__snFetchDone = function(id, res) {\n"
            + "  var cb = window.__snFetchMap[id]; delete window.__snFetchMap[id];\n"
            + "  if (!cb) return;\n"
            + "  if (res && res.error) { cb.reject(new Error(res.error)); return; }\n"
            + "  var bin = res.bodyB64 ? Uint8Array.from(atob(res.bodyB64), function(c){ return c.charCodeAt(0); }) : new Uint8Array(0);\n"
            + "  var textVal = new TextDecoder('utf-8').decode(bin);\n"
            + "  var hdrs = res.headers || {};\n"
            + "  cb.resolve({\n"
            + "    ok: !!res.ok,\n"
            + "    status: res.status || 0,\n"
            + "    statusText: res.statusText || '',\n"
            + "    url: res.url || '',\n"
            + "    headers: Object.assign({\n"
            + "      get: function(k){ return hdrs[(k||'').toLowerCase()] || null; },\n"
            + "      has: function(k){ return Object.prototype.hasOwnProperty.call(hdrs, (k||'').toLowerCase()); },\n"
            + "      getSetCookie: function(){ var v = hdrs['set-cookie']; return v ? [v] : []; },\n"
            + "      entries: function(){ return Object.entries(hdrs); }\n"
            + "    }, hdrs),\n"
            + "    text: function(){ return Promise.resolve(textVal); },\n"
            + "    json: function(){ return Promise.resolve(JSON.parse(textVal)); },\n"
            + "    arrayBuffer: function(){ return Promise.resolve(bin.buffer); }\n"
            + "  });\n"
            + "};\n"
            + "window.fetch = function(url, init) {\n"
            + "  init = init || {};\n"
            + "  var method = (init.method || 'GET').toUpperCase();\n"
            + "  var hdrs = {};\n"
            + "  if (init.headers) {\n"
            + "    if (typeof init.headers.forEach === 'function') init.headers.forEach(function(v, k){ hdrs[k] = String(v); });\n"
            + "    else Object.keys(init.headers).forEach(function(k){ hdrs[k] = String(init.headers[k]); });\n"
            + "  }\n"
            + "  var body = '';\n"
            + "  if (init.body !== undefined && init.body !== null) {\n"
            + "    if (typeof URLSearchParams !== 'undefined' && init.body instanceof URLSearchParams) body = init.body.toString();\n"
            + "    else if (typeof FormData !== 'undefined' && init.body instanceof FormData) {\n"
            + "      var sp = new URLSearchParams();\n"
            + "      init.body.forEach(function(v, k){ sp.append(k, String(v)); });\n"
            + "      body = sp.toString();\n"
            + "    } else if (typeof init.body === 'string') body = init.body;\n"
            + "    else body = JSON.stringify(init.body);\n"
            + "  }\n"
            + "  var id = window.__snReqSeq++;\n"
            + "  return new Promise(function(resolve, reject) {\n"
            + "    window.__snFetchMap[id] = { resolve: resolve, reject: reject };\n"
            + "    SeanimeBridge.httpRequest(id, String(url), method, JSON.stringify(hdrs), body, init.timeout || 15000);\n"
            + "  });\n"
            + "};\n"
            + "window.__snMakeConsole = function(extId) {\n"
            + "  function emit(lvl, args) {\n"
            + "    var s = Array.prototype.map.call(args, function(a){ try { return typeof a === 'object' ? JSON.stringify(a) : String(a); } catch(e){ return String(a); } }).join(' ');\n"
            + "    SeanimeBridge.log(extId, lvl, s);\n"
            + "  }\n"
            + "  return {\n"
            + "    log: function(){ emit('INFO', arguments); },\n"
            + "    info: function(){ emit('INFO', arguments); },\n"
            + "    warn: function(){ emit('WARN', arguments); },\n"
            + "    error: function(){ emit('ERR', arguments); },\n"
            + "    debug: function(){ emit('DBG', arguments); }\n"
            + "  };\n"
            + "};\n"
            + "window.__snMakeStore = function(extId) {\n"
            + "  return {\n"
            + "    get: function(k){ var v = SeanimeBridge.storeGet(extId, String(k)); if (v == null) return undefined; try { return JSON.parse(v); } catch(e){ return v; } },\n"
            + "    set: function(k, v){ SeanimeBridge.storeSet(extId, String(k), JSON.stringify(v)); },\n"
            + "    has: function(k){ return SeanimeBridge.storeHas(extId, String(k)); },\n"
            + "    delete: function(k){ SeanimeBridge.storeDelete(extId, String(k)); },\n"
            + "    clear: function(){ SeanimeBridge.storeClear(extId); }\n"
            + "  };\n"
            + "};\n"
            + "window.__snGetPref = function(extId, k){ return SeanimeBridge.getUserPreference(extId, String(k)); };\n"
            + "window.$toString = function(v){ if (v === undefined || v === null) return ''; return typeof v === 'string' ? v : JSON.stringify(v); };\n"
            + "window.$isOffline = function(){ return false; };\n"
            + "window.$clone = function(v){ return v === undefined ? undefined : JSON.parse(JSON.stringify(v)); };\n"
            + "if (typeof window.Buffer === 'undefined') {\n"
            + "  window.Buffer = {\n"
            + "    from: function(input, enc) {\n"
            + "      var bytes;\n"
            + "      if (enc === 'base64') { var raw = atob(String(input)); bytes = new Uint8Array(raw.length); for (var i=0;i<raw.length;i++) bytes[i]=raw.charCodeAt(i); }\n"
            + "      else if (enc === 'hex') { var s = String(input); bytes = new Uint8Array(s.length/2); for (var i=0;i<bytes.length;i++) bytes[i]=parseInt(s.substr(i*2,2),16); }\n"
            + "      else if (input instanceof Uint8Array) bytes = input;\n"
            + "      else bytes = new TextEncoder().encode(String(input));\n"
            + "      bytes.toString = function(outEnc) {\n"
            + "        if (outEnc === 'base64') { var bin=''; for (var i=0;i<bytes.length;i++) bin+=String.fromCharCode(bytes[i]); return btoa(bin); }\n"
            + "        if (outEnc === 'hex') return Array.prototype.map.call(bytes, function(b){ return ('0'+b.toString(16)).slice(-2); }).join('');\n"
            + "        return new TextDecoder('utf-8').decode(bytes);\n"
            + "      };\n"
            + "      return bytes;\n"
            + "    },\n"
            + "    isBuffer: function(x){ return x instanceof Uint8Array; }\n"
            + "  };\n"
            + "}\n"
            // Goquery / Cheerio compatible LoadDoc & Doc
            + "window.LoadDoc = window.Doc = function(html) {\n"
            + "  var parser = new DOMParser();\n"
            + "  var s = String(html || '');\n"
            + "  var wrapped = /^\\s*<(tr|td|th|tbody|thead|tfoot)/i.test(s) ? '<table>' + s + '</table>' : s;\n"
            + "  var doc = parser.parseFromString(wrapped, 'text/html');\n"
            + "  function querySel(root, sel) {\n"
            + "    if (!sel) return [];\n"
            + "    var parts = String(sel).split(',');\n"
            + "    var out = [];\n"
            + "    parts.forEach(function(part) {\n"
            + "      part = part.trim(); if (!part) return;\n"
            + "      var mContains = part.match(/^(.*?):contains\\((['\"]?)(.*?)\\2\\)(.*)$/);\n"
            + "      if (mContains) {\n"
            + "        var base = mContains[1] || '*', needle = mContains[3], tail = mContains[4] || '';\n"
            + "        var cand = Array.prototype.slice.call(root.querySelectorAll(base));\n"
            + "        cand.forEach(function(el) {\n"
            + "          if ((el.textContent || '').indexOf(needle) >= 0) {\n"
            + "            if (tail) out = out.concat(querySel(el, tail.trim()));\n"
            + "            else out.push(el);\n"
            + "          }\n"
            + "        });\n"
            + "        return;\n"
            + "      }\n"
            + "      part = part.replace(/:first\\b/g, ':first-of-type').replace(/:last\\b/g, ':last-of-type');\n"
            + "      try { out = out.concat(Array.prototype.slice.call(root.querySelectorAll(part))); } catch(e){}\n"
            + "    });\n"
            + "    return out;\n"
            + "  }\n"
            + "  function Sel(els) {\n"
            + "    this._els = els || [];\n"
            + "    for (var i = 0; i < this._els.length; i++) this[i] = this._els[i];\n"
            + "  }\n"
            + "  Sel.prototype.length = function(){ return this._els.length; };\n"
            + "  Sel.prototype.size = function(){ return this._els.length; };\n"
            + "  Sel.prototype.get = function(idx){ return idx === undefined ? this._els.slice() : this._els[idx]; };\n"
            + "  Sel.prototype.toArray = function(){ return this._els.slice(); };\n"
            + "  Sel.prototype.first = function(){ return new Sel(this._els.length ? [this._els[0]] : []); };\n"
            + "  Sel.prototype.last = function(){ return new Sel(this._els.length ? [this._els[this._els.length - 1]] : []); };\n"
            + "  Sel.prototype.eq = function(i){ var e = this._els[i < 0 ? this._els.length + i : i]; return new Sel(e ? [e] : []); };\n"
            + "  Sel.prototype.find = function(q){ var res = []; this._els.forEach(function(e){ res = res.concat(querySel(e, q)); }); return new Sel(res); };\n"
            + "  Sel.prototype.children = function(q){ var res = []; this._els.forEach(function(e){ Array.prototype.forEach.call(e.children || [], function(c){ if (!q || c.matches(q)) res.push(c); }); }); return new Sel(res); };\n"
            + "  Sel.prototype.contents = function(){ var res = []; this._els.forEach(function(e){ res = res.concat(Array.prototype.slice.call(e.childNodes || [])); }); return new Sel(res); };\n"
            + "  Sel.prototype.parent = function(){ var res = []; this._els.forEach(function(e){ if (e.parentElement && res.indexOf(e.parentElement) < 0) res.push(e.parentElement); }); return new Sel(res); };\n"
            + "  Sel.prototype.parents = function(q){ var res = []; this._els.forEach(function(e){ var p = e.parentElement; while(p){ if ((!q || p.matches(q)) && res.indexOf(p)<0) res.push(p); p=p.parentElement; } }); return new Sel(res); };\n"
            + "  Sel.prototype.closest = function(q){ var res = []; this._els.forEach(function(e){ var c = e.closest ? e.closest(q) : null; if (c && res.indexOf(c) < 0) res.push(c); }); return new Sel(res); };\n"
            + "  Sel.prototype.next = function(){ var res = []; this._els.forEach(function(e){ if (e.nextElementSibling) res.push(e.nextElementSibling); }); return new Sel(res); };\n"
            + "  Sel.prototype.nextAll = function(q){ var res = []; this._els.forEach(function(e){ var n=e.nextElementSibling; while(n){ if((!q || (n.matches && n.matches(q))) && res.indexOf(n)<0) res.push(n); n=n.nextElementSibling; } }); return new Sel(res); };\n"
            + "  Sel.prototype.prev = function(){ var res = []; this._els.forEach(function(e){ if (e.previousElementSibling) res.push(e.previousElementSibling); }); return new Sel(res); };\n"
            + "  Sel.prototype.prevAll = function(q){ var res = []; this._els.forEach(function(e){ var p=e.previousElementSibling; while(p){ if((!q || (p.matches && p.matches(q))) && res.indexOf(p)<0) res.push(p); p=p.previousElementSibling; } }); return new Sel(res); };\n"
            + "  Sel.prototype.siblings = function(){ var res = []; this._els.forEach(function(e){ if (!e.parentElement) return; Array.prototype.forEach.call(e.parentElement.children, function(c){ if (c !== e && res.indexOf(c) < 0) res.push(c); }); }); return new Sel(res); };\n"
            + "  Sel.prototype.filter = function(fn){ if (typeof fn === 'string') return new Sel(this._els.filter(function(e){ return e.matches && e.matches(fn); })); return new Sel(this._els.filter(function(e, i){ return fn(i, new Sel([e])); })); };\n"
            + "  Sel.prototype.not = function(q){ if (typeof q === 'string') return new Sel(this._els.filter(function(e){ return !(e.matches && e.matches(q)); })); return this; };\n"
            + "  Sel.prototype.is = function(q){ return this._els.some(function(e){ return e.matches && e.matches(q); }); };\n"
            + "  Sel.prototype.has = function(q){ return new Sel(this._els.filter(function(e){ return querySel(e, q).length > 0; })); };\n"
            + "  Sel.prototype.hasClass = function(c){ return this._els.some(function(e){ return e.classList && e.classList.contains(c); }); };\n"
            + "  Sel.prototype.addClass = function(c){ this._els.forEach(function(e){ if(e.classList && c) c.split(/\\s+/).forEach(function(k){ if(k) e.classList.add(k); }); }); return this; };\n"
            + "  Sel.prototype.removeClass = function(c){ this._els.forEach(function(e){ if(e.classList && c) c.split(/\\s+/).forEach(function(k){ if(k) e.classList.remove(k); }); }); return this; };\n"
            + "  Sel.prototype.empty = function(){ this._els.forEach(function(e){ e.innerHTML=''; }); return this; };\n"
            + "  Sel.prototype.append = function(h){ this._els.forEach(function(e){ e.insertAdjacentHTML('beforeend', typeof h==='string'?h:(h&&h.outerHtml?h.outerHtml():'')); }); return this; };\n"
            + "  Sel.prototype.prepend = function(h){ this._els.forEach(function(e){ e.insertAdjacentHTML('afterbegin', typeof h==='string'?h:(h&&h.outerHtml?h.outerHtml():'')); }); return this; };\n"
            + "  Sel.prototype.textNodes = function(){ var out=[]; this._els.forEach(function(e){ Array.prototype.forEach.call(e.childNodes||[], function(n){ if(n.nodeType===3 && (n.nodeValue||'').trim()) out.push(n.nodeValue.trim()); }); }); return out; };\n"
            + "  Sel.prototype.text = function(){ return this._els.map(function(e){ return e.textContent || ''; }).join(''); };\n"
            + "  Sel.prototype.html = function(){ return this._els.length ? (this._els[0].innerHTML || '') : ''; };\n"
            + "  Sel.prototype.outerHtml = function(){ return this._els.length ? (this._els[0].outerHTML || '') : ''; };\n"
            + "  Sel.prototype.attr = function(k, v){ if(v!==undefined){ this._els.forEach(function(e){ if(e.setAttribute) e.setAttribute(k, String(v)); }); return this; } return this._els.length && this._els[0].getAttribute ? (this._els[0].getAttribute(k) || '') : ''; };\n"
            + "  Sel.prototype.prop = function(k){ return this.attr(k); };\n"
            + "  Sel.prototype.attrs = function(){ var o = {}; if (this._els.length && this._els[0].attributes) Array.prototype.forEach.call(this._els[0].attributes, function(a){ o[a.name] = a.value; }); return o; };\n"
            + "  Sel.prototype.data = function(k){ return k ? this.attr('data-' + k) : ''; };\n"
            + "  Sel.prototype.val = function(){ return this._els.length ? (this._els[0].value || this.attr('value')) : ''; };\n"
            + "  Sel.prototype.clone = function(){ return new Sel(this._els.map(function(e){ return e.cloneNode(true); })); };\n"
            + "  Sel.prototype.remove = function(q){ if (q) this.find(q)._els.forEach(function(e){ e.remove(); }); else this._els.forEach(function(e){ e.remove(); }); return this; };\n"
            + "  Sel.prototype.each = function(fn){ this._els.forEach(function(e, i){ fn(i, new Sel([e])); }); return this; };\n"
            + "  Sel.prototype.map = function(fn){ var arr = this._els.map(function(e, i){ return fn(i, new Sel([e])); }); arr.get = function(){ return this; }; return arr; };\n"
            + "  function $(q) {\n"
            + "    if (!q) return new Sel([]);\n"
            + "    if (q instanceof Sel) return q;\n"
            + "    if (q._els) return new Sel(q._els);\n"
            + "    if (typeof q === 'string') {\n"
            + "      if (q.trim().charAt(0) === '<') { var d = parser.parseFromString(q, 'text/html'); return new Sel(Array.prototype.slice.call(d.body.children)); }\n"
            + "      return new Sel(querySel(doc, q));\n"
            + "    }\n"
            + "    if (q.nodeType) return new Sel([q]);\n"
            + "    return new Sel([]);\n"
            + "  }\n"
            + "  var rootSel = new Sel(doc.body ? [doc.body] : [doc.documentElement]);\n"
            + "  Object.keys(Sel.prototype).forEach(function(m){ if (m !== 'length') $[m] = function(){ return rootSel[m].apply(rootSel, arguments); }; });\n"
            + "  $.html = function(){ return s; };\n"
            + "  return $;\n"
            + "};\n"
            // Mangayomi JS MProvider / Client / Document compatibility layer
            + "window.MProvider = class MProvider {\n"
            + "  constructor() { this.source = {}; }\n"
            + "  get supportsLatest() { return true; }\n"
            + "  getHeaders(url) { return {}; }\n"
            + "  async getPopular(page) { return { list: [], hasNextPage: false }; }\n"
            + "  async getLatestUpdates(page) { return { list: [], hasNextPage: false }; }\n"
            + "  async search(query, page, filters) { return { list: [], hasNextPage: false }; }\n"
            + "  async getDetail(url) { return { name: '', imageUrl: '', chapters: [] }; }\n"
            + "  async getPageList(url) { return []; }\n"
            + "  async getVideoList(url) { return []; }\n"
            + "};\n"
            + "window.Client = class Client {\n"
            + "  async get(url, headers) {\n"
            + "    var r = await fetch(url, { method: 'GET', headers: headers || {}, timeout: 12000 });\n"
            + "    var body = await r.text();\n"
            + "    return { statusCode: r.status, body: body, headers: r.headers, request: { url: r.url } };\n"
            + "  }\n"
            + "  async post(url, headers, body) {\n"
            + "    var h = headers || {}; var b = body;\n"
            + "    if (headers && !headers['Content-Type'] && typeof headers === 'object' && headers.body) { b = headers.body; h = headers.headers || {}; }\n"
            + "    var r = await fetch(url, { method: 'POST', headers: h, body: b, timeout: 12000 });\n"
            + "    var txt = await r.text();\n"
            + "    return { statusCode: r.status, body: txt, headers: r.headers, request: { url: r.url } };\n"
            + "  }\n"
            + "};\n"
            + "(function(){\n"
            + "  function MyEl(el) { this.el = el; }\n"
            + "  MyEl.prototype.select = function(q){ try { return Array.prototype.map.call(this.el.querySelectorAll(q), function(x){ return new MyEl(x); }); } catch(e){ return []; } };\n"
            + "  MyEl.prototype.selectFirst = function(q){ try { var x = this.el.querySelector(q); return x ? new MyEl(x) : null; } catch(e){ return null; } };\n"
            + "  MyEl.prototype.attr = function(k){ return this.el && this.el.getAttribute ? (this.el.getAttribute(k) || '') : ''; };\n"
            + "  Object.defineProperty(MyEl.prototype, 'text', { get: function(){ return this.el ? (this.el.textContent || '').trim() : ''; } });\n"
            + "  Object.defineProperty(MyEl.prototype, 'getHref', { get: function(){ return this.attr('href'); } });\n"
            + "  Object.defineProperty(MyEl.prototype, 'getSrc', { get: function(){ return this.attr('src') || this.attr('data-src') || this.attr('data-lazy-src'); } });\n"
            + "  Object.defineProperty(MyEl.prototype, 'outerHtml', { get: function(){ return this.el ? (this.el.outerHTML || '') : ''; } });\n"
            + "  window.Document = class Document {\n"
            + "    constructor(html) { this.doc = new DOMParser().parseFromString(String(html || ''), 'text/html'); }\n"
            + "    select(q) { try { return Array.prototype.map.call(this.doc.querySelectorAll(q), function(x){ return new MyEl(x); }); } catch(e){ return []; } }\n"
            + "    selectFirst(q) { try { var x = this.doc.querySelector(q); return x ? new MyEl(x) : null; } catch(e){ return null; } }\n"
            + "    xpathFirst(x) { return ''; }\n"
            + "  };\n"
            + "})();\n"
            + "window.__snWrapMangayomi = function(ExtCtor, meta) {\n"
            + "  var ext = new ExtCtor();\n"
            + "  ext.source = Object.assign({}, meta || {}, ext.source || {});\n"
            + "  return {\n"
            + "    getSettings: function(){ return { supportsMultiLanguage: true }; },\n"
            + "    search: async function(opts){\n"
            + "      var q = (opts && opts.query) ? String(opts.query).trim() : '';\n"
            + "      var page = (opts && opts.page) ? opts.page : 1;\n"
            + "      var res = q ? await ext.search(q, page, []) : await ext.getPopular(page);\n"
            + "      var arr = (res && res.list) ? res.list : [];\n"
            + "      return arr.map(function(m){ return { id: m.link || m.url || m.name, title: m.name || '', image: m.imageUrl || '', url: m.link || '' }; });\n"
            + "    },\n"
            + "    findChapters: async function(mangaUrl){\n"
            + "      var det = await ext.getDetail(mangaUrl);\n"
            + "      var chs = (det && det.chapters) ? det.chapters.slice() : [];\n"
            + "      function parseNum(s, idx) {\n"
            + "        var str = String(s || '');\n"
            + "        var m = /(?:cap(?:[íi]tulo)?|ch(?:apter)?|ep(?:isode)?|#)\\s*[:.\\-]?\\s*([0-9]+(?:\\.[0-9]+)?)/i.exec(str);\n"
            + "        if (m) return m[1];\n"
            + "        var m2 = /([0-9]+(?:\\.[0-9]+)?)/.exec(str.replace(/vol(?:ume)?\\s*\\.?\\s*[0-9]+/ig, ' '));\n"
            + "        return m2 ? m2[1] : String(idx + 1);\n"
            + "      }\n"
            + "      if (chs.length >= 2) {\n"
            + "        var f = parseFloat(parseNum(chs[0].name, 0));\n"
            + "        var l = parseFloat(parseNum(chs[chs.length - 1].name, chs.length - 1));\n"
            + "        if (!isNaN(f) && !isNaN(l) && f > l) chs.reverse();\n"
            + "      }\n"
            + "      return chs.map(function(c, i){ return { id: c.url || String(i), title: c.name || ('Cap. ' + (i+1)), chapter: parseNum(c.name, i), url: c.url || '', index: i }; });\n"
            + "    },\n"
            + "    findChapterPages: async function(chapUrl){\n"
            + "      var ps = await ext.getPageList(chapUrl);\n"
            + "      return (ps || []).map(function(p, i){ return typeof p === 'string' ? { url: p, index: i } : { url: p.url || p, headers: p.headers || {}, index: i }; });\n"
            + "    }\n"
            + "  };\n"
            + "};\n"
            // Nuvio / CloudStream JS scrapers (cheerio / crypto-js / P.A.C.K.E.R. unpacker / getStreams)
            + "window.process = window.process || { env: {} };\n"
            + "if (typeof window.AbortController === 'undefined') {\n"
            + "  window.AbortController = function(){ this.signal = { aborted: false, addEventListener: function(){}, removeEventListener: function(){} }; this.abort = function(){ this.signal.aborted = true; }; };\n"
            + "}\n"
            + "window.__snUnpack = function(packed) {\n"
            + "  try {\n"
            + "    var m = /\\}\\('([\\s\\S]*?)',\\s*(\\d+),\\s*(\\d+),\\s*'([^']*)'\\.split\\('\\|'\\)/.exec(String(packed || ''));\n"
            + "    if (!m) return '';\n"
            + "    var p = m[1].replace(/\\\\'/g, \"'\").replace(/\\\\\\\\/g, '\\\\');\n"
            + "    var a = parseInt(m[2], 10), c = parseInt(m[3], 10), k = m[4].split('|');\n"
            + "    var e = function(v){ return (v < a ? '' : e(parseInt(v / a))) + ((v = v % a) > 35 ? String.fromCharCode(v + 29) : v.toString(36)); };\n"
            + "    var d = {}; while (c--) d[e(c)] = k[c] || e(c);\n"
            + "    return p.replace(/\\b\\w+\\b/g, function(w){ return d[w] !== undefined ? d[w] : w; });\n"
            + "  } catch(err) { return ''; }\n"
            + "};\n"
            + "window.__snCheerio = { load: function(html){ return window.LoadDoc(html); } };\n"
            + "window.require = function(name) {\n"
            + "  var n = String(name || '').toLowerCase();\n"
            + "  if (n.indexOf('cheerio') >= 0) return window.__snCheerio;\n"
            + "  if (n.indexOf('crypto') >= 0) return window.CryptoJS || {};\n"
            + "  if (n.indexOf('node-fetch') >= 0 || n === 'fetch') return window.fetch;\n"
            + "  return {};\n"
            + "};\n"
            + "window.__snWrapNuvio = function(mod, meta) {\n"
            + "  return {\n"
            + "    isNuvio: true,\n"
            + "    getSettings: function(){ return { supportsMultiLanguage: true }; },\n"
            + "    getStreams: async function(tmdbId, mediaType, seasonNum, episodeNum) {\n"
            + "      var fn = typeof mod === 'function' ? mod : (mod && typeof mod.getStreams === 'function' ? mod.getStreams.bind(mod) : (mod && mod.default && typeof mod.default.getStreams === 'function' ? mod.default.getStreams.bind(mod.default) : null));\n"
            + "      if (!fn) return [];\n"
            + "      var res = await Promise.resolve(fn(String(tmdbId || ''), String(mediaType || 'movie'), Number(seasonNum || 1), Number(episodeNum || 1)));\n"
            + "      if (Array.isArray(res)) return res;\n"
            + "      if (res && Array.isArray(res.streams)) return res.streams;\n"
            + "      return [];\n"
            + "    }\n"
            + "  };\n"
            + "};\n";
    }

    static String getShimJsForTest() {
        return buildShimJs();
    }
}
