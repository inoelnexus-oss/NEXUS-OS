package me.champdev.weblock;

import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manual-toggle Subtitle Translator (OFF by default) for external .srt/.vtt/.ass files
 * and live embedded CueGroup lines, translating into the device/app default language.
 */
final class SubTranslator {
    private static final String TAG = "SubTranslator";
    private static final Pattern SRT_TIME = Pattern.compile("^\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{2,3}\\s*-->\\s*\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{2,3}.*$");
    private static final Pattern HTML_TAGS = Pattern.compile("<[^>]+>");
    private static final Pattern ASS_TAGS = Pattern.compile("\\{[^}]*\\}");

    private static SubFetch.Fetched makeFetched(File file, String ext) {
        SubFetch.Fetched f = new SubFetch.Fetched();
        f.file = file;
        f.ext = ext;
        f.charset = "UTF-8";
        return f;
    }

    /** Translates an already fetched .srt/.vtt/.ass file on disk cleanly while keeping timestamps & formatting intact. */
    static SubFetch.Fetched translateFile(SubFetch.Fetched src, String targetLang) {
        if (src == null || src.file == null || !src.file.exists()) return src;
        if (targetLang == null || targetLang.isEmpty()) targetLang = TextTranslator.deviceTargetLang();
        try {
            File outDir = new File(App.app.getCacheDir(), "subs");
            outDir.mkdirs();
            String key = sha1(src.file.getAbsolutePath() + "|" + src.file.length() + "|" + targetLang);
            File outFile = new File(outDir, "tr_" + targetLang + "_" + key + "." + src.ext);
            if (outFile.exists() && outFile.length() > 0) {
                return makeFetched(outFile, src.ext);
            }

            String raw = Sites.readAll(new FileInputStream(src.file));
            String translated;
            if ("ass".equalsIgnoreCase(src.ext) || "ssa".equalsIgnoreCase(src.ext)) {
                translated = translateAss(raw, targetLang);
            } else {
                translated = translateSrtOrVtt(raw, targetLang);
            }
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(translated.getBytes(StandardCharsets.UTF_8));
            }
            if (!translated.trim().isEmpty()) {
                try { LevelsRewards.recordStat("translated", 1); } catch (Throwable ignored) { }
            }
            return makeFetched(outFile, src.ext);
        } catch (Exception e) {
            Log.w(TAG, "translateFile fallback", e);
            return src;
        }
    }

    private static String translateSrtOrVtt(String raw, String targetLang) {
        String norm = raw.replace("\r\n", "\n").replace('\r', '\n');
        String[] blocks = norm.split("\n\n+");
        List<Integer> cueLineIndices = new ArrayList<>();
        List<String> blockOutputs = new ArrayList<>(blocks.length);
        List<String> toTranslate = new ArrayList<>();

        for (String b : blocks) {
            String trimmed = b.trim();
            if (trimmed.isEmpty()) {
                blockOutputs.add("");
                continue;
            }
            String[] lines = trimmed.split("\n", -1);
            int timeIdx = -1;
            for (int i = 0; i < lines.length; i++) {
                if (SRT_TIME.matcher(lines[i].trim()).matches() || lines[i].contains("-->")) {
                    timeIdx = i;
                    break;
                }
            }
            if (timeIdx < 0 || timeIdx + 1 >= lines.length) {
                blockOutputs.add(b);
                continue;
            }
            StringBuilder text = new StringBuilder();
            for (int i = timeIdx + 1; i < lines.length; i++) {
                if (text.length() > 0) text.append('\n');
                text.append(HTML_TAGS.matcher(lines[i]).replaceAll(""));
            }
            String plain = text.toString().trim();
            if (!TextTranslator.hasMeaningfulText(plain)) {
                blockOutputs.add(b);
                continue;
            }
            cueLineIndices.add(blockOutputs.size());
            StringBuilder hdr = new StringBuilder();
            for (int i = 0; i <= timeIdx; i++) {
                if (i > 0) hdr.append('\n');
                hdr.append(lines[i]);
            }
            blockOutputs.add(hdr.toString());
            toTranslate.add(plain);
        }

        // Batch translate in slices of 18 cues
        for (int off = 0; off < toTranslate.size(); off += 18) {
            int end = Math.min(toTranslate.size(), off + 18);
            List<String> chunk = toTranslate.subList(off, end);
            List<String> trChunk = TextTranslator.translateBatch(chunk, "auto", targetLang);
            for (int j = 0; j < trChunk.size(); j++) {
                int bi = cueLineIndices.get(off + j);
                blockOutputs.set(bi, blockOutputs.get(bi) + "\n" + trChunk.get(j));
            }
        }

        StringBuilder out = new StringBuilder();
        for (String b : blockOutputs) {
            if (b.isEmpty()) continue;
            if (out.length() > 0) out.append("\n\n");
            out.append(b);
        }
        out.append('\n');
        return out.toString();
    }

    private static String translateAss(String raw, String targetLang) {
        String norm = raw.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = norm.split("\n", -1);
        List<Integer> dlgIndices = new ArrayList<>();
        List<String> dlgPrefixes = new ArrayList<>();
        List<String> dlgTexts = new ArrayList<>();

        for (int i = 0; i < lines.length; i++) {
            String ln = lines[i];
            if (!ln.startsWith("Dialogue:")) continue;
            // Split on first 9 commas
            int commas = 0, splitAt = -1;
            for (int c = 0; c < ln.length(); c++) {
                if (ln.charAt(c) == ',') {
                    commas++;
                    if (commas == 9) { splitAt = c; break; }
                }
            }
            if (splitAt < 0 || splitAt + 1 >= ln.length()) continue;
            String prefix = ln.substring(0, splitAt + 1);
            String payload = ln.substring(splitAt + 1);
            String plain = ASS_TAGS.matcher(payload).replaceAll("").replace("\\N", "\n").replace("\\n", "\n").trim();
            if (!TextTranslator.hasMeaningfulText(plain)) continue;
            dlgIndices.add(i);
            dlgPrefixes.add(prefix);
            dlgTexts.add(plain);
        }

        for (int off = 0; off < dlgTexts.size(); off += 18) {
            int end = Math.min(dlgTexts.size(), off + 18);
            List<String> tr = TextTranslator.translateBatch(dlgTexts.subList(off, end), "auto", targetLang);
            for (int j = 0; j < tr.size(); j++) {
                int lineIdx = dlgIndices.get(off + j);
                lines[lineIdx] = dlgPrefixes.get(off + j) + tr.get(j).replace("\n", "\\N");
            }
        }
        return String.join("\n", lines);
    }

    /** Looks up a cached translation for a live embedded cue; returns null on cache miss and spawns async translation. */
    static String liveCueOrTranslateAsync(String rawText, String targetLang, Runnable onReady) {
        if (rawText == null || !TextTranslator.hasMeaningfulText(rawText)) return rawText;
        String clean = rawText.trim();
        String cached = TextTranslator.peekCache(clean, "auto", targetLang);
        if (cached != null) return cached;
        App.io.execute(() -> {
            try {
                String tr = TextTranslator.translate(clean, "auto", targetLang);
                if (tr != null && !tr.isEmpty()) {
                    try { LevelsRewards.recordStat("translated", 1); } catch (Throwable ignored) { }
                    if (onReady != null) App.main.post(onReady);
                }
            } catch (Throwable t) {
                Log.w(TAG, "live cue tr err", t);
            }
        });
        return null;
    }

    private static String sha1(String s) {
        try {
            byte[] b = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(s.hashCode());
        }
    }
}
