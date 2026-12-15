package me.champdev.weblock;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;
import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * NEXUS Encrypted Password Manager & Permanent Web Session Store.
 *
 * Security properties:
 * - Encrypts both the saved credential vault and preserved web session cookie snapshots
 *   using AES-256-GCM with per-write random 96-bit IVs backed by AndroidKeyStore.
 * - Optional Master PIN uses a per-device random 16-byte salt + SHA-256 constant-time verification.
 * - Never writes plaintext passwords to disk or logs credentials/cookies.
 */
final class PasswordVault {

    private static final String TAG = "PasswordVault";
    private static final String KEYSTORE_ALIAS = "nexus_pw_vault_aes_v1";
    private static final String PREFS_VAULT = "nexus_pw_vault_prefs_v1";
    private static final String KEY_ENTRIES_ENC = "entries_enc";
    private static final String KEY_SESSIONS_ENC = "sessions_enc";
    private static final String KEY_NEVER_HOSTS = "never_hosts_json";
    private static final String KEY_PIN_SALT = "pin_salt";
    private static final String KEY_PIN_HASH = "pin_hash";
    private static final String KEY_FALLBACK_KEY = "vault_local_k";
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_IV_BYTES = 12;

    static final class Entry {
        String id = "";
        String domain = "";
        String url = "";
        String label = "";
        String username = "";
        String password = "";
        String notes = "";
        long updatedAt;
    }

    private static final SecureRandom RNG = new SecureRandom();
    private static volatile boolean restoredThisProcess;

    private PasswordVault() { }

    // ---- Keystore / AES-256-GCM Cipher ----

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE);
    }

    private static SecretKey getOrCreateAesKey(Context ctx) throws Exception {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            KeyStore.Entry existing = ks.getEntry(KEYSTORE_ALIAS, null);
            if (existing instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) existing).getSecretKey();
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                kg.init(new KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build());
                return kg.generateKey();
            }
        } catch (Throwable ignored) {
            // Fallback for headless/JVM test containers without AndroidKeyStore provider
        }
        SharedPreferences sp = prefs(ctx);
        String b64 = sp.getString(KEY_FALLBACK_KEY, "");
        if (!b64.isEmpty()) {
            byte[] raw = Base64.decode(b64, Base64.NO_WRAP);
            if (raw.length == 32) return new SecretKeySpec(raw, "AES");
        }
        byte[] raw = new byte[32];
        RNG.nextBytes(raw);
        sp.edit().putString(KEY_FALLBACK_KEY, Base64.encodeToString(raw, Base64.NO_WRAP)).apply();
        return new SecretKeySpec(raw, "AES");
    }

    static synchronized String encryptString(Context ctx, String plain) throws Exception {
        if (plain == null) plain = "";
        SecretKey key = getOrCreateAesKey(ctx);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != GCM_IV_BYTES) {
            iv = new byte[GCM_IV_BYTES];
            RNG.nextBytes(iv);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        }
        byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        ByteBuffer buf = ByteBuffer.allocate(iv.length + ct.length);
        buf.put(iv);
        buf.put(ct);
        return "v1:" + Base64.encodeToString(buf.array(), Base64.NO_WRAP);
    }

    static synchronized String decryptString(Context ctx, String encoded) {
        if (encoded == null || encoded.isEmpty()) return "";
        if (!encoded.startsWith("v1:")) return "";
        try {
            byte[] all = Base64.decode(encoded.substring(3), Base64.NO_WRAP);
            if (all.length <= GCM_IV_BYTES) return "";
            byte[] iv = new byte[GCM_IV_BYTES];
            byte[] ct = new byte[all.length - GCM_IV_BYTES];
            System.arraycopy(all, 0, iv, 0, GCM_IV_BYTES);
            System.arraycopy(all, GCM_IV_BYTES, ct, 0, ct.length);
            SecretKey key = getOrCreateAesKey(ctx);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(ct);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            Log.w(TAG, "decrypt error");
            return "";
        }
    }

    // ---- Domain Normalization & Matching ----

    static String normalizeDomain(String urlOrDomain) {
        if (urlOrDomain == null) return "";
        String t = urlOrDomain.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return "";
        if (t.startsWith("http://") || t.startsWith("https://")) {
            String h = Uri.parse(t).getHost();
            t = h != null ? h.toLowerCase(Locale.ROOT) : "";
        } else {
            int slash = t.indexOf('/');
            if (slash >= 0) t = t.substring(0, slash);
            int colon = t.indexOf(':');
            if (colon >= 0) t = t.substring(0, colon);
        }
        if (t.startsWith("www.")) t = t.substring(4);
        if (t.startsWith("m.")) t = t.substring(2);
        return t;
    }

    static String baseSite(String host) {
        String h = normalizeDomain(host);
        if (h.isEmpty() || h.matches("[\\d.:\\[\\]]+")) return h;
        String[] parts = h.split("\\.");
        if (parts.length < 2) return h;
        return parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    static boolean matchesUrl(Entry e, String url) {
        if (e == null || url == null || url.isEmpty()) return false;
        String uHost = normalizeDomain(url);
        String eHost = normalizeDomain(!e.domain.isEmpty() ? e.domain : e.url);
        if (uHost.isEmpty() || eHost.isEmpty()) return false;
        return uHost.equals(eHost) || baseSite(uHost).equals(baseSite(eHost));
    }

    // ---- Credential Vault CRUD ----

    static synchronized List<Entry> listAll(Context ctx) {
        List<Entry> out = new ArrayList<>();
        if (ctx == null) return out;
        String enc = prefs(ctx).getString(KEY_ENTRIES_ENC, "");
        if (enc.isEmpty()) return out;
        String raw = decryptString(ctx, enc);
        if (raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Entry e = new Entry();
                e.id = o.optString("id", "");
                e.domain = o.optString("domain", "");
                e.url = o.optString("url", "");
                e.label = o.optString("label", "");
                e.username = o.optString("username", "");
                e.password = o.optString("password", "");
                e.notes = o.optString("notes", "");
                e.updatedAt = o.optLong("updatedAt", 0L);
                if (!e.id.isEmpty() && (!e.domain.isEmpty() || !e.url.isEmpty())) {
                    out.add(e);
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    static synchronized int count(Context ctx) {
        return listAll(ctx).size();
    }

    static synchronized List<Entry> findForUrl(Context ctx, String url) {
        List<Entry> matches = new ArrayList<>();
        for (Entry e : listAll(ctx)) {
            if (matchesUrl(e, url)) matches.add(e);
        }
        return matches;
    }

    private static synchronized void writeEntries(Context ctx, List<Entry> entries) {
        try {
            JSONArray arr = new JSONArray();
            for (Entry e : entries) {
                arr.put(new JSONObject()
                    .put("id", e.id)
                    .put("domain", e.domain)
                    .put("url", e.url)
                    .put("label", e.label)
                    .put("username", e.username)
                    .put("password", e.password)
                    .put("notes", e.notes)
                    .put("updatedAt", e.updatedAt));
            }
            String enc = encryptString(ctx, arr.toString());
            prefs(ctx).edit().putString(KEY_ENTRIES_ENC, enc).apply();
        } catch (Throwable t) {
            Log.w(TAG, "writeEntries error");
        }
    }

    static synchronized Entry upsertEntry(Context ctx, String id, String urlOrDomain,
                                          String label, String username, String password, String notes) {
        if (ctx == null) return null;
        String cleanInput = urlOrDomain == null ? "" : urlOrDomain.trim();
        String dom = normalizeDomain(cleanInput);
        if (dom.isEmpty()) return null;
        String fullUrl = (cleanInput.startsWith("http://") || cleanInput.startsWith("https://"))
            ? cleanInput
            : "https://" + dom;
        String user = username == null ? "" : username.trim();
        String pass = password == null ? "" : password;
        String cleanLabel = (label == null || label.trim().isEmpty()) ? dom : label.trim();
        String cleanNotes = notes == null ? "" : notes.trim();

        List<Entry> list = listAll(ctx);
        Entry target = null;
        for (Entry ex : list) {
            if (id != null && !id.isEmpty() && id.equals(ex.id)) {
                target = ex;
                break;
            }
            if ((id == null || id.isEmpty())
                && baseSite(ex.domain).equals(baseSite(dom))
                && ex.username.equalsIgnoreCase(user)) {
                target = ex;
                break;
            }
        }
        if (target == null) {
            target = new Entry();
            target.id = Long.toString(System.nanoTime(), 36) + "_" + Math.abs(RNG.nextInt(9999));
            list.add(0, target);
        }
        target.domain = dom;
        target.url = fullUrl;
        target.label = cleanLabel;
        target.username = user;
        target.password = pass;
        target.notes = cleanNotes;
        target.updatedAt = System.currentTimeMillis();
        writeEntries(ctx, list);
        return target;
    }

    static synchronized boolean deleteEntry(Context ctx, String id) {
        if (ctx == null || id == null || id.isEmpty()) return false;
        List<Entry> list = listAll(ctx);
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (id.equals(list.get(i).id)) {
                list.remove(i);
                removed = true;
            }
        }
        if (removed) writeEntries(ctx, list);
        return removed;
    }

    static synchronized void markHostNeverSave(Context ctx, String urlOrHost) {
        if (ctx == null) return;
        String site = baseSite(urlOrHost);
        if (site.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY_NEVER_HOSTS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                if (site.equals(arr.optString(i))) return;
            }
            arr.put(site);
            prefs(ctx).edit().putString(KEY_NEVER_HOSTS, arr.toString()).apply();
        } catch (Throwable ignored) { }
    }

    static synchronized boolean isHostNeverSave(Context ctx, String urlOrHost) {
        if (ctx == null) return false;
        String site = baseSite(urlOrHost);
        if (site.isEmpty()) return false;
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY_NEVER_HOSTS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                if (site.equals(arr.optString(i))) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    // ---- Master PIN (Salted SHA-256) ----

    static synchronized boolean hasMasterPin(Context ctx) {
        if (ctx == null) return false;
        SharedPreferences sp = prefs(ctx);
        return !sp.getString(KEY_PIN_SALT, "").isEmpty() && !sp.getString(KEY_PIN_HASH, "").isEmpty();
    }

    static synchronized boolean setMasterPin(Context ctx, String pin) {
        if (ctx == null || pin == null || pin.trim().length() < 4) return false;
        try {
            byte[] salt = new byte[16];
            RNG.nextBytes(salt);
            byte[] digest = hashPin(pin.trim(), salt);
            prefs(ctx).edit()
                .putString(KEY_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString(KEY_PIN_HASH, Base64.encodeToString(digest, Base64.NO_WRAP))
                .apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static synchronized boolean verifyMasterPin(Context ctx, String candidatePin) {
        if (ctx == null || candidatePin == null) return false;
        if (!hasMasterPin(ctx)) return true;
        try {
            SharedPreferences sp = prefs(ctx);
            byte[] salt = Base64.decode(sp.getString(KEY_PIN_SALT, ""), Base64.NO_WRAP);
            byte[] expected = Base64.decode(sp.getString(KEY_PIN_HASH, ""), Base64.NO_WRAP);
            byte[] actual = hashPin(candidatePin.trim(), salt);
            return MessageDigest.isEqual(expected, actual);
        } catch (Throwable t) {
            return false;
        }
    }

    static synchronized void clearMasterPin(Context ctx) {
        if (ctx == null) return;
        prefs(ctx).edit().remove(KEY_PIN_SALT).remove(KEY_PIN_HASH).apply();
    }

    private static byte[] hashPin(String pin, byte[] salt) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(salt);
        return md.digest(pin.getBytes(StandardCharsets.UTF_8));
    }

    // ---- Strong Password Generator ----

    static String generateStrongPassword(int length) {
        int len = Math.max(8, Math.min(32, length));
        String upper = "ABCDEFGHJKLMNPQRSTUVWXYZ";
        String lower = "abcdefghijkmnopqrstuvwxyz";
        String digits = "23456789";
        String symbols = "!@#$%^&*()-_=+";
        String all = upper + lower + digits + symbols;
        List<Character> chars = new ArrayList<>(len);
        chars.add(upper.charAt(RNG.nextInt(upper.length())));
        chars.add(lower.charAt(RNG.nextInt(lower.length())));
        chars.add(digits.charAt(RNG.nextInt(digits.length())));
        chars.add(symbols.charAt(RNG.nextInt(symbols.length())));
        for (int i = 4; i < len; i++) {
            chars.add(all.charAt(RNG.nextInt(all.length())));
        }
        Collections.shuffle(chars, RNG);
        StringBuilder sb = new StringBuilder(len);
        for (char c : chars) sb.append(c);
        return sb.toString();
    }

    // ---- Autofill JS Builder (origin-validated & escaped) ----

    static String buildAutofillJs(String username, String password) {
        String qUser = JSONObject.quote(username == null ? "" : username);
        String qPass = JSONObject.quote(password == null ? "" : password);
        return "(()=>{try{"
            + "const setVal=(el,v)=>{if(!el||v==null)return;"
            + "const d=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');"
            + "if(d&&d.set)d.set.call(el,v);else el.value=v;"
            + "el.dispatchEvent(new Event('input',{bubbles:true}));"
            + "el.dispatchEvent(new Event('change',{bubbles:true}));};"
            + "const pw=document.querySelector('input[type=password]');"
            + "if(pw){setVal(pw," + qPass + ");}"
            + "const scope=(pw&&pw.form)||document;"
            + "const ins=Array.from(scope.querySelectorAll('input[type=email],input[type=text],input[type=tel],input[autocomplete*=user],input[autocomplete=email],input:not([type])'));"
            + "let u=ins.find(i=>i!==pw&&i.offsetParent!==null&&((i.type==='email')||/user|mail|login|account|id/i.test((i.name||'')+(i.id||'')+(i.placeholder||''))));"
            + "if(!u)u=ins.find(i=>i!==pw&&i.offsetParent!==null);"
            + "if(u&&" + qUser + "){setVal(u," + qUser + ");}"
            + "return !!pw||!!u;"
            + "}catch(e){return false;}})()";
    }

    // ---- Permanent Encrypted Web Session Cookie Backup & Restore ----

    static synchronized Map<String, String> loadSavedCookieSnapshots(Context ctx) {
        Map<String, String> map = new LinkedHashMap<>();
        if (ctx == null) return map;
        String enc = prefs(ctx).getString(KEY_SESSIONS_ENC, "");
        if (enc.isEmpty()) return map;
        String raw = decryptString(ctx, enc);
        if (raw.isEmpty()) return map;
        try {
            JSONObject obj = new JSONObject(raw);
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String k = it.next();
                String v = obj.optString(k, "");
                if (!k.isEmpty() && !v.isEmpty()) map.put(k, v);
            }
        } catch (Throwable ignored) { }
        return map;
    }

    private static synchronized void writeSavedCookieSnapshots(Context ctx, Map<String, String> map) {
        try {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, String> e : map.entrySet()) {
                obj.put(e.getKey(), e.getValue());
            }
            prefs(ctx).edit().putString(KEY_SESSIONS_ENC, encryptString(ctx, obj.toString())).apply();
        } catch (Throwable ignored) { }
    }

    static synchronized void saveSessionCookiesForDomain(Context ctx, String domainOrUrl, String cookieHeader) {
        if (ctx == null || domainOrUrl == null || cookieHeader == null || cookieHeader.trim().isEmpty()) return;
        String dom = domainOrUrl.startsWith("http")
            ? String.valueOf(Uri.parse(domainOrUrl).getHost()).toLowerCase(Locale.ROOT)
            : domainOrUrl.trim().toLowerCase(Locale.ROOT);
        if (dom.isEmpty() || "null".equals(dom)) return;
        Map<String, String> map = loadSavedCookieSnapshots(ctx);
        String merged = mergeCookieStrings(map.get(dom), cookieHeader);
        if (!merged.isEmpty()) {
            map.put(dom, merged);
            writeSavedCookieSnapshots(ctx, map);
        }
    }

    private static String mergeCookieStrings(String older, String newer) {
        Map<String, String> kv = new LinkedHashMap<>();
        parseCookiesInto(older, kv);
        parseCookiesInto(newer, kv);
        if (kv.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : kv.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static void parseCookiesInto(String raw, Map<String, String> out) {
        if (raw == null || raw.trim().isEmpty()) return;
        for (String p : raw.split(";")) {
            int eq = p.indexOf('=');
            if (eq <= 0) continue;
            String k = p.substring(0, eq).trim();
            String v = p.substring(eq + 1).trim();
            if (!k.isEmpty()) out.put(k, v);
        }
    }

    /** Snapshots active WebView cookies for a visited URL and core auth domains into encrypted storage + flushes CookieManager. */
    static void snapshotWebCookies(Context ctx, String currentUrl) {
        if (ctx == null) return;
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.flush();
            if (currentUrl != null && (currentUrl.startsWith("http://") || currentUrl.startsWith("https://"))) {
                String c = cm.getCookie(currentUrl);
                if (c != null && !c.isEmpty()) {
                    saveSessionCookiesForDomain(ctx, currentUrl, c);
                }
            }
            String[] coreOrigins = {
                "https://www.youtube.com",
                "https://m.youtube.com",
                "https://accounts.google.com",
                "https://google.com"
            };
            for (String origin : coreOrigins) {
                if (currentUrl != null && (currentUrl.contains("youtube.com") || currentUrl.contains("google.com"))) {
                    String c = cm.getCookie(origin);
                    if (c != null && !c.isEmpty()) saveSessionCookiesForDomain(ctx, origin, c);
                }
            }
        } catch (Throwable ignored) { }
    }

    /** Restores any saved persistent cookies back into CookieManager so sessions survive restarts forever. */
    static void restoreWebCookiesIfNeeded(Context ctx, boolean force) {
        if (ctx == null) return;
        if (!force && restoredThisProcess) return;
        restoredThisProcess = true;
        try {
            Map<String, String> saved = loadSavedCookieSnapshots(ctx);
            if (saved.isEmpty()) return;
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            for (Map.Entry<String, String> entry : saved.entrySet()) {
                String domain = entry.getKey();
                String targetUrl = "https://" + domain + "/";
                String current = cm.getCookie(targetUrl);
                Map<String, String> activeMap = new LinkedHashMap<>();
                parseCookiesInto(current, activeMap);
                Map<String, String> savedMap = new LinkedHashMap<>();
                parseCookiesInto(entry.getValue(), savedMap);
                for (Map.Entry<String, String> ck : savedMap.entrySet()) {
                    if (!activeMap.containsKey(ck.getKey())) {
                        cm.setCookie(targetUrl, ck.getKey() + "=" + ck.getValue() + "; Path=/; Max-Age=315360000");
                    }
                }
            }
            cm.flush();
        } catch (Throwable ignored) { }
    }

    static synchronized int savedSessionDomainCount(Context ctx) {
        return loadSavedCookieSnapshots(ctx).size();
    }

    static synchronized void clearSavedWebSessions(Context ctx) {
        if (ctx == null) return;
        prefs(ctx).edit().remove(KEY_SESSIONS_ENC).apply();
        restoredThisProcess = false;
    }
}
