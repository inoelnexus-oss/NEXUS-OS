package me.champdev.weblock;

import android.text.TextUtils;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Multi-engine resilient translator for NEXUS OS:
 * - Target language matches the device/app default locale automatically (es, en, pt, fr, etc.)
 * - Supports On-Device ML Kit Language Pack Downloads directly onto the phone (zero request limits!)
 * - Also supports Hybrid & Web fallbacks (GTX, Clients5, Lingva, MyMemory) + optional GPU Server URL
 * - Persists a disk LRU cache per target language so seen panels & subtitles load at 0ms.
 */
final class TextTranslator {
    private static final String TAG = "TextTranslator";
    static final String MODE_MLKIT = "mlkit";
    static final String MODE_HYBRID = "hybrid";
    static final String MODE_SERVER = "server";

    static final String[] SUPPORTED_PACK_CODES = {
        "es", "en", "ja", "ko", "zh", "pt", "fr", "de", "it", "ru", "ar"
    };

    private static final int MAX_MEM_CACHE = 4000;
    private static final Map<String, String> MEM = Collections.synchronizedMap(
        new LinkedHashMap<String, String>(256, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > MAX_MEM_CACHE;
            }
        }
    );
    private static final Map<String, Translator> CLIENTS = new LinkedHashMap<String, Translator>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Translator> eldest) {
            return size() > 6;
        }
    };

    private static final long MLKIT_PACK_CACHE_TTL_MS = 60_000L;
    private static volatile Set<String> cachedMlKitPacks = null;
    private static volatile long cachedMlKitPacksAt = 0L;

    private static volatile long gtxCooldownUntil = 0L;
    private static volatile long clients5CooldownUntil = 0L;
    private static volatile long lingvaCooldownUntil = 0L;
    private static volatile String loadedCacheLang = "";
    private static volatile long lastSaveMs = 0L;

    static String GTX_URL = "https://translate.googleapis.com/translate_a/single?client=gtx";
    static String CLIENTS5_URL = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex";
    static String[] LINGVA_HOSTS = {"https://lingva.ml", "https://lingva.lunar.icu"};
    static String MYMEMORY_URL = "https://api.mymemory.translated.net/get";

    static void resetCooldownsForTest() {
        gtxCooldownUntil = 0L;
        clients5CooldownUntil = 0L;
        lingvaCooldownUntil = 0L;
        MEM.clear();
        loadedCacheLang = "";
        cachedMlKitPacks = null;
        cachedMlKitPacksAt = 0L;
    }

    static void invalidateMlKitPackCache() {
        cachedMlKitPacks = null;
        cachedMlKitPacksAt = 0L;
    }

    static String mangaEngineMode() {
        String m = App.prefs != null ? App.prefs.getString("manga_tr_engine", MODE_HYBRID) : MODE_HYBRID;
        if (MODE_MLKIT.equals(m) || MODE_SERVER.equals(m)) return m;
        return MODE_HYBRID;
    }

    static void setMangaEngineMode(String mode) {
        String clean = (MODE_MLKIT.equals(mode) || MODE_SERVER.equals(mode)) ? mode : MODE_HYBRID;
        if (App.prefs != null) App.prefs.edit().putString("manga_tr_engine", clean).apply();
    }

    static String mangaServerUrl() {
        return App.prefs != null ? App.prefs.getString("manga_gpu_server_url", "").trim() : "";
    }

    static void setMangaServerUrl(String url) {
        String clean = url == null ? "" : url.trim();
        while (clean.endsWith("/")) clean = clean.substring(0, clean.length() - 1);
        if (App.prefs != null) App.prefs.edit().putString("manga_gpu_server_url", clean).apply();
    }

    static String engineModeLabel(String mode) {
        if (MODE_SERVER.equals(mode)) return "Servidor GPU";
        if (MODE_HYBRID.equals(mode)) return "Híbrido";
        return "ML Kit Offline";
    }

    static String packDisplayName(String code) {
        if (code == null) return "";
        switch (code.toLowerCase(Locale.ROOT)) {
            case "es": return "Español (ES)";
            case "en": return "Inglés (EN)";
            case "ja": return "Japonés (JA)";
            case "ko": return "Coreano (KO)";
            case "zh": return "Chino (ZH)";
            case "pt": return "Portugués (PT)";
            case "fr": return "Francés (FR)";
            case "de": return "Alemán (DE)";
            case "it": return "Italiano (IT)";
            case "ru": return "Ruso (RU)";
            case "ar": return "Árabe (AR)";
            default: return code.toUpperCase(Locale.ROOT);
        }
    }

    static String deviceTargetLang() {
        String lang = Locale.getDefault().getLanguage();
        if (lang == null || lang.isEmpty()) return "es";
        lang = lang.toLowerCase(Locale.ROOT);
        if ("in".equals(lang)) lang = "id";
        if ("iw".equals(lang)) lang = "he";
        if ("ji".equals(lang)) lang = "yi";
        String ml = TranslateLanguage.fromLanguageTag(lang);
        return ml != null ? ml : "es";
    }

    static String scriptLabel(String code) {
        if (code == null || code.isEmpty() || "auto".equals(code)) return "Auto";
        switch (code.toLowerCase(Locale.ROOT)) {
            case "ja": return "JP";
            case "ko": return "KO";
            case "zh": return "ZH";
            case "en": return "EN";
            default: return code.toUpperCase(Locale.ROOT);
        }
    }

    static Set<String> listDownloadedMlKitPacks() {
        Set<String> cached = cachedMlKitPacks;
        if (cached != null && (System.currentTimeMillis() - cachedMlKitPacksAt) < MLKIT_PACK_CACHE_TTL_MS) {
            return new LinkedHashSet<>(cached);
        }
        Set<String> out = new LinkedHashSet<>();
        try {
            RemoteModelManager mgr = RemoteModelManager.getInstance();
            Set<TranslateRemoteModel> models = Tasks.await(mgr.getDownloadedModels(TranslateRemoteModel.class), 1500, TimeUnit.MILLISECONDS);
            if (models != null) {
                for (TranslateRemoteModel m : models) {
                    if (m.getLanguage() != null) out.add(m.getLanguage());
                }
            }
            cachedMlKitPacks = Collections.unmodifiableSet(new LinkedHashSet<>(out));
            cachedMlKitPacksAt = System.currentTimeMillis();
        } catch (Throwable t) {
            Log.w(TAG, "listDownloadedMlKitPacks failed: " + t.getMessage());
        }
        return out;
    }

    static boolean isMlKitPackDownloaded(String langTag) {
        if (langTag == null || langTag.isEmpty() || "auto".equalsIgnoreCase(langTag)) return false;
        String ml = TranslateLanguage.fromLanguageTag(langTag.toLowerCase(Locale.ROOT));
        if (ml == null) return false;
        return listDownloadedMlKitPacks().contains(ml);
    }

    static void downloadMlKitPack(String langTag, Consumer<Boolean> onDone) {
        String ml = langTag == null ? null : TranslateLanguage.fromLanguageTag(langTag.toLowerCase(Locale.ROOT));
        if (ml == null) {
            if (onDone != null) onDone.accept(false);
            return;
        }
        App.io.execute(() -> {
            boolean ok = false;
            try {
                RemoteModelManager mgr = RemoteModelManager.getInstance();
                TranslateRemoteModel model = new TranslateRemoteModel.Builder(ml).build();
                DownloadConditions cond = new DownloadConditions.Builder().build();
                Tasks.await(mgr.download(model, cond), 120, TimeUnit.SECONDS);
                ok = true;
                invalidateMlKitPackCache();
            } catch (Throwable t) {
                Log.w(TAG, "downloadMlKitPack failed for " + ml + ": " + t.getMessage());
            }
            if (onDone != null) onDone.accept(ok);
        });
    }

    static void downloadCoreMangaPacks(String srcScript, Consumer<Boolean> onDone) {
        App.io.execute(() -> {
            Set<String> toDl = new LinkedHashSet<>();
            toDl.add(deviceTargetLang());
            toDl.add(TranslateLanguage.ENGLISH);
            if ("ja".equalsIgnoreCase(srcScript) || "auto".equalsIgnoreCase(srcScript)) toDl.add(TranslateLanguage.JAPANESE);
            if ("ko".equalsIgnoreCase(srcScript) || "auto".equalsIgnoreCase(srcScript)) toDl.add(TranslateLanguage.KOREAN);
            if ("zh".equalsIgnoreCase(srcScript)) toDl.add(TranslateLanguage.CHINESE);

            boolean allOk = true;
            RemoteModelManager mgr = RemoteModelManager.getInstance();
            DownloadConditions cond = new DownloadConditions.Builder().build();
            for (String lang : toDl) {
                try {
                    TranslateRemoteModel model = new TranslateRemoteModel.Builder(lang).build();
                    boolean exists = Boolean.TRUE.equals(Tasks.await(mgr.isModelDownloaded(model), 1, TimeUnit.SECONDS));
                    if (!exists) {
                        Tasks.await(mgr.download(model, cond), 120, TimeUnit.SECONDS);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "downloadCoreMangaPacks failed for " + lang + ": " + t.getMessage());
                    allOk = false;
                }
            }
            invalidateMlKitPackCache();
            if (onDone != null) onDone.accept(allOk);
        });
    }

    static void deleteMlKitPack(String langTag, Runnable onDone) {
        String ml = langTag == null ? null : TranslateLanguage.fromLanguageTag(langTag.toLowerCase(Locale.ROOT));
        if (ml == null) {
            if (onDone != null) onDone.run();
            return;
        }
        App.io.execute(() -> {
            try {
                RemoteModelManager mgr = RemoteModelManager.getInstance();
                Tasks.await(mgr.deleteDownloadedModel(new TranslateRemoteModel.Builder(ml).build()), 15, TimeUnit.SECONDS);
                invalidateMlKitPackCache();
            } catch (Throwable t) {
                Log.w(TAG, "deleteMlKitPack failed: " + t.getMessage());
            }
            if (onDone != null) onDone.run();
        });
    }

    static List<String> missingPacksFor(String srcScript, String targetLang) {
        Set<String> installed = listDownloadedMlKitPacks();
        List<String> missing = new ArrayList<>();
        String tgt = targetLang == null || targetLang.isEmpty() ? deviceTargetLang() : targetLang;
        if (!installed.contains(tgt)) missing.add(tgt);
        if (srcScript != null && !srcScript.isEmpty() && !"auto".equalsIgnoreCase(srcScript)) {
            String mlSrc = TranslateLanguage.fromLanguageTag(srcScript.toLowerCase(Locale.ROOT));
            if (mlSrc != null && !mlSrc.equals(tgt) && !installed.contains(mlSrc)) {
                missing.add(mlSrc);
            }
        } else {
            // In auto mode ensure at least English or Japanese pack is ready alongside target
            if (!"en".equals(tgt) && !installed.contains("en") && !installed.contains("ja") && !installed.contains("ko")) {
                missing.add("en");
                missing.add("ja");
            }
        }
        return missing;
    }

    static String detectSourceLang(String text, String overrideSrc) {
        if (overrideSrc != null && !overrideSrc.isEmpty() && !"auto".equalsIgnoreCase(overrideSrc)) {
            String tag = TranslateLanguage.fromLanguageTag(overrideSrc.toLowerCase(Locale.ROOT));
            if (tag != null) return tag;
        }
        if (text == null || text.isEmpty()) return TranslateLanguage.ENGLISH;
        int jaKana = 0, ko = 0, cjk = 0, cyr = 0, arab = 0, lat = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if ((ch >= 0x3040 && ch <= 0x309F) || (ch >= 0x30A0 && ch <= 0x30FF)) jaKana++;
            else if ((ch >= 0xAC00 && ch <= 0xD7AF) || (ch >= 0x1100 && ch <= 0x11FF) || (ch >= 0x3130 && ch <= 0x318F)) ko++;
            else if (ch >= 0x4E00 && ch <= 0x9FFF) cjk++;
            else if (ch >= 0x0400 && ch <= 0x04FF) cyr++;
            else if (ch >= 0x0600 && ch <= 0x06FF) arab++;
            else if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) lat++;
        }
        if (jaKana > 0) return TranslateLanguage.JAPANESE;
        if (ko > 0) return TranslateLanguage.KOREAN;
        if (cjk > 0) {
            if ("ja".equalsIgnoreCase(overrideSrc)) return TranslateLanguage.JAPANESE;
            return TranslateLanguage.CHINESE;
        }
        if (cyr > 1) return TranslateLanguage.RUSSIAN;
        if (arab > 1) return TranslateLanguage.ARABIC;
        if (lat > 0) {
            String low = " " + text.toLowerCase(Locale.ROOT) + " ";
            if (low.contains("ã") || low.contains("õ") || low.contains(" não ") || low.contains(" você ") || low.contains(" também ")) {
                return TranslateLanguage.PORTUGUESE;
            }
            if (low.contains("ñ") || low.contains("¿") || low.contains("¡") || low.contains(" que ") || low.contains(" los ") || low.contains(" pero ") || low.contains(" está ")) {
                return TranslateLanguage.SPANISH;
            }
            if (low.contains("ê") || low.contains("è") || low.contains(" dans ") || low.contains(" avec ") || low.contains(" pour ") || low.contains(" pas ") || (low.contains("ç") && low.contains("é"))) {
                return TranslateLanguage.FRENCH;
            }
        }
        return TranslateLanguage.ENGLISH;
    }

    private static boolean isCjkChar(char ch) {
        return (ch >= 0x3040 && ch <= 0x30FF)
            || (ch >= 0x4E00 && ch <= 0x9FFF)
            || (ch >= 0xAC00 && ch <= 0xD7AF);
    }

    static boolean hasMeaningfulText(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty()) return false;
        if (t.length() < 2 && !isCjkChar(t.charAt(0))) return false;
        for (int i = 0; i < t.length(); i++) {
            if (Character.isLetter(t.charAt(i))) return true;
        }
        return false;
    }

    static String peekCache(String text, String srcOverride, String targetLang) {
        if (text == null || text.trim().isEmpty()) return text;
        if (targetLang == null || targetLang.isEmpty()) targetLang = deviceTargetLang();
        ensureCacheLoaded(targetLang);
        String src = detectSourceLang(text, srcOverride);
        String hit = MEM.get(cacheKey(src, targetLang, text.trim()));
        if (hit == null && !"auto".equals(src)) {
            hit = MEM.get(cacheKey("auto", targetLang, text.trim()));
        }
        return hit;
    }

    /**
     * Manga-dedicated batch translation:
     * - In MODE_MLKIT: strictly translates on-device using downloaded ML Kit language packs
     *   with zero HTTP request/rate limits! Any missing pack is reported in missingPacksOut.
     * - In MODE_SERVER: queries configured GPU server URL first, falling back to on-device ML Kit / Hybrid.
     * - In MODE_HYBRID: uses downloaded ML Kit packs first, falling back to GTX/Clients5/Lingva/MyMemory.
     */
    static List<String> translateForMangaBatch(List<String> lines, String srcOverride, String targetLang,
                                               String engineMode, Set<String> missingPacksOut, boolean[] netFailedOut) {
        List<String> out = new ArrayList<>(lines.size());
        if (lines.isEmpty()) return out;
        if (targetLang == null || targetLang.isEmpty()) targetLang = deviceTargetLang();
        ensureCacheLoaded(targetLang);

        if (MODE_SERVER.equals(engineMode) && !mangaServerUrl().isEmpty()) {
            List<String> srv = tryGpuServerBatch(lines, srcOverride, targetLang);
            if (srv != null && srv.size() == lines.size()) {
                return srv;
            }
        }

        boolean strictMlKit = MODE_MLKIT.equals(engineMode) || MODE_SERVER.equals(engineMode);
        Set<String> installed = listDownloadedMlKitPacks();
        boolean tgtInstalled = installed.contains(targetLang);

        List<Integer> webFallbackIdx = new ArrayList<>();
        List<String> webFallbackTexts = new ArrayList<>();
        String[] resultArr = new String[lines.size()];

        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i);
            if (!hasMeaningfulText(raw)) {
                resultArr[i] = raw == null ? "" : raw;
                continue;
            }
            String clean = raw.trim();
            String src = detectSourceLang(clean, srcOverride);
            if (src.equals(targetLang)) {
                resultArr[i] = clean;
                continue;
            }
            if ("en".equals(targetLang) && isMostlyAscii(clean) && "en".equals(src)) {
                resultArr[i] = clean;
                continue;
            }

            String ck = cacheKey(src, targetLang, clean);
            String hit = MEM.get(ck);
            if (hit == null) hit = MEM.get(cacheKey("auto", targetLang, clean));
            if (hit != null) {
                resultArr[i] = hit;
                continue;
            }

            boolean srcInstalled = installed.contains(src);
            if (tgtInstalled && srcInstalled) {
                String ml = tryMlKitDirect(clean, src, targetLang);
                if (isValidResult(ml, clean)) {
                    String trimmed = ml.trim();
                    putCache(ck, trimmed, targetLang);
                    resultArr[i] = trimmed;
                    continue;
                }
            } else {
                if (missingPacksOut != null) {
                    if (!tgtInstalled) missingPacksOut.add(targetLang);
                    if (!srcInstalled) missingPacksOut.add(src);
                }
            }

            resultArr[i] = clean;
            if (!strictMlKit) {
                webFallbackIdx.add(i);
                webFallbackTexts.add(clean);
            }
        }

        if (!strictMlKit && !webFallbackTexts.isEmpty()) {
            List<String> webTranslated = translateBatch(webFallbackTexts, srcOverride, targetLang, netFailedOut);
            for (int j = 0; j < webFallbackIdx.size() && j < webTranslated.size(); j++) {
                resultArr[webFallbackIdx.get(j)] = webTranslated.get(j);
            }
        }

        for (String s : resultArr) out.add(s == null ? "" : s);
        return out;
    }

    static String translate(String text, String srcOverride, String targetLang) {
        return translate(text, srcOverride, targetLang, null);
    }

    static String translate(String text, String srcOverride, String targetLang, boolean[] netFailedOut) {
        if (!hasMeaningfulText(text)) return text;
        String clean = text.trim();
        if (targetLang == null || targetLang.isEmpty()) targetLang = deviceTargetLang();
        ensureCacheLoaded(targetLang);

        String src = detectSourceLang(clean, srcOverride);
        boolean autoSrc = srcOverride == null || srcOverride.isEmpty() || "auto".equalsIgnoreCase(srcOverride);
        if (!autoSrc && src.equals(targetLang)) return clean;
        if (autoSrc && src.equals(targetLang) && "en".equals(targetLang) && isMostlyAscii(clean)) return clean;

        String cacheSrc = autoSrc ? "auto" : src;
        String ck = cacheKey(cacheSrc, targetLang, clean);
        String hit = MEM.get(ck);
        if (hit != null) return hit;

        if (MODE_SERVER.equals(mangaEngineMode()) && !mangaServerUrl().isEmpty()) {
            List<String> srv = tryGpuServerBatch(Collections.singletonList(clean), srcOverride, targetLang);
            if (srv != null && !srv.isEmpty() && isValidResult(srv.get(0), clean)) {
                String tr = srv.get(0).trim();
                putCache(ck, tr, targetLang);
                return tr;
            }
        }

        // Try local ML Kit first if packs are already downloaded on device (0ms offline!)
        String mlLocal = tryMlKitIfReady(clean, src, targetLang);
        if (isValidResult(mlLocal, clean) && !mlLocal.trim().equalsIgnoreCase(clean)) {
            putCache(ck, mlLocal.trim(), targetLang);
            return mlLocal.trim();
        }
        if (MODE_MLKIT.equals(mangaEngineMode())) {
            return clean;
        }

        String slParam = autoSrc ? "auto" : src;

        // 1) Google GTX (fast & accurate)
        String gtx = tryGtx(clean, slParam, targetLang);
        if (isValidResult(gtx, clean)) {
            putCache(ck, gtx.trim(), targetLang);
            return gtx.trim();
        }

        // 2) Google Clients5 mirror
        String c5 = tryClients5(clean, slParam, targetLang);
        if (isValidResult(c5, clean)) {
            putCache(ck, c5.trim(), targetLang);
            return c5.trim();
        }

        // 3) Lingva Translate keyless mirrors
        String lv = tryLingva(clean, slParam, targetLang);
        if (isValidResult(lv, clean)) {
            putCache(ck, lv.trim(), targetLang);
            return lv.trim();
        }

        // 4) MyMemory keyless REST API (requires concrete source tag)
        String mm = tryMyMemory(clean, src, targetLang);
        if (isValidResult(mm, clean)) {
            putCache(ck, mm.trim(), targetLang);
            return mm.trim();
        }

        if (gtx != null || c5 != null || lv != null) {
            return clean;
        }
        if (netFailedOut != null && netFailedOut.length > 0) netFailedOut[0] = true;
        return clean;
    }

    static List<String> translateBatch(List<String> lines, String srcOverride, String targetLang) {
        return translateBatch(lines, srcOverride, targetLang, null);
    }

    static List<String> translateBatch(List<String> lines, String srcOverride, String targetLang, boolean[] netFailedOut) {
        List<String> out = new ArrayList<>(lines.size());
        if (lines.isEmpty()) return out;
        if (targetLang == null || targetLang.isEmpty()) targetLang = deviceTargetLang();
        ensureCacheLoaded(targetLang);

        boolean autoSrc = srcOverride == null || srcOverride.isEmpty() || "auto".equalsIgnoreCase(srcOverride);
        List<Integer> missingIdx = new ArrayList<>();
        List<String> missingTexts = new ArrayList<>();
        String[] resultArr = new String[lines.size()];

        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i);
            if (!hasMeaningfulText(raw)) {
                resultArr[i] = raw == null ? "" : raw;
                continue;
            }
            String clean = raw.trim();
            String src = detectSourceLang(clean, srcOverride);
            if (!autoSrc && src.equals(targetLang)) {
                resultArr[i] = clean;
                continue;
            }
            if (autoSrc && src.equals(targetLang) && "en".equals(targetLang) && isMostlyAscii(clean)) {
                resultArr[i] = clean;
                continue;
            }
            String ck = cacheKey(autoSrc ? "auto" : src, targetLang, clean);
            String hit = MEM.get(ck);
            if (hit != null) {
                resultArr[i] = hit;
            } else {
                resultArr[i] = clean;
                missingIdx.add(i);
                missingTexts.add(clean);
            }
        }

        if (!missingTexts.isEmpty()) {
            int off = 0;
            while (off < missingTexts.size()) {
                List<String> chunk = new ArrayList<>();
                int chars = 0;
                int end = off;
                while (end < missingTexts.size() && chunk.size() < 10 && chars + missingTexts.get(end).length() < 1300) {
                    chunk.add(missingTexts.get(end));
                    chars += missingTexts.get(end).length() + 12;
                    end++;
                }
                if (chunk.isEmpty()) {
                    chunk.add(missingTexts.get(off));
                    end = off + 1;
                }

                boolean chunkDone = tryBatchChunk(chunk, missingIdx, off, autoSrc, srcOverride, targetLang, resultArr);
                if (!chunkDone) {
                    // Recover only this failed chunk via sub-chunks of 3, then single-line only if a sub-chunk fails
                    for (int sub = 0; sub < chunk.size(); sub += 3) {
                        int subEnd = Math.min(chunk.size(), sub + 3);
                        List<String> subList = chunk.subList(sub, subEnd);
                        boolean subOk = subList.size() > 1
                            && tryBatchChunk(subList, missingIdx, off + sub, autoSrc, srcOverride, targetLang, resultArr);
                        if (!subOk) {
                            for (int k = sub; k < subEnd; k++) {
                                String orig = chunk.get(k);
                                boolean[] singleFail = {false};
                                resultArr[missingIdx.get(off + k)] = translate(orig, srcOverride, targetLang, singleFail);
                                if (singleFail[0] && netFailedOut != null && netFailedOut.length > 0) {
                                    netFailedOut[0] = true;
                                }
                            }
                        }
                    }
                }
                off = end;
            }
        }

        for (String s : resultArr) out.add(s == null ? "" : s);
        return out;
    }

    private static boolean tryBatchChunk(List<String> chunk, List<Integer> missingIdx, int baseOffset,
                                         boolean autoSrc, String srcOverride, String targetLang, String[] resultArr) {
        if (chunk.size() <= 1 || System.currentTimeMillis() <= gtxCooldownUntil) return false;
        String joined = TextUtils.join("\n|||\n", chunk);
        String sl = autoSrc ? "auto" : detectSourceLang(joined, srcOverride);
        String gtx = tryGtx(joined, sl, targetLang);
        if (gtx == null) gtx = tryClients5(joined, sl, targetLang);
        if (gtx == null || gtx.isEmpty()) return false;
        String[] parts = gtx.split("\\s*\\|\\|\\|\\s*", -1);
        if (parts.length != chunk.size()) return false;
        for (int j = 0; j < parts.length; j++) {
            String tr = parts[j].trim();
            String orig = chunk.get(j);
            if (!tr.isEmpty()) {
                int idx = missingIdx.get(baseOffset + j);
                resultArr[idx] = tr;
                putCache(cacheKey(autoSrc ? "auto" : detectSourceLang(orig, srcOverride), targetLang, orig), tr, targetLang);
            }
        }
        return true;
    }

    private static List<String> tryGpuServerBatch(List<String> lines, String srcOverride, String targetLang) {
        String base = mangaServerUrl();
        if (base.isEmpty()) return null;
        try {
            JSONObject payload = new JSONObject();
            JSONArray arr = new JSONArray();
            for (String s : lines) arr.put(s == null ? "" : s);
            payload.put("texts", arr);
            payload.put("source", srcOverride == null || srcOverride.isEmpty() ? "auto" : srcOverride);
            payload.put("target", targetLang);
            String endpoint = base.endsWith("/translate") ? base : (base + "/translate");
            String body = postJsonWithDirectThenWarp(endpoint, payload.toString());
            if (body == null || body.isEmpty()) return null;
            List<String> out = new ArrayList<>(lines.size());
            String t = body.trim();
            if (t.startsWith("{")) {
                JSONArray trArr = new JSONObject(t).optJSONArray("translations");
                if (trArr != null && trArr.length() == lines.size()) {
                    for (int i = 0; i < trArr.length(); i++) out.add(trArr.optString(i, lines.get(i)));
                    return out;
                }
            } else if (t.startsWith("[")) {
                JSONArray trArr = new JSONArray(t);
                if (trArr.length() == lines.size()) {
                    for (int i = 0; i < trArr.length(); i++) out.add(trArr.optString(i, lines.get(i)));
                    return out;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static String postJsonWithDirectThenWarp(String url, String jsonBody) {
        boolean[] proxyModes = Warp.state == Warp.State.ON ? new boolean[]{false, true} : new boolean[]{false};
        for (boolean useProxy : proxyModes) {
            HttpURLConnection c = null;
            try {
                c = openTranslateConn(url, useProxy);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] bodyBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(bodyBytes.length);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(bodyBytes);
                }
                int code = c.getResponseCode();
                if (code >= 200 && code < 300) {
                    try (java.io.InputStream in = c.getInputStream()) {
                        return Sites.readAll(in);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
            }
        }
        return null;
    }

    private static boolean isValidResult(String res, String orig) {
        if (res == null) return false;
        String t = res.trim();
        return !t.isEmpty();
    }

    private static HttpURLConnection openTranslateConn(String url, boolean useWarpProxy) throws Exception {
        int connMs = App.slowNet() ? 9000 : 5000;
        int readMs = App.slowNet() ? 15000 : 9000;
        Proxy p = useWarpProxy && Warp.state == Warp.State.ON ? Warp.proxyFor(android.net.Uri.parse(url).getHost()) : Proxy.NO_PROXY;
        HttpURLConnection c = Warp.connect(url, p, connMs, readMs);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36");
        c.setRequestProperty("Accept", "application/json,text/plain,*/*");
        return c;
    }

    private static String fetchWithDirectThenWarp(String url, String postFormBody) {
        boolean[] proxyModes = Warp.state == Warp.State.ON ? new boolean[]{false, true} : new boolean[]{false};
        for (boolean useProxy : proxyModes) {
            HttpURLConnection c = null;
            try {
                c = openTranslateConn(url, useProxy);
                if (postFormBody != null) {
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                    byte[] bodyBytes = postFormBody.getBytes(StandardCharsets.UTF_8);
                    c.setFixedLengthStreamingMode(bodyBytes.length);
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(bodyBytes);
                    }
                }
                int code = c.getResponseCode();
                if (code == 429 || code == 403 || code == 503) {
                    return "HTTP_BLOCKED_" + code;
                }
                if (code >= 200 && code < 300) {
                    return Sites.readAll(c.getInputStream());
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
            }
        }
        return null;
    }

    private static String appendQuery(String base, String params) {
        return base + (base.contains("?") ? "&" : "?") + params;
    }

    private static String tryGtx(String text, String src, String tgt) {
        if (System.currentTimeMillis() < gtxCooldownUntil || text.length() > 3500) return null;
        try {
            String base = appendQuery(GTX_URL,
                "sl=" + URLEncoder.encode(src, "UTF-8")
                + "&tl=" + URLEncoder.encode(tgt, "UTF-8")
                + "&dt=t");
            String body;
            if (text.length() > 700) {
                body = fetchWithDirectThenWarp(base, "q=" + URLEncoder.encode(text, "UTF-8"));
                if (body == null && text.length() <= 1800) {
                    body = fetchWithDirectThenWarp(base + "&q=" + URLEncoder.encode(text, "UTF-8"), null);
                }
            } else {
                body = fetchWithDirectThenWarp(base + "&q=" + URLEncoder.encode(text, "UTF-8"), null);
            }
            if (body == null) return null;
            if (body.startsWith("HTTP_BLOCKED_")) {
                gtxCooldownUntil = System.currentTimeMillis() + 45_000L;
                return null;
            }
            JSONArray root = new JSONArray(body);
            JSONArray segs = root.optJSONArray(0);
            if (segs == null) return null;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < segs.length(); i++) {
                JSONArray seg = segs.optJSONArray(i);
                if (seg != null && !seg.isNull(0)) sb.append(seg.optString(0));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String tryClients5(String text, String src, String tgt) {
        if (System.currentTimeMillis() < clients5CooldownUntil || text.length() > 2500) return null;
        try {
            String url = appendQuery(CLIENTS5_URL,
                "sl=" + URLEncoder.encode(src, "UTF-8")
                + "&tl=" + URLEncoder.encode(tgt, "UTF-8")
                + "&q=" + URLEncoder.encode(text, "UTF-8"));
            String body = fetchWithDirectThenWarp(url, null);
            if (body == null) return null;
            if (body.startsWith("HTTP_BLOCKED_")) {
                clients5CooldownUntil = System.currentTimeMillis() + 45_000L;
                return null;
            }
            String trimmed = body.trim();
            if (trimmed.startsWith("[")) {
                JSONArray arr = new JSONArray(trimmed);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    Object item = arr.get(i);
                    if (item instanceof String) {
                        sb.append((String) item);
                    } else if (item instanceof JSONArray) {
                        sb.append(((JSONArray) item).optString(0));
                    } else if (item instanceof JSONObject) {
                        sb.append(((JSONObject) item).optString("trans"));
                    }
                }
                if (sb.length() > 0) return sb.toString();
            } else if (trimmed.startsWith("{")) {
                JSONObject obj = new JSONObject(trimmed);
                JSONArray sents = obj.optJSONArray("sentences");
                if (sents != null) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < sents.length(); i++) {
                        JSONObject s = sents.optJSONObject(i);
                        if (s != null) sb.append(s.optString("trans"));
                    }
                    return sb.toString();
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static String tryLingva(String text, String src, String tgt) {
        if (System.currentTimeMillis() < lingvaCooldownUntil || text.length() > 900) return null;
        try {
            String[] queries = text.contains("/")
                ? new String[]{
                    URLEncoder.encode(text, "UTF-8").replace("+", "%20"),
                    URLEncoder.encode(text.replace("/", " "), "UTF-8").replace("+", "%20")
                }
                : new String[]{URLEncoder.encode(text, "UTF-8").replace("+", "%20")};
            String encSrc = URLEncoder.encode(src, "UTF-8");
            String encTgt = URLEncoder.encode(tgt, "UTF-8");
            for (String encQ : queries) {
                for (String h : LINGVA_HOSTS) {
                    String url = h + "/api/v1/" + encSrc + "/" + encTgt + "/" + encQ;
                    String body = fetchWithDirectThenWarp(url, null);
                    if (body == null) continue;
                    if (body.startsWith("HTTP_BLOCKED_")) {
                        lingvaCooldownUntil = System.currentTimeMillis() + 60_000L;
                        return null;
                    }
                    JSONObject obj = new JSONObject(body);
                    String tr = obj.optString("translation", "");
                    if (!tr.isEmpty()) return tr;
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static String tryMyMemory(String text, String src, String tgt) {
        if (src == null || src.isEmpty() || "auto".equals(src) || src.equals(tgt) || text.length() > 450) return null;
        try {
            String url = appendQuery(MYMEMORY_URL,
                "q=" + URLEncoder.encode(text, "UTF-8")
                + "&langpair=" + URLEncoder.encode(src + "|" + tgt, "UTF-8"));
            String body = fetchWithDirectThenWarp(url, null);
            if (body == null || body.startsWith("HTTP_BLOCKED_")) return null;
            JSONObject obj = new JSONObject(body);
            JSONObject rd = obj.optJSONObject("responseData");
            if (rd != null) {
                String tr = rd.optString("translatedText", "");
                if (!tr.isEmpty() && !tr.contains("MYMEMORY WARNING")) return tr;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static String tryMlKitDirect(String text, String src, String tgt) {
        if (src == null || src.equals(tgt) || "auto".equals(src)) return null;
        try {
            String sTag = TranslateLanguage.fromLanguageTag(src);
            String tTag = TranslateLanguage.fromLanguageTag(tgt);
            if (sTag == null || tTag == null) return null;
            Translator tr = clientFor(sTag, tTag);
            if (tr == null) return null;
            return Tasks.await(tr.translate(text), 8, TimeUnit.SECONDS);
        } catch (Throwable t) {
            Log.w(TAG, "ML Kit direct translate failed: " + t.getMessage());
            return null;
        }
    }

    private static String tryMlKitIfReady(String text, String src, String tgt) {
        if (src == null || src.equals(tgt) || "auto".equals(src)) return null;
        try {
            String sTag = TranslateLanguage.fromLanguageTag(src);
            String tTag = TranslateLanguage.fromLanguageTag(tgt);
            if (sTag == null || tTag == null) return null;
            Set<String> installed = listDownloadedMlKitPacks();
            if (!installed.contains(sTag) || !installed.contains(tTag)) return null;
            Translator tr = clientFor(sTag, tTag);
            if (tr == null) return null;
            return Tasks.await(tr.translate(text), 6, TimeUnit.SECONDS);
        } catch (Throwable t) {
            Log.w(TAG, "ML Kit quick translate failed: " + t.getMessage());
            return null;
        }
    }

    private static synchronized Translator clientFor(String sTag, String tTag) {
        String key = sTag + "->" + tTag;
        Translator hit = CLIENTS.get(key);
        if (hit == null) {
            TranslatorOptions opts = new TranslatorOptions.Builder()
                .setSourceLanguage(sTag)
                .setTargetLanguage(tTag)
                .build();
            hit = Translation.getClient(opts);
            CLIENTS.put(key, hit);
        }
        return hit;
    }

    private static boolean isMostlyAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c > 127 && Character.isLetter(c)) return false;
        }
        return true;
    }

    private static String cacheKey(String src, String tgt, String text) {
        return tgt + "|" + src + "|" + text;
    }

    private static File cacheFile(String tgt) {
        File dir = new File(App.app.getCacheDir(), "tr_cache");
        dir.mkdirs();
        return new File(dir, "tr_" + tgt + ".json");
    }

    private static synchronized void ensureCacheLoaded(String tgt) {
        if (tgt.equals(loadedCacheLang) || App.app == null) return;
        loadedCacheLang = tgt;
        File f = cacheFile(tgt);
        if (!f.exists()) return;
        try (FileInputStream fis = new FileInputStream(f)) {
            String raw = Sites.readAll(fis);
            JSONObject obj = new JSONObject(raw);
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = obj.optString(k);
                if (!v.isEmpty()) MEM.putIfAbsent(k, v);
            }
        } catch (Exception ignored) { }
    }

    private static void putCache(String ck, String val, String tgt) {
        MEM.put(ck, val);
        long now = System.currentTimeMillis();
        if (now - lastSaveMs > 4000L) {
            lastSaveMs = now;
            final String saveTgt = tgt;
            App.io.execute(() -> saveDiskCache(saveTgt));
        }
    }

    private static synchronized void saveDiskCache(String tgt) {
        if (App.app == null) return;
        File target = cacheFile(tgt);
        File tmp = new File(target.getPath() + ".tmp");
        try {
            JSONObject obj = new JSONObject();
            int count = 0;
            String prefix = tgt + "|";
            synchronized (MEM) {
                for (Map.Entry<String, String> e : MEM.entrySet()) {
                    if (e.getKey().startsWith(prefix)) {
                        obj.put(e.getKey(), e.getValue());
                        if (++count >= 2500) break;
                    }
                }
            }
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(obj.toString().getBytes(StandardCharsets.UTF_8));
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception ignored) {
            if (tmp.exists()) tmp.delete();
        }
    }
}
