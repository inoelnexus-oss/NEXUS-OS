package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Dedicated 18+ Adult Hub (Hentai Anime, 11+ Hentai Web Providers, 18+ Manga, Adult Live IPTV) for NEXUS OS V1.0:
 * - Strictly BLOCKED & HIDDEN when active profile has kidMode enabled (Profiles.isKidActive()).
 * - Always displays a clear ⚠️ 18+ age/content warning confirmation.
 * - Supports an optional independent Adult PIN (users can enable, change, or remove it anytime).
 */
final class AdultSection {
    private static final String PREF_ADULT_PIN_HASH = "nexus_adult_section_pin_sha256";
    private static final String PREF_ADULT_WARN_ACK = "nexus_adult_warn_session_ack";

    static final class HentaiProvider {
        final String name;
        final String url;
        final String subtitle;

        HentaiProvider(String name, String url, String subtitle) {
            this.name = name;
            this.url = url;
            this.subtitle = subtitle;
        }

        Sites.Site toSite() {
            Sites.Site s = new Sites.Site();
            s.name = name;
            s.url = url;
            s.tags = subtitle;
            s.group = "Hentai (+18)";
            s.pick = true;
            return s;
        }
    }

    /** Proveedores Web de Hentai (+18 Sin Censura / HD) accesibles solo tras validación de adulto. */
    static final List<HentaiProvider> HENTAI_PROVIDERS = Arrays.asList(
        new HentaiProvider("Uncensored Hentai", "https://uncensoredhentai.xxx/", "Sin Censura · HD MP4"),
        new HentaiProvider("TuHentaiOnline", "https://www.tuhentaionline.com/genero/sin-censura", "Sin Censura · Sub Español"),
        new HentaiProvider("HentaiRD", "https://hentaird.tv/", "Hentai Sub Español HD"),
        new HentaiProvider("HentaiLA.io", "https://hentaila.io/genero/hentai-sin-censura/", "Sin Censura · Latino / ES"),
        new HentaiProvider("HentaiPlay", "https://hentaiplay.net/", "Streaming HD · Sub Multi"),
        new HentaiProvider("HentaiTK", "https://hentaitk.net/", "Estrenos Hentai HD"),
        new HentaiProvider("HentaiHaven", "https://hentaihaven.xxx/", "Clásico · Uncensored HD"),
        new HentaiProvider("HentaiMama", "https://hentaimama.io/", "Series & OVAs 1080p"),
        new HentaiProvider("WatchHentai", "https://watchhentai.net/", "Uncensored Streaming"),
        new HentaiProvider("Ver-Hentai", "https://ver-hentai.online/", "Sub Español · MP4 Directo"),
        new HentaiProvider("HentaiLA.tv", "https://hentaila.tv/", "Catálogo Completo Sub ES")
    );

    private AdultSection() { }

    static boolean isBlockedForCurrentProfile() {
        return Profiles.isKidActive();
    }

    static boolean isHentaiTitle(Catalog.Title t) {
        if (t == null) return false;
        if (t.adult) return true;
        String hay = ((t.genres == null ? "" : t.genres) + " " + (t.id == null ? "" : t.id))
            .toLowerCase(Locale.ROOT);
        return hay.contains("hentai") || hay.contains("pornographic") || hay.contains("ecchi");
    }

    static List<Sites.Site> allHentaiSites() {
        List<Sites.Site> out = new ArrayList<>();
        if (isBlockedForCurrentProfile()) return out;
        for (HentaiProvider p : HENTAI_PROVIDERS) {
            out.add(p.toSite());
        }
        return out;
    }

    static String searchUrl(String providerUrl, String titleQuery) {
        String cleanBase = providerUrl == null ? "" : providerUrl.trim();
        if (cleanBase.isEmpty()) return "";
        String q = titleQuery == null ? "" : Doramas.cleanTitleForSearch(titleQuery).trim();
        if (q.isEmpty()) return cleanBase;
        try {
            String enc = URLEncoder.encode(q, StandardCharsets.UTF_8.name());
            String low = cleanBase.toLowerCase(Locale.ROOT);
            if (low.contains("hentaila.io")) return "https://hentaila.io/directorio?q=" + enc;
            if (low.contains("tuhentaionline.com")) return "https://www.tuhentaionline.com/?s=" + enc;
            if (low.contains("uncensoredhentai.xxx")) return "https://uncensoredhentai.xxx/?s=" + enc;
            if (low.contains("hentaird.tv")) return "https://hentaird.tv/?s=" + enc;
            if (low.contains("hentaiplay.net")) return "https://hentaiplay.net/?s=" + enc;
            if (low.contains("hentaitk.net")) return "https://hentaitk.net/?s=" + enc;
            if (low.contains("hentaihaven.xxx")) return "https://hentaihaven.xxx/?s=" + enc;
            if (low.contains("hentaimama.io")) return "https://hentaimama.io/?s=" + enc;
            if (low.contains("watchhentai.net")) return "https://watchhentai.net/?s=" + enc;
            if (low.contains("ver-hentai.online")) return "https://ver-hentai.online/?s=" + enc;
            if (low.contains("hentaila.tv")) return "https://hentaila.tv/?s=" + enc;
        } catch (Exception ignored) { }
        return cleanBase;
    }

    static boolean hasPin() {
        return App.prefs != null && !App.prefs.getString(PREF_ADULT_PIN_HASH, "").isEmpty();
    }

    static void setPin(String rawPin) {
        if (App.prefs == null) return;
        String clean = rawPin == null ? "" : rawPin.trim();
        if (clean.isEmpty()) {
            clearPin();
            return;
        }
        App.prefs.edit().putString(PREF_ADULT_PIN_HASH, sha256(clean)).apply();
    }

    static void clearPin() {
        if (App.prefs != null) App.prefs.edit().remove(PREF_ADULT_PIN_HASH).apply();
    }

    static boolean verifyPin(String candidate) {
        if (!hasPin()) return true;
        if (candidate == null) return false;
        String stored = App.prefs.getString(PREF_ADULT_PIN_HASH, "");
        return !stored.isEmpty() && stored.equals(sha256(candidate.trim()));
    }

    /**
     * Entry gate for ANY 18+ action (Hentai anime, Adult section, Adult 18+ manga):
     * 1) Immediately blocks if Kid profile is active.
     * 2) Prompts for Fingerprint / 3x3 Pattern / PIN if configured.
     * 3) Displays ⚠️ 18+ Age & Content Warning confirmation.
     */
    static void verifyAccess(Home a, Runnable onAllowed) {
        if (a == null || a.isFinishing()) return;
        if (isBlockedForCurrentProfile()) {
            Toast.makeText(a, "🚫 Sección +18 bloqueada en perfiles infantiles.", Toast.LENGTH_LONG).show();
            return;
        }
        Runnable checkWarningAndRun = () -> showAgeWarningDialog(a, onAllowed);
        AdultParentalLock.verifyAdultProtection(
            a,
            AdultParentalLock.HUB_SCOPE_ID,
            "Sección Adultos (+18)",
            "Autenticación parental requerida para Zona +18.",
            hasPin(),
            AdultSection::verifyPin,
            AdultParentalLock.getHubPatternHash(a),
            AdultParentalLock.isHubFingerprintEnabled(a),
            checkWarningAndRun
        );
    }

    static void open(Home a) {
        verifyAccess(a, () -> showHubDialog(a));
    }

    private static void showAgeWarningDialog(Home a, Runnable onConfirm) {
        if (a == null || a.isFinishing()) return;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Home.BG);
        box.setPadding(Home.dp(a, 16), Home.dp(a, 14), Home.dp(a, 16), Home.dp(a, 10));

        LinearLayout banner = new LinearLayout(a);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x28EF4444);
        bg.setCornerRadius(Home.dp(a, 12));
        bg.setStroke(Home.dp(a, 1), 0xFFEF4444);
        banner.setBackground(bg);

        TextView head = new TextView(a);
        head.setText("⚠️ ADVERTENCIA DE CONTENIDO PARA ADULTOS (+18)");
        head.setTextColor(0xFFFCA5A5);
        head.setTextSize(14);
        head.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        banner.addView(head);

        TextView msg = new TextView(a);
        msg.setText("Estás a punto de entrar a una sección con contenido explícito (+18) incluyendo Hentai, Manga 18+ y canales para adultos.\n\n"
            + "• Solo apto para mayores de edad.\n"
            + "• Completamente oculto y bloqueado en perfiles infantiles.\n"
            + "• Puedes proteger esta sección con un PIN opcional desde adentro.");
        msg.setTextColor(Home.TEXT);
        msg.setTextSize(12.5f);
        msg.setPadding(0, Home.dp(a, 6), 0, 0);
        banner.addView(msg);

        box.addView(banner);

        new AlertDialog.Builder(a)
            .setView(box)
            .setPositiveButton("Soy mayor de 18 · Entrar", (d, w) -> {
                if (onConfirm != null) onConfirm.run();
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private static void promptVerifyPin(Home a, Runnable onOk) {
        EditText input = new EditText(a);
        input.setHint("PIN de sección +18");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setGravity(Gravity.CENTER);
        input.setTextColor(Home.TEXT);
        input.setHintTextColor(Home.MUTED);
        input.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));

        new AlertDialog.Builder(a)
            .setTitle("🔒 PIN Requerido (+18)")
            .setMessage("Ingresa el PIN de protección de la sección para adultos.")
            .setView(input)
            .setPositiveButton("Desbloquear", (d, w) -> {
                String val = input.getText().toString().trim();
                if (verifyPin(val)) {
                    if (onOk != null) onOk.run();
                } else {
                    Toast.makeText(a, "❌ PIN incorrecto", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private static void showHubDialog(Home a) {
        if (a == null || a.isFinishing() || isBlockedForCurrentProfile()) return;

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));

        // Warning Header Card
        LinearLayout hdr = new LinearLayout(a);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        GradientDrawable hbg = new GradientDrawable();
        hbg.setColor(0x22EF4444);
        hbg.setCornerRadius(Home.dp(a, 12));
        hbg.setStroke(Home.dp(a, 1), 0x88EF4444);
        hdr.setBackground(hbg);

        TextView ht = new TextView(a);
        ht.setText("⚠️ Zona Adultos (+18) · Acceso Privado");
        ht.setTextColor(0xFFFCA5A5);
        ht.setTextSize(14);
        ht.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        hdr.addView(ht);

        TextView hs = new TextView(a);
        hs.setText("Contenido exclusivo para perfiles no infantiles. "
            + (hasPin() ? "🔒 PIN activado." : "🔓 Sin PIN (opcional)."));
        hs.setTextColor(Home.MUTED);
        hs.setTextSize(11.5f);
        hs.setPadding(0, Home.dp(a, 3), 0, 0);
        hdr.addView(hs);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.bottomMargin = Home.dp(a, 10);
        root.addView(hdr, hlp);

        // 1) Anime Hentai Catalog
        root.addView(hubCard(a, "🔞 Catálogo Anime Hentai",
            "Abrir categoría Hentai dentro de Anime con episodios y fuentes de reproducción",
            0xFFEC4899, v -> {
                a.tab = 4; // TAB_ANIME
                a.genres.put(4, Catalog.GENRE_HENTAI);
                a.rebuild();
            }));

        // 1.5) Webs Hentai (+18 Sin Censura · 11 Fuentes con Reproductor y Descargas)
        root.addView(hubCard(a, "🌐 Webs Hentai (+18 · " + HENTAI_PROVIDERS.size() + " Fuentes)",
            "UncensoredHentai, TuHentaiOnline, HentaiRD, HentaiLA, HentaiHaven, HentaiMama y más",
            0xFFE11D48, v -> showHentaiWebProvidersDialog(a)));

        // 2) Manga +18 (MangaDex Erotica & Pornographic)
        root.addView(hubCard(a, "📖 Manga / Doujinshi +18",
            "Buscar y leer títulos erótica/pornographic en MangaDex sin censura",
            0xFFF97316, v -> showAdultMangaDialog(a)));

        // 3) Canales IPTV para Adultos (+18)
        boolean adultIptv = Iptv.adultOn();
        root.addView(hubCard(a,
            "📺 Canales IPTV Adultos (+18) · " + (adultIptv ? "ACTIVO" : "Inactivo"),
            Iptv.adultAvailable()
                ? (adultIptv ? "Toca para explorar canales adultos en vivo ahora" : "Activa canales +18 en IPTV y abre la lista")
                : "Agrega fuentes IPTV +18 en Ajustes → Fuentes para ver canales aquí",
            0xFFEF4444, v -> {
                if (!Iptv.adultAvailable()) {
                    Toast.makeText(a, "Primero activa una fuente IPTV +18 en Ajustes → Fuentes.", Toast.LENGTH_LONG).show();
                    return;
                }
                App.prefs.edit().putBoolean("adult", true).apply();
                App.io.execute(() -> {
                    List<Iptv.Channel> ch = Iptv.adult();
                    a.runOnUiThread(() -> {
                        if (a.isFinishing()) return;
                        if (ch.isEmpty()) {
                            Toast.makeText(a, "Lista IPTV +18 activada. Abre la pestaña TV en vivo.", Toast.LENGTH_SHORT).show();
                            a.tab = 6; // TAB_IPTV
                            a.rebuild();
                        } else {
                            a.startActivity(new Intent(a, IptvActivity.class)
                                .putExtra("title", "Canales +18")
                                .putExtra("type", "adult")
                                .putExtra("key", ""));
                        }
                    });
                });
            }));

        // 4) Parental Security (PIN + VIP Pattern + VIP Fingerprint)
        boolean anyLock = hasPin()
            || (NexusVipEntitlements.canUseBiometricOrPatternLock(a)
                && (!AdultParentalLock.getHubPatternHash(a).isEmpty() || AdultParentalLock.isHubFingerprintEnabled(a)));
        root.addView(hubCard(a,
            anyLock ? "🔒 Protección Parental (+18) Activa" : "🛡️ Bloqueo Parental: PIN · Patrón · Huella",
            "Configura PIN, Patrón táctil 3x3 (VIP) y Huella biométrica (VIP) para Zona Adultos y Hentai",
            0xFF38BDF8, v -> AdultParentalLock.showHubSecuritySetupDialog(a)));

        ScrollView scroll = new ScrollView(a);
        scroll.addView(root);

        new AlertDialog.Builder(a)
            .setTitle("⚠️ Sección Adultos (+18)")
            .setView(scroll)
            .setNegativeButton("Cerrar", null)
            .show();
    }

    private static View hubCard(Activity a, String title, String subtitle, int accent, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        row.setMinimumHeight(Home.dp(a, 54));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Home.CARD);
        bg.setCornerRadius(Home.dp(a, 12));
        bg.setStroke(Home.dp(a, 1), (accent & 0x00FFFFFF) | 0x66000000);
        row.setBackground(bg);

        TextView tv = new TextView(a);
        tv.setText(title);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(13.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        row.addView(tv);

        TextView sv = new TextView(a);
        sv.setText(subtitle);
        sv.setTextColor(Home.MUTED);
        sv.setTextSize(11.5f);
        sv.setPadding(0, Home.dp(a, 2), 0, 0);
        row.addView(sv);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Home.dp(a, 8);
        row.setLayoutParams(lp);
        AnimUtil.attachPressSpring(row);
        row.setOnClickListener(click);
        return row;
    }

    private static void showPinSetupDialog(Home a) {
        EditText input = new EditText(a);
        input.setHint("Nuevo PIN (4-8 dígitos)");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setGravity(Gravity.CENTER);
        input.setTextColor(Home.TEXT);
        input.setHintTextColor(Home.MUTED);

        AlertDialog.Builder b = new AlertDialog.Builder(a)
            .setTitle(hasPin() ? "🔒 Cambiar o Quitar PIN (+18)" : "🛡️ Crear PIN Opcional (+18)")
            .setMessage("Opcional: si configuras un PIN, se pedirá antes de abrir Zona Adultos o el catálogo Hentai.")
            .setView(input)
            .setPositiveButton("Guardar PIN", (d, w) -> {
                String pin = input.getText().toString().trim();
                if (pin.length() < 4) {
                    Toast.makeText(a, "El PIN debe tener al menos 4 dígitos", Toast.LENGTH_SHORT).show();
                    return;
                }
                setPin(pin);
                Toast.makeText(a, "🔒 PIN +18 activado", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Cancelar", null);

        if (hasPin()) {
            b.setNeutralButton("Quitar PIN", (d, w) -> {
                clearPin();
                Toast.makeText(a, "🔓 PIN +18 eliminado", Toast.LENGTH_SHORT).show();
            });
        }
        b.show();
    }

    /** Queries MangaDex +18 (erotica + pornographic) directly so adult readers work without polluting normal tabs. */
    private static void showAdultMangaDialog(Home a) {
        if (a == null || a.isFinishing() || isBlockedForCurrentProfile()) return;

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 14), Home.dp(a, 12), Home.dp(a, 14), Home.dp(a, 12));

        LinearLayout searchRow = new LinearLayout(a);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText queryBox = new EditText(a);
        queryBox.setHint("Buscar manga +18… (vacío = populares)");
        queryBox.setSingleLine(true);
        queryBox.setTextColor(Color.WHITE);
        queryBox.setHintTextColor(Home.MUTED);
        queryBox.setPadding(Home.dp(a, 10), Home.dp(a, 8), Home.dp(a, 10), Home.dp(a, 8));
        queryBox.setBackground(Home.rounded(Home.CARD_HI, Home.dp(a, 10)));
        searchRow.addView(queryBox, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView goBtn = new TextView(a);
        goBtn.setText("Buscar");
        goBtn.setTextColor(Color.WHITE);
        goBtn.setTextSize(12);
        goBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        goBtn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
        goBtn.setBackground(Home.rounded(0xFFEC4899, Home.dp(a, 10)));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
        glp.leftMargin = Home.dp(a, 8);
        searchRow.addView(goBtn, glp);
        root.addView(searchRow);

        ScrollView sc = new ScrollView(a);
        LinearLayout listBox = new LinearLayout(a);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, Home.dp(a, 10), 0, 0);
        sc.addView(listBox);
        root.addView(sc, new LinearLayout.LayoutParams(-1, Home.dp(a, 340)));

        Runnable load = () -> {
            String q = queryBox.getText().toString().trim();
            listBox.removeAllViews();
            TextView loading = new TextView(a);
            loading.setText("⏳ Buscando catálogo +18 en MangaDex…");
            loading.setTextColor(Home.MUTED);
            loading.setPadding(Home.dp(a, 8), Home.dp(a, 12), Home.dp(a, 8), Home.dp(a, 12));
            listBox.addView(loading);
            App.io.execute(() -> {
                List<MangaManager.MangaEntry> items = fetchAdultMangaDex(q);
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    listBox.removeAllViews();
                    if (items.isEmpty()) {
                        TextView empty = new TextView(a);
                        empty.setText("No hubo resultados +18 ahora mismo. Prueba otra búsqueda o revisa conexión/WARP.");
                        empty.setTextColor(Home.MUTED);
                        empty.setPadding(Home.dp(a, 8), Home.dp(a, 12), Home.dp(a, 8), Home.dp(a, 12));
                        listBox.addView(empty);
                        return;
                    }
                    for (MangaManager.MangaEntry m : items) {
                        LinearLayout row = new LinearLayout(a);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding(Home.dp(a, 10), Home.dp(a, 8), Home.dp(a, 12), Home.dp(a, 8));
                        row.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));

                        ImageView cov = new ImageView(a);
                        cov.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        cov.setBackground(Home.rounded(Home.CARD_HI, Home.dp(a, 6)));
                        cov.setClipToOutline(true);
                        LinearLayout.LayoutParams covLp = new LinearLayout.LayoutParams(Home.dp(a, 44), Home.dp(a, 62));
                        covLp.rightMargin = Home.dp(a, 10);
                        row.addView(cov, covLp);
                        if (m.coverUrl != null && !m.coverUrl.isEmpty()) {
                            a.loadImageNow(cov, m.coverUrl, null, Home.dp(a, 72));
                        }

                        LinearLayout info = new LinearLayout(a);
                        info.setOrientation(LinearLayout.VERTICAL);
                        TextView t = new TextView(a);
                        t.setText("🔞 " + m.title);
                        t.setTextColor(Color.WHITE);
                        t.setTextSize(13);
                        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                        t.setSingleLine();
                        t.setEllipsize(TextUtils.TruncateAt.END);
                        info.addView(t);

                        TextView sub = new TextView(a);
                        sub.setText(m.sourceName + (m.year.isEmpty() ? "" : " · " + m.year));
                        sub.setTextColor(Home.MUTED);
                        sub.setTextSize(11);
                        info.addView(sub);
                        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

                        row.setOnClickListener(v -> AddonPlayHelper.openMangaDetailsAndChapters(a, m));
                        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                        rlp.bottomMargin = Home.dp(a, 6);
                        listBox.addView(row, rlp);
                    }
                });
            });
        };

        goBtn.setOnClickListener(v -> load.run());
        load.run();

        new AlertDialog.Builder(a)
            .setTitle("⚠️ Manga +18 (MangaDex)")
            .setView(root)
            .setNegativeButton("Cerrar", null)
            .show();
    }

    /** Abre la lista segura (+18, bloqueada en perfiles infantiles) de las 11 webs de Hentai con AdBlock y sniffer de video. */
    static void showHentaiWebProvidersDialog(Activity a) {
        showHentaiTitleProvidersDialog(a, null, 0, 0);
    }

    /** Muestra los 11 proveedores web de Hentai al usuario al intentar ver un título o abrir la sección Hentai. */
    static void showHentaiTitleProvidersDialog(Activity a, Catalog.Title title, int season, int episode) {
        if (a == null || a.isFinishing()) return;
        if (isBlockedForCurrentProfile()) {
            Toast.makeText(a, "🚫 Contenido +18 bloqueado en perfiles infantiles.", Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 14), Home.dp(a, 10), Home.dp(a, 14), Home.dp(a, 10));

        String rawQuery = title != null && title.name != null ? title.name : "";
        String cleanQuery = rawQuery.isEmpty() ? "" : Doramas.cleanTitleForSearch(rawQuery);

        TextView note = new TextView(a);
        note.setText(cleanQuery.isEmpty()
            ? "Cada sitio se abre en el navegador privado NEXUS con AdBlock + detector automático de video MP4/HLS para ver o descargar."
            : "Elige cualquiera de los " + HENTAI_PROVIDERS.size() + " proveedores Hentai para buscar y reproducir \"" + cleanQuery + "\" (AdBlock + Extractor MP4/HLS):");
        note.setTextColor(Home.MUTED);
        note.setTextSize(11.5f);
        note.setPadding(0, 0, 0, Home.dp(a, 10));
        root.addView(note);

        for (HentaiProvider p : HENTAI_PROVIDERS) {
            String target = cleanQuery.isEmpty() ? p.url : searchUrl(p.url, cleanQuery);
            String sub = p.subtitle + (cleanQuery.isEmpty() ? " · " + p.url : " · Buscar \"" + cleanQuery + "\"");
            root.addView(hubCard(a, "🔞 " + p.name, sub, 0xFFEC4899, v -> {
                if (isBlockedForCurrentProfile()) return;
                if (App.prefs != null) {
                    App.prefs.edit().putString("watchsite:hentai", p.url).apply();
                }
                Intent in = WebActivity.open(a, p.name, p.url, target)
                    .putExtra("anime", true)
                    .putExtra("season", season)
                    .putExtra("episode", episode);
                if (!cleanQuery.isEmpty()) in.putExtra("q", cleanQuery);
                if (title != null) {
                    String imdbForPlayer = !title.imdbId().isEmpty() ? title.imdbId() : title.id;
                    in.putExtra("imdb", imdbForPlayer)
                        .putExtra("series", title.series())
                        .putExtra("name", title.name)
                        .putExtra("poster", title.poster);
                }
                a.startActivity(in);
            }));
        }

        ScrollView scroll = new ScrollView(a);
        scroll.addView(root);
        new AlertDialog.Builder(a)
            .setTitle(cleanQuery.isEmpty() ? "🌐 Proveedores Web Hentai (+18)" : ("🔞 Ver \"" + cleanQuery + "\" en:"))
            .setView(scroll)
            .setNegativeButton("Cerrar", null)
            .show();
    }

    static List<MangaManager.MangaEntry> fetchAdultMangaDex(String query) {
        List<MangaManager.MangaEntry> out = new ArrayList<>();
        if (isBlockedForCurrentProfile()) return out;
        try {
            String url = "https://api.mangadex.org/manga?limit=24&includes[]=cover_art"
                + "&contentRating[]=erotica&contentRating[]=pornographic"
                + "&order[followedCount]=desc";
            if (query != null && !query.trim().isEmpty()) {
                url += "&title=" + URLEncoder.encode(query.trim(), "UTF-8");
            }
            String raw = MangaDexApi.get(url, 6000, 10000);
            if (raw == null || raw.isEmpty()) return out;
            JSONArray data = new JSONObject(raw).optJSONArray("data");
            if (data == null) return out;
            for (int i = 0; i < data.length(); i++) {
                JSONObject m = data.getJSONObject(i);
                String id = m.optString("id");
                JSONObject attr = m.optJSONObject("attributes");
                if (id.isEmpty() || attr == null) continue;
                JSONObject titles = attr.optJSONObject("title");
                String title = "";
                if (titles != null) {
                    title = titles.optString("es", titles.optString("en", titles.optString("ja-ro", "")));
                    if (title.isEmpty() && titles.keys().hasNext()) {
                        title = titles.optString(titles.keys().next(), "");
                    }
                }
                if (title.isEmpty()) continue;
                MangaManager.MangaEntry e = new MangaManager.MangaEntry();
                e.id = id;
                e.extId = "nexus-mangadex";
                e.title = title;
                e.year = attr.optInt("year") > 0 ? String.valueOf(attr.optInt("year")) : "";
                e.sourceName = "MangaDex +18";
                String coverFile = "";
                JSONArray rels = m.optJSONArray("relationships");
                if (rels != null) {
                    for (int r = 0; r < rels.length(); r++) {
                        JSONObject rel = rels.getJSONObject(r);
                        if ("cover_art".equals(rel.optString("type")) && rel.optJSONObject("attributes") != null) {
                            coverFile = rel.optJSONObject("attributes").optString("fileName");
                            break;
                        }
                    }
                }
                if (!coverFile.isEmpty()) {
                    e.coverUrl = "https://uploads.mangadex.org/covers/" + id + "/" + coverFile + ".256.jpg";
                }
                out.add(e);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static String sha256(String raw) {
        try {
            byte[] b = MessageDigest.getInstance("SHA-256").digest(("nx18:" + raw).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return raw;
        }
    }
}
