package me.champdev.weblock;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Hub completo de Doramas y Dramas Asiáticos accesible desde la Barra Multifunciones y el Rail de Android TV:
 * - Categorías: Todos, K-Dramas, C-Dramas, J-Dramas, T-Dramas, TW/HK/PH, Películas Asiáticas
 * - Búsqueda en vivo en MyDramaList (sin clave) + Cinemeta
 * - Proveedores Web verificados (DoramasFlix, Dramahood, Dramacool, Viki, iQIYI, WeTV, KissAsian + propios)
 * - Caché offline + paginación infinita + compatibilidad completa TV (D-Pad) y Táctil
 */
public class DoramasActivity extends Home {

    private static final int DEBOUNCE_MS = 450;

    private String selectedCat = "all";
    private String selectedSort = Doramas.SORT_POPULAR;
    private String searchQuery = "";
    private EditText searchBox;
    private LinearLayout resultsWrap;
    private int gen = 0;

    private final Runnable runSearch = () -> loadCatalogOrSearch(0, null, null);

    @Override boolean tabs() { return false; }

    @Override boolean kindBadges() { return true; }

    @Override protected void onDestroy() {
        App.main.removeCallbacks(runSearch);
        super.onDestroy();
    }

    @Override void build() {
        col.removeAllViews();
        firstCard = null;
        nextPage = null;
        gen++;

        // 1) Top header bar (Back + Title + Add custom web provider)
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(10));

        if (!App.tv) {
            ImageView back = iconButton(R.drawable.ic_p_back, App.t(R.string.home_close), v -> finish());
            LinearLayout.LayoutParams bp = (LinearLayout.LayoutParams) back.getLayoutParams();
            bp.rightMargin = dp(8);
            header.addView(back);
        }

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(App.t(R.string.doramas_title), sp(25, 20), TEXT, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(title);
        TextView sub = text("MyDramaList · K/C/J/T-Dramas · Torrents y Webs Auto", 11.5f, ACCENT_LIGHT, false);
        titleCol.addView(sub);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));

        TextView addWebBtn = chip(v -> showAddCustomSiteDialog());
        addWebBtn.setText(App.t(R.string.doramas_add_site_btn));
        addWebBtn.setTextColor(0xFFFFFFFF);
        addWebBtn.setBackground(roundedCard(0x28F472B6, 0x66F472B6, dp(18)));
        focusable(addWebBtn, dp(18));
        header.addView(addWebBtn);
        col.addView(header);

        // 2) Live Search Bar (MyDramaList + Asian Catalogs)
        searchBox = WebActivity.field(this, App.t(R.string.doramas_search_hint), InputType.TYPE_CLASS_TEXT);
        searchBox.setSingleLine(true);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchBox.setTextColor(TEXT);
        searchBox.setHintTextColor(MUTED);
        searchBox.setTextSize(sp(17, 15));
        searchBox.setBackground(null);
        searchBox.setPadding(dp(12), dp(10), dp(4), dp(10));
        iconize(searchBox, R.drawable.ic_search, 0xFFF472B6);
        searchBox.setTextColor(TEXT);
        searchBox.setText(searchQuery);
        searchBox.setSelection(searchQuery.length());
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) {
                String next = e.toString();
                if (next.equals(searchQuery)) return;
                searchQuery = next;
                App.main.removeCallbacks(runSearch);
                App.main.postDelayed(runSearch, DEBOUNCE_MS);
            }
        });
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            App.main.removeCallbacks(runSearch);
            loadCatalogOrSearch(0, null, null);
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
            return true;
        });

        LinearLayout searchBar = new LinearLayout(this);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackground(roundedCard(CARD, 0x44F472B6, dp(14)));
        searchBar.setPadding(0, 0, dp(6), 0);
        searchBar.addView(searchBox, new LinearLayout.LayoutParams(0, -2, 1));
        if (!searchQuery.isEmpty()) {
            ImageView clear = iconButton(R.drawable.ic_p_close, App.t(R.string.home_clear), v -> {
                searchQuery = "";
                searchBox.setText("");
                loadCatalogOrSearch(0, null, null);
            });
            searchBar.addView(clear);
        }
        ImageView mic = iconButton(R.drawable.ic_mic, App.t(R.string.search_voice), v -> listen(said -> {
            searchQuery = said;
            searchBox.setText(said);
            searchBox.setSelection(said.length());
            loadCatalogOrSearch(0, null, null);
        }));
        searchBar.addView(mic);
        LinearLayout.LayoutParams sbl = new LinearLayout.LayoutParams(-1, -2);
        sbl.bottomMargin = dp(10);
        col.addView(searchBar, sbl);

        // 3) Categories Chips Strip (K-Dramas, C-Dramas, J-Dramas, T-Dramas, TW/HK/PH, Movies)
        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        catScroll.setClipToPadding(false);
        LinearLayout catRow = new LinearLayout(this);
        catRow.setPadding(0, dp(2), 0, dp(8));
        for (Doramas.Category c : Doramas.CATEGORIES) {
            final boolean on = c.key.equals(selectedCat);
            TextView pill = chip(v -> {
                if (selectedCat.equals(c.key)) return;
                selectedCat = c.key;
                build();
            });
            pill.setText(c.label);
            pill.setTextColor(on ? 0xFFFFFFFF : MUTED);
            pill.setBackground(roundedCard(on ? ((c.accent & 0x00FFFFFF) | 0x44000000) : CARD,
                on ? c.accent : 0x22FFFFFF, dp(18)));
            focusable(pill, dp(18));
            catRow.addView(pill);
            if (firstCard == null && on) firstCard = pill;
        }
        catScroll.addView(catRow);
        col.addView(catScroll);

        // 3b) Ranking Sort Chips (Más populares · Más vistos · Mejor valorados)
        HorizontalScrollView sortScroll = new HorizontalScrollView(this);
        sortScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout sortRow = new LinearLayout(this);
        sortRow.setPadding(0, 0, 0, dp(8));
        String[][] sortOpts = {
            {Doramas.SORT_POPULAR, "🔥 Más populares"},
            {Doramas.SORT_MOST_VIEWED, "👁 Más vistos"},
            {Doramas.SORT_TOP_RATED, "★ Mejor valorados"}
        };
        for (String[] opt : sortOpts) {
            final boolean on = opt[0].equals(selectedSort);
            TextView sp = chip(v -> {
                if (selectedSort.equals(opt[0])) return;
                selectedSort = opt[0];
                build();
            });
            sp.setText(opt[1]);
            sp.setMinHeight(dp(48));
            sp.setGravity(Gravity.CENTER);
            sp.setTextColor(on ? 0xFF0A0A0A : MUTED);
            sp.setBackground(roundedCard(on ? 0xFFF472B6 : CARD, on ? 0xFFF472B6 : 0x22FFFFFF, dp(18)));
            focusable(sp, dp(18));
            sortRow.addView(sp);
        }
        sortScroll.addView(sortRow);
        col.addView(sortScroll);

        // 4) Verified Live Dorama Web Providers Strip
        col.addView(heading(App.t(R.string.doramas_providers_title), Doramas.allProviderSites().size() + " fuentes"));
        HorizontalScrollView provScroll = new HorizontalScrollView(this);
        provScroll.setHorizontalScrollBarEnabled(false);
        provScroll.setClipToPadding(false);
        LinearLayout provRow = new LinearLayout(this);
        provRow.setPadding(0, dp(2), 0, dp(10));
        for (Sites.Site s : Doramas.allProviderSites()) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(8), dp(12), dp(8));
            card.setMinimumHeight(dp(48));
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.rightMargin = dp(8);
            card.setLayoutParams(cp);

            TextView pn = text(s.name, 13f, TEXT, true);
            pn.setSingleLine();
            card.addView(pn);

            TextView ps = text(s.tags, 10.5f, ACCENT_LIGHT, false);
            ps.setSingleLine();
            card.addView(ps);

            focusable(card, dp(12));
            card.setOnClickListener(v -> {
                String q = searchQuery == null ? "" : searchQuery.trim();
                String target = q.isEmpty() ? s.url : Doramas.searchUrl(s.url, q);
                Intent in = WebActivity.open(this, s.name, s.url, target);
                if (!q.isEmpty()) in.putExtra("q", Doramas.cleanTitleForSearch(q));
                startActivity(in);
            });
            card.setOnLongClickListener(v -> {
                boolean isFav = Sites.isFavorite(s.url);
                boolean isCustom = "Personalizado".equals(s.tags);
                List<String> opts = new ArrayList<>();
                opts.add(App.t(isFav ? R.string.home_remove_favorite : R.string.home_add_favorite));
                if (isCustom) opts.add(App.t(R.string.home_remove));
                new AlertDialog.Builder(this)
                    .setTitle(s.name)
                    .setItems(opts.toArray(new String[0]), (d, which) -> {
                        if (which == 0) {
                            Sites.toggleFavorite(s);
                            toast(App.t(Sites.isFavorite(s.url) ? R.string.home_added_mylist : R.string.home_removed_mylist));
                            build();
                        } else if (isCustom) {
                            Doramas.removeCustomSite(s.url);
                            build();
                        }
                    })
                    .setNegativeButton(R.string.home_close, null)
                    .show();
                return true;
            });
            provRow.addView(card);
        }
        provScroll.addView(provRow);
        col.addView(provScroll);

        // 4.5) Integrated Multi-Platform Dorama Addons Strip (Stremio · Kodi · CloudStream · Nuvio)
        col.addView(heading("🧩 Addons Doramas (Stremio · Kodi · CloudStream · Nuvio)", Doramas.DRAMA_ADDONS.size() + " addons"));
        HorizontalScrollView addonScroll = new HorizontalScrollView(this);
        addonScroll.setHorizontalScrollBarEnabled(false);
        addonScroll.setClipToPadding(false);
        LinearLayout addonRow = new LinearLayout(this);
        addonRow.setPadding(0, dp(2), 0, dp(10));
        for (Doramas.DoramaAddon ad : Doramas.DRAMA_ADDONS) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(8), dp(12), dp(8));
            card.setMinimumHeight(dp(48));
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(roundedCard(0x2238BDF8, 0x5538BDF8, dp(12)));
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-2, -2);
            ap.rightMargin = dp(8);
            card.setLayoutParams(ap);

            TextView an = text(ad.name, 12.5f, TEXT, true);
            an.setSingleLine();
            card.addView(an);

            TextView ads = text(ad.description, 10.5f, ACCENT_LIGHT, false);
            ads.setSingleLine();
            ads.setMaxWidth(dp(220));
            ads.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(ads);

            focusable(card, dp(12));
            card.setOnClickListener(v -> openDramaAddon(ad));
            addonRow.addView(card);
        }
        addonScroll.addView(addonRow);
        col.addView(addonScroll);

        // 5) Active Category Banner + Catalog Grid Container
        Doramas.Category activeCat = currentCategory();
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(dp(14), dp(10), dp(14), dp(10));
        banner.setBackground(roundedCard((activeCat.accent & 0x00FFFFFF) | 0x1E000000,
            (activeCat.accent & 0x00FFFFFF) | 0x55000000, dp(14)));
        TextView bt = text(activeCat.label + "  ·  MyDramaList & Catálogo Live", 14.5f, TEXT, true);
        TextView bd = text(activeCat.desc, 12f, MUTED, false);
        bd.setPadding(0, dp(2), 0, 0);
        banner.addView(bt);
        banner.addView(bd);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.bottomMargin = dp(10);
        col.addView(banner, blp);

        resultsWrap = new LinearLayout(this);
        resultsWrap.setOrientation(LinearLayout.VERTICAL);
        col.addView(resultsWrap, new LinearLayout.LayoutParams(-1, -2));

        loadCatalogOrSearch(0, null, null);

        if (App.tv && firstCard != null && !skipFocus && !firstCard.requestFocus()) {
            col.post(firstCard::requestFocus);
        }
    }

    private Doramas.Category currentCategory() {
        for (Doramas.Category c : Doramas.CATEGORIES) {
            if (c.key.equals(selectedCat)) return c;
        }
        return Doramas.CATEGORIES.get(0);
    }

    private void loadCatalogOrSearch(int skip, Grid existingGrid, List<Catalog.Title> accum) {
        if (resultsWrap == null || isFinishing()) return;
        final int runId = ++gen;
        final String cat = selectedCat;
        final String q = searchQuery == null ? "" : searchQuery.trim();
        final boolean isSearch = q.length() >= 2;

        if (skip == 0) {
            nextPage = null;
            resultsWrap.removeAllViews();

            // Instant 0ms offline cache preview for category browse
            if (!isSearch) {
                List<Catalog.Title> cached = Doramas.cachedCategory(cat, 0);
                if (!cached.isEmpty()) {
                    renderTitleGrid(cached, cat, null, 0);
                }
            }
            if (resultsWrap.getChildCount() == 0) {
                LinearLayout spinCard = Home.inoelMascotCard(
                    this,
                    R.drawable.mascot_inoel_loading,
                    isSearch ? "Buscando en MyDramaList…" : App.t(R.string.home_loading),
                    0xFFF472B6,
                    true,
                    false
                );
                LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(-1, -2);
                sclp.topMargin = dp(8);
                sclp.bottomMargin = dp(8);
                spinCard.setLayoutParams(sclp);
                resultsWrap.addView(spinCard);
            }
        }

        App.io.execute(() -> {
            List<Catalog.Title> fetched = isSearch
                ? Doramas.searchAll(q, cat)
                : Doramas.fetchCategory(cat, skip);
            runOnUiThread(() -> {
                if (runId != gen || isFinishing()) return;
                if (skip == 0) {
                    resultsWrap.removeAllViews();
                    if (fetched == null || fetched.isEmpty()) {
                        LinearLayout emptyCard = Home.inoelMascotCard(
                            this,
                            R.drawable.mascot_inoel_error,
                            isSearch
                                ? "Sin resultados en MyDramaList para \"" + q + "\". Prueba otro nombre o abre un proveedor web arriba."
                                : App.t(R.string.home_catalog_retry),
                            0xFFF472B6,
                            false,
                            false
                        );
                        LinearLayout.LayoutParams eclp = new LinearLayout.LayoutParams(-1, -2);
                        eclp.topMargin = dp(8);
                        eclp.bottomMargin = dp(8);
                        emptyCard.setLayoutParams(eclp);
                        focusable(emptyCard, dp(14));
                        emptyCard.setOnClickListener(v -> loadCatalogOrSearch(0, null, null));
                        resultsWrap.addView(emptyCard);
                        return;
                    }
                    renderTitleGrid(fetched, isSearch ? ("🔍 MyDramaList · " + q) : cat, fetched, skip);
                } else if (existingGrid != null && fetched != null && !fetched.isEmpty()) {
                    int cols = App.tv ? 5 : 3;
                    int cellW = existingGrid.cell;
                    List<Catalog.Title> all = accum != null ? accum : new ArrayList<>();
                    int added = 0;
                    for (Catalog.Title t : fetched) {
                        boolean dup = false;
                        for (Catalog.Title ex : all) {
                            if (ex.id.equals(t.id)) { dup = true; break; }
                        }
                        if (dup) continue;
                        all.add(t);
                        existingGrid.add(posterCard(t, cellW));
                        added++;
                    }
                    if (added > 0) {
                        final int nextSkip = skip + 20;
                        nextPage = () -> {
                            nextPage = null;
                            loadCatalogOrSearch(nextSkip, existingGrid, all);
                        };
                        page.postDelayed(this::nearEnd, 250);
                    }
                }
            });
        });
    }

    private void renderTitleGrid(List<Catalog.Title> items, String label, List<Catalog.Title> liveItems, int skip) {
        resultsWrap.removeAllViews();
        List<Catalog.Title> sorted = Doramas.sortTitles(items, selectedSort);
        int cols = App.tv ? 5 : 3;
        Grid grid = new Grid(resultsWrap, cols);
        List<Catalog.Title> all = new ArrayList<>(sorted);
        for (Catalog.Title t : sorted) {
            t.dorama = true;
            grid.add(posterCard(t, grid.cell));
        }
        if (liveItems != null && searchQuery.trim().length() < 2 && items.size() >= 10) {
            final int nextSkip = skip + 20;
            nextPage = () -> {
                nextPage = null;
                loadCatalogOrSearch(nextSkip, grid, all);
            };
            page.postDelayed(this::nearEnd, 300);
        }
    }

    private void showAddCustomSiteDialog() {
        EditText input = new EditText(this);
        input.setHint(App.t(R.string.doramas_add_site_hint));
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(12), dp(20), dp(4));
        wrap.addView(input);

        new AlertDialog.Builder(this)
            .setTitle(R.string.doramas_add_site_title)
            .setView(wrap)
            .setPositiveButton(R.string.home_add, (d, w) -> {
                String url = input.getText().toString().trim();
                if (Doramas.addCustomSite(url)) {
                    toast("✓ Web agregada a Doramas");
                    build();
                }
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private void openDramaAddon(Doramas.DoramaAddon ad) {
        if (ad == null) return;
        if ("stremio".equals(ad.kind)) {
            toast("⏳ Conectando addon Stremio: " + ad.name);
            App.io.execute(() -> {
                try {
                    StremioAddons.Addon installed = StremioAddons.install(ad.url);
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        toast("✓ Addon Doramas listo: " + installed.name);
                        Intent in = new Intent(this, AddonsActivity.class);
                        in.putExtra("platform", ad.platform);
                        startActivity(in);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        Intent in = new Intent(this, AddonsActivity.class);
                        in.putExtra("platform", ad.platform);
                        startActivity(in);
                    });
                }
            });
            return;
        }
        Intent in = new Intent(this, AddonsActivity.class);
        in.putExtra("platform", ad.platform);
        String q = searchQuery == null ? "" : searchQuery.trim();
        if (!q.isEmpty()) in.putExtra("filter", Doramas.cleanTitleForSearch(q));
        startActivity(in);
    }
}
