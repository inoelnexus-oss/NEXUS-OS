package me.champdev.weblock;

import android.net.Uri;
import android.os.Environment;
import android.util.Log;

import org.libtorrent4j.FileStorage;
import org.libtorrent4j.Priority;
import org.libtorrent4j.SessionManager;
import org.libtorrent4j.SessionParams;
import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.Sha1Hash;
import org.libtorrent4j.TorrentFlags;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.TorrentStatus;
import org.libtorrent4j.swig.settings_pack;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * In-app BitTorrent P2P download engine powered by libtorrent4j.
 * Downloads torrents locally (prioritizing the requested video/episode file) with DHT + trackers
 * so the user can watch completed torrents natively inside PlayerActivity without external apps.
 */
final class TorrentEngine {
    private static final String TAG = "TorrentEngine";

    private static final String[] TRACKERS = {
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.tiny-vps.com:6969/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://explodie.org:6969/announce",
        "https://tracker.tamersunion.org:443/announce"
    };

    private static final String VIDEO_EXTS = "mkv|mp4|webm|avi|mov|m4v|ts|m2ts|mts|3gp|flv|ogv";

    private static SessionManager session;
    static final ConcurrentHashMap<String, ActiveTorrent> ACTIVE = new ConcurrentHashMap<>();

    static final class ActiveTorrent {
        final Downloads.Item item;
        final TorrentHandle handle;
        final TorrentInfo info;
        final File saveDir;
        final String relPath;
        final long fileOffset;
        final long targetSize;
        final int pieceLen;
        final int firstPiece;
        final int lastPiece;
        volatile File cachedFile;

        ActiveTorrent(Downloads.Item item, TorrentHandle handle, TorrentInfo info, File saveDir, String relPath,
                      long fileOffset, long targetSize, int pieceLen, int firstPiece, int lastPiece) {
            this.item = item;
            this.handle = handle;
            this.info = info;
            this.saveDir = saveDir;
            this.relPath = relPath;
            this.fileOffset = fileOffset;
            this.targetSize = targetSize;
            this.pieceLen = pieceLen;
            this.firstPiece = firstPiece;
            this.lastPiece = lastPiece;
        }
    }

    private static synchronized SessionManager ensureSession() {
        if (session != null && session.isRunning()) return session;
        SessionManager sm = new SessionManager();
        SettingsPack sp = new SettingsPack();
        sp.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true);
        sp.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true);
        sp.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true);
        sp.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true);
        sp.setInteger(settings_pack.int_types.active_downloads.swigValue(), 4);
        sp.setInteger(settings_pack.int_types.active_limit.swigValue(), 16);
        sp.setInteger(settings_pack.int_types.connections_limit.swigValue(), 200);
        sp.setInteger(settings_pack.int_types.download_rate_limit.swigValue(), currentDownloadRateLimitBytes());
        sm.start(new SessionParams(sp));
        session = sm;
        return session;
    }

    static int currentDownloadRateLimitBytes() {
        long limit = NexusVipEntitlements.maxDownloadBytesPerSec(App.app);
        return limit <= 0L ? 0 : (int) Math.min(Integer.MAX_VALUE, limit);
    }

    static void applyBandwidthPolicy(SessionManager sm) {
        if (sm == null) return;
        try {
            if (!sm.isRunning()) return;
            SettingsPack sp = new SettingsPack();
            sp.setInteger(settings_pack.int_types.download_rate_limit.swigValue(), currentDownloadRateLimitBytes());
            sm.applySettings(sp);
        } catch (Throwable t) {
            Log.w(TAG, "applyBandwidthPolicy: " + t.getMessage());
        }
    }

    static File baseDir() {
        File ext = App.app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        File dir = new File(ext != null ? ext : App.app.getFilesDir(), "Torrents");
        dir.mkdirs();
        return dir;
    }

    static File itemDir(Downloads.Item it) {
        File dir = new File(baseDir(), it.id);
        dir.mkdirs();
        return dir;
    }

    static String ensureTrackers(String magnet) {
        if (magnet == null || !magnet.startsWith("magnet:")) return magnet;
        StringBuilder sb = new StringBuilder(magnet);
        for (String tr : TRACKERS) {
            if (!magnet.contains(Uri.encode(tr)) && !magnet.contains(tr)) {
                sb.append("&tr=").append(Uri.encode(tr));
            }
        }
        return sb.toString();
    }

    static String extractHash(String magnetOrHash) {
        if (magnetOrHash == null) return "";
        Matcher m = Pattern.compile("urn:btih:([A-Za-z0-9]{32,40})", Pattern.CASE_INSENSITIVE).matcher(magnetOrHash);
        if (m.find()) return m.group(1).toLowerCase(Locale.ROOT);
        String t = magnetOrHash.trim();
        return t.matches("[0-9a-fA-F]{40}") ? t.toLowerCase(Locale.ROOT) : "";
    }

    /** Downloads torrent metadata and target video file locally. Blocks on worker thread until complete or stopped. */
    static void download(Downloads.Item it) throws Exception {
        if (it.stop) throw new Downloads.Stopped();
        SessionManager sm = ensureSession();
        applyBandwidthPolicy(sm);
        File saveDir = itemDir(it);
        it.segs = 100;

        byte[] torrentBytes = resolveTorrentBytes(sm, it, saveDir);
        if (it.stop) throw new Downloads.Stopped();
        if (torrentBytes == null || torrentBytes.length == 0) {
            throw new IOException(App.t(R.string.torrent_meta_failed));
        }

        TorrentInfo ti = TorrentInfo.bdecode(torrentBytes);
        FileStorage fs = ti.files();
        if (fs.numFiles() <= 0) throw new IOException(App.t(R.string.torrent_no_video));

        int targetIdx = pickTargetVideo(fs, it.episodeHint);
        String relPath = fs.filePath(targetIdx);
        long targetSize = fs.fileSize(targetIdx);
        it.total = Math.max(it.total, targetSize);
        it.ext = extOf(relPath);
        if (it.infoHash.isEmpty()) it.infoHash = ti.infoHash().toHex().toLowerCase(Locale.ROOT);

        Priority[] priorities = new Priority[fs.numFiles()];
        Arrays.fill(priorities, Priority.IGNORE);
        priorities[targetIdx] = Priority.TOP_PRIORITY;

        long fileOffset = fs.fileOffset(targetIdx);
        int pieceLen = Math.max(16384, ti.pieceLength());
        int firstPiece = (int) (fileOffset / pieceLen);
        long fileEnd = Math.max(fileOffset, fileOffset + Math.max(1, targetSize) - 1);
        int lastPiece = (int) Math.min(Math.max(firstPiece, ti.numPieces() - 1), fileEnd / pieceLen);

        Sha1Hash hash = ti.infoHash();
        TorrentHandle th = sm.find(hash);
        if (th == null || !th.isValid()) {
            sm.download(ti, saveDir, null, priorities, null, TorrentFlags.SEQUENTIAL_DOWNLOAD);
            for (int w = 0; w < 20 && (th == null || !th.isValid()); w++) {
                if (it.stop) throw new Downloads.Stopped();
                Thread.sleep(150);
                th = sm.find(hash);
            }
        }
        if (th == null || !th.isValid()) throw new IOException("No se pudo iniciar el gestor P2P");

        try { th.prioritizeFiles(priorities); } catch (Throwable ignored) { }
        try { th.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD); } catch (Throwable ignored) { }

        // Boost container header (moov / EBML) and tail index pieces for instant simultaneous streaming
        boostPieceWindow(th, firstPiece, Math.min(lastPiece, firstPiece + 7), 40);
        int tailStart = Math.max(firstPiece, lastPiece - 2);
        boostPieceWindow(th, tailStart, lastPiece, 120);

        File expectedOut = new File(saveDir, relPath);
        if (it.out == null || it.out.isEmpty()) {
            it.out = expectedOut.getAbsolutePath();
            it.path = it.out;
        }
        ActiveTorrent at = new ActiveTorrent(it, th, ti, saveDir, relPath, fileOffset, targetSize, pieceLen, firstPiece, lastPiece);
        ACTIVE.put(it.id, at);

        try { th.resume(); } catch (Throwable ignored) { }

        long lastBoostAt = 0L;
        try {
            while (true) {
                if (it.stop) {
                    try { if (th.isValid()) th.pause(); } catch (Throwable ignored) { }
                    throw new Downloads.Stopped();
                }
                if (!th.isValid()) throw new IOException("Handle torrent detenido");
                TorrentStatus st = th.status();
                long wanted = Math.max(st.totalWanted(), targetSize);
                long done = st.totalDone();
                if (wanted > 0) it.total = wanted;
                it.done = done;
                it.speed = Math.max(0, st.downloadRate());
                it.conns = Math.max(st.numPeers(), st.numSeeds());
                int pct = wanted > 0
                    ? (int) Math.min(99, done * 100L / wanted)
                    : (int) Math.min(99, Math.round(st.progress() * 100f));
                it.segDone = Math.max(0, pct);

                long now = System.currentTimeMillis();
                if (now - lastBoostAt >= 2000L) {
                    lastBoostAt = now;
                    boostNextSequentialPieces(th, firstPiece, lastPiece);
                    applyBandwidthPolicy(sm);
                }

                boolean completed = st.isFinished() || st.isSeeding()
                    || (wanted > 0 && done >= wanted && st.progress() >= 0.998f);
                if (completed) {
                    File outFile = findDownloadedFile(saveDir, relPath);
                    if (outFile != null && outFile.exists() && outFile.length() > 0) {
                        it.segDone = 100;
                        it.done = outFile.length();
                        it.total = outFile.length();
                        it.out = outFile.getAbsolutePath();
                        it.path = it.out;
                        it.ext = extOf(outFile.getName());
                        try { sm.remove(th); } catch (Throwable ignored) { }
                        return;
                    }
                }
                Thread.sleep(500);
            }
        } finally {
            ACTIVE.remove(it.id);
        }
    }

    /** Ensures the earliest missing pieces from the start of the video stay top priority so partial downloads never have front holes. */
    private static void boostNextSequentialPieces(TorrentHandle th, int firstPiece, int lastPiece) {
        if (th == null || !th.isValid()) return;
        try {
            int count = 0;
            for (int p = firstPiece; p <= lastPiece && count < 8; p++) {
                if (!th.havePiece(p)) {
                    th.piecePriority(p, Priority.TOP_PRIORITY);
                    th.setPieceDeadline(p, 50 + count * 120);
                    count++;
                }
            }
        } catch (Throwable ignored) { }
    }

    private static void boostPieceWindow(TorrentHandle th, int fromPiece, int toPiece, int baseDeadlineMs) {
        if (th == null || !th.isValid()) return;
        for (int p = fromPiece; p <= toPiece; p++) {
            try {
                if (!th.havePiece(p)) {
                    th.piecePriority(p, Priority.TOP_PRIORITY);
                    th.setPieceDeadline(p, baseDeadlineMs + (p - fromPiece) * 120);
                }
            } catch (Throwable ignored) { }
        }
    }

    static boolean hasPlayablePartial(Downloads.Item it) {
        if (it == null) return false;
        File f = resolveFileForStreaming(it);
        return f != null && f.exists() && f.length() >= 32 * 1024 && (it.done >= 32 * 1024 || "done".equals(it.status));
    }

    static File resolveFileForStreaming(Downloads.Item it) {
        if (it == null) return null;
        ActiveTorrent at = ACTIVE.get(it.id);
        if (at != null) {
            if (at.cachedFile != null && at.cachedFile.exists()) return at.cachedFile;
            File f = findDownloadedFile(at.saveDir, at.relPath);
            if (f != null && f.exists()) {
                at.cachedFile = f;
                return f;
            }
        }
        if (it.out != null && !it.out.isEmpty() && !it.out.startsWith("content://")) {
            File f = new File(it.out);
            if (f.exists() && f.length() > 0) return f;
        }
        File fallback = findLargestVideo(itemDir(it));
        return (fallback != null && fallback.exists() && fallback.length() > 0) ? fallback : null;
    }

    static boolean awaitByteRange(Downloads.Item it, long offset, long minBytes, int timeoutMs) {
        if (it == null) return false;
        if ("done".equals(it.status)) return true;
        ActiveTorrent at = ACTIVE.get(it.id);
        if (at == null) {
            File f = resolveFileForStreaming(it);
            return f != null && f.exists() && f.length() >= offset + Math.min(1, minBytes);
        }
        long endOffset = offset + Math.max(1, minBytes) - 1;
        int startPiece = (int) Math.min(at.lastPiece, Math.max(at.firstPiece, (at.fileOffset + offset) / at.pieceLen));
        int endPiece = (int) Math.min(at.lastPiece, Math.max(startPiece, (at.fileOffset + endOffset) / at.pieceLen));
        int lookAheadEnd = Math.min(at.lastPiece, endPiece + 6);
        boostPieceWindow(at.handle, startPiece, lookAheadEnd, 20);

        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if ("done".equals(it.status)) return true;
            if (it.stop || "paused".equals(it.status) || "failed".equals(it.status)) return false;
            try {
                if (!at.handle.isValid()) return false;
                boolean allHave = true;
                for (int p = startPiece; p <= endPiece; p++) {
                    if (!at.handle.havePiece(p)) {
                        allHave = false;
                        break;
                    }
                }
                if (allHave) {
                    File f = resolveFileForStreaming(it);
                    if (f != null && f.exists() && f.length() > offset) return true;
                }
            } catch (Throwable ignored) {
                return false;
            }
            try { Thread.sleep(120); } catch (InterruptedException e) { return false; }
        }
        return false;
    }

    private static byte[] resolveTorrentBytes(SessionManager sm, Downloads.Item it, File saveDir) throws Exception {
        File cached = new File(saveDir, ".meta.torrent");
        if (cached.exists() && cached.length() > 32) {
            return readAllFile(cached);
        }

        String uri = it.url == null ? "" : it.url.trim();
        if (uri.isEmpty() && !it.infoHash.isEmpty()) {
            uri = "magnet:?xt=urn:btih:" + it.infoHash + "&dn=" + Uri.encode(it.name);
        }
        if (uri.toLowerCase(Locale.ROOT).startsWith("http")) {
            byte[] downloaded = fetchTorrentFile(uri);
            if (downloaded != null && downloaded.length > 32) {
                writeBytes(cached, downloaded);
                return downloaded;
            }
        }
        if (!uri.startsWith("magnet:") && !it.infoHash.isEmpty()) {
            uri = "magnet:?xt=urn:btih:" + it.infoHash + "&dn=" + Uri.encode(it.name);
        }
        uri = ensureTrackers(uri);
        File tmpMeta = new File(saveDir, ".tmp_meta");
        tmpMeta.mkdirs();

        // Try in 15s rounds (up to 60s) so cancellation / pause stays responsive
        for (int round = 0; round < 4; round++) {
            if (it.stop) throw new Downloads.Stopped();
            byte[] data = sm.fetchMagnet(uri, 15, tmpMeta);
            if (data != null && data.length > 32) {
                writeBytes(cached, data);
                return data;
            }
        }
        return null;
    }

    private static byte[] fetchTorrentFile(String url) {
        try {
            HttpURLConnection c = Warp.connect(url, Warp.proxyFor(String.valueOf(Uri.parse(url).getHost())), 10000, 20000);
            c.setInstanceFollowRedirects(true);
            try {
                if (c.getResponseCode() != 200) return null;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                try (InputStream in = c.getInputStream()) {
                    for (int n; (n = in.read(buf)) > 0 && out.size() < (8 << 20); ) out.write(buf, 0, n);
                }
                return out.toByteArray();
            } finally {
                c.disconnect();
            }
        } catch (Exception e) {
            Log.w(TAG, "fetchTorrentFile " + url, e);
            return null;
        }
    }

    private static int pickTargetVideo(FileStorage fs, int epHint) {
        int bestAny = 0, bestVideo = -1, bestEp = -1;
        long maxAny = -1, maxVideo = -1, maxEp = -1;
        Pattern epPat = epHint > 0
            ? Pattern.compile("(?i)(?:^|[^0-9])(?:e|ep|episode|capitulo|x)?0*" + epHint + "(?:v\\d)?(?:[^0-9]|$)")
            : null;
        for (int i = 0; i < fs.numFiles(); i++) {
            String path = fs.filePath(i);
            long sz = fs.fileSize(i);
            if (sz > maxAny) { maxAny = sz; bestAny = i; }
            if (isVideo(path)) {
                if (sz > maxVideo) { maxVideo = sz; bestVideo = i; }
                if (epPat != null && epPat.matcher(new File(path).getName()).find() && sz > maxEp) {
                    maxEp = sz;
                    bestEp = i;
                }
            }
        }
        if (bestEp >= 0) return bestEp;
        return bestVideo >= 0 ? bestVideo : bestAny;
    }

    private static File findDownloadedFile(File saveDir, String relPath) {
        File direct = new File(saveDir, relPath);
        if (direct.exists() && direct.length() > 0) return direct;
        return findLargestVideo(saveDir);
    }

    private static File findLargestVideo(File dir) {
        File best = null;
        File[] children = dir.listFiles();
        if (children == null) return null;
        for (File f : children) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) {
                File sub = findLargestVideo(f);
                if (sub != null && (best == null || sub.length() > best.length())) best = sub;
            } else if (isVideo(f.getName())) {
                if (best == null || f.length() > best.length()) best = f;
            }
        }
        return best;
    }

    static void deleteItem(Downloads.Item it) {
        try {
            if (session != null && session.isRunning() && it.infoHash != null && it.infoHash.length() == 40) {
                TorrentHandle th = session.find(Sha1Hash.parseHex(it.infoHash));
                if (th != null && th.isValid()) session.remove(th);
            }
        } catch (Throwable ignored) { }
        deleteRecursive(itemDir(it));
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
        f.delete();
    }

    private static boolean isVideo(String name) {
        String low = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return low.matches(".*\\.(" + VIDEO_EXTS + ")$");
    }

    private static String extOf(String name) {
        if (name == null) return "mkv";
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) {
            String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ext.length() <= 5) return ext;
        }
        return "mkv";
    }

    private static byte[] readAllFile(File f) throws IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int off = 0, r;
            while (off < b.length && (r = in.read(b, off, b.length - off)) > 0) off += r;
            return b;
        }
    }

    private static void writeBytes(File f, byte[] data) {
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
            out.write(data);
        } catch (IOException ignored) { }
    }
}
