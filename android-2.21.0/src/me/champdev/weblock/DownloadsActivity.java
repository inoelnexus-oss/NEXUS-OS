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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The download manager's screen: every download with its file path, progress, speed and connections. The buttons are icons: pause
 * while it runs, play (resume) while it is paused, play (open) when it is done, and the bin to delete it; the tick marks a finished one.
 */
public class DownloadsActivity extends Home {
    @Override boolean tabs() { return false; }

    private int shown = -1;   // Downloads.version the list on screen was drawn for
    /** The numbers of one row, kept so the clock tick can update them in place. */
    private static final class Row {
        TextView done, pct, total, speed;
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
        shown = Downloads.version;
        TextView title = text(App.t(R.string.dl_title) + (list.isEmpty() ? "" : "  ·  " + list.size()), sp(26, 22), TEXT, true);
        title.setPadding(0, 0, 0, dp(8));
        col.addView(title);
        if (list.isEmpty()) {
            LinearLayout emptyCard = Home.inoelMascotCard(this, R.drawable.mascot_inoel_cool, App.t(R.string.dl_empty), ACCENT_LIGHT, false, true);
            LinearLayout.LayoutParams eclp = new LinearLayout.LayoutParams(-1, -2);
            eclp.bottomMargin = dp(10);
            emptyCard.setLayoutParams(eclp);
            col.addView(emptyCard);
        } else {
            TextView hint = text(App.t(App.tv ? R.string.dl_hint_tv : R.string.dl_hint_touch), 13, MUTED, false);
            hint.setPadding(0, 0, 0, dp(10));
            col.addView(hint);
        }
        TextView linkBtn = text("🔗 Pegar enlace  ·  Reproducir o Descargar", sp(13, 12), 0xFF061326, true);
        linkBtn.setPadding(dp(14), dp(12), dp(14), dp(12));
        linkBtn.setMinHeight(dp(48));
        linkBtn.setGravity(Gravity.CENTER_VERTICAL);
        linkBtn.setBackground(rounded(0xFF38BDF8, dp(12)));
        LinearLayout.LayoutParams lblp = new LinearLayout.LayoutParams(-1, -2);
        lblp.bottomMargin = dp(8);
        linkBtn.setLayoutParams(lblp);
        focusable(linkBtn, dp(12));
        linkBtn.setOnClickListener(v -> showLinkPlayDownloadDialog());
        col.addView(linkBtn);

        TextView nearbyBtn = text("📡 " + App.t(R.string.nearby_share_title) + "  ·  " + App.t(R.string.nearby_share_help), sp(13, 12), 0xFFFFFFFF, true);
        nearbyBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
        nearbyBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        LinearLayout.LayoutParams nblp = new LinearLayout.LayoutParams(-1, -2);
        nblp.bottomMargin = dp(12);
        nearbyBtn.setLayoutParams(nblp);
        focusable(nearbyBtn, dp(12));
        nearbyBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, NearbyShareActivity.class)));
        col.addView(nearbyBtn);

        boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(this);
        int maxThreads = Downloads.maxParallelDownloads();
        int runningCount = 0;
        for (Downloads.Item item : list) if ("running".equals(item.status)) runningCount++;

        LinearLayout threadCard = new LinearLayout(this);
        threadCard.setGravity(Gravity.CENTER_VERTICAL);
        threadCard.setPadding(dp(14), dp(10), dp(14), dp(10));
        threadCard.setBackground(roundedCard(CARD_HI, vipUnlocked ? GREEN : AMBER, dp(12)));
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(-1, -2);
        tclp.bottomMargin = dp(12);
        threadCard.setLayoutParams(tclp);
        focusable(threadCard, dp(12));

        LinearLayout tInfo = new LinearLayout(this);
        tInfo.setOrientation(LinearLayout.VERTICAL);
        TextView tTitle = text(
            (vipUnlocked ? "👑 " : "⚡ ")
                + "Hilos: " + runningCount + " / " + maxThreads
                + (vipUnlocked ? "  ·  Velocidad: Ilimitada 🚀" : "  ·  Máx 50 MB/s"),
            sp(13, 12), vipUnlocked ? GREEN : AMBER, true
        );
        tInfo.addView(tTitle);
        TextView tSub = text(
            vipUnlocked
                ? "Plan Nexus VIP activo · 3 a 12 hilos paralelos y conexión sin límite de velocidad"
                : "Plan Free: máx 2 hilos y 50 MB/s · Nexus VIP desbloquea 12 hilos y velocidad ilimitada (10 USDT/mes)",
            sp(11, 10.5f), MUTED, false
        );
        tSub.setPadding(0, dp(2), 0, 0);
        tInfo.addView(tSub);
        threadCard.addView(tInfo, new LinearLayout.LayoutParams(0, -2, 1));

        TextView tAction = text(vipUnlocked ? "Ajustar" : "Ilimitado 👑", sp(11.5f, 11), 0xFF0A0A0A, true);
        tAction.setPadding(dp(10), dp(6), dp(10), dp(6));
        tAction.setBackground(rounded(vipUnlocked ? GREEN : AMBER, dp(10)));
        threadCard.addView(tAction);

        threadCard.setOnClickListener(v -> {
            if (!NexusVipEntitlements.isVipUnlocked(this)) {
                NexusVipEntitlements.showVipUpgradeDialog(
                    this,
                    "El plan gratuito limita la descarga a máximo 2 hilos y 50 MB/s de conexión.\nCon Nexus VIP (10.00 USDT/mes) desbloqueas hasta 12 hilos simultáneos y velocidad ilimitada."
                );
                return;
            }
            int[] choices = {3, 4, 6, 8, 10, 12};
            String[] opts = new String[choices.length];
            for (int i = 0; i < choices.length; i++) {
                int cVal = choices[i];
                opts[i] = cVal + " hilos simultáneos · Velocidad ilimitada" + (cVal == 12 ? " (Máximo VIP)" : "") + (maxThreads == cVal ? " ✓" : "");
            }
            new AlertDialog.Builder(this)
                .setTitle("⚡ Hilos y Velocidad VIP (Nexus VIP)")
                .setItems(opts, (d, idx) -> {
                    int chosen = choices[idx];
                    NexusVipEntitlements.setVipDownloadThreads(this, chosen);
                    Downloads.pump();
                    toast("✓ Límite actualizado a " + chosen + " descargas simultáneas");
                    rebuild();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        });
        col.addView(threadCard);
        AnimUtil.staggerIn(threadCard, 0);

        // Agrupar por secciones y ordenar dentro de cada una de lo más nuevo a lo más viejo
        Map<String, java.util.ArrayList<Downloads.Item>> grouped = new java.util.LinkedHashMap<>();
        for (String key : Downloads.SECTION_ORDER) {
            grouped.put(key, new java.util.ArrayList<>());
        }
        for (Downloads.Item item : list) {
            String cat = Downloads.classifyCategory(item);
            java.util.ArrayList<Downloads.Item> bucket = grouped.get(cat);
            if (bucket == null) bucket = grouped.get(Downloads.CAT_OTHER);
            if (bucket != null) bucket.add(item);
        }

        int animIdx = 1;
        for (String cat : Downloads.SECTION_ORDER) {
            java.util.ArrayList<Downloads.Item> rawBucket = grouped.get(cat);
            if (rawBucket == null || rawBucket.isEmpty()) continue;
            java.util.List<Downloads.Item> bucket = Downloads.sortNewestFirst(rawBucket);
            if (!sectionExpanded.containsKey(cat)) {
                sectionExpanded.put(cat, true);
            }
            boolean isOpen = Boolean.TRUE.equals(sectionExpanded.get(cat));

            LinearLayout secHeader = new LinearLayout(this);
            secHeader.setGravity(Gravity.CENTER_VERTICAL);
            secHeader.setPadding(dp(12), dp(10), dp(12), dp(10));
            secHeader.setMinimumHeight(dp(48));
            secHeader.setBackground(roundedCard(CARD_HI, isOpen ? 0x6638BDF8 : BORDER, dp(12)));
            LinearLayout.LayoutParams shlp = new LinearLayout.LayoutParams(-1, -2);
            shlp.topMargin = dp(8);
            shlp.bottomMargin = dp(5);
            secHeader.setLayoutParams(shlp);
            secHeader.setTag("dl_section_" + cat);
            focusable(secHeader, dp(12));

            TextView arrow = text(isOpen ? "⌄" : ">", sp(16, 15), ACCENT_LIGHT, true);
            arrow.setPadding(0, 0, dp(10), 0);
            secHeader.addView(arrow);

            TextView secTitle = text(Downloads.sectionLabel(cat), sp(14, 13), TEXT, true);
            secHeader.addView(secTitle, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView countBadge = text(String.valueOf(bucket.size()), sp(11.5f, 11), ACCENT_LIGHT, true);
            countBadge.setPadding(dp(9), dp(3), dp(9), dp(3));
            countBadge.setBackground(rounded(0x2838BDF8, dp(10)));
            secHeader.addView(countBadge);

            secHeader.setOnClickListener(v -> {
                sectionExpanded.put(cat, !isOpen);
                rebuild();
            });
            col.addView(secHeader);
            AnimUtil.staggerIn(secHeader, animIdx++);

            if (isOpen) {
                for (Downloads.Item it : bucket) {
                    View c = card(it);
                    col.addView(c);
                    AnimUtil.staggerIn(c, animIdx++);
                }
            }
        }
        View first = firstCard;
        if (App.tv && first != null && !skipFocus && !first.requestFocus()) col.post(first::requestFocus);
    }

    /**
     * One download, compact: a tinted disc on the left says where it is (tick: done, arrow: running, pause bars: paused), then the name
     * with its path under it, then one line: downloaded, a bar, the percent, the full size. The buttons are on the right.
     */
    View card(Downloads.Item it) {
        boolean done = it.status.equals("done"), running = it.status.equals("running"), failed = it.status.equals("failed");
        int tone = done ? GREEN : running || failed ? ACCENT : MUTED;
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(u(12, 10), u(8, 7), u(8, 6), u(8, 7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(5);
        card.setLayoutParams(lp);
        card.setBackground(rounded(CARD, dp(12)));

        ImageView disc = new ImageView(this);
        disc.setImageResource(done ? R.drawable.ic_p_check : running ? R.drawable.ic_download : failed ? R.drawable.ic_p_close : R.drawable.ic_pb_pause);
        disc.setColorFilter(tone);
        disc.setPadding(dp(8), dp(8), dp(8), dp(8));
        disc.setBackground(rounded((tone & 0xFFFFFF) | 0x26000000, dp(18)));   // the state colour at 15%
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(36), dp(36));
        dl.rightMargin = dp(12);
        card.addView(disc, dl);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        Row row = new Row();
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(it.name, sp(14, 13), TEXT, true);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        row.speed = text("", sp(11, 10), ACCENT, true);   // only while it runs
        row.speed.setPadding(dp(10), 0, dp(4), 0);
        top.addView(row.speed);
        mid.addView(top);
        TextView where = text(Downloads.pathOf(it), sp(10.5f, 10), MUTED, false);   // /sdcard/Download/NEXUS/Name.ext
        where.setMaxLines(2);   // the whole path: a long one wraps instead of being cut in the middle
        where.setEllipsize(TextUtils.TruncateAt.END);
        if (!where.getText().toString().isEmpty()) mid.addView(where);
        long tsMs = Downloads.effectiveTimestampMs(it);
        if (tsMs > 0L) {
            String dateStr = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(new java.util.Date(tsMs));
            TextView dateTv = text("🕒 " + dateStr, sp(10, 9.5f), 0xFF94A3B8, false);
            dateTv.setPadding(0, dp(2), 0, 0);
            mid.addView(dateTv);
        }

        LinearLayout stats = new LinearLayout(this);
        stats.setGravity(Gravity.CENTER_VERTICAL);
        stats.setPadding(0, dp(4), 0, 0);
        if (failed) {
            ImageView errMascot = new ImageView(this);
            errMascot.setImageResource(R.drawable.mascot_inoel_error);
            errMascot.setScaleType(ImageView.ScaleType.FIT_CENTER);
            errMascot.setContentDescription("Inoel Nexus");
            LinearLayout.LayoutParams emlp = new LinearLayout.LayoutParams(dp(22), dp(22));
            emlp.rightMargin = dp(6);
            stats.addView(errMascot, emlp);
            String progTxt = it.doneBytes() > 0
                ? it.percent() + "% (" + Formatter.formatFileSize(this, it.doneBytes()) + ") · "
                : "";
            TextView why = text(progTxt + App.t(R.string.dl_failed, it.error), sp(11, 10), ACCENT, false);
            why.setSingleLine();
            why.setEllipsize(TextUtils.TruncateAt.END);
            stats.addView(why, new LinearLayout.LayoutParams(0, -2, 1));
        } else {
            row.done = text("", sp(11, 10), MUTED, false);
            stats.addView(row.done);
            row.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            row.bar.setMax(1000);
            row.bar.setProgressTintList(android.content.res.ColorStateList.valueOf(tone));
            row.bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x26FFFFFF));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, dp(4), 1);
            bl.setMargins(dp(8), 0, dp(8), 0);
            stats.addView(row.bar, bl);
            row.pct = text("", sp(11, 10), TEXT, true);
            row.pct.setMinWidth(dp(34));
            stats.addView(row.pct);
            row.total = text("", sp(11, 10), MUTED, false);
            row.total.setPadding(dp(8), 0, 0, 0);
            stats.addView(row.total);
        }
        mid.addView(stats);
        card.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));
        rows.put(it.id, row);
        fill(row, it);

        if (it.active() && "torrent".equals(it.kind)) {
            ImageView watchNow = button(R.drawable.ic_pb_play, App.t(R.string.torrent_watch_now),
                () -> AddonPlayHelper.streamAndDownloadTorrent(this, it.name, it.url, it.infoHash, it.episodeHint));
            watchNow.setColorFilter(GREEN);
            watchNow.setTag("d" + it.id + "w");
            card.addView(watchNow);
        } else if (!done && Downloads.hasPlayableData(it)) {
            ImageView watchPartial = button(R.drawable.ic_pb_play, App.t(R.string.dl_play_partial),
                () -> playPartial(it));
            watchPartial.setColorFilter(GREEN);
            watchPartial.setTag("d" + it.id + "p");
            card.addView(watchPartial);
        }
        // pause while it runs, play to resume or (once done) to watch, save to gallery, and the bin
        ImageView main = it.active() ? button(R.drawable.ic_pb_pause, App.t(R.string.dl_pause), () -> Downloads.pause(it))
            : done ? button(R.drawable.ic_pb_play, App.t(R.string.dl_play), () -> play(it)) : button(R.drawable.ic_download, App.t(R.string.dl_resume), () -> Downloads.resume(it));
        main.setTag("d" + it.id + "m");
        card.addView(main);
        if (done) {
            ImageView gal = button(R.drawable.ic_movie, App.t(R.string.dl_save_gallery), () -> App.io.execute(() -> {
                boolean ok = Downloads.exportToGallery(it);
                runOnUiThread(() -> {
                    toast(App.t(ok ? R.string.dl_saved_gallery : R.string.dl_gallery_err));
                    if (ok) rebuild();
                });
            }));
            gal.setTag("d" + it.id + "g");
            card.addView(gal);
        }
        ImageView bin = button(R.drawable.ic_delete, App.t(R.string.dl_delete), () -> confirmDelete(it));
        bin.setTag("d" + it.id + "x");
        card.addView(bin);
        if (firstCard == null) firstCard = main;
        return card;
    }

    /** The numbers of a row for the download as it is now. */
    void fill(Row row, Downloads.Item it) {
        boolean running = it.status.equals("running");
        row.speed.setVisibility(running ? View.VISIBLE : View.GONE);
        if (running) row.speed.setText(App.t(R.string.dl_speed, Formatter.formatFileSize(this, it.speed), it.conns));
        if (row.done == null) return;   // a failed one shows its reason instead
        boolean done = it.status.equals("done");
        long got = done && it.total > 0 ? it.total : it.doneBytes();
        row.done.setText(Formatter.formatFileSize(this, got));
        AnimUtil.animateProgressSmooth(row.bar, done ? 1000 : it.percent() * 10);
        row.pct.setText(done ? "100%" : it.percent() + "%");
        row.total.setText(it.total > 0 ? Formatter.formatFileSize(this, it.total) : "?");
    }

    /** A round icon button with the app's ring when the remote is on it. */
    ImageView button(int icon, String description, Runnable click) {
        ImageView b = new ImageView(this);
        b.setImageResource(icon);
        b.setColorFilter(TEXT);
        b.setContentDescription(description);
        int pad = dp(8);
        b.setPadding(pad, pad, pad, pad);
        b.setBackground(rounded(0x1FFFFFFF, dp(18)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        focusable(b, dp(18));
        b.setOnClickListener(v -> { click.run(); tick(); });
        return b;
    }

    /** Once a second: the numbers and bars in place; a changed list (a new download, a state change) is drawn again, keeping the remote's place. */
    void tick() {
        if (Downloads.version != shown) { rebuild(); return; }
        for (Downloads.Item it : Downloads.list()) {
            Row row = rows.get(it.id);
            if (row != null) fill(row, it);
        }
    }

    void confirmDelete(Downloads.Item it) {
        Subs.ask(this, it.name, new int[]{R.drawable.ic_delete}, new String[]{App.t(R.string.dl_delete_confirm)},
            R.drawable.ic_delete, App.t(R.string.dl_delete), () -> { Downloads.remove(it, true); tick(); });
    }

    /** Plays the downloaded portion of an interrupted, paused, or active HLS / m3u8 / Torrent / file download. */
    void playPartial(Downloads.Item it) {
        toast(App.t(R.string.dl_partial_preparing));
        App.io.execute(() -> {
            String uri = Downloads.preparePartialPlayable(it);
            runOnUiThread(() -> {
                if (uri == null || uri.isEmpty()) {
                    toast(App.t(R.string.dl_partial_empty));
                    return;
                }
                toast(App.t(R.string.dl_playing_partial, it.percent()));
                NexusPlayerActivity.openLocalFile(this, uri, it.name, Downloads.mimeOf(it.ext), it.out);
            });
        });
    }

    /** In Nexus Player. */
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
            java.io.File f = new java.io.File(target);
            if (!f.exists() || f.length() == 0) {
                toast(App.t(R.string.dl_file_missing));
                return;
            }
            uri = android.net.Uri.fromFile(f).toString();
        }
        NexusPlayerActivity.openLocalFile(this, uri, it.name, Downloads.mimeOf(it.ext), target);
    }

    /** Permite pegar cualquier enlace (MP4, M3U8, MPD, YouTube, TikTok, Vimeo, SoundCloud, Magnet) para reproducir o descargar. */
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
        TextView hint = text("Compatible con MP4, MKV, HLS (.m3u8), DASH (.mpd), YouTube, TikTok, Vimeo, SoundCloud, Bandcamp y Magnet.", 11.5f, MUTED, false);
        hint.setPadding(0, 0, 0, dp(8));
        box.addView(hint);
        box.addView(input, new LinearLayout.LayoutParams(-1, -2));

        new AlertDialog.Builder(this)
            .setTitle("🔗 Reproducir o Descargar enlace")
            .setView(box)
            .setPositiveButton("Analizar", (d, w) -> {
                String raw = input.getText().toString().trim();
                if (raw.isEmpty()) {
                    toast("Pega un enlace válido primero");
                    return;
                }
                toast("⏳ Analizando enlace…");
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
        String dlgTitle = res.title.isEmpty() ? "Enlace detectado" : res.title;
        new AlertDialog.Builder(this)
            .setTitle(dlgTitle)
            .setItems(labels, (d, idx) -> {
                NexusLinkDownloader.DownloadOption opt = res.streams.get(idx);
                new AlertDialog.Builder(this)
                    .setTitle(opt.label)
                    .setItems(new String[]{"▶ Reproducir ahora", "⬇ Descargar"}, (d2, actIdx) -> {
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
                                toast("⬇ Descarga iniciada: " + safeName);
                            } else {
                                Downloads.Plan plan = new Downloads.Plan();
                                plan.ext = opt.ext == null ? "" : opt.ext;
                                plan.height = opt.height;
                                plan.audioOnly = opt.isAudioOnly;
                                if (opt.isDash) plan.kind = "dash";
                                Downloads.enqueue(opt.url, opt.headersJson, safeName, opt.isDash, plan);
                                toast("⬇ Descarga iniciada: " + safeName);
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
