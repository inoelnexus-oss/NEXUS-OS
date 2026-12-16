package me.champdev.weblock;

import android.net.Uri;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.localization.Localization;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Custom NewPipeExtractor Downloader for NEXUS OS.
 * Bridges TeamNewPipe/NewPipeExtractor HTTP calls through NEXUS WARP proxy failover,
 * NetSpeedGuard 50 KB/s adaptive timeouts, and optional authenticated YouTube cookies.
 */
final class NewPipeDownloader extends Downloader {

    private static final String DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    private static volatile NewPipeDownloader instance;

    static NewPipeDownloader getInstance() {
        if (instance == null) {
            synchronized (NewPipeDownloader.class) {
                if (instance == null) instance = new NewPipeDownloader();
            }
        }
        return instance;
    }

    static String joinHeaderValues(String headerName, List<String> values) {
        if (values == null || values.isEmpty()) return "";
        if (values.size() == 1) return values.get(0);
        String sep = ("Cookie".equalsIgnoreCase(headerName) || "Set-Cookie".equalsIgnoreCase(headerName))
            ? "; " : ", ";
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) joined.append(sep);
            joined.append(values.get(i));
        }
        return joined.toString();
    }

    @Override
    public Response execute(Request request) throws IOException, ReCaptchaException {
        if (request == null || request.url() == null || request.url().isEmpty()) {
            throw new IOException("Empty request URL");
        }
        String currentUrl = request.url();
        String method = request.httpMethod() == null || request.httpMethod().isEmpty()
            ? "GET" : request.httpMethod().toUpperCase(Locale.US);
        byte[] body = request.dataToSend();

        try {
            return executeWithRedirects(currentUrl, method, request.headers(), body, request.localization(), Proxy.NO_PROXY);
        } catch (IOException | ReCaptchaException directErr) {
            String host = safeHost(currentUrl);
            if (!isLocalHost(host) && Warp.state == Warp.State.ON && Warp.port > 0) {
                return executeWithRedirects(currentUrl, method, request.headers(), body, request.localization(), Warp.proxyFor(host));
            }
            if (directErr instanceof ReCaptchaException) {
                throw (ReCaptchaException) directErr;
            }
            throw (IOException) directErr;
        }
    }

    static boolean shouldAttachYouTubeSessionCookies(
            String url, boolean nativeClient, boolean hasCookieHeader, boolean loggedIn) {
        if (!loggedIn || nativeClient || hasCookieHeader || url == null || url.isEmpty()) return false;
        String host = safeHost(url).toLowerCase(Locale.ROOT);
        if (host.isEmpty()) return false;
        return host.equals("youtube.com") || host.endsWith(".youtube.com") || host.equals("youtu.be");
    }

    private Response executeWithRedirects(
        String startUrl,
        String startMethod,
        Map<String, List<String>> reqHeaders,
        byte[] body,
        Localization localization,
        Proxy proxy
    ) throws IOException, ReCaptchaException {
        try {
            if (App.app != null) {
                PasswordVault.restoreWebCookiesIfNeeded(App.app, false);
            }
        } catch (Throwable ignored) { }

        String currentUrl = startUrl;
        String method = startMethod;
        byte[] payload = body;

        for (int hops = 0; hops < 6; hops++) {
            int cMs = NetSpeedGuard.connectTimeoutMs(6500);
            int rMs = NetSpeedGuard.readTimeoutMs(11000);
            HttpURLConnection conn = Warp.connect(currentUrl, proxy, cMs, rMs);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod(method);

            boolean hasUa = false;
            boolean hasAccept = false;
            boolean hasAcceptEncoding = false;
            boolean hasContentType = false;
            boolean hasCookie = false;
            boolean hasAcceptLang = false;
            boolean hasAuthHeader = false;
            boolean nativeClient = false;

            if (reqHeaders != null) {
                for (Map.Entry<String, List<String>> e : reqHeaders.entrySet()) {
                    String k = e.getKey();
                    if (k == null || e.getValue() == null || e.getValue().isEmpty()) continue;
                    String v = joinHeaderValues(k, e.getValue());
                    if ("User-Agent".equalsIgnoreCase(k)) {
                        hasUa = true;
                        v = v.replace("; wv)", ")").replace("; wv;", ";");
                        if (YouTubeEngine.isNativeAppUa(v)) nativeClient = true;
                    }
                    if ("X-YouTube-Client-Name".equalsIgnoreCase(k)) {
                        String cn = e.getValue().get(0);
                        if ("3".equals(cn) || "5".equals(cn) || "28".equals(cn)) nativeClient = true;
                    }
                    if ("Accept".equalsIgnoreCase(k)) hasAccept = true;
                    if ("Accept-Encoding".equalsIgnoreCase(k)) hasAcceptEncoding = true;
                    if ("Content-Type".equalsIgnoreCase(k)) hasContentType = true;
                    if ("Cookie".equalsIgnoreCase(k)) hasCookie = true;
                    if ("Accept-Language".equalsIgnoreCase(k)) hasAcceptLang = true;
                    if ("Authorization".equalsIgnoreCase(k)) hasAuthHeader = true;
                    conn.setRequestProperty(k, v);
                }
            }

            if (!hasUa) conn.setRequestProperty("User-Agent", DEFAULT_UA);
            if (!hasAccept) conn.setRequestProperty("Accept", "*/*");
            if (!hasAcceptEncoding) conn.setRequestProperty("Accept-Encoding", "gzip, deflate");
            if (!hasAcceptLang) {
                String lang = localization != null && localization.getLanguageCode() != null
                    ? localization.getLanguageCode() : YouTubeEngine.defaultLangCode();
                conn.setRequestProperty("Accept-Language", lang + ",en;q=0.8");
            }

            boolean loggedIn = false;
            String ytCookies = "";
            try {
                loggedIn = YouTubeEngine.isLoggedIn();
                if (loggedIn) ytCookies = YouTubeEngine.cookiesForYouTube();
            } catch (Throwable ignored) { }

            if (shouldAttachYouTubeSessionCookies(currentUrl, nativeClient, hasCookie, loggedIn && !ytCookies.isEmpty())) {
                conn.setRequestProperty("Cookie", ytCookies);
                if (!hasAuthHeader) {
                    String auth = YouTubeEngine.sapisidHashHeader(ytCookies);
                    if (!auth.isEmpty()) {
                        conn.setRequestProperty("Authorization", auth);
                        conn.setRequestProperty("X-Goog-AuthUser", "0");
                        conn.setRequestProperty("X-Origin", "https://www.youtube.com");
                    }
                }
            } else if (!hasCookie && !nativeClient && currentUrl.contains("youtube.com")
                && !currentUrl.contains("/youtubei/")
                && !currentUrl.contains("/api/")
                && !currentUrl.contains("/get_video_info")) {
                conn.setRequestProperty("Cookie", "CONSENT=YES+cb; SOCS=CAI");
            }

            if (payload != null && payload.length > 0 && ("POST".equals(method) || "PUT".equals(method))) {
                if (!hasContentType) {
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                }
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload);
                }
            }

            int code = conn.getResponseCode();
            String msg = conn.getResponseMessage();
            if (msg == null) msg = "";

            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc != null && !loc.trim().isEmpty()) {
                    URL resolved = new URL(new URL(currentUrl), loc.trim());
                    currentUrl = resolved.toString();
                    if (code == 301 || code == 302 || code == 303) {
                        method = "GET";
                        payload = null;
                    }
                    continue;
                }
            }

            if (code == 429) {
                conn.disconnect();
                throw new ReCaptchaException("reCaptcha Challenge requested", currentUrl);
            }

            Map<String, List<String>> respHeaders = new LinkedHashMap<>();
            Map<String, List<String>> rawHeaders = conn.getHeaderFields();
            if (rawHeaders != null) {
                for (Map.Entry<String, List<String>> e : rawHeaders.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        respHeaders.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
                    }
                }
            }

            String responseBody = readResponseBody(conn, code);
            String finalUrl = conn.getURL() != null ? conn.getURL().toString() : currentUrl;
            conn.disconnect();
            return new Response(code, msg, respHeaders, responseBody, finalUrl);
        }

        throw new IOException("Too many redirects for " + startUrl);
    }

    static String readStreamBounded(InputStream stream, int maxBytes) throws IOException {
        if (stream == null) return "";
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while (total < maxBytes && (n = in.read(buf, 0, Math.min(buf.length, maxBytes - total))) >= 0) {
                if (n > 0) {
                    out.write(buf, 0, n);
                    total += n;
                }
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String readResponseBody(HttpURLConnection conn, int code) throws IOException {
        InputStream in;
        if (code >= 400) {
            InputStream err = conn.getErrorStream();
            if (err == null) return "";
            String enc = conn.getContentEncoding();
            if (enc != null && enc.toLowerCase(Locale.ROOT).contains("gzip")) {
                in = new GZIPInputStream(err);
            } else if (enc != null && enc.toLowerCase(Locale.ROOT).contains("deflate")) {
                in = new InflaterInputStream(err);
            } else {
                in = err;
            }
        } else {
            in = NetSpeedGuard.openDecodedStream(conn);
        }
        return readStreamBounded(in, MAX_RESPONSE_BYTES);
    }

    private static String safeHost(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isLocalHost(String host) {
        return "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host);
    }
}
