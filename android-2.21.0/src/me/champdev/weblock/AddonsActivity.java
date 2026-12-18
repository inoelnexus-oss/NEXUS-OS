package me.champdev.weblock;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Unified NEXUS OS V1.0 Multi-Platform Addons, Extensions & Repositories Hub:
 * - Installed tab: manage, live-verify latency, toggle, configure, inspect logs & pin to catalogs
 * - Stremio & Nuvio: pre-installed working addons + community directory + custom repo CRUD
 * - Seanime: Main.json Marketplace + Seanime-Providers GitHub repo + JS/TS compiler
 * - Mangayomi: index.json / anime_index.json / novel_index.json + JS MProvider 1-tap install
 * - CloudStream: repo.json (recursive includedRepos) & plugins.json safe indexer + NEXUS cross-search
 * - Aniyomi / Tachiyomi / Mihon / Komikku: index.min.json & .pb safe indexer + NEXUS cross-search
 * - Kodi: official GitHub repos + addons.xml + HTML repo directory indexer
 */
public class AddonsActivity extends Home {
    private static final String[] PLATFORMS = {
        "installed",
        AddonRepos.PLAT_STREMIO,
        AddonRepos.PLAT_SEANIME,
        AddonRepos.PLAT_MANGAYOMI,
        AddonRepos.PLAT_CLOUDSTREAM,
        AddonRepos.PLAT_ANIYOMI,
        AddonRepos.PLAT_KODI
    };

    private int subTab = 0;
    private String marketFilter = "";
    private String seanimeTypeFilter = "all";

    private final Map<String, List<AddonRepos.PlatformItem>> platformCache = new HashMap<>();
    private final Map<String, Boolean> platformLoading = new HashMap<>();
    private final Map<String, String> platformErrors = new HashMap<>();
    private final Map<String, String> verifyBadges = new HashMap<>();
    private boolean verifyingAll;

    @Override boolean tabs() { return false; }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        handleIncomingIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String wantPlat = intent.getStringExtra("platform");
        if (wantPlat != null && !wantPlat.isEmpty()) {
            for (int i = 0; i < PLATFORMS.length; i++) {
                if (wantPlat.equals(PLATFORMS[i])) {
                    subTab = i;
                    break;
                }
            }
            String filt = intent.getStringExtra("filter");
            if (filt != null) marketFilter = filt;
        }
        Uri data = intent.getData();
        if (data != null && "stremio".equalsIgnoreCase(data.getScheme())) {
            String url = data.toString();
            new AlertDialog.Builder(this)
                .setTitle(App.t(R.string.addons_stremio_link_title))
                .setMessage(App.t(R.string.addons_stremio_link_msg, url))
                .setPositiveButton(App.t(R.string.addons_install), (d, w) -> installUrl(url))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        }
    }

    private static String platformLabel(String p) {
        switch (p) {
            case AddonRepos.PLAT_STREMIO: return "Stremio / Nuvio";
            case AddonRepos.PLAT_SEANIME: return "Seanime";
            case AddonRepos.PLAT_MANGAYOMI: return "Mangayomi";
            case AddonRepos.PLAT_CLOUDSTREAM: return "CloudStream";
            case AddonRepos.PLAT_ANIYOMI: return "Aniyomi / Tachiyomi";
            case AddonRepos.PLAT_KODI: return "Kodi";
            default: return App.t(R.string.addons_tab_installed);
        }
    }

    @Override void build() {
        col.removeAllViews();
        firstCard = null;
        nextPage = null;

        TextView title = text(App.t(R.string.addons_title), sp(26, 22), TEXT, true);
        col.addView(title);
        TextView subtitle = text("Addons preinstalados · Stremio, Nuvio, Seanime, Mangayomi, CloudStream, Aniyomi y Kodi", sp(13, 12), MUTED, false);
        subtitle.setPadding(0, dp(2), 0, dp(12));
        col.addView(subtitle);

        // Multi-Platform Horizontal Tabs
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setClipChildren(false);
        int instCount = StremioAddons.list().size() + SeanimeExtensions.list().size() + AddonRepos.savedExternalBookmarks().size();
        for (int i = 0; i < PLATFORMS.length; i++) {
            final int idx = i;
            String plat = PLATFORMS[i];
            String label = i == 0 ? (App.t(R.string.addons_tab_installed) + " (" + instCount + ")") : platformLabel(plat);
            TextView c = chip(v -> { subTab = idx; build(); });
            c.setText(label);
            boolean active = subTab == i;
            c.setTextColor(active ? Color.WHITE : TEXT);
            c.setBackground(roundedCard(active ? ACCENT : CARD, active ? ACCENT_LIGHT : BORDER, dp(22)));
            focusable(c, dp(22));
            AnimUtil.attachPressSpring(c, 0.96f, 1.04f);
            tabRow.addView(c);
            if (firstCard == null) firstCard = c;
        }
        HorizontalScrollView tabSc = new HorizontalScrollView(this);
        tabSc.setHorizontalScrollBarEnabled(false);
        tabSc.setClipChildren(false);
        tabSc.setPadding(0, 0, 0, dp(8));
        tabSc.addView(tabRow);
        col.addView(tabSc);

        if (subTab == 0) buildInstalled();
        else buildPlatformTab(PLATFORMS[subTab]);

        if (App.tv && firstCard != null && !skipFocus && !firstCard.requestFocus()) col.post(firstCard::requestFocus);
    }

    private void buildInstalled() {
        LinearLayout actions = new LinearLayout(this);
        actions.setClipChildren(false);

        TextView verifyBtn = chip(v -> verifyAllInstalled());
        verifyBtn.setText(verifyingAll ? "⏳ Verificando…" : "✓ Verificar todos");
        verifyBtn.setTextColor(Color.WHITE);
        verifyBtn.setBackground(rounded(GREEN, dp(22)));
        focusable(verifyBtn, dp(22));
        actions.addView(verifyBtn);

        TextView byUrl = chip(v -> installUrlDialog());
        byUrl.setText(App.t(R.string.addons_install_url));
        byUrl.setTextColor(Color.WHITE);
        byUrl.setBackground(rounded(ACCENT, dp(22)));
        icon(byUrl, R.drawable.ic_add);
        focusable(byUrl, dp(22));
        actions.addView(byUrl);

        TextView paste = chip(v -> pasteCodeDialog());
        paste.setText(App.t(R.string.addons_paste_code));
        paste.setBackground(roundedCard(CARD_HI, BORDER, dp(22)));
        icon(paste, R.drawable.ic_code);
        focusable(paste, dp(22));
        actions.addView(paste);

        TextView refresh = chip(v -> refreshAll());
        refresh.setText(App.t(R.string.addons_refresh_all));
        refresh.setBackground(roundedCard(CARD, BORDER, dp(22)));
        icon(refresh, R.drawable.ic_refresh);
        focusable(refresh, dp(22));
        actions.addView(refresh);

        HorizontalScrollView actSc = new HorizontalScrollView(this);
        actSc.setHorizontalScrollBarEnabled(false);
        actSc.setClipChildren(false);
        actSc.setPadding(0, 0, 0, dp(8));
        actSc.addView(actions);
        col.addView(actSc);

        List<StremioAddons.Addon> stremioList = StremioAddons.list();
        List<SeanimeExtensions.Extension> seanimeList = SeanimeExtensions.list();
        List<AddonRepos.PlatformItem> bookmarks = AddonRepos.savedExternalBookmarks();

        if (stremioList.isEmpty() && seanimeList.isEmpty() && bookmarks.isEmpty()) {
            col.addView(note(App.t(R.string.addons_no_installed)));
            return;
        }

        if (!stremioList.isEmpty()) {
            col.addView(heading(App.t(R.string.addons_stremio_sec) + " (Compat. Stremio / Nuvio) · " + stremioList.size()));
            for (StremioAddons.Addon ad : stremioList) col.addView(installedStremioCard(ad));
        }

        if (!seanimeList.isEmpty()) {
            col.addView(heading(App.t(R.string.addons_seanime_sec) + " & Mangayomi JS · " + seanimeList.size()));
            for (SeanimeExtensions.Extension ext : seanimeList) col.addView(installedSeanimeCard(ext));
        }

        if (!bookmarks.isEmpty()) {
            col.addView(heading("Fuentes Guardadas (CloudStream / Aniyomi / Kodi) · " + bookmarks.size()));
            for (AddonRepos.PlatformItem item : bookmarks) col.addView(platformItemCard(item));
        }
    }

    private void verifyAllInstalled() {
        if (verifyingAll) return;
        verifyingAll = true;
        build();
        App.io.execute(() -> {
            List<StremioAddons.Addon> list = StremioAddons.list();
            int okCount = 0;
            for (StremioAddons.Addon ad : list) {
                Object[] res = StremioAddons.verifyAddon(ad);
                boolean ok = Boolean.TRUE.equals(res[0]);
                if (ok) okCount++;
                verifyBadges.put(ad.manifestUrl, (ok ? "✓ " : "⚠ ") + res[1]);
            }
            for (SeanimeExtensions.Extension ext : SeanimeExtensions.list()) {
                boolean hasCode = !SeanimeExtensions.compiledJs(ext).isEmpty();
                verifyBadges.put("se:" + ext.id, hasCode ? "✓ JS Listo" : "⚠ Sin código");
            }
            final int totalOk = okCount;
            final int totalSt = list.size();
            runOnUiThread(() -> {
                verifyingAll = false;
                if (!isFinishing()) {
                    toast("Verificación completa: " + totalOk + "/" + totalSt + " addons Stremio online");
                    build();
                }
            });
        });
    }

    private View installedStremioCard(StremioAddons.Addon ad) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(u(14, 12), u(12, 10), u(14, 12), u(10, 8));
        card.setBackground(roundedCard(CARD, ad.enabled ? BORDER : 0x22FFFFFF, dp(16)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(badgeTile(ad.name, ad.icon), new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(12), 0, dp(8), 0);
        String vBadge = verifyBadges.get(ad.manifestUrl);
        info.addView(text(ad.name + "  v" + ad.version + (vBadge == null ? "" : "  ·  " + vBadge), sp(15, 14), TEXT, true));

        List<String> caps = new ArrayList<>();
        if (!ad.catalogs.isEmpty()) caps.add("Catálogos (" + ad.catalogs.size() + ")");
        if (ad.hasResource("stream")) caps.add("Streams");
        if (ad.hasResource("meta")) caps.add("Meta");
        if (ad.hasResource("subtitles")) caps.add("Subtítulos");
        List<String> pinnedTabs = StremioAddons.pinnedTabsForAddon(ad.manifestUrl);
        String pinNote = "";
        if (!pinnedTabs.isEmpty()) {
            List<String> tabNames = new ArrayList<>();
            for (String tk : pinnedTabs) tabNames.add(AddonPlayHelper.tabDisplayName(tk));
            pinNote = "\n" + App.t(R.string.addons_pinned_badge, String.join(", ", tabNames));
        }
        TextView desc = text(String.join(" · ", caps) + (ad.description.isEmpty() ? "" : "\n" + ad.description) + pinNote, sp(12, 11), MUTED, false);
        desc.setMaxLines(4);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(desc);
        top.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView stateBtn = smallPill(App.t(ad.enabled ? R.string.addons_enabled : R.string.addons_disabled), ad.enabled ? GREEN : CARD_HI, v -> {
            StremioAddons.setEnabled(ad.manifestUrl, !ad.enabled);
            build();
        });
        top.addView(stateBtn);
        card.addView(top);

        LinearLayout btns = new LinearLayout(this);
        btns.setPadding(0, dp(8), 0, 0);
        if (!ad.catalogs.isEmpty() || ad.hasResource("catalog")) {
            btns.addView(smallPill(App.t(R.string.addons_explore), ACCENT, v -> AddonPlayHelper.exploreStremioAddon(this, ad)));
            btns.addView(smallPill("📌 " + App.t(R.string.addons_pin_catalog), CARD_HI,
                v -> AddonPlayHelper.showPinCatalogDialog(this, ad, this::build)));
        }
        if (ad.configurable) {
            btns.addView(smallPill(App.t(R.string.addons_configure), CARD_HI, v -> AddonPlayHelper.configureStremioAddon(this, ad)));
        }
        btns.addView(smallPill("Probar", CARD_HI, v -> {
            toast("Verificando " + ad.name + "…");
            App.io.execute(() -> {
                Object[] r = StremioAddons.verifyAddon(ad);
                boolean ok = Boolean.TRUE.equals(r[0]);
                verifyBadges.put(ad.manifestUrl, (ok ? "✓ " : "⚠ ") + r[1]);
                runOnUiThread(() -> { toast(ad.name + ": " + r[1]); build(); });
            });
        }));
        btns.addView(smallPill("Actualizar", CARD_HI, v -> installUrl(ad.manifestUrl)));
        btns.addView(smallPill(App.t(R.string.home_remove), 0x44EF4444, v -> confirm(
            App.t(R.string.home_remove), ad.name, App.t(R.string.home_remove),
            () -> { StremioAddons.remove(ad.manifestUrl); toast(App.t(R.string.addons_removed_ok, ad.name)); build(); })));
        HorizontalScrollView btnSc = new HorizontalScrollView(this);
        btnSc.setHorizontalScrollBarEnabled(false);
        btnSc.addView(btns);
        card.addView(btnSc);
        return card;
    }

    private View installedSeanimeCard(SeanimeExtensions.Extension ext) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(u(14, 12), u(12, 10), u(14, 12), u(10, 8));
        card.setBackground(roundedCard(CARD, ext.enabled ? BORDER : 0x22FFFFFF, dp(16)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(badgeTile(ext.name, ext.icon), new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(12), 0, dp(8), 0);
        String vb = verifyBadges.get("se:" + ext.id);
        info.addView(text(ext.name + "  v" + ext.version + (vb == null ? "" : " · " + vb), sp(15, 14), TEXT, true));
        String meta = ext.typeLabel() + " · " + ext.language.toUpperCase(Locale.ROOT)
            + (ext.lang.isEmpty() ? "" : " (" + ext.lang + ")")
            + (ext.author.isEmpty() ? "" : " · " + ext.author);
        List<String> seaPins = StremioAddons.pinnedTabsForAddon("seanime:" + ext.id);
        String seaPinNote = "";
        if (!seaPins.isEmpty()) {
            List<String> tabNames = new ArrayList<>();
            for (String tk : seaPins) tabNames.add(AddonPlayHelper.tabDisplayName(tk));
            seaPinNote = "\n" + App.t(R.string.addons_pinned_badge, String.join(", ", tabNames));
        }
        TextView desc = text(meta + (ext.description.isEmpty() ? "" : "\n" + ext.description) + seaPinNote, sp(12, 11), MUTED, false);
        desc.setMaxLines(4);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(desc);
        top.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView stateBtn = smallPill(App.t(ext.enabled ? R.string.addons_enabled : R.string.addons_disabled), ext.enabled ? GREEN : CARD_HI, v -> {
            SeanimeExtensions.setEnabled(ext.id, !ext.enabled);
            build();
        });
        top.addView(stateBtn);
        card.addView(top);

        LinearLayout btns = new LinearLayout(this);
        btns.setPadding(0, dp(8), 0, 0);
        btns.addView(smallPill(App.t(R.string.addons_explore), ACCENT, v -> AddonPlayHelper.exploreSeanimeExtension(this, ext)));
        if (SeanimeExtensions.TYPE_CUSTOM.equals(ext.type)) {
            btns.addView(smallPill("📌 " + App.t(R.string.addons_pin_catalog), CARD_HI,
                v -> AddonPlayHelper.showPinSeanimeDialog(this, ext, this::build)));
        }
        if (!ext.configFields.isEmpty()) {
            btns.addView(smallPill(App.t(R.string.addons_configure), CARD_HI, v -> AddonPlayHelper.configureSeanimeExtension(this, ext)));
        }
        btns.addView(smallPill(App.t(R.string.addons_logs), CARD_HI, v -> showLogsDialog(ext)));
        btns.addView(smallPill(App.t(R.string.home_remove), 0x44EF4444, v -> confirm(
            App.t(R.string.home_remove), ext.name, App.t(R.string.home_remove),
            () -> { SeanimeExtensions.remove(ext.id); toast(App.t(R.string.addons_removed_ok, ext.name)); build(); })));
        HorizontalScrollView seaSc = new HorizontalScrollView(this);
        seaSc.setHorizontalScrollBarEnabled(false);
        seaSc.addView(btns);
        card.addView(seaSc);
        return card;
    }

    private void buildPlatformTab(String platform) {
        List<AddonRepos.RepoEntry> repos = AddonRepos.forPlatform(platform);

        LinearLayout topAct = new LinearLayout(this);
        topAct.setClipChildren(false);

        TextView repoMgr = chip(v -> showRepoManagerDialog(platform));
        repoMgr.setText("⚙ Repos (" + repos.size() + ")");
        repoMgr.setTextColor(Color.WHITE);
        repoMgr.setBackground(rounded(ACCENT, dp(22)));
        focusable(repoMgr, dp(22));
        topAct.addView(repoMgr);

        TextView reloadBtn = chip(v -> {
            platformCache.remove(platform);
            platformErrors.remove(platform);
            build();
        });
        reloadBtn.setText("↻ Recargar repos");
        reloadBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(22)));
        focusable(reloadBtn, dp(22));
        topAct.addView(reloadBtn);

        TextView addUrl = chip(v -> installUrlDialog());
        addUrl.setText(App.t(R.string.addons_install_url));
        addUrl.setBackground(roundedCard(CARD, BORDER, dp(22)));
        icon(addUrl, R.drawable.ic_add);
        focusable(addUrl, dp(22));
        topAct.addView(addUrl);

        HorizontalScrollView actSc = new HorizontalScrollView(this);
        actSc.setHorizontalScrollBarEnabled(false);
        actSc.setClipChildren(false);
        actSc.setPadding(0, 0, 0, dp(6));
        actSc.addView(topAct);
        col.addView(actSc);

        if (AddonRepos.PLAT_SEANIME.equals(platform)) {
            String[][] types = {
                {"all", "Todos"},
                {SeanimeExtensions.TYPE_ONLINESTREAM, "OnlineStream"},
                {SeanimeExtensions.TYPE_TORRENT, "Torrents"},
                {SeanimeExtensions.TYPE_MANGA, "Manga"},
                {SeanimeExtensions.TYPE_CUSTOM, "CustomSource"}
            };
            LinearLayout typeRow = new LinearLayout(this);
            for (String[] tp : types) {
                boolean on = seanimeTypeFilter.equals(tp[0]);
                TextView c = chip(v -> { seanimeTypeFilter = tp[0]; build(); });
                c.setText(tp[1]);
                c.setTextColor(on ? Color.WHITE : TEXT);
                c.setBackground(rounded(on ? ACCENT : CARD, dp(20)));
                typeRow.addView(c);
            }
            HorizontalScrollView tSc = new HorizontalScrollView(this);
            tSc.setHorizontalScrollBarEnabled(false);
            tSc.addView(typeRow);
            col.addView(tSc);
        }

        addFilterBox();

        List<AddonRepos.PlatformItem> cached = platformCache.get(platform);
        boolean isLoading = Boolean.TRUE.equals(platformLoading.get(platform));
        if (cached == null && !isLoading) {
            platformLoading.put(platform, true);
            App.io.execute(() -> {
                try {
                    List<AddonRepos.PlatformItem> loaded = AddonRepos.fetchItems(platform);
                    runOnUiThread(() -> {
                        platformCache.put(platform, loaded);
                        platformLoading.put(platform, false);
                        if (!isFinishing()) build();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        platformLoading.put(platform, false);
                        platformErrors.put(platform, e.getMessage() == null ? "Error" : e.getMessage());
                        if (!isFinishing()) build();
                    });
                }
            });
        }

        if (isLoading && cached == null) {
            LinearLayout loadCard = Home.inoelMascotCard(this, R.drawable.mascot_inoel_loading, "Cargando repositorios de " + platformLabel(platform) + "…", ACCENT, true, false);
            LinearLayout.LayoutParams lclp = new LinearLayout.LayoutParams(-1, -2);
            lclp.topMargin = dp(6);
            lclp.bottomMargin = dp(8);
            loadCard.setLayoutParams(lclp);
            col.addView(loadCard);
            return;
        }

        if (cached == null || cached.isEmpty()) {
            String err = platformErrors.get(platform);
            LinearLayout errCard = Home.inoelMascotCard(
                this,
                R.drawable.mascot_inoel_error,
                "No se obtuvieron elementos" + (err != null && !err.isEmpty() ? " (" + err + ")" : ". Revisa tus repos o activa WARP."),
                ACCENT_LIGHT,
                false,
                false
            );
            LinearLayout.LayoutParams eclp = new LinearLayout.LayoutParams(-1, -2);
            eclp.topMargin = dp(6);
            eclp.bottomMargin = dp(8);
            errCard.setLayoutParams(eclp);
            col.addView(errCard);
            col.addView(smallPill("Reintentar", ACCENT, v -> { platformCache.remove(platform); platformErrors.remove(platform); build(); }));
            return;
        }

        String f = marketFilter.trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        for (AddonRepos.PlatformItem item : cached) {
            if (AddonRepos.PLAT_SEANIME.equals(platform) && !"all".equals(seanimeTypeFilter)) {
                if (!item.category.toLowerCase(Locale.ROOT).contains(seanimeTypeFilter.replace("-provider", "").replace("-", ""))) {
                    if (!item.sourceUrl.toLowerCase(Locale.ROOT).contains(seanimeTypeFilter)) continue;
                }
            }
            if (!f.isEmpty() && !(item.name.toLowerCase(Locale.ROOT).contains(f)
                || item.description.toLowerCase(Locale.ROOT).contains(f)
                || item.repoName.toLowerCase(Locale.ROOT).contains(f)
                || item.category.toLowerCase(Locale.ROOT).contains(f))) continue;
            if (++shown > 120) break;
            col.addView(platformItemCard(item));
        }
        if (shown == 0) {
            LinearLayout emptyFilter = Home.inoelMascotCard(this, R.drawable.mascot_inoel_happy, "Ningún plugin coincide con el filtro \"" + marketFilter + "\".", ACCENT_LIGHT, false, true);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
            flp.topMargin = dp(6);
            emptyFilter.setLayoutParams(flp);
            col.addView(emptyFilter);
        }
    }

    private View platformItemCard(AddonRepos.PlatformItem item) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(u(14, 12), u(10, 8), u(14, 12), u(10, 8));
        card.setBackground(roundedCard(CARD, BORDER, dp(14)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(7);
        card.setLayoutParams(lp);

        card.addView(badgeTile(item.name, item.iconUrl), new LinearLayout.LayoutParams(dp(38), dp(38)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(10), 0, dp(8), 0);
        String titleLine = item.name + (item.category.isEmpty() ? "" : "  [" + item.category + "]");
        info.addView(text(titleLine, sp(14, 13), TEXT, true));
        String subLine = item.repoName + (item.description.isEmpty() ? "" : " · " + item.description);
        TextView desc = text(subLine, sp(11, 11), MUTED, false);
        desc.setMaxLines(2);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(desc);
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        if (AddonRepos.PLAT_STREMIO.equals(item.platform) && item.isJsExecutable) {
            boolean inst = SeanimeExtensions.isInstalled(AddonRepos.nuvioExtId(item));
            card.addView(smallPill(inst ? "Instalado ✓" : "Instalar JS", inst ? GREEN : ACCENT, v -> {
                toast("Instalando Nuvio JS: " + item.name + "…");
                App.io.execute(() -> {
                    try {
                        SeanimeExtensions.Extension ex = AddonRepos.installNuvioJsExtension(item);
                        runOnUiThread(() -> { toast(App.t(R.string.addons_installed_ok, ex.name)); build(); });
                    } catch (Exception e) {
                        runOnUiThread(() -> toast(App.t(R.string.addons_install_err, String.valueOf(e.getMessage()))));
                    }
                });
            }));
        } else if (AddonRepos.PLAT_STREMIO.equals(item.platform)) {
            boolean inst = StremioAddons.isInstalled(item.manifestUrl);
            if (inst) {
                StremioAddons.Addon ad = StremioAddons.findByManifestUrl(item.manifestUrl);
                if (ad != null && (!ad.catalogs.isEmpty() || ad.hasResource("catalog"))) {
                    card.addView(smallPill("📌", CARD_HI, v -> AddonPlayHelper.showPinCatalogDialog(this, ad, this::build)));
                }
            }
            card.addView(smallPill(inst ? "Instalado ✓" : "Instalar", inst ? GREEN : ACCENT, v -> installUrl(item.manifestUrl)));
        } else if (AddonRepos.PLAT_SEANIME.equals(item.platform)) {
            boolean inst = SeanimeExtensions.isInstalled(item.id);
            card.addView(smallPill(inst ? "Instalado ✓" : "Instalar", inst ? GREEN : ACCENT, v -> {
                if (!item.sourceUrl.isEmpty()) {
                    SeanimeExtensions.Extension e = SeanimeExtensions.parseManifest(item.sourceUrl, item.manifestUrl);
                    if (e != null) { installSeanimeExt(e); return; }
                }
                installUrl(item.manifestUrl);
            }));
        } else if (AddonRepos.PLAT_MANGAYOMI.equals(item.platform) && item.isJsExecutable) {
            String expectedId = "custom-" + ("Mangayomi · " + item.name).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
            boolean inst = SeanimeExtensions.isInstalled(expectedId);
            card.addView(smallPill(inst ? "Instalado ✓" : "Instalar JS", inst ? GREEN : ACCENT, v -> {
                toast("Instalando JS Mangayomi: " + item.name + "…");
                App.io.execute(() -> {
                    try {
                        SeanimeExtensions.Extension ex = AddonRepos.installMangayomiJsExtension(item);
                        runOnUiThread(() -> { toast(App.t(R.string.addons_installed_ok, ex.name)); build(); });
                    } catch (Exception e) {
                        runOnUiThread(() -> toast(App.t(R.string.addons_install_err, String.valueOf(e.getMessage()))));
                    }
                });
            }));
        } else {
            boolean saved = AddonRepos.isBookmarked(item.id);
            card.addView(smallPill(saved ? "Guardado ✓" : "Guardar", saved ? GREEN : CARD_HI, v -> {
                AddonRepos.toggleBookmark(item);
                toast(saved ? "Quitado de guardados" : "Guardado en Instalados: " + item.name);
                build();
            }));
            card.addView(smallPill("🔍 Buscar", ACCENT, v -> {
                String q = item.searchQuery.isEmpty() ? item.name : item.searchQuery;
                startActivity(new Intent(this, SearchActivity.class).putExtra("q", q));
            }));
        }
        return card;
    }

    private void showRepoManagerDialog(String platform) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(10), dp(16), dp(10));

        List<AddonRepos.RepoEntry> repos = AddonRepos.forPlatform(platform);
        for (AddonRepos.RepoEntry r : repos) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(roundedCard(CARD, r.enabled ? BORDER : 0x22FFFFFF, dp(12)));
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = dp(8);
            row.setLayoutParams(rlp);

            row.addView(text(r.name + (r.enabled ? "  ·  Activo" : "  ·  Pausado"), 14, r.enabled ? TEXT : MUTED, true));
            TextView urlTv = text(r.url, 11, ACCENT_LIGHT, false);
            urlTv.setSingleLine();
            urlTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            row.addView(urlTv);

            LinearLayout btns = new LinearLayout(this);
            btns.setPadding(0, dp(6), 0, 0);
            btns.addView(smallPill(r.enabled ? "Pausar" : "Activar", r.enabled ? CARD_HI : GREEN, v -> {
                AddonRepos.setEnabled(r.id, !r.enabled);
                platformCache.remove(platform);
                build();
                showRepoManagerDialog(platform);
            }));
            btns.addView(smallPill("Editar URL", CARD_HI, v -> editRepoDialog(platform, r)));
            btns.addView(smallPill("Eliminar", 0x44EF4444, v -> {
                AddonRepos.remove(r.id);
                platformCache.remove(platform);
                build();
                showRepoManagerDialog(platform);
            }));
            row.addView(btns);
            body.addView(row);
        }

        ScrollView sc = new ScrollView(this);
        sc.addView(body);
        new AlertDialog.Builder(this)
            .setTitle("⚙ Repositorios · " + platformLabel(platform))
            .setView(sc)
            .setPositiveButton("+ Añadir Repo", (d, w) -> editRepoDialog(platform, null))
            .setNeutralButton("Restaurar predet.", (d, w) -> {
                AddonRepos.resetPlatformDefaults(platform);
                platformCache.remove(platform);
                toast("Repositorios predeterminados restaurados");
                build();
            })
            .setNegativeButton(App.t(R.string.home_close), null)
            .show();
    }

    private void editRepoDialog(String platform, AddonRepos.RepoEntry existing) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(4));

        EditText nameEt = WebActivity.field(this, "Nombre del repositorio", InputType.TYPE_CLASS_TEXT);
        EditText urlEt = WebActivity.field(this, "https://... (repo.json, index.min.json, manifest.json)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (existing != null) {
            nameEt.setText(existing.name);
            urlEt.setText(existing.url);
        }
        box.addView(nameEt);
        box.addView(urlEt);

        new AlertDialog.Builder(this)
            .setTitle(existing == null ? "Añadir repositorio (" + platformLabel(platform) + ")" : "Editar repositorio")
            .setView(box)
            .setPositiveButton(App.t(R.string.home_save), (d, w) -> {
                String n = nameEt.getText().toString().trim();
                String u = urlEt.getText().toString().trim();
                if (u.isEmpty()) return;
                if (existing == null) AddonRepos.add(platform, n, u, "custom");
                else AddonRepos.edit(existing.id, n, u);
                platformCache.remove(platform);
                toast("Repositorio guardado");
                build();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void addFilterBox() {
        EditText filter = WebActivity.field(this, App.t(R.string.addons_filter_hint), InputType.TYPE_CLASS_TEXT);
        filter.setTextColor(TEXT);
        filter.setHintTextColor(MUTED);
        filter.setBackground(roundedCard(CARD, BORDER, dp(12)));
        filter.setPadding(dp(14), dp(10), dp(14), dp(10));
        filter.setText(marketFilter);
        filter.setSelection(marketFilter.length());
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
        flp.setMargins(0, dp(4), 0, dp(10));
        filter.setLayoutParams(flp);
        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                marketFilter = s.toString();
                App.main.removeCallbacks(filterRefresh);
                App.main.postDelayed(filterRefresh, 300);
            }
        });
        col.addView(filter);
    }

    private final Runnable filterRefresh = () -> {
        if (!isFinishing() && subTab != 0) build();
    };

    // ---- Install & Utility Flows ----

    private void installUrlDialog() {
        EditText in = WebActivity.field(this, App.t(R.string.addons_install_url_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this)
            .setTitle(App.t(R.string.addons_install_url))
            .setMessage("Soporta manifest.json de Stremio/Nuvio, stremio://, manifest.json de Seanime y repositorios JSON/XML.")
            .setView(WebActivity.box(this, in))
            .setPositiveButton(App.t(R.string.addons_install), (d, w) -> installUrl(in.getText().toString().trim()))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void installUrl(String url) {
        if (url == null || url.trim().isEmpty()) return;
        toast(App.t(R.string.addons_installing));
        App.io.execute(() -> {
            try {
                String u = url.trim();
                if (u.toLowerCase(Locale.ROOT).startsWith("stremio://")) {
                    StremioAddons.Addon ad = StremioAddons.install(u);
                    runOnUiThread(() -> { toast(App.t(R.string.addons_installed_ok, ad.name)); build(); });
                    return;
                }
                String fetchUrl = u;
                if (!fetchUrl.matches("(?i)^https?://.*")) fetchUrl = "https://" + fetchUrl;
                String normStremio = StremioAddons.normalizeManifestUrl(fetchUrl);
                String body;
                String usedUrl = fetchUrl;
                try {
                    body = StremioAddons.httpGet(fetchUrl, 12000, 20000);
                } catch (Exception e) {
                    body = StremioAddons.httpGet(normStremio, 12000, 20000);
                    usedUrl = normStremio;
                }
                String trimmed = body.trim();
                if (trimmed.startsWith("{")) {
                    org.json.JSONObject jo = new org.json.JSONObject(trimmed);
                    if (jo.has("payloadURI") || jo.has("payload") || jo.has("manifestURI")) {
                        SeanimeExtensions.Extension ext = SeanimeExtensions.installFromManifestJson(trimmed, usedUrl);
                        runOnUiThread(() -> { toast(App.t(R.string.addons_installed_ok, ext.name)); subTab = 0; build(); });
                        return;
                    } else if (jo.has("resources") || jo.has("catalogs")) {
                        StremioAddons.Addon ad = StremioAddons.install(usedUrl);
                        runOnUiThread(() -> { toast(App.t(R.string.addons_installed_ok, ad.name)); subTab = 0; build(); });
                        return;
                    } else if (jo.has("pluginLists") || jo.has("includedRepos")) {
                        AddonRepos.add(AddonRepos.PLAT_CLOUDSTREAM, jo.optString("name", "CloudStream Repo"), usedUrl, "repo");
                        platformCache.remove(AddonRepos.PLAT_CLOUDSTREAM);
                        runOnUiThread(() -> { toast("Repositorio CloudStream añadido"); subTab = 4; build(); });
                        return;
                    }
                }
                throw new IllegalArgumentException("Formato de manifest desconocido");
            } catch (Exception e) {
                runOnUiThread(() -> toast(App.t(R.string.addons_install_err, String.valueOf(e.getMessage()))));
            }
        });
    }

    private void installSeanimeExt(SeanimeExtensions.Extension ext) {
        toast(App.t(R.string.addons_installing) + " " + ext.name);
        App.io.execute(() -> {
            try {
                SeanimeExtensions.Extension installed = SeanimeExtensions.installFromManifestJson(ext.rawManifest, ext.manifestURI);
                runOnUiThread(() -> { toast(App.t(R.string.addons_installed_ok, installed.name)); build(); });
            } catch (Exception e) {
                runOnUiThread(() -> toast(App.t(R.string.addons_install_err, String.valueOf(e.getMessage()))));
            }
        });
    }

    private void pasteCodeDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(4));

        EditText nameEt = WebActivity.field(this, "Nombre (si es script JS/TS directo)", InputType.TYPE_CLASS_TEXT);
        Spinner typeSp = new Spinner(this);
        typeSp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
            new String[]{SeanimeExtensions.TYPE_ONLINESTREAM, SeanimeExtensions.TYPE_TORRENT, SeanimeExtensions.TYPE_MANGA, SeanimeExtensions.TYPE_CUSTOM}));
        Spinner langSp = new Spinner(this);
        langSp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
            new String[]{"javascript", "typescript"}));
        EditText codeEt = WebActivity.field(this, "Pega aquí JSON manifest de Seanime/Stremio o código Provider/MProvider…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        codeEt.setMinLines(6);
        codeEt.setMaxLines(12);

        box.addView(nameEt);
        box.addView(typeSp);
        box.addView(langSp);
        box.addView(codeEt);

        new AlertDialog.Builder(this)
            .setTitle(App.t(R.string.addons_paste_code))
            .setView(box)
            .setPositiveButton(App.t(R.string.addons_install), (d, w) -> {
                String raw = codeEt.getText().toString().trim();
                if (raw.isEmpty()) return;
                toast(App.t(R.string.addons_installing));
                App.io.execute(() -> {
                    try {
                        if (raw.startsWith("{")) {
                            org.json.JSONObject o = new org.json.JSONObject(raw);
                            if (o.has("payloadURI") || o.has("payload")) {
                                SeanimeExtensions.Extension ext = SeanimeExtensions.installFromManifestJson(raw, "");
                                runOnUiThread(() -> { toast(App.t(R.string.addons_installed_ok, ext.name)); build(); });
                                return;
                            }
                        }
                        SeanimeExtensions.Extension ext = SeanimeExtensions.installRawScript(
                            nameEt.getText().toString(),
                            String.valueOf(typeSp.getSelectedItem()),
                            String.valueOf(langSp.getSelectedItem()),
                            raw);
                        runOnUiThread(() -> { toast(App.t(R.string.addons_installed_ok, ext.name)); build(); });
                    } catch (Exception e) {
                        runOnUiThread(() -> toast(App.t(R.string.addons_install_err, String.valueOf(e.getMessage()))));
                    }
                });
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void refreshAll() {
        toast("Actualizando addons…");
        App.io.execute(() -> {
            StremioAddons.refreshAll();
            for (SeanimeExtensions.Extension ext : SeanimeExtensions.list()) {
                if (!ext.manifestURI.isEmpty()) {
                    try { SeanimeExtensions.installFromManifestUrl(ext.manifestURI); } catch (Exception ignored) { }
                }
            }
            runOnUiThread(() -> { toast("Addons y extensiones actualizados"); build(); });
        });
    }

    private void showLogsDialog(SeanimeExtensions.Extension ext) {
        List<String> lines = SeanimeRuntime.logsFor(ext.id);
        String text = lines.isEmpty() ? "(Sin logs todavía. Ejecuta la extensión primero.)" : String.join("\n", lines);
        TextView tv = text(text, 12, TEXT, false);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        ScrollView sc = new ScrollView(this);
        sc.addView(tv);
        new AlertDialog.Builder(this)
            .setTitle("Logs · " + ext.name)
            .setView(sc)
            .setNeutralButton("Limpiar", (d, w) -> { SeanimeRuntime.clearLogs(ext.id); toast("Logs limpiados"); })
            .setPositiveButton(App.t(R.string.home_close), null)
            .show();
    }

    private View badgeTile(String name, String iconUrl) {
        android.widget.FrameLayout tile = new android.widget.FrameLayout(this);
        tile.setBackground(rounded(colorFor(name), dp(10)));
        tile.setClipToOutline(true);
        TextView letter = text(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT), 17, 0xCCFFFFFF, true);
        letter.setGravity(Gravity.CENTER);
        tile.addView(letter, new android.widget.FrameLayout.LayoutParams(-1, -1));
        if (iconUrl != null && !iconUrl.isEmpty() && iconUrl.startsWith("http")) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(iv, new android.widget.FrameLayout.LayoutParams(-1, -1));
            loadImage(iv, iconUrl, letter, dp(48));
        }
        return tile;
    }

    private TextView smallPill(String label, int bg, View.OnClickListener click) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12);
        b.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        b.setPadding(dp(11), dp(6), dp(11), dp(6));
        b.setBackground(rounded(bg, dp(16)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        b.setLayoutParams(lp);
        focusable(b, dp(16));
        b.setOnClickListener(click);
        return b;
    }
}
