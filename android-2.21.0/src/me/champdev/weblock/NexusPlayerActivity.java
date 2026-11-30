package me.champdev.weblock;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * NEXUS Player — Reproductor Offline de Nivel PC (LibVLC + ExoPlayer),
 * Organizador Inteligente (Serie Reciente + Capítulos 1,2,3…, Carpetas, Fecha, Nombre, Tamaño),
 * Hub de Música en Línea/Offline (Stremio Crunch/Flix-Music, Kodi, CloudStream, YouTube Music, SoundCloud, Audius),
 * y Descargador Universal por Enlace (Offlinio, SendToKodi, yt-dlp_a_kodi, Invidious).
 */
public class NexusPlayerActivity extends Home {

    private static final String PREF_SORT = "nexus_player_sort_mode";
    private static final String PREF_VIEW_FOLDERS = "nexus_player_view_folders";
    private static final String PREF_ENGINE = "nexus_player_engine"; // "auto", "vlc", "exo"
    private static final String PREF_AUTO_SUBS = "nexus_player_auto_subs";
    private static final String PREF_AUTO_NEXT = "nexus_player_auto_next";

    private static final int TAB_VIDEOS = 0;
    private static final int TAB_MUSIC = 1;
    private static final int TAB_LINKS = 2;
    private static final int TAB_PC_PRO = 3;

    private int activeTab = TAB_VIDEOS;
    private int sortMode = NexusMediaOrganizer.SORT_SERIES_DATE_NAME;
    private boolean folderView;
    private String selectedFolderPath = ""; // empty = list of folders
    private String videoFilter = "all"; // "all", "unwatched", "resume", "series"
    private String videoSearch = "";
    private String preferredEngine = "auto"; // "auto", "vlc", "exo"

    private final List<NexusMediaOrganizer.MediaItem> allVideos = new ArrayList<>();
    private final List<NexusMediaOrganizer.MediaItem> allLocalAudio = new ArrayList<>();
    private boolean scanningMedia;

    // Music Online State
    private String musicQuery = "";
    private String musicSourceFilter = "all"; // "all", "ytmusic", "crunch", "flix", "soundcloud", "audius", "local"
    private boolean musicLoading;
    private String musicStatus = "";
    private final List<NexusMusicEngine.MusicTrack> onlineTracks = new ArrayList<>();

    // Built-in Audio Player State
    private MediaPlayer audioPlayer;
    private NexusMusicEngine.MusicTrack playingTrack;
    private List<NexusMusicEngine.MusicTrack> audioQueue = new ArrayList<>();
    private int audioQueueIdx = -1;
    private boolean audioPrepared;
    private boolean audioLoopOne;
    private SeekBar miniSeek;
    private TextView miniTitle, miniTime, miniPlayBtn, miniLoopBtn;
    private LinearLayout miniBarBox;
    private final Runnable miniTick = new Runnable() {
        @Override public void run() {
            updateMiniPlayerUi();
            if (col != null) col.postDelayed(this, 600);
        }
    };

    // Link Downloader State
    private String linkInputText = "";
    private boolean linkAnalyzing;
    private NexusLinkDownloader.ResolvedLink resolvedLink;

    // Thumbnails Cache
    private final LruCache<String, Bitmap> thumbCache = new LruCache<>(72);
    private final ExecutorService thumbPool = Executors.newFixedThreadPool(2);

    @Override boolean tabs() { return false; }

    @Override protected void onCreate(Bundle state) {
        sortMode = App.prefs.getInt(PREF_SORT, NexusMediaOrganizer.SORT_SERIES_DATE_NAME);
        folderView = App.prefs.getBoolean(PREF_VIEW_FOLDERS, false);
        preferredEngine = App.prefs.getString(PREF_ENGINE, "auto");
        activeTab = getIntent().getIntExtra("tab", TAB_VIDEOS);
        String preUrl = getIntent().getStringExtra("linkUrl");
        if (preUrl != null && !preUrl.isEmpty()) {
            activeTab = TAB_LINKS;
            linkInputText = preUrl;
        }
        super.onCreate(state);
        NexusMusicEngine.ensureMusicAddonsSeeded();
        refreshLocalMedia();
        if (activeTab == TAB_MUSIC && onlineTracks.isEmpty()) {
            loadTrendingMusicAsync();
        }
        if (activeTab == TAB_LINKS && !linkInputText.isEmpty()) {
            analyzeUrlAsync(linkInputText);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (col != null) {
            col.removeCallbacks(miniTick);
            col.post(miniTick);
        }
        if (activeTab == TAB_VIDEOS && !scanningMedia) {
            refreshLocalMedia();
        }
    }

    @Override protected void onPause() {
        if (col != null) col.removeCallbacks(miniTick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        releaseMiniAudio();
        try { thumbPool.shutdownNow(); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    private void refreshLocalMedia() {
        scanningMedia = true;
        App.io.execute(() -> {
            List<NexusMediaOrganizer.MediaItem> vids = NexusMediaOrganizer.scanAllVideos(this);
            List<NexusMediaOrganizer.MediaItem> auds = NexusMediaOrganizer.scanAllAudio(this);
            runOnUiThread(() -> {
                scanningMedia = false;
                allVideos.clear();
                allVideos.addAll(vids);
                allLocalAudio.clear();
                allLocalAudio.addAll(auds);
                if (!isFinishing()) build();
            });
        });
    }

    private void loadTrendingMusicAsync() {
        musicLoading = true;
        musicStatus = "Cargando éxitos gratis de Audius y YouTube Music…";
        App.io.execute(() -> {
            List<NexusMusicEngine.MusicTrack> list = NexusMusicEngine.fetchTrendingMusic();
            runOnUiThread(() -> {
                musicLoading = false;
                onlineTracks.clear();
                onlineTracks.addAll(list);
                musicStatus = list.isEmpty() ? "Busca cualquier canción o artista arriba." : "Tendencias musicales listas (Audio M4A/MP3 directo)";
                if (!isFinishing() && activeTab == TAB_MUSIC) build();
            });
        });
    }

    private void searchMusicAsync(String query) {
        musicQuery = query == null ? "" : query.trim();
        if (musicQuery.isEmpty()) {
            loadTrendingMusicAsync();
            return;
        }
        musicLoading = true;
        musicStatus = "Buscando \"" + musicQuery + "\" en YT Music, Crunch, Flix-Music, SoundCloud y Audius…";
        build();
        App.io.execute(() -> {
            NexusMusicEngine.MusicSearchResult res = NexusMusicEngine.searchOnline(musicQuery, musicSourceFilter);
            runOnUiThread(() -> {
                musicLoading = false;
                onlineTracks.clear();
                onlineTracks.addAll(res.tracks);
                musicStatus = res.error.isEmpty()
                    ? (res.tracks.size() + " canciones · Fuentes: " + res.sourceSummary)
                    : res.error;
                if (!isFinishing() && activeTab == TAB_MUSIC) build();
            });
        });
    }

    private void analyzeUrlAsync(String url) {
        linkInputText = url == null ? "" : url.trim();
        if (linkInputText.isEmpty()) {
            toast("Pega un enlace primero");
            return;
        }
        linkAnalyzing = true;
        resolvedLink = null;
        build();
        App.io.execute(() -> {
            NexusLinkDownloader.ResolvedLink r = NexusLinkDownloader.analyzeUrl(linkInputText);
            runOnUiThread(() -> {
                linkAnalyzing = false;
                resolvedLink = r;
                if (!isFinishing() && activeTab == TAB_LINKS) build();
            });
        });
    }

    @Override void build() {
        col.removeAllViews();
        firstCard = null;
        nextPage = null;

        // Top Bar
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, 0, 0, dp(8));

        TextView backBtn = chip(v -> {
            AppAudioEngine.playTap(v);
            finish();
        });
        backBtn.setText("←");
        backBtn.setContentDescription("Atrás");
        top.addView(backBtn);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView titleTv = text("NEXUS Player · Offline & Música", sp(22, 19), TEXT, true);
        TextView subTv = text(
            "LibVLC + ExoPlayer · " + allVideos.size() + " videos · " + allLocalAudio.size() + " audios",
            sp(11.5f, 10.5f), MUTED, false);
        titleBox.addView(titleTv);
        titleBox.addView(subTv);
        top.addView(titleBox, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView engBtn = chip(v -> {
            AppAudioEngine.playTap(v);
            cycleEnginePreference();
        });
        engBtn.setText("auto".equals(preferredEngine) ? "⚙ Auto"
            : "vlc".equals(preferredEngine) ? "🟠 LibVLC" : "🔵 ExoPlayer");
        engBtn.setTextColor("vlc".equals(preferredEngine) ? 0xFFFDBA74 : "exo".equals(preferredEngine) ? 0xFF7DD3FC : GREEN);
        engBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(18)));
        top.addView(engBtn);
        col.addView(top);

        // 4 Main Tabs
        HorizontalScrollView tabSc = new HorizontalScrollView(this);
        tabSc.setHorizontalScrollBarEnabled(false);
        tabSc.setPadding(0, 0, 0, dp(10));
        LinearLayout tabRow = new LinearLayout(this);
        String[] tabNames = {
            "🎬 Videos (" + allVideos.size() + ")",
            "🎵 Música",
            "🔗 Enlaces (Descargas)",
            "🧰 PC Pro & Addons"
        };
        for (int i = 0; i < tabNames.length; i++) {
            final int ti = i;
            TextView c = chip(v -> {
                AppAudioEngine.playTap(v);
                activeTab = ti;
                if (ti == TAB_MUSIC && onlineTracks.isEmpty() && !musicLoading) {
                    loadTrendingMusicAsync();
                }
                build();
            });
            c.setText(tabNames[i]);
            boolean active = activeTab == i;
            c.setTextColor(active ? Color.WHITE : TEXT);
            c.setBackground(roundedCard(active ? ACCENT : CARD, active ? ACCENT_LIGHT : BORDER, dp(22)));
            focusable(c, dp(22));
            AnimUtil.attachPressSpring(c, 0.96f, 1.04f);
            tabRow.addView(c);
            if (firstCard == null) firstCard = c;
        }
        tabSc.addView(tabRow);
        col.addView(tabSc);

        if (activeTab == TAB_VIDEOS) buildVideosTab();
        else if (activeTab == TAB_MUSIC) buildMusicTab();
        else if (activeTab == TAB_LINKS) buildLinksTab();
        else buildPcProTab();

        if (playingTrack != null) buildMiniPlayerCard();

        if (App.tv && firstCard != null && !skipFocus && !firstCard.requestFocus()) col.post(firstCard::requestFocus);
    }

    private void cycleEnginePreference() {
        if ("auto".equals(preferredEngine)) preferredEngine = "vlc";
        else if ("vlc".equals(preferredEngine)) preferredEngine = "exo";
        else preferredEngine = "auto";
        App.prefs.edit().putString(PREF_ENGINE, preferredEngine).apply();
        toast("Motor de video: " + ("vlc".equals(preferredEngine) ? "LibVLC (PC/MKV/HEVC)"
            : "exo".equals(preferredEngine) ? "ExoPlayer (Hardware)" : "Automático inteligente"));
        build();
    }

    // ==================== TAB 1: VIDEOS OFFLINE (LIBVLC + EXOPLAYER + SERIES ORDER) ====================

    private void buildVideosTab() {
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            LinearLayout permCard = new LinearLayout(this);
            permCard.setGravity(Gravity.CENTER_VERTICAL);
            permCard.setPadding(dp(12), dp(10), dp(12), dp(10));
            permCard.setBackground(roundedCard(0x28F59E0B, 0x88F59E0B, dp(12)));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
            plp.bottomMargin = dp(8);
            TextView pt = text("🔓 Activa \"Acceso a todos los archivos\" para ver TODAS las carpetas, series y videos MKV/MP4 del teléfono.", 12f, 0xFFFDE68A, true);
            permCard.addView(pt, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView pb = chip(v -> openAllFilesPermission());
            pb.setText("Activar");
            pb.setTextColor(0xFF04101D);
            pb.setBackground(rounded(0xFFFBBF24, dp(14)));
            permCard.addView(pb);
            col.addView(permCard, plp);
        }

        // PC Search + Rescan row
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(0, 0, 0, dp(8));

        EditText searchBox = new EditText(this);
        searchBox.setHint("Buscar video, serie o capítulo…");
        searchBox.setText(videoSearch);
        searchBox.setTextColor(TEXT);
        searchBox.setHintTextColor(MUTED);
        searchBox.setTextSize(13.5f);
        searchBox.setSingleLine(true);
        searchBox.setPadding(dp(12), dp(9), dp(12), dp(9));
        searchBox.setBackground(roundedCard(CARD, BORDER, dp(12)));
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim();
                if (!q.equals(videoSearch)) {
                    videoSearch = q;
                    col.postDelayed(() -> { if (!isFinishing() && activeTab == TAB_VIDEOS) build(); }, 250);
                }
            }
        });
        searchRow.addView(searchBox, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView scanBtn = chip(v -> {
            AppAudioEngine.playTap(v);
            toast("Escaneando almacenamiento…");
            refreshLocalMedia();
        });
        scanBtn.setText(scanningMedia ? "…" : "🔄");
        scanBtn.setContentDescription("Reescanear videos");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = dp(6);
        searchRow.addView(scanBtn, slp);
        col.addView(searchRow);

        // Sort Selector + Folder Mode + Filter Chips
        HorizontalScrollView ctrlSc = new HorizontalScrollView(this);
        ctrlSc.setHorizontalScrollBarEnabled(false);
        ctrlSc.setPadding(0, 0, 0, dp(8));
        LinearLayout ctrlRow = new LinearLayout(this);

        TextView sortChip = chip(v -> {
            AppAudioEngine.playTap(v);
            showSortDialog();
        });
        sortChip.setText("⇅ " + NexusMediaOrganizer.sortLabel(sortMode));
        sortChip.setTextColor(0xFF042F2E);
        sortChip.setBackground(rounded(GREEN, dp(18)));
        ctrlRow.addView(sortChip);

        TextView viewChip = chip(v -> {
            AppAudioEngine.playTap(v);
            folderView = !folderView;
            selectedFolderPath = "";
            App.prefs.edit().putBoolean(PREF_VIEW_FOLDERS, folderView).apply();
            build();
        });
        viewChip.setText(folderView ? "📁 Vista: Carpetas ✓" : "📋 Vista: Carpetas");
        viewChip.setTextColor(folderView ? Color.WHITE : TEXT);
        viewChip.setBackground(roundedCard(folderView ? ACCENT : CARD, BORDER, dp(18)));
        ctrlRow.addView(viewChip);

        String[][] filters = {
            {"all", "Todos"},
            {"unwatched", "Sin ver"},
            {"resume", "Continuar"},
            {"series", "Solo Series"}
        };
        for (String[] f : filters) {
            TextView fc = chip(v -> {
                AppAudioEngine.playTap(v);
                videoFilter = f[0];
                build();
            });
            boolean act = videoFilter.equals(f[0]);
            fc.setText(f[1]);
            fc.setTextColor(act ? 0xFF04101D : TEXT);
            fc.setBackground(roundedCard(act ? ACCENT_LIGHT : CARD, BORDER, dp(18)));
            ctrlRow.addView(fc);
        }
        ctrlSc.addView(ctrlRow);
        col.addView(ctrlSc);

        // Filter list
        List<NexusMediaOrganizer.MediaItem> filtered = filterVideos();
        if (filtered.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(20), dp(30), dp(20), dp(30));
            empty.setBackground(roundedCard(CARD, BORDER, dp(16)));
            empty.addView(text(scanningMedia ? "Buscando videos en todo el teléfono…" : "No se encontraron videos con este filtro", 15f, TEXT, true));
            TextView tip = text("Descarga series/videos desde NEXUS, activa 'Acceso a todos los archivos' o usa 🔗 Enlaces para bajar cualquier video por URL.", 12.5f, MUTED, false);
            tip.setPadding(0, dp(6), 0, dp(12));
            empty.addView(tip);
            TextView goLink = chip(v -> { activeTab = TAB_LINKS; build(); });
            goLink.setText("🔗 Descargar video con un enlace");
            goLink.setTextColor(0xFF04101D);
            goLink.setBackground(rounded(ACCENT_LIGHT, dp(16)));
            empty.addView(goLink);
            col.addView(empty);
            return;
        }

        if (folderView) {
            buildFoldersView(filtered);
            return;
        }

        List<NexusMediaOrganizer.MediaItem> sorted = NexusMediaOrganizer.sortItems(filtered, sortMode);

        if (sortMode == NexusMediaOrganizer.SORT_SERIES_DATE_NAME) {
            List<NexusMediaOrganizer.DisplayGroup> groups = NexusMediaOrganizer.buildSeriesDisplayGroups(sorted);
            for (NexusMediaOrganizer.DisplayGroup g : groups) {
                col.addView(seriesGroupHeader(g));
                for (int i = 0; i < g.items.size(); i++) {
                    col.addView(videoCard(g.items.get(i), g.items, i));
                }
            }
        } else {
            for (int i = 0; i < sorted.size(); i++) {
                col.addView(videoCard(sorted.get(i), sorted, i));
            }
        }
    }

    private List<NexusMediaOrganizer.MediaItem> filterVideos() {
        List<NexusMediaOrganizer.MediaItem> out = new ArrayList<>();
        String q = videoSearch.toLowerCase(Locale.ROOT);
        Map<String, Integer> seriesCounts = new HashMap<>();
        for (NexusMediaOrganizer.MediaItem m : allVideos) {
            seriesCounts.put(m.seriesKey, seriesCounts.getOrDefault(m.seriesKey, 0) + 1);
        }
        for (NexusMediaOrganizer.MediaItem m : allVideos) {
            if (!q.isEmpty()) {
                boolean match = m.title.toLowerCase(Locale.ROOT).contains(q)
                    || m.folderName.toLowerCase(Locale.ROOT).contains(q)
                    || m.seriesKey.contains(q);
                if (!match) continue;
            }
            int pct = m.watchedPercent();
            if ("unwatched".equals(videoFilter) && pct >= 85) continue;
            if ("resume".equals(videoFilter) && (pct < 2 || pct >= 95)) continue;
            if ("series".equals(videoFilter) && seriesCounts.getOrDefault(m.seriesKey, 0) < 2
                && m.episodeNum == Integer.MAX_VALUE) continue;
            out.add(m);
        }
        return out;
    }

    private void buildFoldersView(List<NexusMediaOrganizer.MediaItem> filtered) {
        List<NexusMediaOrganizer.FolderGroup> folders = NexusMediaOrganizer.buildFolderGroups(filtered, sortMode);
        if (!selectedFolderPath.isEmpty()) {
            NexusMediaOrganizer.FolderGroup chosen = null;
            for (NexusMediaOrganizer.FolderGroup fg : folders) {
                if (selectedFolderPath.equals(fg.folderPath)) { chosen = fg; break; }
            }
            if (chosen == null) {
                selectedFolderPath = "";
            } else {
                LinearLayout nav = new LinearLayout(this);
                nav.setGravity(Gravity.CENTER_VERTICAL);
                nav.setPadding(dp(10), dp(8), dp(10), dp(10));
                nav.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
                nlp.bottomMargin = dp(8);

                TextView back = chip(v -> { selectedFolderPath = ""; build(); });
                back.setText("← Carpetas");
                nav.addView(back);

                TextView fName = text("📁 " + chosen.folderName + " (" + chosen.items.size() + ")", 14f, TEXT, true);
                nav.addView(fName, new LinearLayout.LayoutParams(0, -2, 1f));

                final NexusMediaOrganizer.FolderGroup playGrp = chosen;
                TextView playAll = chip(v -> playPlaylist(playGrp.items, 0, preferredEngine));
                playAll.setText("▶ Todo");
                playAll.setTextColor(0xFF042F2E);
                playAll.setBackground(rounded(GREEN, dp(16)));
                nav.addView(playAll);
                col.addView(nav, nlp);

                for (int i = 0; i < chosen.items.size(); i++) {
                    col.addView(videoCard(chosen.items.get(i), chosen.items, i));
                }
                return;
            }
        }

        for (NexusMediaOrganizer.FolderGroup fg : folders) {
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(12), dp(11), dp(12), dp(11));
            card.setBackground(roundedCard(CARD, BORDER, dp(12)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(6);

            ImageView ic = new ImageView(this);
            ic.setImageResource(R.drawable.ic_folder);
            ic.setColorFilter(0xFFFBBF24);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(34), dp(34));
            ilp.rightMargin = dp(12);
            card.addView(ic, ilp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.addView(text("📁 " + fg.folderName, 14.5f, TEXT, true));
            String meta = fg.items.size() + " videos · " + NexusMediaOrganizer.formatSize(this, fg.totalSize)
                + (fg.latestMs > 0 ? " · " + NexusMediaOrganizer.formatDateShort(fg.latestMs) : "");
            info.addView(text(meta, 11.5f, MUTED, false));
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView play = chip(v -> playPlaylist(fg.items, 0, preferredEngine));
            play.setText("▶");
            play.setTextColor(0xFF042F2E);
            play.setBackground(rounded(GREEN, dp(16)));
            card.addView(play);

            card.setOnClickListener(v -> {
                AppAudioEngine.playTap(v);
                selectedFolderPath = fg.folderPath;
                build();
            });
            col.addView(card, lp);
        }
    }

    private View seriesGroupHeader(NexusMediaOrganizer.DisplayGroup g) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);

        TextView head = text("📺 " + g.headerTitle + "  (" + g.items.size() + ")", 13.5f, ACCENT_LIGHT, true);
        head.setSingleLine(true);
        head.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(head, new LinearLayout.LayoutParams(0, -2, 1f));

        String dt = NexusMediaOrganizer.formatDateShort(g.latestMs);
        if (!dt.isEmpty()) {
            TextView dateTv = text(dt, 11f, MUTED, false);
            dateTv.setPadding(dp(6), 0, dp(8), 0);
            row.addView(dateTv);
        }

        if (g.items.size() > 1) {
            TextView playSeries = chip(v -> {
                AppAudioEngine.playBoost(v);
                playPlaylist(g.items, 0, preferredEngine);
            });
            playSeries.setText("▶ Serie en orden");
            playSeries.setTextColor(0xFF042F2E);
            playSeries.setBackground(rounded(GREEN, dp(14)));
            row.addView(playSeries);
        }
        return row;
    }

    private View videoCard(NexusMediaOrganizer.MediaItem m, List<NexusMediaOrganizer.MediaItem> playlist, int idx) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(8), dp(8), dp(8));
        card.setBackground(roundedCard(CARD, BORDER, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);

        // Thumbnail
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(rounded(0xFF151E32, dp(8)));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(92), dp(54));
        tlp.rightMargin = dp(10);
        card.addView(thumb, tlp);
        loadLocalThumb(thumb, m);

        // Info Column
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);

        TextView title = text(m.title, 13.5f, TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);

        StringBuilder meta = new StringBuilder();
        if (m.episodeNum != Integer.MAX_VALUE) meta.append("Cap ").append(m.episodeNum).append(" · ");
        if (!m.resolutionLabel().isEmpty()) meta.append(m.resolutionLabel()).append(" · ");
        if (m.durationMs > 0) meta.append(NearbyMediaIndexer.formatDuration(m.durationMs)).append(" · ");
        if (m.size > 0) meta.append(NexusMediaOrganizer.formatSize(this, m.size)).append(" · ");
        meta.append(m.folderName);
        TextView sub = text(meta.toString(), 11f, MUTED, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(0, dp(2), 0, 0);
        info.addView(sub);

        int pct = m.watchedPercent();
        if (pct > 0) {
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress(pct);
            pb.setProgressTintList(android.content.res.ColorStateList.valueOf(pct >= 90 ? GREEN : ACCENT_LIGHT));
            pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x26FFFFFF));
            LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, dp(3));
            pblp.topMargin = dp(4);
            info.addView(pb, pblp);
        }
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

        // More PC options button
        TextView opts = chip(v -> {
            AppAudioEngine.playTap(v);
            showVideoOptionsDialog(m, playlist, idx);
        });
        opts.setText("⋮");
        opts.setMinWidth(dp(44));
        card.addView(opts);

        card.setOnClickListener(v -> {
            AppAudioEngine.playTap(v);
            playPlaylist(playlist, idx, preferredEngine);
        });
        card.setOnLongClickListener(v -> {
            showVideoOptionsDialog(m, playlist, idx);
            return true;
        });
        focusable(card, dp(12));
        return card;
    }

    private void loadLocalThumb(ImageView iv, NexusMediaOrganizer.MediaItem m) {
        String key = m.key;
        iv.setTag(key);
        Bitmap cached = thumbCache.get(key);
        if (cached != null && !cached.isRecycled()) {
            iv.setImageBitmap(cached);
            return;
        }
        iv.setImageResource(R.drawable.ic_movie);
        thumbPool.execute(() -> {
            Bitmap bmp = null;
            try {
                if (!m.uriString.isEmpty() && Build.VERSION.SDK_INT >= 29) {
                    bmp = getContentResolver().loadThumbnail(Uri.parse(m.uriString), new Size(200, 120), null);
                }
            } catch (Throwable ignored) { }
            if (bmp == null && !m.localPath.isEmpty()) {
                try {
                    File f = new File(m.localPath);
                    if (f.exists() && Build.VERSION.SDK_INT >= 29) {
                        bmp = ThumbnailUtils.createVideoThumbnail(f, new Size(200, 120), null);
                    }
                } catch (Throwable ignored) { }
            }
            if (bmp != null) {
                thumbCache.put(key, bmp);
                Bitmap finalBmp = bmp;
                runOnUiThread(() -> {
                    if (key.equals(iv.getTag())) iv.setImageBitmap(finalBmp);
                });
            }
        });
    }

    private void showSortDialog() {
        String[] labels = new String[8];
        for (int i = 0; i < 8; i++) {
            labels[i] = NexusMediaOrganizer.sortLabel(i) + (sortMode == i ? "  ✓" : "");
        }
        new AlertDialog.Builder(this)
            .setTitle("Organización Inteligente (PC)")
            .setItems(labels, (d, which) -> {
                sortMode = which;
                App.prefs.edit().putInt(PREF_SORT, sortMode).apply();
                AppAudioEngine.playTap(col);
                build();
            }).show();
    }

    private void showVideoOptionsDialog(NexusMediaOrganizer.MediaItem m, List<NexusMediaOrganizer.MediaItem> playlist, int idx) {
        ArrayList<String> localSubs = App.prefs.getBoolean(PREF_AUTO_SUBS, true)
            ? NexusMediaOrganizer.findSidecarSubtitles(m.localPath) : new ArrayList<>();
        String[] opts = {
            "🟠 Reproducir con LibVLC (MKV / HEVC / DTS / PC)",
            "🔵 Reproducir con ExoPlayer (Fluido / Hardware)",
            "📺 Transmitir este video a la TV",
            "📡 Enviar por Wi-Fi / Bluetooth",
            "ℹ Info técnica PC (Ruta, Formato, Subs: " + localSubs.size() + ")",
            "🗑 Eliminar del teléfono"
        };
        new AlertDialog.Builder(this)
            .setTitle(m.title)
            .setItems(opts, (d, w) -> {
                if (w == 0) playPlaylist(playlist, idx, "vlc");
                else if (w == 1) playPlaylist(playlist, idx, "exo");
                else if (w == 2) Cast.showCastDialog(this, m.title, m.playableUri(), t -> toast("📺 Enviado a " + t[2]));
                else if (w == 3) startActivity(new Intent(this, NearbyShareActivity.class));
                else if (w == 4) showTechnicalInfoDialog(m, localSubs);
                else if (w == 5) confirmDeleteLocal(m);
            }).show();
    }

    private void showTechnicalInfoDialog(NexusMediaOrganizer.MediaItem m, List<String> subs) {
        StringBuilder sb = new StringBuilder();
        sb.append("Archivo: ").append(m.fileName).append("\n");
        sb.append("Serie detectada: ").append(NexusMediaOrganizer.displaySeriesName(m.seriesKey)).append("\n");
        if (m.episodeNum != Integer.MAX_VALUE) {
            sb.append("Temporada/Cap: T").append(m.seasonNum).append(" · Cap ").append(m.episodeNum).append("\n");
        }
        sb.append("Formato: ").append(m.ext.toUpperCase(Locale.ROOT)).append(" (").append(m.mime).append(")\n");
        if (m.width > 0 && m.height > 0) sb.append("Resolución: ").append(m.width).append("x").append(m.height).append("\n");
        if (m.durationMs > 0) sb.append("Duración: ").append(NearbyMediaIndexer.formatDuration(m.durationMs)).append("\n");
        sb.append("Tamaño: ").append(NexusMediaOrganizer.formatSize(this, m.size)).append("\n");
        sb.append("Fecha: ").append(NexusMediaOrganizer.formatDateShort(m.modifiedMs)).append("\n");
        sb.append("Carpeta: ").append(m.folderPath).append("\n");
        sb.append("Subtítulos locales (.srt/.ass/.vtt): ").append(subs.size()).append("\n");
        sb.append("Motor recomendado: ").append(("mkv".equals(m.ext) || "avi".equals(m.ext) || "ts".equals(m.ext)) ? "LibVLC" : "Auto / ExoPlayer");
        new AlertDialog.Builder(this)
            .setTitle("ℹ Mediainfo PC")
            .setMessage(sb.toString())
            .setPositiveButton("LibVLC", (d, w) -> playSingle(m, "vlc"))
            .setNeutralButton("ExoPlayer", (d, w) -> playSingle(m, "exo"))
            .setNegativeButton(App.t(R.string.home_close), null)
            .show();
    }

    private void confirmDeleteLocal(NexusMediaOrganizer.MediaItem m) {
        if (m.localPath == null || m.localPath.isEmpty()) {
            toast("Este archivo es de galería protegida; bórralo desde Galería o activa Acceso total.");
            return;
        }
        confirm("Eliminar video", "¿Borrar permanentemente \"" + m.fileName + "\"?", "Eliminar", () -> {
            File f = new File(m.localPath);
            if (f.delete()) {
                allVideos.remove(m);
                toast("✓ Archivo eliminado");
                build();
            } else {
                toast("No se pudo eliminar (otorga Acceso a todos los archivos en Ajustes)");
            }
        });
    }

    private void playSingle(NexusMediaOrganizer.MediaItem m, String engine) {
        playPlaylist(Collections.singletonList(m), 0, engine);
    }

    private void playPlaylist(List<NexusMediaOrganizer.MediaItem> list, int idx, String engine) {
        if (list == null || list.isEmpty()) return;
        int safeIdx = Math.max(0, Math.min(idx, list.size() - 1));
        NexusMediaOrganizer.MediaItem cur = list.get(safeIdx);
        String url = cur.playableUri();
        if (url == null || url.isEmpty()) {
            toast("Ruta de archivo no disponible");
            return;
        }
        ArrayList<String> subs = App.prefs.getBoolean(PREF_AUTO_SUBS, true)
            ? NexusMediaOrganizer.findSidecarSubtitles(cur.localPath) : new ArrayList<>();

        Intent in = PlayerActivity.open(this, url, false, new HashMap<>(), subs, cur.title)
            .putExtra("mime", cur.mime)
            .putExtra("localFile", true)
            .putExtra("localKey", cur.key);

        if ("vlc".equals(engine)) {
            in.putExtra("forceEngine", "vlc").putExtra("useVlc", true);
        } else if ("exo".equals(engine)) {
            in.putExtra("forceEngine", "exo").putExtra("useVlc", false);
        } else {
            boolean useVlc = "mkv".equals(cur.ext) || "avi".equals(cur.ext) || "ts".equals(cur.ext) || "flv".equals(cur.ext);
            in.putExtra("useVlc", useVlc);
        }

        if (list.size() > 1 && App.prefs.getBoolean(PREF_AUTO_NEXT, true)) {
            ArrayList<String> urls = new ArrayList<>();
            ArrayList<String> titles = new ArrayList<>();
            for (NexusMediaOrganizer.MediaItem item : list) {
                urls.add(item.playableUri());
                titles.add(item.title);
            }
            in.putStringArrayListExtra("localPlaylistUrls", urls);
            in.putStringArrayListExtra("localPlaylistTitles", titles);
            in.putExtra("localPlaylistIdx", safeIdx);
        }
        startActivity(in);
    }

    // ==================== TAB 2: MÚSICA (ONLINE + LOCAL + ADDONS + MINI-PLAYER) ====================

    private void buildMusicTab() {
        // Music Search Bar
        LinearLayout sRow = new LinearLayout(this);
        sRow.setGravity(Gravity.CENTER_VERTICAL);
        sRow.setPadding(0, 0, 0, dp(8));

        EditText qInput = new EditText(this);
        qInput.setHint("Buscar canción, artista, Spotify, YouTube Music, SoundCloud…");
        qInput.setText(musicQuery);
        qInput.setTextColor(TEXT);
        qInput.setHintTextColor(MUTED);
        qInput.setTextSize(13.5f);
        qInput.setSingleLine(true);
        qInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        qInput.setBackground(roundedCard(CARD, BORDER, dp(12)));
        qInput.setOnEditorActionListener((v, actionId, ev) -> {
            searchMusicAsync(qInput.getText().toString());
            return true;
        });
        sRow.addView(qInput, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView goBtn = chip(v -> {
            AppAudioEngine.playTap(v);
            searchMusicAsync(qInput.getText().toString());
        });
        goBtn.setText("🔍 Buscar");
        goBtn.setTextColor(0xFF042F2E);
        goBtn.setBackground(rounded(GREEN, dp(14)));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
        glp.leftMargin = dp(6);
        sRow.addView(goBtn, glp);
        col.addView(sRow);

        // Source Filter Chips
        HorizontalScrollView srcSc = new HorizontalScrollView(this);
        srcSc.setHorizontalScrollBarEnabled(false);
        srcSc.setPadding(0, 0, 0, dp(8));
        LinearLayout srcRow = new LinearLayout(this);
        String[][] sources = {
            {"all", "🌐 Todos"},
            {"ytmusic", "▶ YouTube Music"},
            {"crunch", "⚡ Crunch (Stremio)"},
            {"flix", "🎧 Flix-Música"},
            {"soundcloud", "☁ SoundCloud"},
            {"audius", "🎵 Audius"},
            {"local", "📱 Mi Música (" + allLocalAudio.size() + ")"}
        };
        for (String[] s : sources) {
            TextView c = chip(v -> {
                AppAudioEngine.playTap(v);
                musicSourceFilter = s[0];
                if (!"local".equals(s[0]) && !musicQuery.isEmpty()) searchMusicAsync(musicQuery);
                else build();
            });
            boolean act = musicSourceFilter.equals(s[0]);
            c.setText(s[1]);
            c.setTextColor(act ? Color.WHITE : TEXT);
            c.setBackground(roundedCard(act ? ACCENT : CARD, BORDER, dp(18)));
            srcRow.addView(c);
        }
        srcSc.addView(srcRow);
        col.addView(srcSc);

        // Quick Addons Banner inside Music section
        HorizontalScrollView addonSc = new HorizontalScrollView(this);
        addonSc.setHorizontalScrollBarEnabled(false);
        addonSc.setPadding(0, 0, 0, dp(10));
        LinearLayout addonRow = new LinearLayout(this);
        for (NexusMusicEngine.MusicAddonInfo info : NexusMusicEngine.ADDON_CATALOG) {
            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.VERTICAL);
            pill.setPadding(dp(11), dp(8), dp(11), dp(8));
            pill.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(195), -2);
            alp.rightMargin = dp(8);
            pill.addView(text(info.platform + " · " + info.name, 11.5f, ACCENT_LIGHT, true));
            TextView d = text(info.description, 10.5f, MUTED, false);
            d.setMaxLines(2);
            d.setEllipsize(TextUtils.TruncateAt.END);
            pill.addView(d);
            pill.setOnClickListener(v -> showMusicAddonDialog(info));
            addonRow.addView(pill, alp);
        }
        addonSc.addView(addonRow);
        col.addView(addonSc);

        if ("local".equals(musicSourceFilter)) {
            if (allLocalAudio.isEmpty()) {
                col.addView(text("No hay canciones descargadas aún. Busca música arriba y toca ⬇ para descargarla gratis.", 13f, MUTED, false));
                return;
            }
            List<NexusMusicEngine.MusicTrack> localQueue = new ArrayList<>();
            for (NexusMediaOrganizer.MediaItem a : allLocalAudio) {
                NexusMusicEngine.MusicTrack mt = new NexusMusicEngine.MusicTrack();
                mt.id = a.key;
                mt.title = a.title;
                mt.artist = a.folderName + " · " + a.ext.toUpperCase(Locale.ROOT);
                mt.duration = NearbyMediaIndexer.formatDuration(a.durationMs);
                mt.source = "Local";
                mt.directAudioUrl = a.playableUri();
                mt.directExt = a.ext.isEmpty() ? "mp3" : a.ext;
                localQueue.add(mt);
            }
            for (int i = 0; i < localQueue.size(); i++) {
                col.addView(musicTrackCard(localQueue.get(i), localQueue, i, true));
            }
            return;
        }

        if (!musicStatus.isEmpty()) {
            TextView st = text(musicLoading ? "⏳ " + musicStatus : musicStatus, 12f, musicLoading ? ACCENT_LIGHT : MUTED, false);
            st.setPadding(0, 0, 0, dp(8));
            col.addView(st);
        }

        if (onlineTracks.isEmpty() && !musicLoading) {
            col.addView(text("Escribe un artista o canción arriba (ej: Bad Bunny, Ado, Linkin Park, Opening Anime) y presiona Buscar.", 13f, MUTED, false));
            return;
        }

        for (int i = 0; i < onlineTracks.size(); i++) {
            col.addView(musicTrackCard(onlineTracks.get(i), onlineTracks, i, false));
        }
    }

    private View musicTrackCard(NexusMusicEngine.MusicTrack t, List<NexusMusicEngine.MusicTrack> queue, int idx, boolean isLocal) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(9), dp(10), dp(9));
        boolean isCurrent = playingTrack != null && playingTrack.id.equals(t.id);
        card.setBackground(roundedCard(isCurrent ? 0x2810B981 : CARD, isCurrent ? GREEN : BORDER, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);

        ImageView icon = new ImageView(this);
        icon.setImageResource(isCurrent ? R.drawable.ic_pb_pause : R.drawable.ic_p_volume);
        icon.setColorFilter(isCurrent ? GREEN : ACCENT_LIGHT);
        icon.setPadding(dp(8), dp(8), dp(8), dp(8));
        icon.setBackground(rounded(0x1FFFFFFF, dp(18)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(38), dp(38));
        ilp.rightMargin = dp(10);
        card.addView(icon, ilp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(t.title, 13.5f, TEXT, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);
        String subTxt = (t.artist.isEmpty() ? t.source : t.artist + " · " + t.source)
            + (t.duration.isEmpty() ? "" : " · " + t.duration);
        TextView sub = text(subTxt, 11.5f, MUTED, false);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(sub);
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView playBtn = chip(v -> playMusicTrack(t, queue, idx));
        playBtn.setText(isCurrent ? "⏸" : "▶");
        playBtn.setTextColor(0xFF042F2E);
        playBtn.setBackground(rounded(GREEN, dp(14)));
        card.addView(playBtn);

        if (!isLocal) {
            TextView dlBtn = chip(v -> downloadMusicTrack(t));
            dlBtn.setText("⬇ Gratis");
            dlBtn.setTextColor(0xFF04101D);
            dlBtn.setBackground(rounded(ACCENT_LIGHT, dp(14)));
            card.addView(dlBtn);
        } else {
            TextView vlcBtn = chip(v -> {
                startActivity(PlayerActivity.open(this, t.directAudioUrl, false, new HashMap<>(), new ArrayList<>(), t.title)
                    .putExtra("mime", "audio/*")
                    .putExtra("localFile", true)
                    .putExtra("forceEngine", "vlc"));
            });
            vlcBtn.setText("LibVLC");
            card.addView(vlcBtn);
        }

        card.setOnClickListener(v -> playMusicTrack(t, queue, idx));
        return card;
    }

    private void showMusicAddonDialog(NexusMusicEngine.MusicAddonInfo info) {
        AlertDialog.Builder b = new AlertDialog.Builder(this)
            .setTitle(info.platform + " · " + info.name)
            .setMessage(info.description + "\n\nEnlace / Repo:\n" + info.installUrl + "\n\n" + info.note)
            .setNegativeButton(App.t(R.string.home_close), null)
            .setNeutralButton("Copiar enlace", (d, w) -> {
                copyText(info.installUrl);
                toast("✓ Enlace copiado: " + info.installUrl);
            });
        if (info.installableAsStremio) {
            b.setPositiveButton("Instalar en Stremio/NEXUS", (d, w) -> {
                toast("Instalando " + info.name + "…");
                App.io.execute(() -> {
                    try {
                        StremioAddons.Addon ad = StremioAddons.install(info.installUrl);
                        runOnUiThread(() -> {
                            toast("✓ " + (ad != null && !ad.name.isEmpty() ? ad.name : info.name) + " instalado y listo");
                            if ("crunch_stremio".equals(info.id)) musicSourceFilter = "crunch";
                            else if ("flix_music_stremio".equals(info.id)) musicSourceFilter = "flix";
                            build();
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> toast("Nota: " + (e.getMessage() != null ? e.getMessage() : "No se pudo conectar")));
                    }
                });
            });
        } else {
            b.setPositiveButton("Abrir página", (d, w) -> openExternalUrl(info.pageUrl));
        }
        b.show();
    }

    private void playMusicTrack(NexusMusicEngine.MusicTrack t, List<NexusMusicEngine.MusicTrack> queue, int idx) {
        if (playingTrack != null && playingTrack.id.equals(t.id) && audioPlayer != null && audioPrepared) {
            if (audioPlayer.isPlaying()) {
                audioPlayer.pause();
                AppAudioEngine.setPlaybackActive("nexus_music", false);
            } else {
                AppAudioEngine.setPlaybackActive("nexus_music", true);
                audioPlayer.start();
            }
            build();
            return;
        }
        audioQueue = new ArrayList<>(queue);
        audioQueueIdx = idx;
        playingTrack = t;
        audioPrepared = false;
        toast("Preparando audio: " + t.title + "…");
        build();

        App.io.execute(() -> {
            NexusMusicEngine.MusicTrack resolved = NexusMusicEngine.resolveAudioStream(t);
            runOnUiThread(() -> {
                if (isFinishing() || resolved == null || resolved.directAudioUrl == null || resolved.directAudioUrl.isEmpty()) {
                    toast("No se pudo obtener el audio directo; prueba otro resultado.");
                    return;
                }
                startMiniAudioUri(resolved);
            });
        });
    }

    private void startMiniAudioUri(NexusMusicEngine.MusicTrack t) {
        releaseMiniAudio();
        try {
            AppAudioEngine.setPlaybackActive("nexus_music", true);
            audioPlayer = new MediaPlayer();
            audioPlayer.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
            if (t.directAudioUrl.startsWith("file://") || t.directAudioUrl.startsWith("content://")) {
                audioPlayer.setDataSource(this, Uri.parse(t.directAudioUrl));
            } else {
                audioPlayer.setDataSource(t.directAudioUrl);
            }
            audioPlayer.setOnPreparedListener(mp -> {
                audioPrepared = true;
                mp.start();
                updateMiniPlayerUi();
            });
            audioPlayer.setOnCompletionListener(mp -> {
                if (audioLoopOne) {
                    mp.seekTo(0);
                    mp.start();
                } else if (audioQueueIdx + 1 < audioQueue.size()) {
                    playMusicTrack(audioQueue.get(audioQueueIdx + 1), audioQueue, audioQueueIdx + 1);
                } else {
                    AppAudioEngine.setPlaybackActive("nexus_music", false);
                    updateMiniPlayerUi();
                }
            });
            audioPlayer.setOnErrorListener((mp, what, extra) -> {
                // Fallback to LibVLC/ExoPlayer PlayerActivity if MediaPlayer cannot decode WebM/HLS audio!
                AppAudioEngine.setPlaybackActive("nexus_music", false);
                toast("Abriendo en motor LibVLC/ExoPlayer…");
                startActivity(PlayerActivity.open(this, t.directAudioUrl, false, new HashMap<>(), new ArrayList<>(), t.title)
                    .putExtra("mime", "audio/*")
                    .putExtra("forceEngine", "vlc"));
                return true;
            });
            audioPlayer.prepareAsync();
        } catch (Throwable ex) {
            toast("Error de reproducción: " + ex.getMessage());
        }
    }

    private void releaseMiniAudio() {
        AppAudioEngine.setPlaybackActive("nexus_music", false);
        audioPrepared = false;
        if (audioPlayer != null) {
            try { audioPlayer.stop(); } catch (Throwable ignored) { }
            try { audioPlayer.release(); } catch (Throwable ignored) { }
            audioPlayer = null;
        }
    }

    private void buildMiniPlayerCard() {
        miniBarBox = new LinearLayout(this);
        miniBarBox.setOrientation(LinearLayout.VERTICAL);
        miniBarBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        miniBarBox.setBackground(roundedCard(0xFF0E1B33, GREEN, dp(14)));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.topMargin = dp(10);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        miniTitle = text("🎵 " + playingTrack.title + (playingTrack.artist.isEmpty() ? "" : " · " + playingTrack.artist), 13f, Color.WHITE, true);
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(miniTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        miniTime = text("0:00 / 0:00", 11f, MUTED, false);
        miniTime.setPadding(dp(8), 0, 0, 0);
        top.addView(miniTime);
        miniBarBox.addView(top);

        miniSeek = new SeekBar(this);
        miniSeek.setMax(1000);
        miniSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && audioPlayer != null && audioPrepared) {
                    int dur = audioPlayer.getDuration();
                    if (dur > 0) audioPlayer.seekTo((int) (dur * (progress / 1000f)));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        miniBarBox.addView(miniSeek);

        LinearLayout btns = new LinearLayout(this);
        btns.setGravity(Gravity.CENTER_VERTICAL);

        TextView prevB = chip(v -> {
            if (audioQueueIdx > 0 && audioQueueIdx - 1 < audioQueue.size()) {
                playMusicTrack(audioQueue.get(audioQueueIdx - 1), audioQueue, audioQueueIdx - 1);
            }
        });
        prevB.setText("⏮");
        btns.addView(prevB);

        miniPlayBtn = chip(v -> {
            if (audioPlayer != null && audioPrepared) {
                if (audioPlayer.isPlaying()) {
                    audioPlayer.pause();
                    AppAudioEngine.setPlaybackActive("nexus_music", false);
                } else {
                    AppAudioEngine.setPlaybackActive("nexus_music", true);
                    audioPlayer.start();
                }
                updateMiniPlayerUi();
            }
        });
        miniPlayBtn.setTextColor(0xFF042F2E);
        miniPlayBtn.setBackground(rounded(GREEN, dp(14)));
        btns.addView(miniPlayBtn);

        TextView nextB = chip(v -> {
            if (audioQueueIdx + 1 < audioQueue.size()) {
                playMusicTrack(audioQueue.get(audioQueueIdx + 1), audioQueue, audioQueueIdx + 1);
            }
        });
        nextB.setText("⏭");
        btns.addView(nextB);

        miniLoopBtn = chip(v -> {
            audioLoopOne = !audioLoopOne;
            updateMiniPlayerUi();
        });
        btns.addView(miniLoopBtn);

        TextView proBtn = chip(v -> {
            if (playingTrack != null && !playingTrack.directAudioUrl.isEmpty()) {
                releaseMiniAudio();
                startActivity(PlayerActivity.open(this, playingTrack.directAudioUrl, false, new HashMap<>(), new ArrayList<>(), playingTrack.title)
                    .putExtra("mime", "audio/*"));
            }
        });
        proBtn.setText("🎚 Ecualizador / 300%");
        btns.addView(proBtn);

        TextView closeB = chip(v -> {
            playingTrack = null;
            releaseMiniAudio();
            build();
        });
        closeB.setText("✕");
        btns.addView(closeB);

        miniBarBox.addView(btns);
        col.addView(miniBarBox, mlp);
        updateMiniPlayerUi();
    }

    private void updateMiniPlayerUi() {
        if (miniBarBox == null || playingTrack == null) return;
        boolean playing = audioPlayer != null && audioPrepared && audioPlayer.isPlaying();
        if (miniPlayBtn != null) miniPlayBtn.setText(playing ? "⏸ Pausar" : (audioPrepared ? "▶ Sonar" : "⏳…"));
        if (miniLoopBtn != null) miniLoopBtn.setText(audioLoopOne ? "🔂 Bucle ON" : "🔁 Bucle");
        if (audioPlayer != null && audioPrepared) {
            try {
                int pos = audioPlayer.getCurrentPosition();
                int dur = audioPlayer.getDuration();
                if (dur > 0 && miniSeek != null) miniSeek.setProgress(Math.min(1000, Math.round((pos * 1000f) / dur)));
                if (miniTime != null) {
                    miniTime.setText(NearbyMediaIndexer.formatDuration(pos) + " / " + NearbyMediaIndexer.formatDuration(dur));
                }
            } catch (Throwable ignored) { }
        }
    }

    private void downloadMusicTrack(NexusMusicEngine.MusicTrack t) {
        toast("Preparando descarga de audio: " + t.title + "…");
        App.io.execute(() -> {
            NexusMusicEngine.MusicTrack res = NexusMusicEngine.resolveAudioStream(t);
            runOnUiThread(() -> {
                if (res == null || res.directAudioUrl == null || res.directAudioUrl.isEmpty()) {
                    toast("No se encontró enlace de descarga para esta canción");
                    return;
                }
                Downloads.Plan p = new Downloads.Plan();
                p.kind = res.directAudioUrl.contains(".m3u8") ? "hls" : "file";
                p.ext = res.directExt.isEmpty() ? "m4a" : res.directExt;
                String cleanName = res.title + (res.artist.isEmpty() ? "" : " - " + res.artist);
                Downloads.Item it = Downloads.enqueue(res.directAudioUrl, res.headersJson, cleanName, false, p);
                toast("⬇ Descargando música: " + it.name + "." + it.ext);
            });
        });
    }

    // ==================== TAB 3: DESCARGAR VIDEO/MÚSICA SOLO CON ENLACE ====================

    private void buildLinksTab() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(12), dp(12), dp(12));
        box.setBackground(roundedCard(CARD_HI, ACCENT, dp(14)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.bottomMargin = dp(10);

        box.addView(text("🔗 Descargar Video o Música solo con el Enlace", 15.5f, TEXT, true));
        TextView desc = text(
            "Pega cualquier URL de YouTube, YouTube Music, SoundCloud, TikTok, Vimeo, Bandcamp, HLS (.m3u8), MP4/MKV/MP3 o magnet/torrent (compatible con SendToKodi, yt-dlp_a_kodi, Offlinio e Invidious).",
            12f, MUTED, false);
        desc.setPadding(0, dp(4), 0, dp(10));
        box.addView(desc);

        EditText urlBox = new EditText(this);
        urlBox.setHint("https://youtu.be/... o soundcloud.com/... o .mp4 / magnet:");
        urlBox.setText(linkInputText);
        urlBox.setTextColor(TEXT);
        urlBox.setHintTextColor(MUTED);
        urlBox.setTextSize(13.5f);
        urlBox.setMaxLines(3);
        urlBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        urlBox.setBackground(roundedCard(BG, BORDER, dp(12)));
        urlBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { linkInputText = s.toString(); }
        });
        box.addView(urlBox);

        LinearLayout rowBtns = new LinearLayout(this);
        rowBtns.setPadding(0, dp(8), 0, 0);

        TextView pasteBtn = chip(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence txt = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (txt != null) {
                    linkInputText = txt.toString();
                    urlBox.setText(linkInputText);
                    toast("✓ Enlace pegado");
                }
            }
        });
        pasteBtn.setText("📋 Pegar");
        rowBtns.addView(pasteBtn);

        TextView goBtn = chip(v -> {
            AppAudioEngine.playBoost(v);
            analyzeUrlAsync(urlBox.getText().toString());
        });
        goBtn.setText(linkAnalyzing ? "⏳ Analizando…" : "⚡ Analizar y Descargar");
        goBtn.setTextColor(0xFF042F2E);
        goBtn.setBackground(rounded(GREEN, dp(14)));
        rowBtns.addView(goBtn);

        TextView dlScreenBtn = chip(v -> startActivity(new Intent(this, DownloadsActivity.class)));
        dlScreenBtn.setText("📥 Cola");
        rowBtns.addView(dlScreenBtn);

        box.addView(rowBtns);
        col.addView(box, blp);

        // Resolved Result Card
        if (linkAnalyzing) {
            col.addView(text("⏳ Extrayendo calidades, audio M4A/MP3 y streams directos…", 13f, ACCENT_LIGHT, true));
        } else if (resolvedLink != null) {
            LinearLayout resCard = new LinearLayout(this);
            resCard.setOrientation(LinearLayout.VERTICAL);
            resCard.setPadding(dp(12), dp(12), dp(12), dp(12));
            resCard.setBackground(roundedCard(CARD, GREEN, dp(14)));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = dp(12);

            resCard.addView(text(resolvedLink.title.isEmpty() ? "Resultado" : resolvedLink.title, 15f, TEXT, true));
            resCard.addView(text("Extractor: " + resolvedLink.extractor, 11.5f, ACCENT_LIGHT, false));

            if (!resolvedLink.error.isEmpty()) {
                TextView errTv = text("⚠ " + resolvedLink.error, 12.5f, 0xFFFCA5A5, false);
                errTv.setPadding(0, dp(6), 0, 0);
                resCard.addView(errTv);
            } else {
                for (NexusLinkDownloader.DownloadOption opt : resolvedLink.streams) {
                    LinearLayout row = new LinearLayout(this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(10), dp(8), dp(8), dp(8));
                    row.setBackground(roundedCard(BG, BORDER, dp(10)));
                    LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, -2);
                    olp.topMargin = dp(6);

                    TextView lbl = text((opt.isAudioOnly ? "🎵 " : opt.isTorrent ? "🧲 " : "🎬 ") + opt.label, 12.5f, TEXT, true);
                    row.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1f));

                    if (!opt.isTorrent) {
                        TextView playOpt = chip(v -> {
                            Intent pin = PlayerActivity.open(this, opt.url, opt.isDash, new HashMap<>(), new ArrayList<>(), resolvedLink.title);
                            if (opt.audioUrl != null && !opt.audioUrl.isEmpty()) pin.putExtra("ytAudioUrl", opt.audioUrl);
                            if (opt.isAudioOnly) pin.putExtra("mime", "audio/*");
                            startActivity(pin);
                        });
                        playOpt.setText("▶");
                        row.addView(playOpt);
                    }

                    TextView dlOpt = chip(v -> enqueueResolvedOption(resolvedLink.title, opt));
                    dlOpt.setText("⬇ Descargar");
                    dlOpt.setTextColor(0xFF042F2E);
                    dlOpt.setBackground(rounded(GREEN, dp(12)));
                    row.addView(dlOpt);

                    resCard.addView(row, olp);
                }
            }
            col.addView(resCard, rlp);
        }

        // Link Addons Directory Cards
        TextView addHead = text("🧩 Addons Integrados para Descargar por Enlace (Stremio · Kodi · CloudStream)", 14f, ACCENT_LIGHT, true);
        addHead.setPadding(0, dp(6), 0, dp(8));
        col.addView(addHead);

        for (NexusLinkDownloader.LinkAddonInfo la : NexusLinkDownloader.LINK_ADDON_CATALOG) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackground(roundedCard(CARD, BORDER, dp(12)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);

            card.addView(text(la.platform + " · " + la.name, 14f, TEXT, true));
            card.addView(text(la.description, 12f, MUTED, false));
            TextView urlTv = text(la.pageUrl, 11f, ACCENT_LIGHT, false);
            urlTv.setPadding(0, dp(4), 0, dp(4));
            card.addView(urlTv);
            card.addView(text(la.note, 11f, GREEN, false));

            LinearLayout actRow = new LinearLayout(this);
            actRow.setPadding(0, dp(6), 0, 0);
            TextView copyB = chip(v -> {
                copyText(la.pageUrl);
                toast("✓ Enlace copiado");
            });
            copyB.setText("📋 Copiar enlace");
            actRow.addView(copyB);

            TextView openB = chip(v -> openExternalUrl(la.extraUrl));
            openB.setText("🌐 Abrir");
            actRow.addView(openB);
            card.addView(actRow);
            col.addView(card, lp);
        }
    }

    private void enqueueResolvedOption(String title, NexusLinkDownloader.DownloadOption opt) {
        String name = (title == null || title.isEmpty()) ? "NEXUS_Descarga" : title;
        if (opt.isTorrent) {
            Downloads.Item it = Downloads.enqueueTorrent(name, opt.url, opt.infoHash, 0);
            toast("🧲 Torrent iniciado: " + it.name);
        } else if (opt.audioUrl != null && !opt.audioUrl.isEmpty()) {
            Downloads.Item it = Downloads.enqueueAv(opt.url, opt.audioUrl, opt.headersJson, name, opt.height, opt.ext);
            toast("⬇ Descargando Video+Audio: " + it.name + "." + it.ext);
        } else {
            Downloads.Plan p = new Downloads.Plan();
            p.kind = opt.isDash ? "dash" : (opt.url.toLowerCase(Locale.ROOT).contains(".m3u8") ? "hls" : "file");
            p.ext = opt.ext.isEmpty() ? "mp4" : opt.ext;
            p.height = opt.height;
            Downloads.Item it = Downloads.enqueue(opt.url, opt.headersJson, name, opt.isDash, p);
            toast("⬇ Agregado a Descargas: " + it.name + "." + it.ext);
        }
        AppAudioEngine.playUnlock(col);
    }

    // ==================== TAB 4: PC PRO OPTIONS & FULL ADDONS ====================

    private void buildPcProTab() {
        col.addView(text("🧰 Opciones Avanzadas de Reproductor de PC", 16f, TEXT, true));
        TextView sub = text("Control total sobre motores LibVLC & ExoPlayer, listas automáticas y subtítulos de carpeta.", 12f, MUTED, false);
        sub.setPadding(0, dp(2), 0, dp(10));
        col.addView(sub);

        addToggleCard("⚙ Motor de Reproducción Predeterminado",
            "Auto (LibVLC para MKV/AVI/HEVC y ExoPlayer para MP4/HLS) o fuerza uno fijo.",
            "auto".equals(preferredEngine) ? "Automático" : "vlc".equals(preferredEngine) ? "LibVLC" : "ExoPlayer",
            this::cycleEnginePreference);

        boolean autoNext = App.prefs.getBoolean(PREF_AUTO_NEXT, true);
        addToggleCard("⏭ Auto-reproducir siguiente capítulo de la serie/carpeta",
            "Al terminar el capítulo 1, salta automáticamente al 2, 3, 4… igual que VLC/PotPlayer en PC.",
            autoNext ? "ON" : "OFF", () -> {
                App.prefs.edit().putBoolean(PREF_AUTO_NEXT, !autoNext).apply();
                build();
            });

        boolean autoSubs = App.prefs.getBoolean(PREF_AUTO_SUBS, true);
        addToggleCard("💬 Cargar subtítulos locales (.srt / .ass / .vtt) automáticamente",
            "Detecta archivos de subtítulos con el mismo nombre en la carpeta del video sin buscarlos a mano.",
            autoSubs ? "ON" : "OFF", () -> {
                App.prefs.edit().putBoolean(PREF_AUTO_SUBS, !autoSubs).apply();
                build();
            });

        boolean hasAllFiles = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
        addToggleCard("🔓 Acceso a todos los archivos (MANAGE_EXTERNAL_STORAGE)",
            "Permite indexar todas las carpetas, series descargadas y subtítulos en memoria interna y SD.",
            hasAllFiles ? "ACTIVADO ✓" : "Activar ahora", this::openAllFilesPermission);

        addToggleCard("🧩 Gestor Completo de Addons (Stremio / Kodi / CloudStream / Aniyomi / Seanime)",
            "Abre el catálogo completo de repositorios y extensiones instalables en 1 toque.",
            "Abrir Hub →", () -> startActivity(new Intent(this, AddonsActivity.class)));

        addToggleCard("📡 Enviar Videos/Música por Wi-Fi & Bluetooth (3x Turbo)",
            "Comparte carpetas o capítulos completos con otros dispositivos.",
            "Abrir Envío →", () -> startActivity(new Intent(this, NearbyShareActivity.class)));

        TextView mHead = text("🎵 Catálogo Completo de Addons Musicales (Stremio · Kodi · CloudStream · Aniyomi/Metrolist)", 14.5f, ACCENT_LIGHT, true);
        mHead.setPadding(0, dp(12), 0, dp(8));
        col.addView(mHead);

        for (NexusMusicEngine.MusicAddonInfo info : NexusMusicEngine.ADDON_CATALOG) {
            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setPadding(dp(12), dp(10), dp(12), dp(10));
            c.setBackground(roundedCard(CARD, BORDER, dp(12)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(7);
            c.addView(text(info.platform + " · " + info.name, 13.5f, TEXT, true));
            c.addView(text(info.description, 12f, MUTED, false));
            c.addView(text(info.installUrl, 11f, GREEN, false));
            c.setOnClickListener(v -> showMusicAddonDialog(info));
            col.addView(c, lp);
        }
    }

    private void addToggleCard(String title, String sub, String val, Runnable onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(11), dp(12), dp(11));
        card.setBackground(roundedCard(CARD, BORDER, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(7);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.addView(text(title, 13.5f, TEXT, true));
        info.addView(text(sub, 11.5f, MUTED, false));
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView v = chip(view -> {
            AppAudioEngine.playTap(view);
            onClick.run();
        });
        v.setText(val);
        card.addView(v);
        card.setOnClickListener(view -> {
            AppAudioEngine.playTap(view);
            onClick.run();
        });
        col.addView(card, lp);
    }

    private void openAllFilesPermission() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
                return;
            } catch (Exception ignored) { }
        }
        requestMissingPermissions(true);
    }

    private void copyText(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("nexus_url", s));
    }

    private void openExternalUrl(String url) {
        if (url == null || url.isEmpty()) return;
        startActivity(WebActivity.open(this, "NEXUS Web", url, url).putExtra("showUrlBar", true));
    }
}
