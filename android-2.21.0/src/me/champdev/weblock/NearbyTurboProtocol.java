package me.champdev.weblock;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * High-throughput 3x parallel multi-stream TCP transfer engine (PROTO_VER = 4 / NXSH4 & NXSH4R).
 * Splits queued files into 2 MB stripes across 4 concurrent TCP_NODELAY sockets with 512 KB-1 MB buffers
 * and positioned FileChannel I/O, and persists partial chunks + metadata under filesDir/nearby_partials/
 * so interrupted transfers resume cleanly across disconnects or even days later.
 */
final class NearbyTurboProtocol {
    static final String MAGIC_V4 = "NXSH4";
    static final String MAGIC_V4_RES = "NXSH4R";
    static final String MAGIC_V4_DATA = "NXSH4D";
    static final int TURBO_STREAMS = 4;
    static final int CHUNK_SIZE = 2 * 1024 * 1024;
    static final int IO_BUF = 512 * 1024;
    static final int SOCK_BUF = 1024 * 1024;

    static final ConcurrentHashMap<String, V4Session> SESSIONS = new ConcurrentHashMap<>();

    static final class SourceItem {
        String name;
        String mime;
        long size;
        File localFile;
        Uri contentUri;
    }

    static final class ReceivedSpec {
        String name;
        String uriOrPath;
        String mime;
        long size;
    }

    static final class PartialTransfer {
        String transferKey = "";
        String name = "";
        long totalSize;
        int chunkSize = CHUNK_SIZE;
        int chunkCount;
        long receivedBytes;
        String bitmap = "";
        String fromLabel = "";
        long updatedAt;
        File partFile;
        File metaFile;

        int percent() {
            if (totalSize <= 0L) return 0;
            return (int) Math.min(99L, Math.max(0L, receivedBytes * 100L / totalSize));
        }
    }

    interface ByteCounter {
        void add(long n);
    }

    interface ProgressCb {
        void update(String status, int pct, long doneBytes, long totalBytes, long bps);
    }

    interface ChunkSavedCb {
        void onSaved(int fileIdx, String transferKey, long totalBytesSentSoFar);
    }

    interface Committer {
        ReceivedSpec commit(String name, File tempFile, long totalBytes, String fromLabel) throws IOException;
    }

    static final class ChunkTask {
        final int fileIdx;
        final long offset;
        final int length;
        ChunkTask(int fileIdx, long offset, int length) {
            this.fileIdx = fileIdx;
            this.offset = offset;
            this.length = length;
        }
    }

    static File partialsDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "nearby_partials");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    static String transferKey(String name, long totalSize) {
        String clean = new File(name == null || name.isEmpty() ? "archivo" : name).getName();
        String seed = clean + "|" + totalSize;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] dig = md.digest(seed.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(20);
            for (int i = 0; i < Math.min(10, dig.length); i++) {
                sb.append(String.format(Locale.ROOT, "%02x", dig[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(seed.hashCode()) + "_" + Math.max(0L, totalSize);
        }
    }

    static File partialPartFile(Context ctx, String key) {
        return new File(partialsDir(ctx), key + ".part");
    }

    static File partialMetaFile(Context ctx, String key) {
        return new File(partialsDir(ctx), key + ".meta");
    }

    static PartialTransfer loadPartial(Context ctx, String key) {
        if (ctx == null || key == null || key.isEmpty()) return null;
        File meta = partialMetaFile(ctx, key);
        File part = partialPartFile(ctx, key);
        if (!meta.exists() || !part.exists()) return null;
        try (FileInputStream fis = new FileInputStream(meta)) {
            byte[] b = new byte[(int) Math.min(256 * 1024L, meta.length())];
            int n = fis.read(b);
            if (n <= 0) return null;
            JSONObject o = new JSONObject(new String(b, 0, n, StandardCharsets.UTF_8));
            PartialTransfer pt = new PartialTransfer();
            pt.transferKey = o.optString("key", key);
            pt.name = o.optString("name", "archivo");
            pt.totalSize = o.optLong("size", 0L);
            pt.chunkSize = Math.max(64 * 1024, o.optInt("cs", CHUNK_SIZE));
            pt.chunkCount = Math.max(1, o.optInt("cc", 1));
            pt.bitmap = o.optString("bm", "");
            pt.receivedBytes = o.optLong("rx", part.length());
            pt.fromLabel = o.optString("from", "");
            pt.updatedAt = o.optLong("ts", meta.lastModified());
            pt.partFile = part;
            pt.metaFile = meta;
            if (pt.totalSize <= 0L) return null;
            return pt;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static List<PartialTransfer> listPendingPartials(Context ctx) {
        List<PartialTransfer> out = new ArrayList<>();
        if (ctx == null) return out;
        File dir = partialsDir(ctx);
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            String nm = f.getName();
            if (!nm.endsWith(".meta")) continue;
            String key = nm.substring(0, nm.length() - 5);
            PartialTransfer pt = loadPartial(ctx, key);
            if (pt != null && pt.partFile != null && pt.partFile.exists() && pt.receivedBytes > 0L) {
                out.add(pt);
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return out;
    }

    static void savePartialMeta(Context ctx, String key, String name, long totalSize, int chunkSize,
                                int chunkCount, String bitmap, long receivedBytes, String fromLabel) {
        if (ctx == null || key == null || key.isEmpty()) return;
        try {
            File meta = partialMetaFile(ctx, key);
            JSONObject o = new JSONObject()
                .put("key", key)
                .put("name", name)
                .put("size", totalSize)
                .put("cs", chunkSize)
                .put("cc", chunkCount)
                .put("bm", bitmap == null ? "" : bitmap)
                .put("rx", Math.max(0L, receivedBytes))
                .put("from", fromLabel == null ? "" : fromLabel)
                .put("ts", System.currentTimeMillis());
            try (FileOutputStream fos = new FileOutputStream(meta)) {
                fos.write(o.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
        } catch (Throwable ignored) { }
    }

    static void deletePartial(Context ctx, String key) {
        if (ctx == null || key == null || key.isEmpty()) return;
        try {
            File p = partialPartFile(ctx, key);
            if (p.exists()) p.delete();
        } catch (Throwable ignored) { }
        try {
            File m = partialMetaFile(ctx, key);
            if (m.exists()) m.delete();
        } catch (Throwable ignored) { }
    }

    static long receivedBytesFromBitmap(boolean[] done, long totalSize, int chunkSize) {
        if (done == null || done.length == 0) return 0L;
        long sum = 0L;
        for (int i = 0; i < done.length; i++) {
            if (!done[i]) continue;
            long start = (long) i * chunkSize;
            long len = Math.min(chunkSize, Math.max(0L, totalSize - start));
            sum += len;
        }
        return sum;
    }

    static final class FileStage {
        final Context ctx;
        final String name;
        final String transferKey;
        final String fromLabel;
        final long totalSize;
        final File tempFile;
        final boolean persistentPartial;
        final int chunkCount;
        final boolean[] chunkDone;
        final Object metaLock = new Object();
        RandomAccessFile raf;
        FileChannel ch;
        final AtomicLong received = new AtomicLong(0L);
        volatile boolean committed = false;

        FileStage(Context ctx, String name, long totalSize, File tempFile, String transferKey,
                  String fromLabel, boolean persistentPartial, boolean[] initialBitmap) throws IOException {
            this.ctx = ctx;
            this.name = name;
            this.transferKey = transferKey;
            this.fromLabel = fromLabel == null ? "" : fromLabel;
            this.totalSize = totalSize;
            this.tempFile = tempFile;
            this.persistentPartial = persistentPartial;
            this.chunkCount = totalSize <= 0L ? 1 : (int) ((totalSize + CHUNK_SIZE - 1L) / CHUNK_SIZE);
            this.chunkDone = new boolean[this.chunkCount];
            if (initialBitmap != null) {
                int copy = Math.min(this.chunkCount, initialBitmap.length);
                System.arraycopy(initialBitmap, 0, this.chunkDone, 0, copy);
            }
            this.received.set(receivedBytesFromBitmap(this.chunkDone, totalSize, CHUNK_SIZE));
            this.raf = new RandomAccessFile(tempFile, "rw");
            this.ch = this.raf.getChannel();
        }

        void writeAt(long offset, byte[] buf, int len) throws IOException {
            ByteBuffer bb = ByteBuffer.wrap(buf, 0, len);
            long pos = offset;
            while (bb.hasRemaining()) {
                pos += ch.write(bb, pos);
            }
            received.addAndGet(len);
        }

        void markChunkComplete(long offset, int chunkLen) {
            if (!persistentPartial || transferKey == null || transferKey.isEmpty()) return;
            int idx = (int) (offset / CHUNK_SIZE);
            synchronized (metaLock) {
                if (idx >= 0 && idx < chunkDone.length && (offset % CHUNK_SIZE == 0L)) {
                    chunkDone[idx] = true;
                }
                persistMetaLocked();
            }
        }

        void persistMetaLocked() {
            if (!persistentPartial || ctx == null || transferKey == null || transferKey.isEmpty()) return;
            long rx = Math.max(receivedBytesFromBitmap(chunkDone, totalSize, CHUNK_SIZE), Math.min(totalSize, tempFile.length()));
            savePartialMeta(ctx, transferKey, name, totalSize, CHUNK_SIZE, chunkCount, bitmapStringLocked(), rx, fromLabel);
        }

        String bitmapString() {
            synchronized (metaLock) {
                return bitmapStringLocked();
            }
        }

        private String bitmapStringLocked() {
            StringBuilder sb = new StringBuilder(chunkCount);
            for (int i = 0; i < chunkCount; i++) sb.append(chunkDone[i] ? '1' : '0');
            return sb.toString();
        }

        void close() {
            try { if (ch != null) ch.close(); } catch (IOException ignored) { }
            try { if (raf != null) raf.close(); } catch (IOException ignored) { }
        }
    }

    static final class V4Session {
        final String sessionId;
        final String fromLabel;
        final long totalBytes;
        final File stageDir;
        final boolean persistentPartials;
        final List<FileStage> files = new ArrayList<>();
        final AtomicLong receivedBytes = new AtomicLong(0L);
        final long startMs = System.currentTimeMillis();

        V4Session(String sessionId, String fromLabel, long totalBytes, File stageDir, boolean persistentPartials) {
            this.sessionId = sessionId;
            this.fromLabel = fromLabel;
            this.totalBytes = totalBytes;
            this.stageDir = stageDir;
            this.persistentPartials = persistentPartials;
        }

        void cleanup() {
            for (FileStage fs : files) {
                fs.close();
                if (persistentPartials && !fs.committed && fs.transferKey != null) {
                    synchronized (fs.metaLock) {
                        fs.persistMetaLocked();
                    }
                }
            }
            if (!persistentPartials && stageDir != null && stageDir.exists()) {
                File[] kids = stageDir.listFiles();
                if (kids != null) for (File k : kids) k.delete();
                stageDir.delete();
            }
        }
    }

    /** Receiver side: Control socket handler after MAGIC_V4 has already been read. */
    static List<ReceivedSpec> handleIncomingControlV4(
            Context ctx,
            Socket ctrlSock,
            DataInputStream dis,
            String fromLabel,
            AtomicBoolean alive,
            ByteCounter rxCounter,
            Committer committer,
            ProgressCb progressCb) throws IOException {
        return handleIncomingControlInternal(ctx, ctrlSock, dis, fromLabel, alive, rxCounter, committer, progressCb, false);
    }

    /** Receiver side: Resumable Control socket handler after MAGIC_V4_RES has already been read. */
    static List<ReceivedSpec> handleIncomingControlV4Resumable(
            Context ctx,
            Socket ctrlSock,
            DataInputStream dis,
            String fromLabel,
            AtomicBoolean alive,
            ByteCounter rxCounter,
            Committer committer,
            ProgressCb progressCb) throws IOException {
        return handleIncomingControlInternal(ctx, ctrlSock, dis, fromLabel, alive, rxCounter, committer, progressCb, true);
    }

    private static List<ReceivedSpec> handleIncomingControlInternal(
            Context ctx,
            Socket ctrlSock,
            DataInputStream dis,
            String fromLabel,
            AtomicBoolean alive,
            ByteCounter rxCounter,
            Committer committer,
            ProgressCb progressCb,
            boolean resumable) throws IOException {
        String sessionId = dis.readUTF();
        int count = dis.readInt();
        if (count <= 0 || count > 2000) throw new IOException("Invalid V4 file count");

        File stageDir = resumable
            ? partialsDir(ctx)
            : new File(ctx.getCacheDir(), "nx4_" + sessionId.replaceAll("[^A-Za-z0-9_-]", ""));
        if (!stageDir.exists()) stageDir.mkdirs();

        V4Session sess = new V4Session(sessionId, fromLabel, 0L, stageDir, resumable);
        List<FileStage> stages = new ArrayList<>(count);
        long totalSum = 0L;
        long preReceived = 0L;
        try {
            for (int i = 0; i < count; i++) {
                String nm = new File(dis.readUTF()).getName();
                if (nm.isEmpty()) nm = "archivo_" + i;
                long sz = dis.readLong();
                totalSum += Math.max(0L, sz);
                if (resumable) {
                    String key = transferKey(nm, sz);
                    File partFile = partialPartFile(ctx, key);
                    PartialTransfer existing = loadPartial(ctx, key);
                    int cc = sz <= 0L ? 1 : (int) ((sz + CHUNK_SIZE - 1L) / CHUNK_SIZE);
                    boolean[] initBm = new boolean[cc];
                    if (existing != null && existing.totalSize == sz && existing.chunkSize == CHUNK_SIZE
                            && partFile.exists() && partFile.length() > 0L) {
                        for (int c = 0; c < Math.min(cc, existing.bitmap.length()); c++) {
                            if (existing.bitmap.charAt(c) == '1') initBm[c] = true;
                        }
                    } else {
                        if (partFile.exists()) partFile.delete();
                    }
                    FileStage st = new FileStage(ctx, nm, sz, partFile, key, fromLabel, true, initBm);
                    synchronized (st.metaLock) {
                        st.persistMetaLocked();
                    }
                    preReceived += receivedBytesFromBitmap(st.chunkDone, sz, CHUNK_SIZE);
                    stages.add(st);
                } else {
                    File tmp = new File(stageDir, i + "_" + System.nanoTime() + ".part");
                    stages.add(new FileStage(ctx, nm, sz, tmp, "", fromLabel, false, null));
                }
            }
            V4Session activeSess = new V4Session(sessionId, fromLabel, totalSum, stageDir, resumable);
            activeSess.files.addAll(stages);
            activeSess.receivedBytes.set(preReceived);
            SESSIONS.put(sessionId, activeSess);
            sess = activeSess;

            DataOutputStream ctrlOut = new DataOutputStream(ctrlSock.getOutputStream());
            if (resumable) {
                ctrlOut.writeUTF("READY_RES");
                ctrlOut.writeInt(stages.size());
                for (FileStage fs : stages) {
                    ctrlOut.writeInt(fs.chunkCount);
                    ctrlOut.writeUTF(fs.bitmapString());
                }
            } else {
                ctrlOut.writeUTF("READY");
            }
            ctrlOut.flush();

            String doneToken = dis.readUTF();
            if (!"DONE".equals(doneToken)) throw new IOException("Protocol V4 incomplete");

            for (FileStage fs : activeSess.files) fs.close();

            List<ReceivedSpec> committed = new ArrayList<>(count);
            for (FileStage fs : activeSess.files) {
                if (!alive.get()) break;
                ReceivedSpec spec = committer.commit(fs.name, fs.tempFile, fs.totalSize, fromLabel);
                committed.add(spec);
                fs.committed = true;
                if (resumable && fs.transferKey != null) {
                    deletePartial(ctx, fs.transferKey);
                }
            }
            ctrlOut.writeUTF("OK");
            ctrlOut.flush();
            return committed;
        } finally {
            SESSIONS.remove(sessionId);
            sess.cleanup();
        }
    }

    /** Receiver side: Parallel data socket worker after MAGIC_V4_DATA has been read. */
    static void handleIncomingDataV4(
            Socket dataSock,
            DataInputStream dis,
            AtomicBoolean alive,
            ByteCounter rxCounter,
            ProgressCb progressCb) throws IOException {
        dataSock.setTcpNoDelay(true);
        dataSock.setReceiveBufferSize(SOCK_BUF);
        String sessionId = dis.readUTF();
        V4Session sess = SESSIONS.get(sessionId);
        if (sess == null) throw new IOException("Session not found: " + sessionId);

        byte[] buf = new byte[256 * 1024];
        long lastUi = System.currentTimeMillis();
        while (alive.get()) {
            int fileIdx;
            try {
                fileIdx = dis.readInt();
            } catch (EOFException eof) {
                break;
            }
            if (fileIdx < 0) break;
            long offset = dis.readLong();
            int chunkLen = dis.readInt();
            if (fileIdx >= sess.files.size() || chunkLen < 0) {
                throw new IOException("Invalid V4 chunk header");
            }
            FileStage stage = sess.files.get(fileIdx);
            long curOff = offset;
            int rem = chunkLen;
            while (rem > 0) {
                int want = Math.min(buf.length, rem);
                int r = dis.read(buf, 0, want);
                if (r <= 0) throw new EOFException("Unexpected EOF in V4 data stream");
                stage.writeAt(curOff, buf, r);
                curOff += r;
                rem -= r;
                if (rxCounter != null) rxCounter.add(r);
                long doneNow = sess.receivedBytes.addAndGet(r);
                long now = System.currentTimeMillis();
                if (progressCb != null && now - lastUi > 250) {
                    lastUi = now;
                    long dt = Math.max(1L, now - sess.startMs);
                    long bps = doneNow * 1000L / dt;
                    int pct = sess.totalBytes > 0 ? (int) Math.min(100L, doneNow * 100L / sess.totalBytes) : 50;
                    progressCb.update("⚡ Turbo 4× recibiendo de " + sess.fromLabel + " (" + sess.files.size() + " archivos)", pct, doneNow, sess.totalBytes, bps);
                }
            }
            stage.markChunkComplete(offset, chunkLen);
        }
        try {
            dataSock.getOutputStream().write('K');
            dataSock.getOutputStream().flush();
        } catch (Exception ignored) { }
    }

    /**
     * Sender side: Sends all queued files in parallel across 4 concurrent TCP connections (classic NXSH4).
     */
    static boolean sendV4Parallel(
            Context ctx,
            String host,
            int port,
            String instanceTag,
            String profileJson,
            List<SourceItem> items,
            AtomicBoolean alive,
            ByteCounter txCounter,
            ProgressCb progressCb) throws IOException {
        return sendV4Internal(ctx, host, port, instanceTag, profileJson, items, alive, txCounter, progressCb, null, false);
    }

    /**
     * Sender side: Resumable 4-stream transfer (NXSH4R). Skips chunks already saved on receiver.
     */
    static boolean sendV4Resumable(
            Context ctx,
            String host,
            int port,
            String instanceTag,
            String profileJson,
            List<SourceItem> items,
            AtomicBoolean alive,
            ByteCounter txCounter,
            ProgressCb progressCb,
            ChunkSavedCb chunkSavedCb) throws IOException {
        return sendV4Internal(ctx, host, port, instanceTag, profileJson, items, alive, txCounter, progressCb, chunkSavedCb, true);
    }

    private static boolean sendV4Internal(
            Context ctx,
            String host,
            int port,
            String instanceTag,
            String profileJson,
            List<SourceItem> items,
            AtomicBoolean alive,
            ByteCounter txCounter,
            ProgressCb progressCb,
            ChunkSavedCb chunkSavedCb,
            boolean resumable) throws IOException {
        if (items == null || items.isEmpty()) return false;
        long totalBytes = 0L;
        for (SourceItem it : items) {
            if (it.size < 0L) return false; // unknown length: let V3 stream sequentially
            totalBytes += it.size;
        }
        final long grandTotal = Math.max(1L, totalBytes);
        final String sessionId = UUID.randomUUID().toString().replace("-", "");

        Socket ctrl = null;
        try {
            ctrl = new Socket();
            ctrl.setTcpNoDelay(true);
            ctrl.setSendBufferSize(IO_BUF);
            ctrl.connect(new InetSocketAddress(host, port), 8000);
            ctrl.setSoTimeout(45000);

            DataOutputStream ctrlOut = new DataOutputStream(new BufferedOutputStream(ctrl.getOutputStream(), 64 * 1024));
            ctrlOut.writeUTF(resumable ? MAGIC_V4_RES : MAGIC_V4);
            ctrlOut.writeUTF(instanceTag == null ? "NEXUS" : instanceTag);
            ctrlOut.writeUTF(profileJson == null ? "{}" : profileJson);
            ctrlOut.writeUTF(sessionId);
            ctrlOut.writeInt(items.size());
            for (SourceItem it : items) {
                ctrlOut.writeUTF(it.name);
                ctrlOut.writeLong(it.size);
            }
            ctrlOut.flush();

            DataInputStream ctrlIn = new DataInputStream(ctrl.getInputStream());
            String ready = ctrlIn.readUTF();
            final String[] remoteBitmaps = new String[items.size()];
            if (resumable) {
                if (!"READY_RES".equals(ready)) throw new IOException("Peer declined resumable V4");
                int bmCount = ctrlIn.readInt();
                for (int i = 0; i < bmCount; i++) {
                    ctrlIn.readInt(); // chunkCount
                    String bm = ctrlIn.readUTF();
                    if (i < remoteBitmaps.length) remoteBitmaps[i] = bm;
                }
            } else {
                if (!"READY".equals(ready)) throw new IOException("Peer declined V4");
            }

            final ConcurrentLinkedQueue<ChunkTask> taskQueue = new ConcurrentLinkedQueue<>();
            final boolean[] canRandomAccess = new boolean[items.size()];
            final long[] initialSentPerFile = new long[items.size()];
            long initialSkippedTotal = 0L;

            for (int idx = 0; idx < items.size(); idx++) {
                SourceItem s = items.get(idx);
                boolean seekable = s.localFile != null && s.localFile.exists();
                if (!seekable && s.contentUri != null && ctx != null) {
                    try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(s.contentUri, "r")) {
                        if (pfd != null) {
                            FileChannel ch = new FileInputStream(pfd.getFileDescriptor()).getChannel();
                            if (ch.size() >= s.size) seekable = true;
                        }
                    } catch (Throwable ignored) { }
                }
                canRandomAccess[idx] = seekable;
                String bm = remoteBitmaps[idx];
                if (s.size == 0L) {
                    if (bm == null || bm.isEmpty() || bm.charAt(0) != '1') {
                        taskQueue.add(new ChunkTask(idx, 0L, 0));
                    }
                } else if (seekable) {
                    long off = 0L;
                    int cIdx = 0;
                    while (off < s.size) {
                        int len = (int) Math.min(CHUNK_SIZE, s.size - off);
                        boolean alreadyDone = resumable && bm != null && cIdx < bm.length() && bm.charAt(cIdx) == '1';
                        if (alreadyDone) {
                            initialSkippedTotal += len;
                            initialSentPerFile[idx] += len;
                        } else {
                            taskQueue.add(new ChunkTask(idx, off, len));
                        }
                        off += len;
                        cIdx++;
                    }
                } else {
                    boolean allDone = resumable && bm != null && bm.indexOf('0') < 0 && !bm.isEmpty();
                    if (allDone) {
                        initialSkippedTotal += s.size;
                        initialSentPerFile[idx] += s.size;
                    } else {
                        taskQueue.add(new ChunkTask(idx, 0L, (int) Math.min(Integer.MAX_VALUE, s.size)));
                    }
                }
            }

            if (taskQueue.isEmpty()) {
                ctrlOut.writeUTF("DONE");
                ctrlOut.flush();
                String ack = ctrlIn.readUTF();
                if (!"OK".equals(ack)) throw new IOException("Missing final ACK");
                return true;
            }

            final InputStream[] seqStreams = new InputStream[items.size()];
            final long[] seqPos = new long[items.size()];
            final Object[] seqLocks = new Object[items.size()];
            for (int i = 0; i < items.size(); i++) seqLocks[i] = new Object();

            int workerCount = Math.min(TURBO_STREAMS, Math.max(1, taskQueue.size()));
            final long skippedBase = initialSkippedTotal;
            final AtomicLong sentTotal = new AtomicLong(skippedBase);
            final AtomicLong[] perFileSent = new AtomicLong[items.size()];
            for (int i = 0; i < items.size(); i++) perFileSent[i] = new AtomicLong(initialSentPerFile[i]);
            final long startMs = System.currentTimeMillis();
            final AtomicReference<Throwable> firstErr = new AtomicReference<>();

            if (progressCb != null && skippedBase > 0L) {
                int initPct = (int) Math.min(99L, skippedBase * 100L / grandTotal);
                progressCb.update("▶ Reanudando desde " + initPct + "% (" + items.size() + " archivos)", initPct, skippedBase, grandTotal, 0L);
            }

            Thread[] workers = new Thread[workerCount];
            for (int w = 0; w < workerCount; w++) {
                workers[w] = new Thread(() -> {
                    Socket ds = null;
                    byte[] ioBuf = new byte[256 * 1024];
                    try {
                        ds = new Socket();
                        ds.setTcpNoDelay(true);
                        ds.setSendBufferSize(SOCK_BUF);
                        ds.connect(new InetSocketAddress(host, port), 8000);
                        ds.setSoTimeout(45000);
                        DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(ds.getOutputStream(), IO_BUF));
                        dos.writeUTF(MAGIC_V4_DATA);
                        dos.writeUTF(sessionId);

                        long lastUi = System.currentTimeMillis();
                        ChunkTask task;
                        while (alive.get() && firstErr.get() == null && (task = taskQueue.poll()) != null) {
                            SourceItem item = items.get(task.fileIdx);
                            dos.writeInt(task.fileIdx);
                            dos.writeLong(task.offset);
                            dos.writeInt(task.length);

                            final int fi = task.fileIdx;
                            if (task.length > 0) {
                                if (canRandomAccess[task.fileIdx]) {
                                    streamPositioned(ctx, item, task.offset, task.length, dos, ioBuf, n -> {
                                        if (txCounter != null) txCounter.add(n);
                                        sentTotal.addAndGet(n);
                                        perFileSent[fi].addAndGet(n);
                                    });
                                } else {
                                    streamSequentialLocked(ctx, item, task.offset, task.length, task.fileIdx, seqStreams, seqPos, seqLocks, dos, ioBuf, n -> {
                                        if (txCounter != null) txCounter.add(n);
                                        sentTotal.addAndGet(n);
                                        perFileSent[fi].addAndGet(n);
                                    });
                                }
                            }
                            if (chunkSavedCb != null) {
                                chunkSavedCb.onSaved(fi, transferKey(item.name, item.size), perFileSent[fi].get());
                            }
                            long now = System.currentTimeMillis();
                            if (progressCb != null && now - lastUi > 250) {
                                lastUi = now;
                                long curDone = sentTotal.get();
                                long wireSent = Math.max(0L, curDone - skippedBase);
                                long bps = wireSent * 1000L / Math.max(1L, now - startMs);
                                int pct = (int) Math.min(100L, curDone * 100L / grandTotal);
                                progressCb.update("⚡ Turbo 4× enviando (" + items.size() + " archivos)", pct, curDone, grandTotal, bps);
                            }
                        }
                        dos.writeInt(-1);
                        dos.flush();
                        try { ds.getInputStream().read(); } catch (Exception ignored) { }
                    } catch (Throwable t) {
                        firstErr.compareAndSet(null, t);
                    } finally {
                        try { if (ds != null) ds.close(); } catch (Exception ignored) { }
                    }
                }, "nexus-v4-tx-" + w);
                workers[w].start();
            }

            for (Thread t : workers) {
                try { t.join(); } catch (InterruptedException e) { throw new IOException("Interrupted"); }
            }
            for (InputStream in : seqStreams) {
                if (in != null) try { in.close(); } catch (IOException ignored) { }
            }
            if (firstErr.get() != null) {
                Throwable t = firstErr.get();
                throw t instanceof IOException ? (IOException) t : new IOException(t);
            }

            ctrlOut.writeUTF("DONE");
            ctrlOut.flush();
            String ack = ctrlIn.readUTF();
            if (!"OK".equals(ack)) throw new IOException("Missing final ACK");
            return true;
        } finally {
            try { if (ctrl != null) ctrl.close(); } catch (Exception ignored) { }
        }
    }

    private static void streamPositioned(Context ctx, SourceItem item, long offset, int length,
                                         DataOutputStream dos, byte[] buf, ByteCounter counter) throws IOException {
        if (item.localFile != null && item.localFile.exists()) {
            try (RandomAccessFile raf = new RandomAccessFile(item.localFile, "r")) {
                FileChannel ch = raf.getChannel();
                readChannelRange(ch, offset, length, dos, buf, counter);
                return;
            }
        }
        if (item.contentUri != null && ctx != null) {
            try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(item.contentUri, "r")) {
                if (pfd == null) throw new IOException("Null PFD");
                try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor())) {
                    readChannelRange(fis.getChannel(), offset, length, dos, buf, counter);
                    return;
                }
            }
        }
        throw new IOException("Source unavailable: " + item.name);
    }

    private static void readChannelRange(FileChannel ch, long offset, int length,
                                         DataOutputStream dos, byte[] buf, ByteCounter counter) throws IOException {
        long pos = offset;
        int rem = length;
        while (rem > 0) {
            int want = Math.min(buf.length, rem);
            ByteBuffer bb = ByteBuffer.wrap(buf, 0, want);
            int r = ch.read(bb, pos);
            if (r <= 0) throw new EOFException("Unexpected EOF at offset " + pos);
            dos.write(buf, 0, r);
            pos += r;
            rem -= r;
            counter.add(r);
        }
    }

    private static void streamSequentialLocked(Context ctx, SourceItem item, long offset, int length, int idx,
                                               InputStream[] streams, long[] positions, Object[] locks,
                                               DataOutputStream dos, byte[] buf, ByteCounter counter) throws IOException {
        synchronized (locks[idx]) {
            InputStream in = streams[idx];
            if (in == null || positions[idx] > offset) {
                if (in != null) try { in.close(); } catch (IOException ignored) { }
                if (item.localFile != null) in = new BufferedInputStream(new FileInputStream(item.localFile), IO_BUF);
                else if (item.contentUri != null && ctx != null) in = new BufferedInputStream(ctx.getContentResolver().openInputStream(item.contentUri), IO_BUF);
                streams[idx] = in;
                positions[idx] = 0L;
            }
            if (in == null) throw new IOException("Cannot open stream");
            while (positions[idx] < offset) {
                long sk = in.skip(offset - positions[idx]);
                if (sk <= 0) {
                    int d = in.read(buf, 0, (int) Math.min(buf.length, offset - positions[idx]));
                    if (d <= 0) throw new EOFException();
                    positions[idx] += d;
                } else {
                    positions[idx] += sk;
                }
            }
            int rem = length;
            while (rem > 0) {
                int r = in.read(buf, 0, Math.min(buf.length, rem));
                if (r <= 0) throw new EOFException();
                dos.write(buf, 0, r);
                positions[idx] += r;
                rem -= r;
                counter.add(r);
            }
        }
    }
}
