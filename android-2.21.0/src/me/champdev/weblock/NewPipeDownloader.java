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
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static volatile NewPipeDownloader instance;

    static NewPipeDownloader getInstance() {
        if (instance == null) {
            synchronized (NewPipeDownloader.class) {
                if (instance == null) instance = new NewPipeDownloader();
            }
        }
        return instance;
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
        } catch (IOException directErr) {
            String host = safeHost(currentUrl);
            if (!isLocalHost(host) && Warp.state == Warp.State.ON && Warp.port > 0) {
                return executeWithRedirects(currentUrl, method, request.headers(), body, request.localization(), Warp.proxyFor(host));
            }
            throw directErr;
        }
    }

    private Response executeWithRedirects(
        String startUrl,
        String startMethod,
        Map<String, List<String>> reqHeaders,
        byte[] body,
        Localization localization,
        Proxy proxy
    ) throws IOException, ReCaptchaException {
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
            boolean hasAcceptEncoding = false;
            boolean hasCookie = false;
            boolean hasAcceptLang = false;

            if (reqHeaders != null) {
                for (Map.Entry<String, List<String>> e : reqHeaders.entrySet()) {
                    String k = e.getKey();
                    if (k == null || e.getValue() == null || e.getValue().isEmpty()) continue;
                    if ("User-Agent".equalsIgnoreCase(k)) hasUa = true;
                    if ("Accept-Encoding".equalsIgnoreCase(k)) hasAcceptEncoding = true;
                    if ("Cookie".equalsIgnoreCase(k)) hasCookie = true;
                    if ("Accept-Language".equalsIgnoreCase(k)) hasAcceptLang = true;
                    if (e.getValue().size() == 1) {
                        conn.setRequestProperty(k, e.getValue().get(0));
                    } else {
                        StringBuilder joined = new StringBuilder();
                        for (int i = 0; i < e.getValue().size(); i++) {
                            if (i > 0) joined.append("; ");
                            joined.append(e.getValue().get(i));
                        }
                        conn.setRequestProperty(k, joined.toString());
                    }
                }
            }

            if (!hasUa) conn.setRequestProperty("User-Agent", DEFAULT_UA);
            if (!hasAcceptEncoding) conn.setRequestProperty("Accept-Encoding", "gzip, deflate");
            if (!hasAcceptLang) {
                String lang = localization != null && localization.getLanguageCode() != null
                    ? localization.getLanguageCode() : YouTubeEngine.defaultLangCode();
                conn.setRequestProperty("Accept-Language", lang + ",en;q=0.8");
            }
            if (!hasCookie && currentUrl.contains("youtube.com")) {
                String ytCookies = YouTubeEngine.cookiesForYouTube();
                if (!ytCookies.isEmpty()) {
                    conn.setRequestProperty("Cookie", ytCookies);
                } else {
                    conn.setRequestProperty("Cookie", "CONSENT=YES+cb; SOCS=CAI");
                }
            }

            if (payload != null && payload.length > 0 && ("POST".equals(method) || "PUT".equals(method))) {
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
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = stream.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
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
