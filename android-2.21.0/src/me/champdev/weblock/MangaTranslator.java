package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Automatic Manga / Manhwa / Webtoon speech-bubble OCR + translator:
 * 1) On-Device Unlimited Pipeline:
 *    - ML Kit Text Recognition v2 (Latin, Japanese, Korean, Chinese) with tall-webtoon slicing
 *    - Google ML Kit On-Device Translation using locally downloaded language packs (0 request limits!)
 *    - Native Android SDK Canvas rendering (draws bubble masks + centered comic text onto page bitmap)
 * 2) Optional Self-Hosted GPU Server Pipeline (zyddnys/manga-image-translator):
 *    - Uploads page to user's Docker/HTTP server for AI background inpainting + comic typesetting
 *    - Falls back cleanly to On-Device ML Kit + Canvas if server is offline
 */
final class MangaTranslator {
    private static final String TAG = "MangaTranslator";
    private static final ExecutorService WORKER = Executors.newFixedThreadPool(2);
    private static final Map<String, String> PAGE_CACHE = Collections.synchronizedMap(
        new LinkedHashMap<String, String>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > 90;
            }
        }
    );

    static final class Result {
        final String json;
        final String imagePath;
        final int bubbleCount;
        final boolean netFailed;
        final boolean usedServer;
        final Set<String> missingPacks;

        Result(String json, String imagePath, int bubbleCount, boolean netFailed, boolean usedServer, Set<String> missingPacks) {
            this.json = json == null ? "[]" : json;
            this.imagePath = imagePath == null ? "" : imagePath;
            this.bubbleCount = bubbleCount;
            this.netFailed = netFailed;
            this.usedServer = usedServer;
            this.missingPacks = missingPacks == null ? Collections.emptySet() : missingPacks;
        }
    }

    private static final class BlockRect {
        final Rect rect;
        final String text;

        BlockRect(Rect rect, String text) {
            this.rect = rect;
            this.text = text;
        }
    }

    private static TextRecognizer latinRec, jaRec, koRec, zhRec;

    private static synchronized TextRecognizer recognizer(String script) {
        switch (script) {
            case "ja":
                if (jaRec == null) jaRec = TextRecognition.getClient(new JapaneseTextRecognizerOptions.Builder().build());
                return jaRec;
            case "ko":
                if (koRec == null) koRec = TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
                return koRec;
            case "zh":
                if (zhRec == null) zhRec = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                return zhRec;
            default:
                if (latinRec == null) latinRec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                return latinRec;
        }
    }

    static boolean isEnabled() {
        return App.prefs == null || App.prefs.getBoolean("manga_auto_tr", true);
    }

    static void setEnabled(boolean on) {
        if (App.prefs != null) App.prefs.edit().putBoolean("manga_auto_tr", on).apply();
    }

    static String sourceScript() {
        return App.prefs == null ? "auto" : App.prefs.getString("manga_tr_src", "auto");
    }

    static void setSourceScript(String src) {
        if (App.prefs != null) App.prefs.edit().putString("manga_tr_src", src == null || src.isEmpty() ? "auto" : src).apply();
    }

    static File translatedImageDir() {
        File dir = new File(App.app.getCacheDir(), "manga_tr_img");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static String safeFilePart(String s) {
        if (s == null || s.isEmpty()) return "ch";
        return s.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    static File getTranslatedImageFile(String chapterKey, int pageIndex) {
        return new File(translatedImageDir(), safeFilePart(chapterKey) + "_p" + pageIndex + ".jpg");
    }

    static String getCached(String chapterKey, int pageIndex, String srcScript) {
        String tgt = TextTranslator.deviceTargetLang();
        String effSrc = (srcScript == null || srcScript.isEmpty()) ? "auto" : srcScript;
        return PAGE_CACHE.get(cacheKey(chapterKey, pageIndex, effSrc, tgt));
    }

    static void clearChapterCache(String chapterPrefix) {
        if (chapterPrefix == null || chapterPrefix.isEmpty()) return;
        synchronized (PAGE_CACHE) {
            Iterator<String> it = PAGE_CACHE.keySet().iterator();
            while (it.hasNext()) {
                if (it.next().startsWith(chapterPrefix + ":")) it.remove();
            }
        }
        String safePref = safeFilePart(chapterPrefix);
        File[] files = translatedImageDir().listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().startsWith(safePref)) {
                    try { f.delete(); } catch (Exception ignored) { }
                }
            }
        }
    }

    private static String cacheKey(String chapterKey, int pageIndex, String effSrc, String tgt) {
        return chapterKey + ":" + pageIndex + ":" + effSrc + ":" + tgt + ":" + TextTranslator.mangaEngineMode();
    }

    static void translateAsync(String chapterKey, int pageIndex, byte[] imageBytes, String srcScript, String chapterLangHint, Consumer<Result> onResult) {
        if (imageBytes == null || imageBytes.length < 256 || !isEnabled()) return;
        String tgt = TextTranslator.deviceTargetLang();
        String effSrc = (srcScript == null || srcScript.isEmpty()) ? "auto" : srcScript;
        String ck = cacheKey(chapterKey, pageIndex, effSrc, tgt);
        File outImg = getTranslatedImageFile(chapterKey, pageIndex);
        String cachedJson = PAGE_CACHE.get(ck);
        if (outImg.exists() && outImg.length() > 512 && cachedJson != null) {
            int cnt = 0;
            try { cnt = new JSONArray(cachedJson).length(); } catch (Exception ignored) { }
            if (onResult != null) onResult.accept(new Result(cachedJson, outImg.getAbsolutePath(), cnt, false, false, Collections.emptySet()));
            return;
        }
        WORKER.execute(() -> {
            Result res = processImage(chapterKey, pageIndex, imageBytes, effSrc, chapterLangHint, tgt, outImg);
            if (res != null && !res.netFailed && res.missingPacks.isEmpty()) {
                PAGE_CACHE.put(ck, res.json);
            }
            if (onResult != null) {
                onResult.accept(res != null ? res : new Result("[]", "", 0, true, false, Collections.emptySet()));
            }
        });
    }

    private static Bitmap decodePageBitmap(byte[] bytes) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            int sample = 1;
            while ((bounds.outWidth / sample) > 1400 || ((long) (bounds.outWidth / sample) * (bounds.outHeight / sample)) > 14_000_000L) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (bmp != null) return bmp;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                ImageDecoder.Source src = ImageDecoder.createSource(ByteBuffer.wrap(bytes));
                return ImageDecoder.decodeBitmap(src, (decoder, info, source) -> {
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    int w = info.getSize().getWidth();
                    int h = info.getSize().getHeight();
                    if (w > 1400) {
                        int nh = Math.max(1, (int) Math.round(h * (1400.0 / w)));
                        decoder.setTargetSize(1400, nh);
                    }
                });
            } catch (Throwable t) {
                Log.w(TAG, "ImageDecoder fallback failed: " + t.getMessage());
            }
        }
        return null;
    }

    private static Result processImage(String chapterKey, int pageIndex, byte[] bytes, String srcScript,
                                       String chapterLangHint, String tgtLang, File outFile) {
        String engineMode = TextTranslator.mangaEngineMode();
        String serverUrl = TextTranslator.mangaServerUrl();

        // 1) Self-hosted GPU Server / API Mode (zyddnys/manga-image-translator)
        if (TextTranslator.MODE_SERVER.equals(engineMode) && !serverUrl.isEmpty()) {
            if (tryGpuServerTranslation(bytes, tgtLang, serverUrl, outFile)) {
                try { LevelsRewards.recordStat("translated", 1); } catch (Throwable ignored) { }
                return new Result("[]", outFile.getAbsolutePath(), 1, false, true, Collections.emptySet());
            }
        }

        // 2) On-Device ML Kit OCR + ML Kit On-Device Translation + Native Android Canvas Rendering
        Bitmap bmp = null;
        try {
            bmp = decodePageBitmap(bytes);
            if (bmp == null) return null;

            int imgW = bmp.getWidth();
            int imgH = bmp.getHeight();
            if (imgW < 64 || imgH < 64) return new Result("[]", "", 0, false, false, Collections.emptySet());

            List<BlockRect> detected = new ArrayList<>();
            String[] chosenScript = {srcScript};

            if (imgH > 2400 && imgH > imgW * 2) {
                int sliceH = 1750;
                int stepY = 1580;
                for (int topY = 0; topY < imgH; topY += stepY) {
                    int h = Math.min(sliceH, imgH - topY);
                    if (h < 96) break;
                    Bitmap slice = Bitmap.createBitmap(bmp, 0, topY, imgW, h);
                    try {
                        collectBlocks(slice, topY, imgW, srcScript, chapterLangHint, chosenScript, detected);
                    } finally {
                        if (slice != bmp && !slice.isRecycled()) slice.recycle();
                    }
                    if (topY + h >= imgH) break;
                }
            } else {
                collectBlocks(bmp, 0, imgW, srcScript, chapterLangHint, chosenScript, detected);
            }

            if (detected.isEmpty()) return new Result("[]", "", 0, false, false, Collections.emptySet());

            List<Rect> rects = new ArrayList<>(detected.size());
            List<String> rawTexts = new ArrayList<>(detected.size());
            for (BlockRect b : detected) {
                rects.add(b.rect);
                rawTexts.add(b.text);
            }

            String batchSrc = "auto".equals(chosenScript[0]) ? "auto" : chosenScript[0];
            Set<String> missingPacks = new LinkedHashSet<>();
            boolean[] netFailed = {false};
            List<String> translated = TextTranslator.translateForMangaBatch(
                rawTexts, batchSrc, tgtLang, engineMode, missingPacks, netFailed);

            List<BlockRect> canvasBubbles = new ArrayList<>();
            JSONArray arr = new JSONArray();
            int unchangedNonTarget = 0;

            for (int i = 0; i < rects.size() && i < translated.size(); i++) {
                Rect r = rects.get(i);
                String out = translated.get(i);
                String orig = rawTexts.get(i);
                if (out == null || out.trim().isEmpty()) continue;
                String trimmedOut = out.trim();
                String trimmedOrig = orig.trim();

                if (trimmedOut.equalsIgnoreCase(trimmedOrig)) {
                    if (!tgtLang.equalsIgnoreCase(chosenScript[0])) unchangedNonTarget++;
                    continue;
                }

                canvasBubbles.add(new BlockRect(r, trimmedOut));

                float x = Math.max(0.5f, r.left * 100f / imgW - 0.8f);
                float y = Math.max(0.3f, r.top * 100f / imgH - 0.5f);
                float w = Math.min(98.5f - x, r.width() * 100f / imgW + 1.8f);
                float h = Math.min(98.5f - y, r.height() * 100f / imgH + 1.2f);

                JSONObject o = new JSONObject();
                o.put("x", round2(x));
                o.put("y", round2(y));
                o.put("w", round2(Math.max(w, 12f)));
                o.put("h", round2(Math.max(h, 2.2f)));
                o.put("t", trimmedOut);
                arr.put(o);
            }

            if (canvasBubbles.isEmpty()) {
                boolean missingOnly = !missingPacks.isEmpty() && unchangedNonTarget > 0;
                return new Result("[]", "", 0, !missingOnly && netFailed[0] && unchangedNonTarget > 0, false, missingPacks);
            }

            // Render translated bubbles onto bitmap using Android Canvas SDK
            String renderedPath = renderCanvasBitmap(bmp, canvasBubbles, outFile);
            try { LevelsRewards.recordStat("translated", 1); } catch (Throwable ignored) { }
            return new Result(arr.toString(), renderedPath, canvasBubbles.size(), false, false, missingPacks);
        } catch (Throwable e) {
            Log.w(TAG, "Manga OCR/translate error", e);
            return null;
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

    /**
     * Renders translated dialogue directly onto speech bubbles using Android's Canvas, Paint,
     * TextPaint, and StaticLayout APIs. Automatically detects dark vs light speech bubbles so
     * contrast stays crisp without hardcoding white-only boxes.
     */
    private static String renderCanvasBitmap(Bitmap srcBmp, List<BlockRect> bubbles, File outFile) {
        if (srcBmp == null || bubbles.isEmpty()) return "";
        Bitmap canvasBmp = null;
        try {
            int imgW = srcBmp.getWidth();
            int imgH = srcBmp.getHeight();
            canvasBmp = srcBmp.isMutable() && srcBmp.getConfig() == Bitmap.Config.ARGB_8888
                ? srcBmp.copy(Bitmap.Config.ARGB_8888, true)
                : Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(canvasBmp);
            if (!(srcBmp.isMutable() && srcBmp.getConfig() == Bitmap.Config.ARGB_8888)) {
                canvas.drawBitmap(srcBmp, 0f, 0f, null);
            }

            Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            fillPaint.setStyle(Paint.Style.FILL);
            Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(Math.max(1.5f, imgW * 0.002f));

            TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

            for (BlockRect br : bubbles) {
                Rect r = br.rect;
                int padX = Math.max(8, Math.round(r.width() * 0.10f));
                int padY = Math.max(6, Math.round(r.height() * 0.10f));
                float left = Math.max(3f, r.left - padX);
                float top = Math.max(3f, r.top - padY);
                float right = Math.min(imgW - 3f, r.right + padX);
                float bottom = Math.min(imgH - 3f, r.bottom + padY);
                float boxW = right - left;
                float boxH = bottom - top;

                // Ensure minimum readable box width for tight vertical Japanese bubbles
                float minW = Math.min(imgW * 0.36f, Math.max(boxW, Math.min(180f, imgW * 0.20f)));
                if (boxW < minW) {
                    float cx = (left + right) * 0.5f;
                    left = Math.max(3f, cx - minW * 0.5f);
                    right = Math.min(imgW - 3f, left + minW);
                    boxW = right - left;
                }
                float minH = Math.max(boxH, 36f);
                if (boxH < minH) {
                    float cy = (top + bottom) * 0.5f;
                    top = Math.max(3f, cy - minH * 0.5f);
                    bottom = Math.min(imgH - 3f, top + minH);
                    boxH = bottom - top;
                }

                // Sample bubble edge luminance to match light vs dark speech bubbles
                int avgLum = sampleBorderLuminance(srcBmp, r);
                boolean darkBubble = avgLum < 115;

                fillPaint.setColor(darkBubble ? 0xF20D1322 : 0xFAFFFFFF);
                strokePaint.setColor(darkBubble ? 0x55E2E8F0 : 0x400F172A);
                textPaint.setColor(darkBubble ? 0xFFF8FAFC : 0xFF0B1120);

                RectF rectF = new RectF(left, top, right, bottom);
                float radius = Math.min(Math.min(boxW, boxH) * 0.28f, 22f);
                canvas.drawRoundRect(rectF, radius, radius, fillPaint);
                canvas.drawRoundRect(rectF, radius, radius, strokePaint);

                int innerW = Math.max(24, Math.round(boxW - 12f));
                int innerH = Math.max(20, Math.round(boxH - 8f));
                StaticLayout layout = fitTextLayout(br.text, textPaint, innerW, innerH);
                float drawX = left + (boxW - innerW) * 0.5f;
                float drawY = top + Math.max(2f, (boxH - layout.getHeight()) * 0.5f);

                canvas.save();
                canvas.clipRect(rectF);
                canvas.translate(drawX, drawY);
                layout.draw(canvas);
                canvas.restore();
            }

            if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                canvasBmp.compress(Bitmap.CompressFormat.JPEG, 88, fos);
            }
            return outFile.getAbsolutePath();
        } catch (Throwable t) {
            Log.w(TAG, "Canvas render failed: " + t.getMessage());
            return "";
        } finally {
            if (canvasBmp != null && !canvasBmp.isRecycled()) canvasBmp.recycle();
        }
    }

    private static int sampleBorderLuminance(Bitmap bmp, Rect r) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[][] pts = {
            {Math.max(0, Math.min(w - 1, r.left - 2)), Math.max(0, Math.min(h - 1, r.centerY()))},
            {Math.max(0, Math.min(w - 1, r.right + 2)), Math.max(0, Math.min(h - 1, r.centerY()))},
            {Math.max(0, Math.min(w - 1, r.centerX())), Math.max(0, Math.min(h - 1, r.top - 2))},
            {Math.max(0, Math.min(w - 1, r.centerX())), Math.max(0, Math.min(h - 1, r.bottom + 2))}
        };
        int sum = 0;
        for (int[] p : pts) {
            int px = bmp.getPixel(p[0], p[1]);
            int lum = (int) (0.299 * Color.red(px) + 0.587 * Color.green(px) + 0.114 * Color.blue(px));
            sum += lum;
        }
        return sum / pts.length;
    }

    private static StaticLayout fitTextLayout(String text, TextPaint paint, int maxW, int maxH) {
        float hi = Math.min(40f, Math.max(16f, maxH * 0.45f));
        float lo = 9f;
        StaticLayout best = null;
        for (float sz = hi; sz >= lo; sz -= 1.5f) {
            paint.setTextSize(sz);
            StaticLayout sl = StaticLayout.Builder.obtain(text, 0, text.length(), paint, maxW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.05f)
                .setIncludePad(false)
                .build();
            best = sl;
            if (sl.getHeight() <= maxH) return sl;
        }
        return best;
    }

    /**
     * Sends the manga page to a user-hosted zyddnys/manga-image-translator HTTP/Docker server
     * (/translate/with-form/image/stream or /translate/image) to remove Japanese text, inpaint
     * the background art, and render translated comic typography.
     */
    private static boolean tryGpuServerTranslation(byte[] imageBytes, String tgtLang, String serverBase, File outFile) {
        String mtLang = toMangaImageTranslatorLang(tgtLang);
        String[] endpoints = {
            serverBase + "/translate/with-form/image/stream",
            serverBase + "/translate/image"
        };
        String cfgJson = "{\"translator\":{\"target_lang\":\"" + mtLang + "\"},\"detector\":{\"detector\":\"default\"},\"render\":{\"alignment\":\"center\"}}";
        String boundary = "----NexusMangaBoundary" + System.currentTimeMillis();

        for (String endpoint : endpoints) {
            HttpURLConnection c = null;
            try {
                c = Warp.connect(endpoint, java.net.Proxy.NO_PROXY, 20000, 90000);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                c.setRequestProperty("Accept", "image/png,image/jpeg,image/webp,*/*");

                ByteArrayOutputStream reqBody = new ByteArrayOutputStream();
                writeFormField(reqBody, boundary, "config", cfgJson);
                writeFileField(reqBody, boundary, "image", "page.jpg", "image/jpeg", imageBytes);
                reqBody.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
                byte[] payload = reqBody.toByteArray();

                c.setFixedLengthStreamingMode(payload.length);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(payload);
                }

                int code = c.getResponseCode();
                if (code >= 200 && code < 300) {
                    byte[] respBytes = readLimited(c.getInputStream(), 20 * 1024 * 1024);
                    if (respBytes != null && looksLikeImage(respBytes)) {
                        if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(outFile)) {
                            fos.write(respBytes);
                        }
                        return true;
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "GPU server call failed (" + endpoint + "): " + e.getMessage());
            } finally {
                if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
            }
        }
        return false;
    }

    private static void writeFormField(ByteArrayOutputStream out, String boundary, String name, String value) throws Exception {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write((value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private static void writeFileField(ByteArrayOutputStream out, String boundary, String name, String filename, String mime, byte[] data) throws Exception {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + filename + "\"\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(data);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] readLimited(InputStream is, int maxBytes) {
        if (is == null) return null;
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) return null;
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean looksLikeImage(byte[] b) {
        if (b == null || b.length < 256) return false;
        // JPEG: FF D8
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) return true;
        // PNG: 89 50 4E 47
        if ((b[0] & 0xFF) == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47) return true;
        // WEBP: RIFF....WEBP
        return b.length > 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F';
    }

    private static String toMangaImageTranslatorLang(String lang) {
        if (lang == null) return "ESP";
        switch (lang.toLowerCase(Locale.ROOT)) {
            case "en": return "ENG";
            case "pt": return "PTB";
            case "fr": return "FRA";
            case "de": return "DEU";
            case "it": return "ITA";
            case "ja": return "JPN";
            case "ko": return "KOR";
            case "zh": return "CHS";
            case "ru": return "RUS";
            case "ar": return "ARA";
            default: return "ESP";
        }
    }

    /**
     * Reusable setup dialog for BOTH MangaReaderActivity and Home Settings:
     * - Switch Engine Mode: ML Kit Offline + Canvas (Unlimited) / Hybrid / Self-hosted GPU Server
     * - Download or delete Google ML Kit On-Device Language Packs directly onto phone
     * - Configure zyddnys/manga-image-translator GPU Server URL
     */
    static void showSetupDialog(Activity act, Runnable onChanged) {
        if (act == null || act.isFinishing()) return;
        int dp8 = Home.dp(act, 8), dp12 = Home.dp(act, 12), dp14 = Home.dp(act, 14);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(dp14, dp12, dp14, dp12);

        TextView head = new TextView(act);
        head.setText("Traducción de Mangas (ML Kit Offline + Canvas / GPU)");
        head.setTextColor(Color.WHITE);
        head.setTextSize(16);
        head.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        root.addView(head);

        TextView sub = new TextView(act);
        sub.setText("• ML Kit Offline + Canvas: descarga paquetes de idioma (~30 MB c/u) directo al teléfono. 0 límites de peticiones.\n• Servidor GPU (zyddnys/manga-image-translator): borra letras originales, repinta el fondo y rotula tipo cómic.");
        sub.setTextColor(Home.MUTED);
        sub.setTextSize(12);
        sub.setPadding(0, dp8 / 2, 0, dp12);
        root.addView(sub);

        // Engine selector row
        TextView modeLbl = new TextView(act);
        modeLbl.setText("Motor de traducción");
        modeLbl.setTextColor(Home.ACCENT_LIGHT);
        modeLbl.setTextSize(12);
        modeLbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        root.addView(modeLbl);

        LinearLayout modeRow = new LinearLayout(act);
        modeRow.setPadding(0, dp8 / 2, 0, dp12);
        final String[] modes = {TextTranslator.MODE_MLKIT, TextTranslator.MODE_HYBRID, TextTranslator.MODE_SERVER};
        final String[] modeNames = {"📱 ML Kit Offline", "🌐 Híbrido", "🖥 Servidor GPU"};
        final TextView[] modeChips = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView chip = new TextView(act);
            chip.setText(modeNames[i]);
            chip.setTextSize(11);
            chip.setGravity(Gravity.CENTER);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            chip.setPadding(dp8, dp8, dp8, dp8);
            chip.setMinHeight(Home.dp(act, 42));
            chip.setOnClickListener(v -> {
                TextTranslator.setMangaEngineMode(modes[idx]);
                for (int j = 0; j < 3; j++) {
                    boolean active = modes[j].equals(TextTranslator.mangaEngineMode());
                    modeChips[j].setBackground(Home.rounded(active ? Home.ACCENT : Home.CARD_HI, Home.dp(act, 10)));
                    modeChips[j].setTextColor(active ? Color.WHITE : Home.MUTED);
                }
                if (onChanged != null) onChanged.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i < 2) lp.rightMargin = Home.dp(act, 6);
            modeRow.addView(chip, lp);
            modeChips[i] = chip;
        }
        String curMode = TextTranslator.mangaEngineMode();
        for (int j = 0; j < 3; j++) {
            boolean active = modes[j].equals(curMode);
            modeChips[j].setBackground(Home.rounded(active ? Home.ACCENT : Home.CARD_HI, Home.dp(act, 10)));
            modeChips[j].setTextColor(active ? Color.WHITE : Home.MUTED);
        }
        root.addView(modeRow);

        // GPU Server URL Card
        TextView srvLbl = new TextView(act);
        srvLbl.setText("Servidor Propio GPU / Docker (manga-image-translator)");
        srvLbl.setTextColor(Home.ACCENT_LIGHT);
        srvLbl.setTextSize(12);
        srvLbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        root.addView(srvLbl);

        LinearLayout srvRow = new LinearLayout(act);
        srvRow.setGravity(Gravity.CENTER_VERTICAL);
        srvRow.setPadding(0, dp8 / 2, 0, dp12);
        EditText srvInput = new EditText(act);
        srvInput.setHint("http://192.168.1.50:5003");
        srvInput.setText(TextTranslator.mangaServerUrl());
        srvInput.setTextColor(Color.WHITE);
        srvInput.setHintTextColor(Home.MUTED);
        srvInput.setTextSize(13);
        srvInput.setSingleLine();
        srvInput.setPadding(dp12, dp8, dp12, dp8);
        srvInput.setBackground(Home.rounded(Home.CARD_HI, Home.dp(act, 10)));
        srvRow.addView(srvInput, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView saveSrvBtn = new TextView(act);
        saveSrvBtn.setText("Guardar");
        saveSrvBtn.setTextColor(Color.WHITE);
        saveSrvBtn.setTextSize(12);
        saveSrvBtn.setGravity(Gravity.CENTER);
        saveSrvBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        saveSrvBtn.setPadding(dp12, dp8, dp12, dp8);
        saveSrvBtn.setBackground(Home.rounded(Home.ACCENT, Home.dp(act, 10)));
        saveSrvBtn.setOnClickListener(v -> {
            String u = srvInput.getText().toString().trim();
            TextTranslator.setMangaServerUrl(u);
            if (!u.isEmpty()) {
                TextTranslator.setMangaEngineMode(TextTranslator.MODE_SERVER);
                for (int j = 0; j < 3; j++) {
                    boolean active = TextTranslator.MODE_SERVER.equals(modes[j]);
                    modeChips[j].setBackground(Home.rounded(active ? Home.ACCENT : Home.CARD_HI, Home.dp(act, 10)));
                    modeChips[j].setTextColor(active ? Color.WHITE : Home.MUTED);
                }
            }
            Toast.makeText(act, u.isEmpty() ? "URL de servidor GPU limpiada" : "Servidor GPU guardado: " + u, Toast.LENGTH_SHORT).show();
            if (onChanged != null) onChanged.run();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = dp8;
        srvRow.addView(saveSrvBtn, slp);
        root.addView(srvRow);

        // Quick 1-tap Core Packs button
        TextView quickBtn = new TextView(act);
        quickBtn.setText("⬇ Descargar Paquetes Esenciales (" + TextTranslator.deviceTargetLang().toUpperCase(Locale.ROOT) + " + EN + JA + KO)");
        quickBtn.setTextColor(0xFF042F2E);
        quickBtn.setTextSize(12);
        quickBtn.setGravity(Gravity.CENTER);
        quickBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        quickBtn.setPadding(dp12, dp12, dp12, dp12);
        quickBtn.setBackground(Home.rounded(Home.GREEN, Home.dp(act, 10)));
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(-1, -2);
        qlp.bottomMargin = dp12;
        root.addView(quickBtn, qlp);

        TextView packsLbl = new TextView(act);
        packsLbl.setText("Paquetes de Idioma Offline (Google ML Kit)");
        packsLbl.setTextColor(Home.ACCENT_LIGHT);
        packsLbl.setTextSize(12);
        packsLbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        packsLbl.setPadding(0, 0, 0, dp8 / 2);
        root.addView(packsLbl);

        LinearLayout packsList = new LinearLayout(act);
        packsList.setOrientation(LinearLayout.VERTICAL);
        root.addView(packsList);

        final Runnable[] refreshPacks = new Runnable[1];
        refreshPacks[0] = () -> App.io.execute(() -> {
            Set<String> installed = TextTranslator.listDownloadedMlKitPacks();
            act.runOnUiThread(() -> {
                if (act.isFinishing()) return;
                packsList.removeAllViews();
                for (String code : TextTranslator.SUPPORTED_PACK_CODES) {
                    boolean has = installed.contains(code);
                    LinearLayout row = new LinearLayout(act);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp12, dp8, dp12, dp8);
                    row.setBackground(Home.rounded(Home.CARD, Home.dp(act, 10)));

                    TextView nameTv = new TextView(act);
                    nameTv.setText(TextTranslator.packDisplayName(code) + (has ? "  ·  ✓ Descargado" : ""));
                    nameTv.setTextColor(has ? Home.GREEN : Color.WHITE);
                    nameTv.setTextSize(13);
                    nameTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    row.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1f));

                    TextView actBtn = new TextView(act);
                    actBtn.setText(has ? "Eliminar" : "Descargar");
                    actBtn.setTextColor(Color.WHITE);
                    actBtn.setTextSize(11);
                    actBtn.setGravity(Gravity.CENTER);
                    actBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    actBtn.setPadding(dp12, Home.dp(act, 6), dp12, Home.dp(act, 6));
                    actBtn.setBackground(Home.rounded(has ? 0xFF334155 : Home.ACCENT, Home.dp(act, 8)));
                    actBtn.setOnClickListener(v -> {
                        if (has) {
                            actBtn.setText("…");
                            TextTranslator.deleteMlKitPack(code, () -> act.runOnUiThread(() -> {
                                refreshPacks[0].run();
                                if (onChanged != null) onChanged.run();
                            }));
                        } else {
                            actBtn.setText("⏳ Bajando…");
                            actBtn.setEnabled(false);
                            TextTranslator.downloadMlKitPack(code, ok -> act.runOnUiThread(() -> {
                                Toast.makeText(act, ok ? "✓ Paquete " + code.toUpperCase(Locale.ROOT) + " listo offline" : "Error descargando paquete (revisa conexión)", Toast.LENGTH_SHORT).show();
                                refreshPacks[0].run();
                                if (ok && onChanged != null) onChanged.run();
                            }));
                        }
                    });
                    row.addView(actBtn);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.bottomMargin = Home.dp(act, 6);
                    packsList.addView(row, rlp);
                }
            });
        });

        quickBtn.setOnClickListener(v -> {
            quickBtn.setText("⏳ Descargando paquetes al teléfono…");
            quickBtn.setEnabled(false);
            TextTranslator.downloadCoreMangaPacks(sourceScript(), ok -> act.runOnUiThread(() -> {
                quickBtn.setEnabled(true);
                quickBtn.setText("⬇ Descargar Paquetes Esenciales (" + TextTranslator.deviceTargetLang().toUpperCase(Locale.ROOT) + " + EN + JA + KO)");
                Toast.makeText(act, ok ? "✓ Paquetes ML Kit descargados sin límites" : "Algunos paquetes no se pudieron descargar", Toast.LENGTH_SHORT).show();
                refreshPacks[0].run();
                if (onChanged != null) onChanged.run();
            }));
        });

        refreshPacks[0].run();

        ScrollView scroll = new ScrollView(act);
        scroll.addView(root, new ViewGroup.LayoutParams(-1, -2));

        new AlertDialog.Builder(act)
            .setView(scroll)
            .setPositiveButton("Listo", (d, w) -> {
                if (onChanged != null) onChanged.run();
            })
            .show();
    }

    private static void collectBlocks(Bitmap slice, int offsetY, int fullW,
                                      String srcScript, String chapterLangHint,
                                      String[] chosenScriptOut, List<BlockRect> outBlocks) {
        InputImage image = InputImage.fromBitmap(slice, 0);
        String detectedScript = srcScript;
        Text bestText;

        if ("auto".equals(srcScript)) {
            boolean hintLatin = chapterLangHint != null && !chapterLangHint.isEmpty()
                && (chapterLangHint.startsWith("en") || chapterLangHint.startsWith("es")
                || chapterLangHint.startsWith("pt") || chapterLangHint.startsWith("fr")
                || chapterLangHint.startsWith("it") || chapterLangHint.startsWith("de"));

            Text lat = safeRecognize(recognizer("en"), image);
            int latScore = scriptScore(lat, "en");
            if (hintLatin && latScore >= 3) {
                bestText = lat;
                detectedScript = "auto";
            } else {
                Text ja = safeRecognize(recognizer("ja"), image);
                int jaScore = scriptScore(ja, "ja");
                if (jaScore >= 3) {
                    bestText = ja;
                    detectedScript = "ja";
                } else {
                    Text ko = safeRecognize(recognizer("ko"), image);
                    int koScore = scriptScore(ko, "ko");
                    if (koScore >= 3) {
                        bestText = ko;
                        detectedScript = "ko";
                    } else {
                        int jaHan = scriptScore(ja, "zh");
                        if (jaScore > 0 && jaScore >= latScore) {
                            bestText = ja;
                            detectedScript = "ja";
                        } else if (koScore > 0 && koScore >= latScore) {
                            bestText = ko;
                            detectedScript = "ko";
                        } else if (jaHan >= 5 && jaHan > latScore) {
                            Text zh = safeRecognize(recognizer("zh"), image);
                            bestText = zh != null && !zh.getTextBlocks().isEmpty() ? zh : ja;
                            detectedScript = "zh";
                        } else {
                            bestText = lat;
                            detectedScript = "auto";
                        }
                    }
                }
            }
        } else {
            bestText = safeRecognize(recognizer(srcScript), image);
        }

        chosenScriptOut[0] = detectedScript;
        if (bestText == null || bestText.getTextBlocks().isEmpty()) return;

        for (Text.TextBlock b : bestText.getTextBlocks()) {
            Rect r = b.getBoundingBox();
            String txt = cleanOcrText(b.getText(), detectedScript);
            if (r == null || !TextTranslator.hasMeaningfulText(txt)) continue;
            if (r.width() < 16 || r.height() < 12) continue;
            float wf = r.width() * 100f / fullW;
            if (wf > 88f && r.height() < 34) continue;

            Rect shifted = new Rect(r.left, r.top + offsetY, r.right, r.bottom + offsetY);
            if (!overlapsExisting(outBlocks, shifted)) {
                outBlocks.add(new BlockRect(shifted, txt));
            }
        }
    }

    private static boolean overlapsExisting(List<BlockRect> existing, Rect cand) {
        for (BlockRect br : existing) {
            if (Rect.intersects(br.rect, cand)) {
                Rect inter = new Rect(br.rect);
                if (inter.intersect(cand)) {
                    long interArea = (long) inter.width() * inter.height();
                    long minArea = Math.min((long) br.rect.width() * br.rect.height(), (long) cand.width() * cand.height());
                    if (minArea > 0 && interArea * 100L / minArea >= 45L) return true;
                }
            }
        }
        return false;
    }

    private static Text safeRecognize(TextRecognizer rec, InputImage img) {
        try {
            return Tasks.await(rec.process(img), 12, TimeUnit.SECONDS);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int scriptScore(Text t, String kind) {
        if (t == null) return 0;
        String s = t.getText();
        int score = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ("ja".equals(kind) && ((c >= 0x3040 && c <= 0x309F) || (c >= 0x30A0 && c <= 0x30FF))) score++;
            else if ("ko".equals(kind) && ((c >= 0xAC00 && c <= 0xD7AF) || (c >= 0x1100 && c <= 0x11FF) || (c >= 0x3130 && c <= 0x318F))) score++;
            else if ("zh".equals(kind) && (c >= 0x4E00 && c <= 0x9FFF)) score++;
            else if ("en".equals(kind) && ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'))) score++;
        }
        return score;
    }

    private static String cleanOcrText(String s, String script) {
        if (s == null) return "";
        if ("ja".equals(script) || "zh".equals(script)) {
            return s.replaceAll("\\s+", "").trim();
        }
        return s.replace('\n', ' ').replaceAll("\\s{2,}", " ").trim();
    }

    private static double round2(float v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
