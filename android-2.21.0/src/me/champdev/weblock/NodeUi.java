package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Clean, TV D-Pad friendly UI for the "Nodos" tab and node detail/extractor dialogs.
 */
final class NodeUi {

    private static final int BG = 0xFF0B1220;
    private static final int CARD = 0xFF141D2E;
    private static final int BORDER = 0xFF26334D;
    private static final int TEXT = 0xFFF1F5F9;
    private static final int MUTED = 0xFF94A3B8;
    private static final int ACCENT = 0xFF3B82F6;
    private static final int GREEN = 0xFF10B981;
    private static final int AMBER = 0xFFF59E0B;

    private static String activeProviderId = "all";
    private static String activeSection = "home"; // home, movies, tv
    private static String lastQuery = "";

    private NodeUi() { }

    static void buildNodosTab(final Home home, final LinearLayout col) {
        final int buildId = home.built;
        final List<View> resultContainer = new ArrayList<>();

        // 1) Compact header card
        LinearLayout header = new LinearLayout(home);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(home.dp(14), home.dp(12), home.dp(14), home.dp(12));
        header.setBackground(Home.roundedCard(CARD, BORDER, home.dp(14)));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.setMargins(home.dp(16), home.dp(10), home.dp(16), home.dp(8));
        header.setLayoutParams(hlp);

        LinearLayout info = new LinearLayout(home);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView title = home.text("Nodos y Extractores", home.sp(18, 16), TEXT, true);
        info.addView(title);
        TextView sub = home.text(
            NodeProviders.all().size() + " proveedores · " + NodeExtractors.all().size() + " extractores activos",
            home.sp(12, 11), MUTED, false
        );
        info.addView(sub);
        header.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView testBtn = chip(home, "Probar enlace", ACCENT, Color.WHITE, () -> showExtractLinkDialog(home));
        testBtn.setTag("nodos_test_link_btn");
        header.addView(testBtn);
        col.addView(header);

        // 2) Active extractors horizontal strip
        HorizontalScrollView extScroll = new HorizontalScrollView(home);
        extScroll.setHorizontalScrollBarEnabled(false);
        extScroll.setPadding(home.dp(16), home.dp(2), home.dp(16), home.dp(6));
        LinearLayout extRow = new LinearLayout(home);
        extRow.setGravity(Gravity.CENTER_VERTICAL);
        for (NodeExtractor ex : NodeExtractors.all()) {
            TextView badge = home.text(ex.getName(), home.sp(11, 10), 0xFF7DD3FC, true);
            badge.setPadding(home.dp(10), home.dp(5), home.dp(10), home.dp(5));
            badge.setBackground(Home.roundedCard(0xFF0F253E, 0xFF1D4ED8, home.dp(16)));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.rightMargin = home.dp(6);
            badge.setLayoutParams(blp);
            extRow.addView(badge);
        }
        extScroll.addView(extRow);
        col.addView(extScroll);

        // 3) Inline search row inside Nodos tab
        LinearLayout searchRow = new LinearLayout(home);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(home.dp(16), home.dp(4), home.dp(16), home.dp(6));
        searchRow.setLayoutParams(slp);

        final EditText searchInput = new EditText(home);
        searchInput.setTag("nodos_search_input");
        searchInput.setHint("Buscar en Nodos (Anikoto, JKAnime, AnimeFLV…)");
        searchInput.setText(lastQuery);
        searchInput.setSingleLine(true);
        searchInput.setTextColor(TEXT);
        searchInput.setHintTextColor(MUTED);
        searchInput.setTextSize(home.sp(13, 12));
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setMinimumHeight(home.dp(48));
        searchInput.setPadding(home.dp(12), home.dp(8), home.dp(12), home.dp(8));
        searchInput.setBackground(Home.roundedCard(CARD, BORDER, home.dp(10)));
        searchRow.addView(searchInput, new LinearLayout.LayoutParams(0, -2, 1));

        final LinearLayout gridHost = new LinearLayout(home);
        gridHost.setOrientation(LinearLayout.VERTICAL);
        gridHost.setPadding(home.dp(16), home.dp(4), home.dp(16), home.dp(24));

        final Runnable loadContent = () -> {
            gridHost.removeAllViews();
            TextView loading = home.text("Cargando Nodos…", home.sp(13, 12), MUTED, false);
            loading.setPadding(home.dp(4), home.dp(12), home.dp(4), home.dp(12));
            gridHost.addView(loading);
            final String q = lastQuery.trim();
            final String prov = activeProviderId;
            final String sec = activeSection;

            App.io.execute(() -> {
                List<NodeMediaItem> items;
                try {
                    if (q.length() >= 2) {
                        if ("all".equals(prov)) {
                            items = NodeProviders.searchAll(q, 14);
                        } else {
                            NodeProvider p = NodeProviders.byId(prov);
                            items = p != null ? p.search(q) : Collections.emptyList();
                        }
                    } else if ("all".equals(prov)) {
                        if ("movies".equals(sec)) {
                            items = new ArrayList<>();
                            for (NodeProvider p : NodeProviders.all()) {
                                try { items.addAll(p.movies()); } catch (Throwable ignored) { }
                            }
                        } else if ("tv".equals(sec)) {
                            items = new ArrayList<>();
                            for (NodeProvider p : NodeProviders.all()) {
                                try { items.addAll(p.tvShows()); } catch (Throwable ignored) { }
                            }
                        } else {
                            items = NodeProviders.homeAll(12);
                        }
                    } else {
                        NodeProvider p = NodeProviders.byId(prov);
                        if (p == null) items = Collections.emptyList();
                        else if ("movies".equals(sec)) items = p.movies();
                        else if ("tv".equals(sec)) items = p.tvShows();
                        else items = p.home();
                    }
                } catch (Throwable t) {
                    items = Collections.emptyList();
                }

                final List<NodeMediaItem> finalItems = items;
                home.runOnUiThread(() -> {
                    if (home.isFinishing() || home.built != buildId) return;
                    gridHost.removeAllViews();
                    if (finalItems.isEmpty()) {
                        TextView empty = home.text(
                            q.length() >= 2
                                ? "Sin resultados para \"" + q + "\" en los nodos seleccionados."
                                : "No se pudo obtener catálogo ahora. Prueba otro proveedor o usa \"Probar enlace\".",
                            home.sp(13, 12), MUTED, false
                        );
                        empty.setPadding(home.dp(8), home.dp(16), home.dp(8), home.dp(12));
                        gridHost.addView(empty);
                        TextView retry = chip(home, "↻ Reintentar", CARD, TEXT, () -> home.build());
                        gridHost.addView(retry);
                        return;
                    }
                    renderGrid(home, gridHost, finalItems);
                });
            });
        };

        TextView searchBtn = chip(home, "Buscar", ACCENT, Color.WHITE, () -> {
            lastQuery = searchInput.getText().toString().trim();
            loadContent.run();
        });
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-2, -2);
        sblp.leftMargin = home.dp(8);
        searchBtn.setLayoutParams(sblp);
        searchRow.addView(searchBtn);

        searchInput.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                lastQuery = searchInput.getText().toString().trim();
                loadContent.run();
                return true;
            }
            return false;
        });
        col.addView(searchRow);

        // 4) Provider filter chips
        HorizontalScrollView provScroll = new HorizontalScrollView(home);
        provScroll.setHorizontalScrollBarEnabled(false);
        provScroll.setPadding(home.dp(16), home.dp(2), home.dp(16), home.dp(4));
        LinearLayout provRow = new LinearLayout(home);
        provRow.setGravity(Gravity.CENTER_VERTICAL);
        provRow.addView(filterChip(home, "Todos", "all".equals(activeProviderId), () -> {
            activeProviderId = "all";
            home.build();
        }));
        for (NodeProvider p : NodeProviders.all()) {
            final String pid = p.getId();
            provRow.addView(filterChip(home, p.getName(), pid.equals(activeProviderId), () -> {
                activeProviderId = pid;
                home.build();
            }));
        }
        provScroll.addView(provRow);
        col.addView(provScroll);

        // 5) Section filter chips
        HorizontalScrollView secScroll = new HorizontalScrollView(home);
        secScroll.setHorizontalScrollBarEnabled(false);
        secScroll.setPadding(home.dp(16), home.dp(2), home.dp(16), home.dp(8));
        LinearLayout secRow = new LinearLayout(home);
        secRow.setGravity(Gravity.CENTER_VERTICAL);
        secRow.addView(filterChip(home, "Populares", "home".equals(activeSection), () -> {
            activeSection = "home";
            lastQuery = "";
            home.build();
        }));
        secRow.addView(filterChip(home, "Películas", "movies".equals(activeSection), () -> {
            activeSection = "movies";
            lastQuery = "";
            home.build();
        }));
        secRow.addView(filterChip(home, "Series / Anime", "tv".equals(activeSection), () -> {
            activeSection = "tv";
            lastQuery = "";
            home.build();
        }));
        secScroll.addView(secRow);
        col.addView(secScroll);

        col.addView(gridHost);
        resultContainer.add(gridHost);
        loadContent.run();
    }

    private static void renderGrid(Home home, LinearLayout host, List<NodeMediaItem> items) {
        int cols = App.tv ? 5 : 2;
        LinearLayout row = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(home);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.bottomMargin = home.dp(10);
                host.addView(row, rlp);
            }
            View card = nodeCard(home, items.get(i));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
            clp.rightMargin = (i % cols == cols - 1) ? 0 : home.dp(8);
            row.addView(card, clp);
            if (home.firstCard == null) home.firstCard = card;
        }
        int rem = items.size() % cols;
        if (rem != 0 && row != null) {
            for (int k = rem; k < cols; k++) {
                View spacer = new View(home);
                row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
            }
        }
    }

    private static View nodeCard(Home home, NodeMediaItem item) {
        LinearLayout card = new LinearLayout(home);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Home.roundedCard(CARD, BORDER, home.dp(12)));
        card.setPadding(home.dp(8), home.dp(8), home.dp(8), home.dp(10));
        card.setMinimumHeight(home.dp(48));
        home.focusable(card, home.dp(12));

        ImageView img = new ImageView(home);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackground(Home.rounded(0xFF1E293B, home.dp(8)));
        img.setClipToOutline(true);
        img.setContentDescription(item.title);
        card.addView(img, new LinearLayout.LayoutParams(-1, home.dp(App.tv ? 150 : 145)));
        if (!item.poster.isEmpty()) {
            final String posterUrl = item.poster;
            img.setTag(posterUrl);
            App.io.execute(() -> {
                final android.graphics.Bitmap bmp = Home.fetch(posterUrl, 320);
                if (bmp != null) {
                    App.main.post(() -> {
                        if (posterUrl.equals(img.getTag())) img.setImageBitmap(bmp);
                    });
                }
            });
        }

        TextView badge = home.text(item.providerName.toUpperCase(Locale.ROOT), home.sp(9.5f, 9f), Color.WHITE, true);
        badge.setPadding(home.dp(6), home.dp(2), home.dp(6), home.dp(2));
        badge.setBackground(Home.rounded(ACCENT, home.dp(5)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.topMargin = home.dp(6);
        card.addView(badge, blp);

        TextView name = home.text(item.title, home.sp(12.5f, 12f), TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, home.dp(4), 0, 0);
        card.addView(name);

        card.setOnClickListener(v -> openNodeDetail(home, item));
        return card;
    }

    static void showExtractLinkDialog(final Activity act) {
        if (act == null || act.isFinishing()) return;
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(act, 16);
        root.setPadding(pad, pad, pad, pad);

        TextView head = makeText(act, "Probar extractor directo", 16, TEXT, true);
        root.addView(head);
        TextView hint = makeText(act, "Pega un enlace de JKPlayer, Streamtape, Filemoon, StreamWish, Voe, OK.ru, DoodStream o .m3u8", 12, MUTED, false);
        hint.setPadding(0, dp(act, 4), 0, dp(act, 10));
        root.addView(hint);

        final EditText input = new EditText(act);
        input.setHint("https://jkanime.net/jkplayer/...");
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setSingleLine(true);
        input.setMinimumHeight(dp(act, 48));
        input.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        input.setBackground(rounded(CARD, BORDER, dp(act, 10)));
        root.addView(input);

        new AlertDialog.Builder(act)
            .setView(root)
            .setPositiveButton("Extraer y reproducir", (d, w) -> {
                String url = input.getText().toString().trim();
                if (url.isEmpty()) return;
                Toast.makeText(act, "Extrayendo video…", Toast.LENGTH_SHORT).show();
                NodeExtractors.extractAsync(url, null, video -> {
                    if (act.isFinishing()) return;
                    if (video == null || video.source.isEmpty()) {
                        Toast.makeText(act, "No se encontró un flujo de video compatible.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    playNodeVideo(act, video, "Nodo · " + video.extractorName);
                });
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    static void openNodeDetail(final Activity act, final NodeMediaItem item) {
        if (act == null || act.isFinishing() || item == null) return;
        final LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(act, 16);
        root.setPadding(pad, pad, pad, pad);

        TextView head = makeText(act, item.title, 17, TEXT, true);
        root.addView(head);
        TextView prov = makeText(act, item.providerName, 12, ACCENT, true);
        prov.setPadding(0, dp(act, 2), 0, dp(act, 10));
        root.addView(prov);

        final TextView status = makeText(act, "Cargando detalles y episodios…", 13, MUTED, false);
        root.addView(status);

        final ScrollView sc = new ScrollView(act);
        sc.addView(root);
        final AlertDialog dlg = new AlertDialog.Builder(act)
            .setView(sc)
            .setNegativeButton("Cerrar", null)
            .create();
        dlg.show();

        App.io.execute(() -> {
            final NodeProvider provider = NodeProviders.byId(item.providerId);
            final NodeDetail detail = provider != null ? provider.details(item.url) : null;
            act.runOnUiThread(() -> {
                if (act.isFinishing() || !dlg.isShowing()) return;
                if (detail == null || provider == null) {
                    status.setText("No se pudo cargar la ficha. Puedes abrirla en el navegador integrado.");
                    TextView webBtn = makeBtn(act, "Abrir en navegador", ACCENT);
                    webBtn.setOnClickListener(v -> {
                        dlg.dismiss();
                        act.startActivity(new Intent(act, WebActivity.class).putExtra("url", item.url));
                    });
                    root.addView(webBtn);
                    return;
                }
                root.removeView(status);

                if (!detail.overview.isEmpty()) {
                    final String original = detail.overview;
                    final TextView ov = makeText(act, original, 13, 0xFFCBD5E1, false);
                    root.addView(ov);
                    final boolean[] showingTranslated = {false};
                    final String[] cachedTranslated = {null};
                    final TextView trBtn = makeBtn(act, "Traducir", 0xFF1E293B);
                    trBtn.setOnClickListener(v -> {
                        if (showingTranslated[0]) {
                            ov.setText(original);
                            trBtn.setText("Traducir");
                            showingTranslated[0] = false;
                            return;
                        }
                        if (cachedTranslated[0] != null) {
                            ov.setText(cachedTranslated[0]);
                            trBtn.setText("Original");
                            showingTranslated[0] = true;
                            return;
                        }
                        trBtn.setText("Traduciendo…");
                        App.io.execute(() -> {
                            String res;
                            try {
                                String target = App.currentLanguageInfo().translateCode;
                                res = TextTranslator.translate(original, "auto", target);
                            } catch (Throwable t) {
                                res = null;
                            }
                            final String out = res;
                            act.runOnUiThread(() -> {
                                if (out != null && !out.trim().isEmpty()) {
                                    cachedTranslated[0] = out;
                                    ov.setText(out);
                                    trBtn.setText("Original");
                                    showingTranslated[0] = true;
                                } else {
                                    trBtn.setText("Traducir");
                                    Toast.makeText(act, "No se pudo traducir ahora.", Toast.LENGTH_SHORT).show();
                                }
                            });
                        });
                    });
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
                    tlp.topMargin = dp(act, 6);
                    tlp.bottomMargin = dp(act, 10);
                    root.addView(trBtn, tlp);
                }

                TextView epTitle = makeText(act, "Episodios", 14, TEXT, true);
                epTitle.setPadding(0, dp(act, 6), 0, dp(act, 6));
                root.addView(epTitle);

                List<NodeEpisode> eps = detail.seasons.isEmpty() ? Collections.emptyList() : detail.seasons.get(0).episodes;
                if (eps.isEmpty()) {
                    root.addView(makeText(act, "Sin episodios listados.", 12, MUTED, false));
                } else {
                    for (NodeEpisode ep : eps) {
                        TextView row = makeText(act, ep.title, 13, TEXT, true);
                        row.setMinimumHeight(dp(act, 48));
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding(dp(act, 12), dp(act, 8), dp(act, 12), dp(act, 8));
                        row.setBackground(rounded(CARD, BORDER, dp(act, 10)));
                        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2);
                        elp.bottomMargin = dp(act, 6);
                        row.setLayoutParams(elp);
                        row.setOnClickListener(v -> pickServerAndPlay(act, provider, detail.title + " · " + ep.title, ep.url));
                        root.addView(row);
                    }
                }
            });
        });
    }

    private static void pickServerAndPlay(final Activity act, final NodeProvider provider, final String playTitle, final String episodeUrl) {
        Toast.makeText(act, "Buscando servidores…", Toast.LENGTH_SHORT).show();
        App.io.execute(() -> {
            final List<NodeServer> servers = provider.servers(episodeUrl);
            act.runOnUiThread(() -> {
                if (act.isFinishing()) return;
                if (servers.isEmpty()) {
                    Toast.makeText(act, "No se encontraron servidores. Abriendo página…", Toast.LENGTH_SHORT).show();
                    act.startActivity(new Intent(act, WebActivity.class).putExtra("url", episodeUrl));
                    return;
                }
                String[] labels = new String[servers.size()];
                for (int i = 0; i < servers.size(); i++) {
                    NodeServer s = servers.get(i);
                    labels[i] = s.name + (s.lang.isEmpty() ? "" : " · " + s.lang);
                }
                new AlertDialog.Builder(act)
                    .setTitle("Elige servidor")
                    .setItems(labels, (d, idx) -> {
                        final NodeServer chosen = servers.get(idx);
                        Toast.makeText(act, "Extrayendo con " + chosen.name + "…", Toast.LENGTH_SHORT).show();
                        App.io.execute(() -> {
                            final NodeVideo video = provider.extractVideo(chosen);
                            act.runOnUiThread(() -> {
                                if (act.isFinishing()) return;
                                if (video == null || video.source.isEmpty()) {
                                    Toast.makeText(act, "El extractor no devolvió video. Abriendo en navegador…", Toast.LENGTH_SHORT).show();
                                    act.startActivity(new Intent(act, WebActivity.class).putExtra("url", chosen.src));
                                    return;
                                }
                                playNodeVideo(act, video, playTitle);
                            });
                        });
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
            });
        });
    }

    private static void playNodeVideo(Activity act, NodeVideo video, String title) {
        boolean isDash = video.source.toLowerCase(Locale.ROOT).contains(".mpd");
        Intent intent = PlayerActivity.open(
            act,
            video.source,
            isDash,
            video.headers,
            Collections.emptyList(),
            title
        );
        act.startActivity(intent);
    }

    private static View filterChip(Home home, String label, boolean active, Runnable onClick) {
        TextView t = chip(home, label, active ? ACCENT : CARD, active ? Color.WHITE : MUTED, onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = home.dp(6);
        t.setLayoutParams(lp);
        return t;
    }

    private static TextView chip(Home home, String label, int bg, int fg, Runnable onClick) {
        TextView t = home.text(label, home.sp(12, 11.5f), fg, true);
        t.setMinimumHeight(home.dp(48));
        t.setGravity(Gravity.CENTER);
        t.setPadding(home.dp(14), home.dp(6), home.dp(14), home.dp(6));
        t.setBackground(Home.roundedCard(bg, bg == CARD ? BORDER : bg, home.dp(18)));
        home.focusable(t, home.dp(18));
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    private static TextView makeText(Activity act, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(t.getTypeface(), Typeface.BOLD);
        return t;
    }

    private static TextView makeBtn(Activity act, String label, int bg) {
        TextView t = makeText(act, label, 12.5f, TEXT, true);
        t.setMinimumHeight(dp(act, 48));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 8));
        t.setBackground(rounded(bg, BORDER, dp(act, 16)));
        return t;
    }

    private static GradientDrawable rounded(int fill, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        g.setStroke(2, stroke);
        return g;
    }

    private static int dp(Activity act, float v) {
        return Math.round(v * act.getResources().getDisplayMetrics().density);
    }
}
