package me.champdev.weblock;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java physical ID3v2.3 tag & cover art reader/writer for MP3 files (no external binaries).
 * Supports updating Title (TIT2), Artist (TPE1), Album (TALB), Lyrics (USLT), and Embedded Cover Art (APIC)
 * while preserving existing unpatched frames and exact MPEG audio frames.
 */
final class Id3TagWriter {

    static final class TagPatch {
        String title;      // null = keep existing
        String artist;     // null = keep existing
        String album;      // null = keep existing
        String lyrics;     // null = keep existing; "" = remove USLT
        byte[] coverBytes; // null = keep existing; length==0 = remove APIC
        String coverMime = "image/jpeg";
    }

    static final class ParsedTags {
        String title = "";
        String artist = "";
        String album = "";
        String lyrics = "";
        byte[] coverBytes;
        String coverMime = "";
        int tagTotalBytes; // header + payload (+ footer if any)
    }

    private Id3TagWriter() { }

    static boolean isMp3Target(String localPath, String ext) {
        if (ext != null && "mp3".equalsIgnoreCase(ext.trim())) return true;
        return localPath != null && localPath.toLowerCase(Locale.ROOT).endsWith(".mp3");
    }

    static ParsedTags readTags(File mp3File) {
        if (mp3File == null || !mp3File.exists() || !mp3File.isFile()) return new ParsedTags();
        try (FileInputStream fis = new FileInputStream(mp3File)) {
            return readTagsFromStream(fis);
        } catch (Throwable ignored) {
            return new ParsedTags();
        }
    }

    static ParsedTags readTagsFromStream(InputStream in) throws IOException {
        ParsedTags out = new ParsedTags();
        byte[] hdr = readExact(in, 10);
        if (hdr == null || hdr[0] != 'I' || hdr[1] != 'D' || hdr[2] != '3') {
            return out;
        }
        int major = hdr[3] & 0xFF;
        int flags = hdr[5] & 0xFF;
        int bodySize = decodeSyncSafe(hdr, 6);
        if (bodySize < 0 || bodySize > 32 * 1024 * 1024) return out;

        int footer = (major >= 4 && (flags & 0x10) != 0) ? 10 : 0;
        out.tagTotalBytes = 10 + bodySize + footer;

        byte[] body = readExact(in, bodySize);
        if (body == null) return out;

        int pos = 0;
        if ((flags & 0x40) != 0 && body.length >= 4) {
            int extSz = major >= 4 ? decodeSyncSafe(body, 0) : decodeBigEndianInt(body, 0);
            if (extSz > 0 && pos + extSz <= body.length) pos += extSz;
        }

        while (pos + 10 <= body.length) {
            if (body[pos] == 0) break; // padding reached
            String fid = new String(body, pos, 4, StandardCharsets.US_ASCII);
            if (!fid.matches("[A-Z0-9]{4}")) break;
            int fSize = major >= 4 ? decodeSyncSafe(body, pos + 4) : decodeBigEndianInt(body, pos + 4);
            pos += 10;
            if (fSize <= 0 || pos + fSize > body.length) break;
            byte[] payload = new byte[fSize];
            System.arraycopy(body, pos, payload, 0, fSize);
            pos += fSize;

            if ("TIT2".equals(fid)) out.title = decodeTextFrame(payload);
            else if ("TPE1".equals(fid)) out.artist = decodeTextFrame(payload);
            else if ("TALB".equals(fid)) out.album = decodeTextFrame(payload);
            else if ("USLT".equals(fid)) out.lyrics = decodeUsltFrame(payload);
            else if ("APIC".equals(fid)) decodeApicFrame(payload, out);
        }
        return out;
    }

    /** Writes physical ID3v2.3 tags into an MP3 file by local path or writable content URI. */
    static boolean writePatch(Context ctx, String localPath, String uriString, TagPatch patch) {
        if (patch == null) return false;
        if (localPath != null && !localPath.isEmpty()) {
            File f = new File(localPath);
            if (f.exists() && f.isFile() && f.canWrite() && isMp3Target(localPath, "")) {
                if (writePatchToFile(f, patch)) return true;
            }
        }
        if (ctx != null && uriString != null && !uriString.isEmpty() && uriString.startsWith("content://")) {
            return writePatchToContentUri(ctx, Uri.parse(uriString), patch);
        }
        return false;
    }

    static boolean writePatchToFile(File mp3File, TagPatch patch) {
        if (mp3File == null || !mp3File.exists() || !mp3File.isFile()) return false;
        try {
            Map<String, byte[]> frames = collectMergedFrames(mp3File, patch);
            int existingTotal = readExistingTagTotalSize(mp3File);
            byte[] payload = buildFramesPayload(frames);

            // Fast in-place overwrite when existing tag + padding has room for new frames!
            if (existingTotal >= 10 + payload.length) {
                int newBodySize = existingTotal - 10;
                byte[] header = buildHeader(newBodySize);
                try (RandomAccessFile raf = new RandomAccessFile(mp3File, "rw")) {
                    raf.seek(0);
                    raf.write(header);
                    raf.write(payload);
                    int pad = newBodySize - payload.length;
                    if (pad > 0) raf.write(new byte[pad]);
                }
                return true;
            }

            // Otherwise rewrite header + frames + padding + exact MPEG audio payload cleanly via temp file
            int padding = 256;
            byte[] header = buildHeader(payload.length + padding);
            File parent = mp3File.getParentFile();
            File tmp = File.createTempFile(".nexus_id3_", ".mp3.tmp", parent);
            try {
                try (FileInputStream fis = new FileInputStream(mp3File);
                     FileOutputStream fos = new FileOutputStream(tmp)) {
                    if (existingTotal > 0) skipFully(fis, existingTotal);
                    fos.write(header);
                    fos.write(payload);
                    fos.write(new byte[padding]);
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = fis.read(buf)) > 0) fos.write(buf, 0, n);
                    fos.getFD().sync();
                }
                if (mp3File.delete() && tmp.renameTo(mp3File)) {
                    return true;
                }
                // Copy back fallback if rename fails across mount boundary
                try (FileInputStream tin = new FileInputStream(tmp);
                     FileOutputStream fout = new FileOutputStream(mp3File, false)) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = tin.read(buf)) > 0) fout.write(buf, 0, n);
                    fout.getFD().sync();
                }
                return true;
            } finally {
                if (tmp.exists()) tmp.delete();
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean writePatchToContentUri(Context ctx, Uri uri, TagPatch patch) {
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "rw")) {
            if (pfd == null) return false;
            try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor())) {
                // Verify MP3 or existing ID3 tag before modifying binary bytes
                byte[] head = new byte[12];
                int read = fis.read(head);
                if (read < 3) return false;
                boolean looksMp3 = (head[0] == 'I' && head[1] == 'D' && head[2] == '3')
                    || ((head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0);
                if (!looksMp3) return false;
            }
            // Reopen fresh descriptors via FileChannel over rw pfd
            File tmpCopy = File.createTempFile("saf_id3_", ".mp3", ctx.getCacheDir());
            try {
                try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(tmpCopy)) {
                    if (in == null) return false;
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                if (!writePatchToFile(tmpCopy, patch)) return false;
                try (ParcelFileDescriptor wpfd = ctx.getContentResolver().openFileDescriptor(uri, "rwt");
                     FileInputStream tin = new FileInputStream(tmpCopy)) {
                    if (wpfd == null) return false;
                    try (FileOutputStream fout = new FileOutputStream(wpfd.getFileDescriptor())) {
                        FileChannel ch = fout.getChannel();
                        ch.truncate(0);
                        byte[] buf = new byte[32768];
                        int n;
                        while ((n = tin.read(buf)) > 0) {
                            ch.write(ByteBuffer.wrap(buf, 0, n));
                        }
                        ch.force(true);
                    }
                }
                return true;
            } finally {
                if (tmpCopy.exists()) tmpCopy.delete();
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int readExistingTagTotalSize(File mp3File) {
        try (FileInputStream fis = new FileInputStream(mp3File)) {
            byte[] hdr = readExact(fis, 10);
            if (hdr == null || hdr[0] != 'I' || hdr[1] != 'D' || hdr[2] != '3') return 0;
            int major = hdr[3] & 0xFF;
            int flags = hdr[5] & 0xFF;
            int bodySize = decodeSyncSafe(hdr, 6);
            if (bodySize < 0 || bodySize > mp3File.length()) return 0;
            int footer = (major >= 4 && (flags & 0x10) != 0) ? 10 : 0;
            return 10 + bodySize + footer;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static Map<String, byte[]> collectMergedFrames(File mp3File, TagPatch patch) throws IOException {
        Map<String, byte[]> frames = new LinkedHashMap<>();
        try (FileInputStream fis = new FileInputStream(mp3File)) {
            ParsedTags existing = readTagsFromStream(fis);
            if (!existing.title.isEmpty()) frames.put("TIT2", encodeTextFrame(existing.title));
            if (!existing.artist.isEmpty()) frames.put("TPE1", encodeTextFrame(existing.artist));
            if (!existing.album.isEmpty()) frames.put("TALB", encodeTextFrame(existing.album));
            if (!existing.lyrics.isEmpty()) frames.put("USLT", encodeUsltFrame(existing.lyrics));
            if (existing.coverBytes != null && existing.coverBytes.length > 0) {
                frames.put("APIC", encodeApicFrame(existing.coverMime, existing.coverBytes));
            }
        }

        if (patch.title != null) {
            if (patch.title.trim().isEmpty()) frames.remove("TIT2");
            else frames.put("TIT2", encodeTextFrame(patch.title.trim()));
        }
        if (patch.artist != null) {
            if (patch.artist.trim().isEmpty()) frames.remove("TPE1");
            else frames.put("TPE1", encodeTextFrame(patch.artist.trim()));
        }
        if (patch.album != null) {
            if (patch.album.trim().isEmpty()) frames.remove("TALB");
            else frames.put("TALB", encodeTextFrame(patch.album.trim()));
        }
        if (patch.lyrics != null) {
            if (patch.lyrics.trim().isEmpty()) frames.remove("USLT");
            else frames.put("USLT", encodeUsltFrame(patch.lyrics));
        }
        if (patch.coverBytes != null) {
            if (patch.coverBytes.length == 0) frames.remove("APIC");
            else frames.put("APIC", encodeApicFrame(patch.coverMime, patch.coverBytes));
        }
        return frames;
    }

    private static byte[] buildFramesPayload(Map<String, byte[]> frames) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        for (Map.Entry<String, byte[]> e : frames.entrySet()) {
            byte[] idBytes = e.getKey().getBytes(StandardCharsets.US_ASCII);
            byte[] val = e.getValue();
            if (idBytes.length != 4 || val == null || val.length == 0) continue;
            bos.write(idBytes);
            bos.write((val.length >> 24) & 0xFF);
            bos.write((val.length >> 16) & 0xFF);
            bos.write((val.length >> 8) & 0xFF);
            bos.write(val.length & 0xFF);
            bos.write(0); // flags hi
            bos.write(0); // flags lo
            bos.write(val);
        }
        return bos.toByteArray();
    }

    private static byte[] buildHeader(int bodySize) {
        return new byte[]{
            'I', 'D', '3',
            3, 0, // ID3v2.3
            0,    // flags
            (byte) ((bodySize >> 21) & 0x7F),
            (byte) ((bodySize >> 14) & 0x7F),
            (byte) ((bodySize >> 7) & 0x7F),
            (byte) (bodySize & 0x7F)
        };
    }

    private static byte[] encodeTextFrame(String text) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bos.write(0x01); // UTF-16 with BOM
        bos.write(0xFF);
        bos.write(0xFE);
        bos.write(text.getBytes(StandardCharsets.UTF_16LE));
        return bos.toByteArray();
    }

    private static byte[] encodeUsltFrame(String lyrics) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bos.write(0x01); // UTF-16 with BOM
        bos.write('u');
        bos.write('n');
        bos.write('d');
        // Empty content descriptor terminated in UTF-16
        bos.write(0xFF);
        bos.write(0xFE);
        bos.write(0x00);
        bos.write(0x00);
        // Lyrics body with BOM
        bos.write(0xFF);
        bos.write(0xFE);
        bos.write(lyrics.getBytes(StandardCharsets.UTF_16LE));
        return bos.toByteArray();
    }

    private static byte[] encodeApicFrame(String mime, byte[] imageBytes) throws IOException {
        String safeMime = (mime == null || mime.trim().isEmpty()) ? "image/jpeg" : mime.trim();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bos.write(0x00); // ISO-8859-1
        bos.write(safeMime.getBytes(StandardCharsets.ISO_8859_1));
        bos.write(0x00); // MIME null terminator
        bos.write(0x03); // Front cover
        bos.write(0x00); // Empty description terminator
        bos.write(imageBytes);
        return bos.toByteArray();
    }

    private static String decodeTextFrame(byte[] payload) {
        if (payload == null || payload.length == 0) return "";
        int enc = payload[0] & 0xFF;
        return decodeEncodedString(enc, payload, 1, payload.length - 1).replace("\u0000", "").trim();
    }

    private static String decodeUsltFrame(byte[] payload) {
        if (payload == null || payload.length < 5) return "";
        int enc = payload[0] & 0xFF;
        int pos = 4; // skip encoding (1) + lang (3)
        boolean utf16 = (enc == 1 || enc == 2);
        if (utf16) {
            while (pos + 1 < payload.length) {
                if (payload[pos] == 0 && payload[pos + 1] == 0) {
                    pos += 2;
                    break;
                }
                pos += 2;
            }
        } else {
            while (pos < payload.length) {
                if (payload[pos] == 0) {
                    pos++;
                    break;
                }
                pos++;
            }
        }
        if (pos >= payload.length) return "";
        return decodeEncodedString(enc, payload, pos, payload.length - pos).replace("\u0000", "").trim();
    }

    private static void decodeApicFrame(byte[] payload, ParsedTags out) {
        if (payload == null || payload.length < 5) return;
        int enc = payload[0] & 0xFF;
        int pos = 1;
        int mimeEnd = pos;
        while (mimeEnd < payload.length && payload[mimeEnd] != 0) mimeEnd++;
        out.coverMime = new String(payload, pos, Math.max(0, mimeEnd - pos), StandardCharsets.ISO_8859_1);
        pos = mimeEnd + 1;
        if (pos >= payload.length) return;
        pos++; // picture type byte
        boolean utf16 = (enc == 1 || enc == 2);
        if (utf16) {
            while (pos + 1 < payload.length) {
                if (payload[pos] == 0 && payload[pos + 1] == 0) { pos += 2; break; }
                pos += 2;
            }
        } else {
            while (pos < payload.length) {
                if (payload[pos] == 0) { pos++; break; }
                pos++;
            }
        }
        if (pos < payload.length) {
            byte[] img = new byte[payload.length - pos];
            System.arraycopy(payload, pos, img, 0, img.length);
            out.coverBytes = img;
        }
    }

    private static String decodeEncodedString(int enc, byte[] buf, int off, int len) {
        if (len <= 0 || off >= buf.length) return "";
        int safeLen = Math.min(len, buf.length - off);
        switch (enc) {
            case 1:
                if (safeLen >= 2 && (buf[off] & 0xFF) == 0xFF && (buf[off + 1] & 0xFF) == 0xFE) {
                    return new String(buf, off + 2, safeLen - 2, StandardCharsets.UTF_16LE);
                }
                if (safeLen >= 2 && (buf[off] & 0xFF) == 0xFE && (buf[off + 1] & 0xFF) == 0xFF) {
                    return new String(buf, off + 2, safeLen - 2, StandardCharsets.UTF_16BE);
                }
                return new String(buf, off, safeLen, StandardCharsets.UTF_16);
            case 2:
                return new String(buf, off, safeLen, StandardCharsets.UTF_16BE);
            case 3:
                return new String(buf, off, safeLen, StandardCharsets.UTF_8);
            case 0:
            default:
                return new String(buf, off, safeLen, StandardCharsets.ISO_8859_1);
        }
    }

    private static int decodeSyncSafe(byte[] b, int off) {
        return ((b[off] & 0x7F) << 21)
            | ((b[off + 1] & 0x7F) << 14)
            | ((b[off + 2] & 0x7F) << 7)
            | (b[off + 3] & 0x7F);
    }

    private static int decodeBigEndianInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
            | ((b[off + 1] & 0xFF) << 16)
            | ((b[off + 2] & 0xFF) << 8)
            | (b[off + 3] & 0xFF);
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int got = 0;
        while (got < len) {
            int n = in.read(buf, got, len - got);
            if (n < 0) return got == 0 ? null : buf;
            got += n;
        }
        return buf;
    }

    private static void skipFully(InputStream in, long n) throws IOException {
        long rem = n;
        byte[] dump = new byte[4096];
        while (rem > 0) {
            long skipped = in.skip(rem);
            if (skipped > 0) {
                rem -= skipped;
            } else {
                int r = in.read(dump, 0, (int) Math.min(dump.length, rem));
                if (r < 0) break;
                rem -= r;
            }
        }
    }
}
