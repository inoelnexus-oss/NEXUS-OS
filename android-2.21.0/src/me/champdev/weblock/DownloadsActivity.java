package me.champdev.weblock;

import android.app.AlertDialog;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pantalla de Descargas ultra limpia, directa y fácil de entender:
 * - Secciones claras por estado: Descargando ahora, Terminadas, En pausa / error, Subtítulos guardados.
 * - Botones grandes con icono + palabra clara (apto para móvil táctil y mando Android TV).
 * - Reproducción parcial con audio sincronizado y acceso al Botón Flotante.
 */
public class DownloadsActivity extends Home {
    @Override boolean tabs() { return false; }

    private int shown = -1;

    private static final class Row {
        TextView done, pct, total, speed, stateLabel;
        ProgressBar bar;
    }

    private final Map<String, Row> rows = new HashMap<>();
    private final Map<String, Boolean> sectionExpanded = new HashMap<>();
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            tick();
            col.postDelayed(this, 1000);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        col.removeCallbacks(refresh);
        col.postDelayed(refresh, 1000);
    }

    @Override protected void onPause() {
        col.removeCallbacks(refresh);
        super.onPause();
    }

    @Override void build() {
        col.removeAllViews();
        firstCard = null;
        rows.clear();
        List<Downloads.Item> list = Downloads.list();
        List<Subs.SavedSub> savedSubs = Subs.listSavedSubtitles();
        shown = Downloads.version;

        int runningCount = 0;
        ArrayList<Downloads.Item> activeList = new ArrayList<>();
        ArrayList<Downloads.Item> doneList = new ArrayList<>();
        ArrayList<Downloads.Item> pausedOrFailedList = new ArrayList<>();
        for (Downloads.Item item : list) {
            if ("running".equals(item.status)) {
                runningCount++;
                activeList.add(item);
            } else if ("done".equals(item.status)) {
                doneList.add(item);
            } else {
                pausedOrFailedList.add(item);
            }
        }
        activeList = new ArrayList<>(Downloads.sortNewestFirst(activeList));
        doneList = new ArrayList<>(Downloads.sortNewestFirst(doneList));
        pausedOrFailedList = new ArrayList<>(Downloads.sortNewestFirst(pausedOrFailedList));

        // Encabezado claro y directo
        TextView title = text("Descargas", sp(26, 22), TEXT, true);
        col.addView(title);
        String summary = list.isEmpty() && savedSubs.isEmpty()
            ? "Aquí verás tus videos, música y subtítulos guardados sin internet."
            : runningCount + " descargando · " + doneList.size() + " listas · " + pausedOrFailedList.size() + " en pausa · " + savedSubs.size() + " subtítulos";
        TextView subTitle = text(summary, sp(12.5f, 11.5f), MUTED, false);
        subTitle.setPadding(0, dp(2), 0, dp(10));
        col.addView(subTitle);

        // Barra de acciones rápidas con texto claro
        boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(this);
        int maxThreads = Downloads.maxParallelDownloads();
        boolean floatOn = FloatingDownloadService.isRunning();

        LinearLayout iconBar = new LinearLayout(this);
        iconBar.setOrientation(LinearLayout.HORIZONTAL);
        iconBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams iblp = new LinearLayout.LayoutParams(-1, -2);
        iblp.bottomMargin = dp(12);
        iconBar.setLayoutParams(iblp);

        View linkAction = compactIconAction(R.drawable.ic_add_link, "Pegar link", 0xFF38BDF8, 0xFF061326,
            this::showLinkPlayDownloadDialog, "dl_action_link");
        View floatAction = compactIconAction(R.drawable.ic_download, floatOn ? "Flotante ON" : "Flotante",
            floatOn ? 0xFF10B981 : CARD_HI, floatOn ? 0xFF062019 : ACCENT_LIGHT, () -> {
                FloatingDownloadService.toggle(this);
                col.postDelayed(this::rebuild, 250);
            }, "dl_action_floating");
        View wifiAction = compactIconAction(R.drawable.ic_nearby, "Enviar Wi-Fi", CARD_HI, TEXT,
            () -> startActivity(new android.content.Intent(this, NearbyShareActivity.class)), "dl_action_wifi");
        String threadLabel = maxThreads + " hilos" + (vipUnlocked ? " VIP" : "");
        View threadAction = compactIconAction(R.drawable.ic_flash_on, threadLabel, CARD_HI, vipUnlocked ? GREEN : AMBER, () -> {
            if (!NexusVipEntitlements.isVipUnlocked(this)) {
                NexusVipEntitlements.showVipUpgradeDialog(
                    this,
                    "Gratis: 2 descargas a la vez (máx 50 MB/s).\nNexus VIP: hasta 12 a la vez sin límite de velocidad."
                );
                return;
            }
            int[] choices = {3, 4, 6, 8, 10, 12};
            String[] opts = new String[choices.length];
            for (int i = 0; i < choices.length; i++) {
                int cVal = choices[i];
                opts[i] = cVal + " descargas a la vez" + (maxThreads == cVal ? " ✓" : "");
            }
            new AlertDialog.Builder(this)
                .setTitle("Velocidad de descargas (VIP)")
                .setItems(opts, (d, idx) -> {
                    int chosen = choices[idx];
                    NexusVipEntitlements.setVipDownloadThreads(this, chosen);
                    Downloads.pump();
                    toast("✓ Ahora usas " + chosen + " descargas a la vez");
                    rebuild();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        }, "dl_action_threads");

        LinearLayout.LayoutParams aLp1 = new LinearLayout.LayoutParams(0, -2, 1f);
        aLp1.rightMargin = dp(6);
        iconBar.addView(linkAction, aLp1);
        LinearLayout.LayoutParams aLp2 = new LinearLayout.LayoutParams(0, -2, 1f);
        aLp2.rightMargin = dp(6);
        iconBar.addView(floatAction, aLp2);
        LinearLayout.LayoutParams aLp3 = new LinearLayout.LayoutParams(0, -2, 1f);
        aLp3.rightMargin = dp(6);
        iconBar.addView(wifiAction, aLp3);
        iconBar.addView(threadAction, new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(iconBar);
        AnimUtil.staggerIn(iconBar, 0);

        if (list.isEmpty() && savedSubs.isEmpty()) {
            LinearLayout guide = new LinearLayout(this);
            guide.setOrientation(LinearLayout.VERTICAL);
            guide.setPadding(dp(16), dp(16), dp(16), dp(16));
            guide.setBackground(roundedCard(CARD, BORDER, dp(16)));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, -2);
            glp.bottomMargin = dp(10);
            guide.addView(text("¿Cómo descargar en 3 pasos fáciles?", sp(15, 14), TEXT, true));
            TextView s1 = text("1. Toca «Pegar link» arriba o abre cualquier video en la app.", sp(13, 12), MUTED, false);
            s1.setPadding(0, dp(8), 0, dp(3));
            guide.addView(s1);
            TextView s2 = text("2. Elige «Descargar» (o activa el botón «Flotante» para detectar videos).", sp(13, 12), MUTED, false);
            s2.setPadding(0, 0, 0, dp(3));
            guide.addView(s2);
            guide.addView(text("3. Cuando termine, aparecerá aquí en «Terminadas» para ver sin internet.", sp(13, 12), MUTED, false));
            col.addView(guide, glp);
        }

        int animIdx = 1;
        animIdx = renderDownloadSection("running", "Descargando ahora", GREEN, activeList, animIdx);
        animIdx = renderDownloadSection("done", "Terminadas (listas sin internet)", 0xFF38BDF8, doneList, animIdx);
        animIdx = renderDownloadSection("paused", "En pausa o con error", AMBER, pausedOrFailedList, animIdx);
        renderSubtitlesSection(savedSubs, animIdx);

        View first = firstCard;
        if (App.tv && first != null && !skipFocus && !first.requestFocus()) col.post(first::requestFocus);
    }

    private int renderDownloadSection(String key, String label, int accent, List<Downloads.Item> items, int animIdx) {
        if (items.isEmpty()) return animIdx;
        if (!sectionExpanded.containsKey(key)) sectionExpanded.put(key, true);
        boolean isOpen = Boolean.TRUE.equals(sectionExpanded.get(key));

        col.addView(sectionHeader(key, label, items.size(), accent, isOpen, () -> {
            sectionExpanded.put(key, !isOpen);
            rebuild();
        }));
        AnimUtil.staggerIn(col.getChildAt(col.getChildCount() - 1), animIdx++);

        if (isOpen) {
            for (Downloads.Item it : items) {
                View c = card(it);
                col.addView(c);
                AnimUtil.staggerIn(c, animIdx++);
            }
        }
        return animIdx;
    }

    private void renderSubtitlesSection(List<Subs.SavedSub> subs, int animIdx) {
        if (subs.isEmpty()) return;
        String key = "subs";
        if (!sectionExpanded.containsKey(key)) sectionExpanded.put(key, true);
        boolean isOpen = Boolean.TRUE.equals(sectionExpanded.get(key));

        col.addView(sectionHeader(key, "Subtítulos guardados (offline)", subs.size(), 0xFFA78BFA, isOpen, () -> {
            sectionExpanded.put(key, !isOpen);
            rebuild();
        }));
        AnimUtil.staggerIn(col.getChildAt(col.getChildCount() - 1), animIdx++);

        if (!isOpen) return;
        for (Subs.SavedSub sub : subs) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackground(roundedCard(CARD, BORDER, dp(14)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(6);
            card.setLayoutParams(lp);

            LinearLayout top = new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            ImageView ic = new ImageView(this);
            ic.setImageResource(R.drawable.ic_p_subs);
            ic.setColorFilter(0xFFA78BFA);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(24), dp(24));
            ilp.rightMargin = dp(10);
            top.addView(ic, ilp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView name = text(sub.title, sp(14, 13), TEXT, true);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(name);
            String meta = Subs.language(sub.lang) + " · ." + sub.ext.toUpperCase(Locale.ROOT)
                + " · " + Formatter.formatFileSize(this, sub.sizeBytes) + " · " + sub.source;
            info.addView(text(meta, sp(11.5f, 10.5f), MUTED, false));
            top.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

            View del = labeledPillButton(R.drawable.ic_delete, "Borrar", 0x26EF4444, 0xFFFCA5A5, () -> {
                Subs.deleteSavedSubtitle(sub);
                toast("Subtítulo eliminado");
                rebuild();
            }, "sub_del_" + sub.id);
            top.addView(del);
            card.addView(top);
            col.addView(card);
            AnimUtil.staggerIn(card, animIdx++);
        }
    }

    private View sectionHeader(String key, String label, int count, int accent, boolean isOpen, Runnable onToggle) {
        LinearLayout secHeader = new LinearLayout(this);
        secHeader.setGravity(Gravity.CENTER_VERTICAL);
        secHeader.setPadding(dp(12), dp(10), dp(12), dp(10));
        secHeader.setMinimumHeight(dp(48));
        secHeader.setBackground(roundedCard(CARD_HI, isOpen ? ((accent & 0x00FFFFFF) | 0x66000000) : BORDER, dp(12)));
        LinearLayout.LayoutParams shlp = new LinearLayout.LayoutParams(-1, -2);
        shlp.topMargin = dp(8);
        shlp.bottomMargin = dp(6);
        secHeader.setLayoutParams(shlp);
        secHeader.setTag("dl_section_" + key);
        secHeader.setContentDescription(label + " (" + count + ")");
        focusable(secHeader, dp(12));

        TextView arrow = text(isOpen ? "⌄" : "›", sp(18, 16), accent, true);
        arrow.setPadding(0, 0, dp(10), 0);
        secHeader.addView(arrow);

        TextView secTitle = text(label, sp(14.5f, 13.5f), TEXT, true);
        secHeader.addView(secTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView countBadge = text(String.valueOf(count), sp(12, 11), accent, true);
        countBadge.setPadding(dp(10), dp(3), dp(10), dp(3));
        countBadge.setBackground(rounded((accent & 0x00FFFFFF) | 0x26000000, dp(10)));
        secHeader.addView(countBadge);
        secHeader.setOnClickListener(v -> onToggle.run());
        return secHeader;
    }

    /** Tarjeta clara: nombre, estado en español simple, barra de progreso y botones con texto visible. */
    View card(Downloads.Item it) {
        boolean done = "done".equals(it.status);
        boolean running = "running".equals(it.status);
        boolean failed = "failed".equals(it.status);
        int tone = done ? GREEN : running ? 0xFF38BDF8 : failed ? 0xFFEF4444 : AMBER;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(7);
        card.setLayoutParams(lp);
        card.setBackground(roundedCard(CARD, running ? 0x5538BDF8 : BORDER, dp(14)));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView disc = new ImageView(this);
        disc.setImageResource(done ? R.drawable.ic_p_check : running ? R.drawable.ic_download : failed ? R.drawable.ic_p_close : R.drawable.ic_pb_pause);
        disc.setColorFilter(tone);
        disc.setPadding(dp(8), dp(8), dp(8), dp(8));
        disc.setBackground(rounded((tone & 0xFFFFFF) | 0x26000000, dp(18)));
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(36), dp(36));
        dl.rightMargin = dp(10);
        top.addView(disc, dl);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        Row row = new Row();

        TextView name = text(it.name, sp(14.5f, 13.5f), TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(name);

        LinearLayout meta = new LinearLayout(this);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, dp(3), 0, 0);
        row.stateLabel = text("", sp(11, 10), tone, true);
        meta.addView(row.stateLabel);
        row.speed = text("", sp(11, 10), ACCENT_LIGHT, true);
        row.speed.setPadding(dp(8), 0, 0, 0);
        meta.addView(row.speed);
        mid.addView(meta);
        top.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(top);

        LinearLayout stats = new LinearLayout(this);
        stats.setGravity(Gravity.CENTER_VERTICAL);
        stats.setPadding(0, dp(7), 0, dp(8));
        if (failed) {
            String progTxt = it.doneBytes() > 0 ? it.percent() + "% guardado · " : "";
            TextView why = text(progTxt + "Error: " + (it.error == null || it.error.isEmpty() ? "no se pudo completar" : it.error),
                sp(11.5f, 10.5f), 0xFFFCA5A5, false);
            why.setMaxLines(2);
            stats.addView(why, new LinearLayout.LayoutParams(0, -2, 1f));
        } else {
            row.done = text("", sp(11.5f, 10.5f), MUTED, false);
            stats.addView(row.done);
            row.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            row.bar.setMax(1000);
            row.bar.setProgressTintList(android.content.res.ColorStateList.valueOf(tone));
            row.bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x26FFFFFF));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, dp(5), 1);
            bl.setMargins(dp(8), 0, dp(8), 0);
            stats.addView(row.bar, bl);
            row.pct = text("", sp(11.5f, 10.5f), TEXT, true);
            stats.addView(row.pct);
            row.total = text("", sp(11.5f, 10.5f), MUTED, false);
            row.total.setPadding(dp(8), 0, 0, 0);
            stats.addView(row.total);
        }
        card.addView(stats);

        rows.put(it.id, row);
        fill(row, it);

        // Fila de botones grandes y fáciles de entender
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        View primaryBtn;
        if (done) {
            primaryBtn = labeledPillButton(R.drawable.ic_pb_play, "Ver ahora", 0xFF10B981, 0xFF041A13,
                () -> play(it), "d" + it.id + "m");
        } else if (running) {
            primaryBtn = labeledPillButton(R.drawable.ic_pb_pause, "Pausar", 0x26FBBF24, AMBER,
                () -> { Downloads.pause(it); tick(); }, "d" + it.id + "m");
        } else {
            primaryBtn = labeledPillButton(R.drawable.ic_download, "Reanudar", 0xFF2563EB, 0xFFFFFFFF,
                () -> { Downloads.resume(it); tick(); }, "d" + it.id + "m");
        }
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        pLp.rightMargin = dp(6);
        actions.addView(primaryBtn, pLp);

        if (it.active() && "torrent".equals(it.kind)) {
            View watchBtn = labeledPillButton(R.drawable.ic_pb_play, "Ver ya", 0x2610B981, GREEN,
                () -> AddonPlayHelper.streamAndDownloadTorrent(this, it.name, it.url, it.infoHash, it.episodeHint), "d" + it.id + "w");
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            wLp.rightMargin = dp(6);
            actions.addView(watchBtn, wLp);
        } else if (!done && Downloads.hasPlayableData(it)) {
            View partialBtn = labeledPillButton(R.drawable.ic_pb_play, "Ver parcial", 0x2610B981, GREEN,
                () -> playPartial(it), "d" + it.id + "p");
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            wLp.rightMargin = dp(6);
            actions.addView(partialBtn, wLp);
        }

        if (done) {
            View galBtn = labeledPillButton(R.drawable.ic_movie, "Galería", CARD_HI, TEXT, () -> App.io.execute(() -> {
                boolean ok = Downloads.exportToGallery(it);
                runOnUiThread(() -> {
                    toast(App.t(ok ? R.string.dl_saved_gallery : R.string.dl_gallery_err));
                    if (ok) rebuild();
                });
            }), "d" + it.id + "g");
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            gLp.rightMargin = dp(6);
            actions.addView(galBtn, gLp);
        }

        View delBtn = labeledPillButton(R.drawable.ic_delete, "Borrar", 0x26EF4444, 0xFFFCA5A5,
            () -> confirmDelete(it), "d" + it.id + "x");
        actions.addView(delBtn, new LinearLayout.LayoutParams(-2, dp(44)));

        card.addView(actions);
        if (firstCard == null) firstCard = primaryBtn;
        return card;
    }

    void fill(Row row, Downloads.Item it) {
        boolean running = "running".equals(it.status);
        boolean done = "done".equals(it.status);
        boolean failed = "failed".equals(it.status);
        String extTag = (it.ext == null || it.ext.isEmpty()) ? it.kind.toUpperCase(Locale.ROOT) : it.ext.toUpperCase(Locale.ROOT);
        if (row.stateLabel != null) {
            String st = done ? "Lista para ver" : running ? "Descargando" : failed ? "Con error" : "En pausa";
            row.stateLabel.setText(st + " · " + extTag);
        }
        row.speed.setVisibility(running ? View.VISIBLE : View.GONE);
        if (running) row.speed.setText(Formatter.formatFileSize(this, it.speed) + "/s");
        if (row.done == null) return;
        long got = done && it.total > 0 ? it.total : it.doneBytes();
        row.done.setText(Formatter.formatFileSize(this, got));
        AnimUtil.animateProgressSmooth(row.bar, done ? 1000 : it.percent() * 10);
        row.pct.setText(done ? "100%" : it.percent() + "%");
        row.total.setText(it.total > 0 ? "/ " + Formatter.formatFileSize(this, it.total) : "");
    }

    private View compactIconAction(int iconRes, String label, int bgColor, int fgColor, Runnable click, String tag) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setMinimumHeight(dp(56));
        tile.setPadding(dp(4), dp(8), dp(4), dp(8));
        tile.setBackground(bgColor == CARD_HI ? roundedCard(CARD_HI, BORDER, dp(12)) : rounded(bgColor, dp(12)));
        tile.setTag(tag);
        tile.setContentDescription(label);
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(fgColor);
        tile.addView(iv, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView tv = text(label, sp(11, 10), fgColor, true);
        tv.setSingleLine();
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(0, dp(3), 0, 0);
        tile.addView(tv);
        focusable(tile, dp(12));
        tile.setOnClickListener(v -> click.run());
        return tile;
    }

    private View labeledPillButton(int iconRes, String label, int bgColor, int fgColor, Runnable click, String tag) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        b.setMinimumHeight(dp(48));
        b.setPadding(dp(10), dp(6), dp(12), dp(6));
        b.setBackground(rounded(bgColor, dp(12)));
        b.setTag(tag);
        b.setContentDescription(label);
        ImageView ic = new ImageView(this);
        ic.setImageResource(iconRes);
        ic.setColorFilter(fgColor);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(17), dp(17));
        ilp.rightMargin = dp(5);
        b.addView(ic, ilp);
        TextView tv = text(label, sp(12, 11), fgColor, true);
        tv.setSingleLine();
        tv.setEllipsize(TextUtils.TruncateAt.END);
        b.addView(tv);
        focusable(b, dp(12));
        b.setOnClickListener(v -> { click.run(); tick(); });
        return b;
    }

    void tick() {
        if (Downloads.version != shown) { rebuild(); return; }
        for (Downloads.Item it : Downloads.list()) {
            Row row = rows.get(it.id);
            if (row != null) fill(row, it);
        }
    }

    void confirmDelete(Downloads.Item it) {
        Subs.ask(this, it.name, new int[]{R.drawable.ic_delete}, new String[]{App.t(R.string.dl_delete_confirm)},
            R.drawable.ic_delete, "Borrar", () -> { Downloads.remove(it, true); tick(); });
    }

    void playPartial(Downloads.Item it) {
        toast("Preparando parte descargada con audio…");
        App.io.execute(() -> {
            String uri = Downloads.preparePartialPlayable(it);
            runOnUiThread(() -> {
                if (uri == null || uri.isEmpty()) {
                    toast(App.t(R.string.dl_partial_empty));
                    return;
                }
                toast(App.t(R.string.dl_playing_partial, it.percent()));
                PlayerChooser.showOrLaunch(this, uri, it.name, 0L,
                    () -> NexusPlayerActivity.openLocalFile(this, uri, it.name, Downloads.mimeOf(it.ext), it.out));
            });
        });
    }

    void play(Downloads.Item it) {
        String target = (it.out != null && !it.out.isEmpty()) ? it.out : Downloads.pathOf(it);
        if (target == null || target.isEmpty()) {
            toast(App.t(R.string.dl_file_missing));
            return;
        }
        String uri;
        if (target.startsWith("content://")) {
            uri = target;
        } else {
            File f = new File(target);
            if (!f.exists() || f.length() == 0) {
                toast(App.t(R.string.dl_file_missing));
                return;
            }
            uri = android.net.Uri.fromFile(f).toString();
        }
        final String finalUri = uri;
        PlayerChooser.showOrLaunch(this, finalUri, it.name, 0L,
            () -> NexusPlayerActivity.openLocalFile(this, finalUri, it.name, Downloads.mimeOf(it.ext), target));
    }

    void showLinkPlayDownloadDialog() {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("https://... o magnet:?xt=...");
        input.setSingleLine(true);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(roundedCard(CARD_HI, BORDER, dp(10)));
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                android.content.ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0 && cd.getItemAt(0).getText() != null) {
                    String clip = cd.getItemAt(0).getText().toString().trim();
                    if (clip.contains("http://") || clip.contains("https://") || clip.startsWith("magnet:")) {
                        input.setText(NexusLinkDownloader.extractFirstUrl(clip));
                    }
                }
            }
        } catch (Throwable ignored) { }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(4));
        TextView hint = text("Pega cualquier enlace de video, música o torrent (MP4, M3U8, MPD, YouTube, TikTok, Vimeo, Magnet).", 12f, MUTED, false);
        hint.setPadding(0, 0, 0, dp(8));
        box.addView(hint);
        box.addView(input, new LinearLayout.LayoutParams(-1, -2));

        new AlertDialog.Builder(this)
            .setTitle("🔗 Pegar enlace para ver o bajar")
            .setView(box)
            .setPositiveButton("Buscar video", (d, w) -> {
                String raw = input.getText().toString().trim();
                if (raw.isEmpty()) {
                    toast("Pega un enlace primero");
                    return;
                }
                toast("⏳ Buscando video en el enlace…");
                App.io.execute(() -> {
                    NexusLinkDownloader.ResolvedLink res = NexusLinkDownloader.analyzeUrl(raw);
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        if (res.streams.isEmpty()) {
                            toast(res.error.isEmpty() ? "No se encontró video ni audio en este enlace" : res.error);
                            return;
                        }
                        showResolvedLinkActions(res);
                    });
                });
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private void showResolvedLinkActions(NexusLinkDownloader.ResolvedLink res) {
        String[] labels = new String[res.streams.size()];
        for (int i = 0; i < res.streams.size(); i++) {
            labels[i] = res.streams.get(i).label;
        }
        String dlgTitle = res.title.isEmpty() ? "Video encontrado" : res.title;
        new AlertDialog.Builder(this)
            .setTitle(dlgTitle)
            .setItems(labels, (d, idx) -> {
                NexusLinkDownloader.DownloadOption opt = res.streams.get(idx);
                new AlertDialog.Builder(this)
                    .setTitle(opt.label)
                    .setItems(new String[]{"▶ Ver ahora", "⬇ Descargar"}, (d2, actIdx) -> {
                        String safeName = dlgTitle.replaceAll("[\\\\/:*?\"<>|]+", " ").trim();
                        if (safeName.isEmpty()) safeName = "NEXUS_Video";
                        if (actIdx == 0) {
                            if (opt.isTorrent) {
                                AddonPlayHelper.streamAndDownloadTorrent(this, safeName, opt.url, opt.infoHash, 0);
                            } else {
                                HashMap<String, String> hdrs = new HashMap<>();
                                try {
                                    org.json.JSONObject jo = new org.json.JSONObject(opt.headersJson);
                                    java.util.Iterator<String> keys = jo.keys();
                                    while (keys.hasNext()) {
                                        String k = keys.next();
                                        hdrs.put(k, jo.optString(k, ""));
                                    }
                                } catch (Throwable ignored) { }
                                startActivity(PlayerActivity.open(this, opt.url, opt.isDash, hdrs, new java.util.ArrayList<>(), safeName));
                            }
                        } else {
                            if (opt.isTorrent) {
                                Downloads.enqueueTorrent(safeName, opt.url, opt.infoHash, 0);
                                toast("⬇ Torrent agregado a Descargas");
                            } else if (opt.audioUrl != null && !opt.audioUrl.isEmpty()) {
                                Downloads.enqueueAv(opt.url, opt.audioUrl, opt.headersJson, safeName, opt.height, opt.ext);
                                toast("⬇ Descargando: " + safeName);
                            } else {
                                Downloads.Plan plan = new Downloads.Plan();
                                plan.ext = opt.ext == null ? "" : opt.ext;
                                plan.height = opt.height;
                                plan.audioOnly = opt.isAudioOnly;
                                if (opt.isDash) plan.kind = "dash";
                                Downloads.enqueue(opt.url, opt.headersJson, safeName, opt.isDash, plan);
                                toast("⬇ Descargando: " + safeName);
                            }
                            rebuild();
                        }
                    })
                    .setNegativeButton(R.string.home_close, null)
                    .show();
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }
}
