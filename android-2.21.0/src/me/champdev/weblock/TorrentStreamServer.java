package me.champdev.weblock;

import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Localhost HTTP/1.1 byte-range streaming proxy backed by TorrentEngine.
 * Allows ExoPlayer to watch and seek a P2P torrent video while it is actively downloading.
 */
final class TorrentStreamServer {
    private static final String TAG = "TorrentStreamServer";
    private static final int CHUNK_SIZE = 64 * 1024;
    private static final int METADATA_WAIT_MS = 45_000;
    private static final int PIECE_WAIT_MS = 30_000;

    private static ServerSocket serverSocket;
    private static int port = -1;
    private static ExecutorService pool;
    private static final ConcurrentHashMap<String, AtomicInteger> ACTIVE_STREAMS = new ConcurrentHashMap<>();

    static synchronized int ensureStarted() throws IOException {
        if (serverSocket != null && !serverSocket.isClosed() && port > 0) return port;
        serverSocket = new ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"));
        port = serverSocket.getLocalPort();
        pool = Executors.newCachedThreadPool();
        Thread acceptThread = new Thread(() -> {
            while (serverSocket != null && !serverSocket.isClosed()) {
                try {
                    Socket s = serverSocket.accept();
                    pool.execute(() -> handleClient(s));
                } catch (IOException e) {
                    if (serverSocket != null && !serverSocket.isClosed()) {
                        Log.w(TAG, "accept error", e);
                    }
                    break;
                }
            }
        }, "nexus-torrent-http");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return port;
    }

    static String streamUrl(Downloads.Item it) throws IOException {
        int p = ensureStarted();
        String ext = (it.ext == null || it.ext.isEmpty()) ? "mkv" : it.ext.toLowerCase(Locale.ROOT);
        return "http://127.0.0.1:" + p + "/t/" + it.id + "." + ext;
    }

    static boolean isStreaming(String itemId) {
        if (itemId == null || itemId.isEmpty()) return false;
        AtomicInteger c = ACTIVE_STREAMS.get(itemId);
        return c != null && c.get() > 0;
    }

    private static void markOpen(String itemId) {
        ACTIVE_STREAMS.computeIfAbsent(itemId, k -> new AtomicInteger(0)).incrementAndGet();
    }

    private static void markClosed(String itemId, Downloads.Item it) {
        AtomicInteger c = ACTIVE_STREAMS.get(itemId);
        if (c == null) return;
        if (c.decrementAndGet() <= 0) {
            ACTIVE_STREAMS.remove(itemId);
            if (it != null && "done".equals(it.status) && it.out != null && it.out.startsWith("content://")) {
                App.io.execute(() -> {
                    try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
                    if (!isStreaming(itemId)) TorrentEngine.deleteItem(it);
                });
            }
        }
    }

    private static Downloads.Item findById(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Downloads.Item it : Downloads.list()) {
            if (id.equals(it.id)) return it;
        }
        return null;
    }

    private static void handleClient(Socket socket) {
        String trackedId = null;
        Downloads.Item trackedItem = null;
        try (Socket s = socket) {
            s.setTcpNoDelay(true);
            s.setSoTimeout(45_000);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
            OutputStream out = s.getOutputStream();

            String reqLine = in.readLine();
            if (reqLine == null || reqLine.isEmpty()) return;
            String[] parts = reqLine.split(" ");
            if (parts.length < 2) {
                sendSimple(out, "400 Bad Request", "Bad Request");
                return;
            }
            String method = parts[0].toUpperCase(Locale.ROOT);
            String path = parts[1];
            int qIdx = path.indexOf('?');
            if (qIdx >= 0) path = path.substring(0, qIdx);

            String rangeHeader = null;
            String line;
            while ((line = in.readLine()) != null && !line.isEmpty()) {
                int col = line.indexOf(':');
                if (col > 0 && line.substring(0, col).trim().equalsIgnoreCase("Range")) {
                    rangeHeader = line.substring(col + 1).trim();
                }
            }

            if (!path.startsWith("/t/")) {
                sendSimple(out, "404 Not Found", "Not Found");
                return;
            }
            String seg = URLDecoder.decode(path.substring(3), "UTF-8");
            int dot = seg.indexOf('.');
            String itemId = dot > 0 ? seg.substring(0, dot) : seg;
            Downloads.Item it = findById(itemId);
            if (it == null) {
                sendSimple(out, "404 Not Found", "Torrent not found");
                return;
            }
            trackedId = itemId;
            trackedItem = it;
            markOpen(itemId);

            // Wait for torrent metadata + initial target file creation (up to 45s)
            long metaDeadline = System.currentTimeMillis() + METADATA_WAIT_MS;
            File file = null;
            long totalLen = 0;
            while (System.currentTimeMillis() < metaDeadline) {
                if (it.stop || "paused".equals(it.status) || "failed".equals(it.status)) {
                    sendSimple(out, "503 Service Unavailable", "Torrent stopped");
                    return;
                }
                file = TorrentEngine.resolveFileForStreaming(it);
                totalLen = Math.max(it.total, file != null && file.exists() ? file.length() : 0);
                if (file != null && totalLen > 0 && ("done".equals(it.status) || TorrentEngine.ACTIVE.containsKey(it.id))) {
                    break;
                }
                try { Thread.sleep(200); } catch (InterruptedException e) { return; }
            }

            if (file == null || totalLen <= 0) {
                sendSimple(out, "504 Gateway Timeout", "Torrent metadata timeout");
                return;
            }

            long start = 0;
            long end = totalLen - 1;
            boolean hasRange = false;
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                hasRange = true;
                String spec = rangeHeader.substring(6).trim();
                int comma = spec.indexOf(',');
                if (comma >= 0) spec = spec.substring(0, comma).trim();
                int dash = spec.indexOf('-');
                if (dash >= 0) {
                    String sPart = spec.substring(0, dash).trim();
                    String ePart = spec.substring(dash + 1).trim();
                    if (sPart.isEmpty() && !ePart.isEmpty()) {
                        long suffix = Long.parseLong(ePart);
                        start = Math.max(0, totalLen - suffix);
                    } else {
                        if (!sPart.isEmpty()) start = Long.parseLong(sPart);
                        if (!ePart.isEmpty()) end = Math.min(totalLen - 1, Long.parseLong(ePart));
                    }
                }
            }

            if (start < 0 || start >= totalLen || start > end) {
                String hdr = "HTTP/1.1 416 Range Not Satisfiable\r\n"
                    + "Content-Range: bytes */" + totalLen + "\r\n"
                    + "Connection: close\r\n\r\n";
                out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            long contentLen = (end - start) + 1;
            String mime = Downloads.mimeOf(it.ext);
            if (mime == null || mime.isEmpty()) mime = "video/x-matroska";

            StringBuilder headers = new StringBuilder();
            headers.append(hasRange ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            headers.append("Content-Type: ").append(mime).append("\r\n");
            headers.append("Accept-Ranges: bytes\r\n");
            headers.append("Content-Length: ").append(contentLen).append("\r\n");
            if (hasRange) {
                headers.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(totalLen).append("\r\n");
            }
            headers.append("Connection: close\r\n\r\n");
            out.write(headers.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();

            if ("HEAD".equals(method)) return;

            byte[] buf = new byte[CHUNK_SIZE];
            long pos = start;
            long remaining = contentLen;
            while (remaining > 0) {
                int want = (int) Math.min(CHUNK_SIZE, remaining);
                boolean ready = TorrentEngine.awaitByteRange(it, pos, want, PIECE_WAIT_MS);
                if (!ready) return;

                File activeFile = TorrentEngine.resolveFileForStreaming(it);
                if (activeFile == null || !activeFile.exists()) return;

                int readNow = 0;
                try (RandomAccessFile raf = new RandomAccessFile(activeFile, "r")) {
                    raf.seek(pos);
                    readNow = raf.read(buf, 0, want);
                }
                if (readNow <= 0) {
                    try { Thread.sleep(150); } catch (InterruptedException e) { return; }
                    continue;
                }
                out.write(buf, 0, readNow);
                out.flush();
                pos += readNow;
                remaining -= readNow;
            }
        } catch (IOException ignored) {
            // Client closed socket (seek/stop/back) - normal for streaming players
        } catch (Throwable t) {
            Log.w(TAG, "stream error", t);
        } finally {
            if (trackedId != null) markClosed(trackedId, trackedItem);
        }
    }

    private static void sendSimple(OutputStream out, String status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + status + "\r\n"
            + "Content-Type: text/plain; charset=utf-8\r\n"
            + "Content-Length: " + b.length + "\r\n"
            + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }
}
