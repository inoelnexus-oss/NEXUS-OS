package me.champdev.weblock;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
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
 * NEXUS Player — Reproductor Offline Ligero (ExoPlayer/Media3 + Reproductores externos),
 * Organizador Inteligente (Serie Reciente + Capítulos 1,2,3…, Carpetas, Fecha, Nombre, Tamaño),
 * y Hub de Música en Línea/Offline (Stremio Crunch/Flix-Music, Kodi, CloudStream, SoundCloud, Audius).
 */
public class NexusPlayerActivity extends Home {

    private static final String PREF_SORT = "nexus_player_sort_mode";
    private static final String PREF_VIEW_FOLDERS = "nexus_player_view_folders";
    private static final String PREF_ENGINE = "nexus_player_engine"; // legacy pref kept for compatibility
    private static final String PREF_AUTO_SUBS = "nexus_player_auto_subs";
    private static final String PREF_AUTO_NEXT = "nexus_player_auto_next";

    private static final int TAB_VIDEOS = 0;
    private static final int TAB_MUSIC = 1;
    private static final int TAB_PC_PRO = 2;

    private static final int REQ_PICK_COVER = 4101;
    private static final int REQ_IMPORT_LRC = 4102;
    private static final int REQ_PICK_SAF_FOLDER = 4103;

    private int activeTab = TAB_VIDEOS;
    private int sortMode = NexusMediaOrganizer.SORT_SERIES_DATE_NAME;
    private boolean folderView;
    private String selectedFolderPath = ""; // empty = list of folders
    private String videoFilter = "all"; // "all", "unwatched", "resume", "series"
    private String videoSearch = "";
    private String preferredEngine = "exo";

    private final List<NexusMediaOrganizer.MediaItem> allVideos = new ArrayList<>();
    private final List<NexusMediaOrganizer.MediaItem> allLocalAudio = new ArrayList<>();
    private final Map<String, LocalMediaMeta.TrackMetadata> localMetaCache = new HashMap<>();
    private boolean scanningMedia;

    // Music Online & Lark Library State
    private String musicQuery = "";
    private String musicSourceFilter = "all"; // "all", "local", "favs", "playlists", "artists", "crunch", "flix", "soundcloud", "audius"
    private String selectedArtistFilter = "";
    private String selectedPlaylistId = "";
    private int lastScannedDlVersion = -1;
    private long lastMediaScanMs = 0L;
    private static final long MEDIA_CACHE_STALE_MS = 5L * 60_000L;
    private static final String MEDIA_CACHE_FILE = "nexus_media_cache.json";
    private boolean musicLoading;
    private String musicStatus = "";
    private final List<NexusMusicEngine.MusicTrack> onlineTracks = new ArrayList<>();

    // Lark Stage + UI Sync to Background NexusMusicService
    private LarkMusicSheet larkSheet;
    private NexusMusicEngine.MusicTrack pendingPickerTrack;

    private SeekBar miniSeek;
    private ImageView miniCover;
    private TextView miniTitle, miniSub, miniTime, miniPlayBtn;
    private LinearLayout miniBarBox;
    private final Runnable miniTick = new Runnable() {
        @Override public void run() {
            updateMiniPlayerUi();
            if (larkSheet != null) larkSheet.tick();
            if (!scanningMedia && lastScannedDlVersion != Downloads.version) {
                refreshLocalMedia();
            }
            if (col != null) col.postDelayed(this, 500);
        }
    };

    private final NexusMusicService.Listener musicServiceListener = new NexusMusicService.Listener() {
        @Override public void onMusicStateChanged() {
            if (isFinishing()) return;
            updateMiniPlayerUi();
            if (larkSheet != null) larkSheet.invalidateTrackVisuals();
            if (miniBarBox == null && NexusMusicService.currentTrack() != null) {
                build();
            }
        }
        @Override public void onMusicToast(String msg) {
            if (!isFinishing() && msg != null && !msg.isEmpty()) toast(msg);
        }
        @Override public void onFallbackExternalPlayer(NexusMusicEngine.MusicTrack track) {
            if (isFinishing() || track == null) return;
            PlayerChooser.showEngineDialog(
                NexusPlayerActivity.this,
                track.directAudioUrl,
                track.title,
                0L,
                "Este audio necesita un motor compatible. Descarga VLC o FFmpeg desde Módulos.",
                null
            );
        }
    };


    // Thumbnails & Covers Cache
    private final LruCache<String, Bitmap> thumbCache = new LruCache<>(72);
    private final LruCache<String, Bitmap> coverCache = new LruCache<>(80);
    private final ExecutorService thumbPool = Executors.newFixedThreadPool(2);

    private final LarkMusicSheet.Bridge larkBridge = new LarkMusicSheet.Bridge() {
        @Override public NexusMusicEngine.MusicTrack currentTrack() { return NexusMusicService.currentTrack(); }
        @Override public boolean isPlaying() { return NexusMusicService.isPlaying(); }
        @Override public boolean isPrepared() { return NexusMusicService.isPrepared(); }
        @Override public int currentPosMs() { return NexusMusicService.currentPosMs(); }
        @Override public int durationMs() { return NexusMusicService.durationMs(); }
        @Override public void seekToMs(int ms) { NexusMusicService.seekToMs(ms); }
        @Override public void togglePlayPause() { NexusMusicService.togglePlayPause(NexusPlayerActivity.this); }
        @Override public void playPrev() { NexusMusicService.playPrev(NexusPlayerActivity.this); }
        @Override public void playNext() { NexusMusicService.playNext(NexusPlayerActivity.this, true); }
        @Override public LocalAudioFx audioFx() { return NexusMusicService.audioFx(); }
        @Override public float playbackSpeed() { return NexusMusicService.playbackSpeed(); }
        @Override public void setPlaybackSpeed(float speed) { NexusMusicService.setPlaybackSpeed(speed); }
        @Override public int repeatMode() { return NexusMusicService.repeatMode(); }
        @Override public void cycleRepeatMode() { NexusMusicService.cycleRepeatMode(); }
        @Override public boolean isShuffle() { return NexusMusicService.isShuffle(); }
        @Override public void toggleShuffle() { NexusMusicService.toggleShuffle(); }
        @Override public int abStartMs() { return NexusMusicService.abStartMs(); }
        @Override public int abEndMs() { return NexusMusicService.abEndMs(); }
        @Override public void handleAbTap() { NexusMusicService.cycleAbLoopPoint(); }
        @Override public long sleepRemainingMs() { return NexusMusicService.sleepRemainingMs(); }
        @Override public void openSleepTimerDialog() { showSleepTimerDialog(); }
        @Override public List<NexusMusicEngine.MusicTrack> queue() { return NexusMusicService.queue(); }
        @Override public int queueIndex() { return NexusMusicService.queueIndex(); }
        @Override public void playQueueIndex(int idx) {
            List<NexusMusicEngine.MusicTrack> q = NexusMusicService.queue();
            if (idx >= 0 && idx < q.size()) playMusicTrack(q.get(idx), q, idx);
        }
        @Override public void pickCover(NexusMusicEngine.MusicTrack track) { launchCoverPicker(track); }
        @Override public void importLyrics(NexusMusicEngine.MusicTrack track) { launchLyricsPicker(track); }
        @Override public void searchOnlineLyrics(NexusMusicEngine.MusicTrack track) { fetchLyricsOnlineForTrack(track); }
        @Override public void searchOnlineCover(NexusMusicEngine.MusicTrack track) { fetchCoverOnlineForTrack(track); }
        @Override public void loadTrackCover(NexusMusicEngine.MusicTrack track, int maxDimPx, java.util.function.Consumer<Bitmap> cb) {
            loadTrackCoverAsync(track, maxDimPx, cb);
        }
        @Override public boolean isLiveStream() { return NexusMusicService.isLiveStream(); }
        @Override public List<NexusMusicEngine.AudioCandidate> activeCandidates() { return NexusMusicService.activeCandidates(); }
        @Override public int activeCandidateIndex() { return NexusMusicService.activeCandidateIndex(); }
        @Override public void switchCandidate(int idx) { NexusMusicService.switchCandidate(NexusPlayerActivity.this, idx); }
        @Override public void onTrackMetaUpdated() { build(); }
        @Override public void downloadCurrent() {
            NexusMusicEngine.MusicTrack cur = NexusMusicService.currentTrack();
            if (cur != null) downloadMusicTrack(cur);
        }
    };

    @Override boolean tabs() { return false; }

    @Override protected void onCreate(Bundle state) {
        sortMode = App.prefs.getInt(PREF_SORT, NexusMediaOrganizer.SORT_SERIES_DATE_NAME);
        folderView = App.prefs.getBoolean(PREF_VIEW_FOLDERS, false);
        preferredEngine = App.prefs.getString(PREF_ENGINE, "auto");
        activeTab = getIntent().getIntExtra("tab", TAB_VIDEOS);
        if (activeTab < TAB_VIDEOS || activeTab > TAB_PC_PRO) activeTab = TAB_VIDEOS;
        larkSheet = new LarkMusicSheet(this, larkBridge);
        loadMediaCacheSync();
        super.onCreate(state);
        NexusMusicEngine.ensureMusicAddonsSeeded();
        boolean cacheStale = allVideos.isEmpty() && allLocalAudio.isEmpty()
            || (System.currentTimeMillis() - lastMediaScanMs) > MEDIA_CACHE_STALE_MS
            || lastScannedDlVersion != Downloads.version;
        if (cacheStale) {
            refreshLocalMedia(false);
        }
        if (activeTab == TAB_MUSIC && onlineTracks.isEmpty()) {
            loadTrendingMusicAsync();
        }
        if (getIntent().getBooleanExtra("openLark", false) && NexusMusicService.currentTrack() != null) {
            col.post(() -> larkSheet.showNowPlaying());
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra("tab")) {
            activeTab = intent.getIntExtra("tab", activeTab);
            if (activeTab < TAB_VIDEOS || activeTab > TAB_PC_PRO) activeTab = TAB_VIDEOS;
            build();
        }
        if (intent != null && intent.getBooleanExtra("openLark", false) && NexusMusicService.currentTrack() != null && larkSheet != null) {
            larkSheet.showNowPlaying();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        NexusMusicService.addListener(musicServiceListener);
        if (col != null) {
            col.removeCallbacks(miniTick);
            col.post(miniTick);
        }
        boolean needsRescan = lastScannedDlVersion != Downloads.version
            || (allVideos.isEmpty() && allLocalAudio.isEmpty())
            || (System.currentTimeMillis() - lastMediaScanMs) > MEDIA_CACHE_STALE_MS;
        if (!scanningMedia && needsRescan) {
            refreshLocalMedia(false);
        }
    }

    @Override protected void onPause() {
        NexusMusicService.removeListener(musicServiceListener);
        if (col != null) col.removeCallbacks(miniTick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        NexusMusicService.removeListener(musicServiceListener);
        if (larkSheet != null) larkSheet.dismiss();
        try { thumbPool.shutdownNow(); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri picked = data.getData();

        if (req == REQ_PICK_SAF_FOLDER) {
            int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            if ((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
                flags |= Intent.FLAG_GRANT_READ_URI_PERMISSION;
            }
            try {
                getContentResolver().takePersistableUriPermission(picked, flags);
                toast("✓ Carpeta vinculada; escaneando…");
                refreshLocalMedia();
            } catch (Throwable t) {
                toast("No se pudo vincular la carpeta: " + t.getMessage());
            }
            return;
        }

        final NexusMusicEngine.MusicTrack target = pendingPickerTrack != null ? pendingPickerTrack : NexusMusicService.currentTrack();
        pendingPickerTrack = null;
        if (target == null) return;
        final String trackKey = LocalMediaMeta.safeTrackKey(target);

        if (req == REQ_PICK_COVER) {
            toast("Guardando carátula personalizada…");
            App.io.execute(() -> {
                File saved = LocalMediaMeta.saveCustomCoverFromUri(this, trackKey, picked);
                boolean embeddedMp3 = false;
                if (saved != null && Id3TagWriter.isMp3Target(target.localPath, target.directExt)) {
                    try (java.io.FileInputStream fis = new java.io.FileInputStream(saved)) {
                        byte[] jpg = new byte[(int) saved.length()];
                        int off = 0, r;
                        while (off < jpg.length && (r = fis.read(jpg, off, jpg.length - off)) > 0) off += r;
                        Id3TagWriter.TagPatch p = new Id3TagWriter.TagPatch();
                        p.coverBytes = jpg;
                        p.coverMime = "image/jpeg";
                        embeddedMp3 = Id3TagWriter.writePatch(this, target.localPath, target.directAudioUrl, p);
                    } catch (Throwable ignored) { }
                }
                final boolean didEmbed = embeddedMp3;
                runOnUiThread(() -> {
                    if (saved != null) {
                        coverCache.remove(trackKey);
                        coverCache.remove(trackKey + "@600");
                        NexusMusicService.refreshArtworkAsync(this, target);
                        toast(didEmbed ? "✓ Carátula guardada e incrustada en el MP3" : "✓ Carátula actualizada");
                        if (larkSheet != null) larkSheet.invalidateTrackVisuals();
                        build();
                    } else {
                        toast("No se pudo procesar la imagen");
                    }
                });
            });
        } else if (req == REQ_IMPORT_LRC) {
            App.io.execute(() -> {
                String text = LocalMediaMeta.readTextFromUri(this, picked);
                if (text != null && !text.trim().isEmpty()) {
                    LocalMediaMeta.saveCustomLyrics(trackKey, text);
                    if (Id3TagWriter.isMp3Target(target.localPath, target.directExt)) {
                        Id3TagWriter.TagPatch p = new Id3TagWriter.TagPatch();
                        p.lyrics = text;
                        Id3TagWriter.writePatch(this, target.localPath, target.directAudioUrl, p);
                    }
                }
                runOnUiThread(() -> {
                    if (text != null && !text.trim().isEmpty()) {
                        toast("✓ Letra importada correctamente");
                        if (larkSheet != null) larkSheet.invalidateTrackVisuals();
                    } else {
                        toast("Archivo de letra vacío o ilegible");
                    }
                });
            });
        }
    }

    private void refreshLocalMedia() {
        refreshLocalMedia(false);
    }

    private void refreshLocalMedia(boolean userRequested) {
        if (scanningMedia) return;
        scanningMedia = true;
        if (userRequested) toast("↻ Escaneando archivos…");
        final int dlVer = Downloads.version;
        App.io.execute(() -> {
            List<NexusMediaOrganizer.MediaItem> vids = NexusMediaOrganizer.scanAllVideos(this);
            List<NexusMediaOrganizer.MediaItem> auds = NexusMediaOrganizer.scanAllAudio(this);
            Map<String, LocalMediaMeta.TrackMetadata> metaMap = new HashMap<>();
            for (NexusMediaOrganizer.MediaItem a : auds) {
                LocalMediaMeta.TrackMetadata m = LocalMediaMeta.extractLocalMetadata(this, a.localPath, a.uriString, a.key, a.title);
                metaMap.put(a.key, m);
            }
            long now = System.currentTimeMillis();
            saveMediaCacheSync(vids, auds, now, dlVer);
            runOnUiThread(() -> {
                scanningMedia = false;
                lastScannedDlVersion = dlVer;
                lastMediaScanMs = now;
                allVideos.clear();
                allVideos.addAll(vids);
                allLocalAudio.clear();
                allLocalAudio.addAll(auds);
                localMetaCache.clear();
                localMetaCache.putAll(metaMap);
                if (userRequested && !isFinishing()) {
                    toast("✓ " + vids.size() + " videos · " + auds.size() + " audios");
                }
                if (!isFinishing()) build();
            });
        });
    }

    private File mediaCacheFile() {
        return new File(getFilesDir(), MEDIA_CACHE_FILE);
    }

    private boolean mediaEntryStillExists(NexusMediaOrganizer.MediaItem m) {
        if (m == null) return false;
        if (m.localPath != null && !m.localPath.isEmpty()) {
            File f = new File(m.localPath);
            return f.exists() && f.length() > 0L;
        }
        return m.uriString != null && !m.uriString.isEmpty();
    }

    private void loadMediaCacheSync() {
        File f = mediaCacheFile();
        if (!f.isFile() || f.length() < 10L) return;
        try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
            String raw = Sites.readAll(fis);
            org.json.JSONObject root = new org.json.JSONObject(raw);
            lastMediaScanMs = root.optLong("scannedAt", 0L);
            lastScannedDlVersion = root.optInt("dlVer", -1);
            org.json.JSONArray va = root.optJSONArray("videos");
            allVideos.clear();
            if (va != null) {
                for (int i = 0; i < va.length(); i++) {
                    NexusMediaOrganizer.MediaItem m = mediaFromJson(va.optJSONObject(i));
                    if (mediaEntryStillExists(m)) allVideos.add(m);
                }
            }
            org.json.JSONArray aa = root.optJSONArray("audios");
            allLocalAudio.clear();
            if (aa != null) {
                for (int i = 0; i < aa.length(); i++) {
                    NexusMediaOrganizer.MediaItem m = mediaFromJson(aa.optJSONObject(i));
                    if (mediaEntryStillExists(m)) allLocalAudio.add(m);
                }
            }
        } catch (Throwable ignored) { }
    }

    private void saveMediaCacheSync(List<NexusMediaOrganizer.MediaItem> vids, List<NexusMediaOrganizer.MediaItem> auds, long scannedAt, int dlVer) {
        try {
            org.json.JSONObject root = new org.json.JSONObject();
            root.put("scannedAt", scannedAt);
            root.put("dlVer", dlVer);
            org.json.JSONArray va = new org.json.JSONArray();
            for (NexusMediaOrganizer.MediaItem m : vids) va.put(mediaToJson(m));
            org.json.JSONArray aa = new org.json.JSONArray();
            for (NexusMediaOrganizer.MediaItem m : auds) aa.put(mediaToJson(m));
            root.put("videos", va);
            root.put("audios", aa);
            File f = mediaCacheFile();
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
                fos.write(root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) { }
    }

    private static org.json.JSONObject mediaToJson(NexusMediaOrganizer.MediaItem m) {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            o.put("key", m.key);
            o.put("title", m.title);
            o.put("fileName", m.fileName);
            o.put("folderName", m.folderName);
            o.put("folderPath", m.folderPath);
            o.put("seriesKey", m.seriesKey);
            o.put("seasonNum", m.seasonNum);
            o.put("episodeNum", m.episodeNum);
            o.put("ext", m.ext);
            o.put("mime", m.mime);
            o.put("size", m.size);
            o.put("modifiedMs", m.modifiedMs);
            o.put("durationMs", m.durationMs);
            o.put("width", m.width);
            o.put("height", m.height);
            o.put("uriString", m.uriString);
            o.put("localPath", m.localPath);
            o.put("sourceBadge", m.sourceBadge);
            o.put("artist", m.artist);
            o.put("album", m.album);
            o.put("isAudio", m.isAudio);
        } catch (Throwable ignored) { }
        return o;
    }

    private static NexusMediaOrganizer.MediaItem mediaFromJson(org.json.JSONObject o) {
        if (o == null) return null;
        NexusMediaOrganizer.MediaItem m = new NexusMediaOrganizer.MediaItem();
        m.key = o.optString("key", "");
        m.title = o.optString("title", "");
        m.fileName = o.optString("fileName", "");
        m.folderName = o.optString("folderName", "Interno");
        m.folderPath = o.optString("folderPath", "");
        m.seriesKey = o.optString("seriesKey", "");
        m.seasonNum = o.optInt("seasonNum", Integer.MAX_VALUE);
        m.episodeNum = o.optInt("episodeNum", Integer.MAX_VALUE);
        m.ext = o.optString("ext", "");
        m.mime = o.optString("mime", "video/*");
        m.size = o.optLong("size", 0L);
        m.modifiedMs = o.optLong("modifiedMs", 0L);
        m.durationMs = o.optLong("durationMs", 0L);
        m.width = o.optInt("width", 0);
        m.height = o.optInt("height", 0);
        m.uriString = o.optString("uriString", "");
        m.localPath = o.optString("localPath", "");
        m.sourceBadge = o.optString("sourceBadge", "");
        m.artist = o.optString("artist", "");
        m.album = o.optString("album", "");
        m.isAudio = o.optBoolean("isAudio", false);
        return m;
    }

    private void loadTrendingMusicAsync() {
        loadMoodOrRadioAsync("trending", "Tendencias musicales listas (Audio directo sin cortes)");
    }

    private void loadMoodOrRadioAsync(String moodKey, String doneLabel) {
        musicLoading = true;
        musicStatus = "radio".equals(moodKey)
            ? "Sintonizando emisoras de Radio 24/7 en vivo…"
            : "Cargando música gratis de Audius y catálogo online…";
        if (col != null) build();
        App.io.execute(() -> {
            List<NexusMusicEngine.MusicTrack> list = NexusMusicEngine.fetchMoodOrRadio(moodKey);
            runOnUiThread(() -> {
                musicLoading = false;
                onlineTracks.clear();
                onlineTracks.addAll(list);
                musicStatus = list.isEmpty() ? "Busca cualquier canción o artista arriba." : doneLabel;
                if (col != null && !isFinishing() && activeTab == TAB_MUSIC) build();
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
        musicStatus = "Buscando \"" + musicQuery + "\" en Audius, SoundCloud, Crunch, Flix-Música y Archive…";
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
            (PlayerChooser.isVlcInstalled(this) ? "ExoPlayer / VLC" : "ExoPlayer")
                + " · " + allVideos.size() + " videos · " + allLocalAudio.size() + " audios",
            sp(11.5f, 10.5f), MUTED, false);
        titleBox.addView(titleTv);
        titleBox.addView(subTv);
        top.addView(titleBox, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView scanBtn = chip(v -> {
            AppAudioEngine.playTap(v);
            refreshLocalMedia(true);
        });
        scanBtn.setText(scanningMedia ? "⏳" : "↻");
        scanBtn.setContentDescription("Recargar y escanear archivos");
        scanBtn.setTextColor(0xFF7DD3FC);
        scanBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(18)));
        top.addView(scanBtn);

        TextView engBtn = chip(v -> {
            AppAudioEngine.playTap(v);
            openExternalPlayersCatalog();
        });
        boolean hasLibVlc = OnDemandModules.isInstalled(this, OnDemandModules.MOD_LIBVLC);
        engBtn.setText(hasLibVlc ? "✓ VLC" : "⬇ Módulos");
        engBtn.setTextColor(hasLibVlc ? GREEN : 0xFF7DD3FC);
        engBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(18)));
        top.addView(engBtn);
        col.addView(top);

        // 3 Main Tabs
        HorizontalScrollView tabSc = new HorizontalScrollView(this);
        tabSc.setHorizontalScrollBarEnabled(false);
        tabSc.setPadding(0, 0, 0, dp(10));
        LinearLayout tabRow = new LinearLayout(this);
        String[] tabNames = {
            "🎬 Videos (" + allVideos.size() + ")",
            "🎵 Música",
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
        else buildPcProTab();

        if (NexusMusicService.currentTrack() != null) buildMiniPlayerCard();

        if (App.tv && firstCard != null && !skipFocus && !firstCard.requestFocus()) col.post(firstCard::requestFocus);
    }

    private void openExternalPlayersCatalog() {
        startActivity(NexusComposeActivity.open(this, NexusComposeActivity.TAB_MODULES));
    }

    // ==================== TAB 1: VIDEOS OFFLINE (EXOPLAYER + REPRODUCTORES EXTERNOS) ====================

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

        TextView safChip = chip(v -> {
            AppAudioEngine.playTap(v);
            launchSafFolderPicker();
        });
        safChip.setText("📁+ Carpeta");
        safChip.setTextColor(ACCENT_LIGHT);
        safChip.setBackground(roundedCard(CARD, ACCENT_LIGHT, dp(18)));
        ctrlRow.addView(safChip);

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
            TextView tip = text("Descarga series/videos desde NEXUS, activa 'Acceso a todos los archivos' o selecciona una carpeta SAF.", 12.5f, MUTED, false);
            tip.setPadding(0, dp(6), 0, dp(4));
            empty.addView(tip);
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
        boolean hasLibVlc = OnDemandModules.isInstalled(this, OnDemandModules.MOD_LIBVLC);
        String[] opts = {
            "ExoPlayer (Hardware)",
            hasLibVlc ? "VLC (Integrado)" : "Descargar VLC (Módulos)",
            "Transmitir a TV",
            "Enviar por Wi-Fi / BT",
            "Info técnica",
            "Eliminar"
        };
        new AlertDialog.Builder(this)
            .setTitle(m.title)
            .setItems(opts, (d, w) -> {
                if (w == 0) playPlaylist(playlist, idx, "exo");
                else if (w == 1) {
                    if (hasLibVlc) LibVlcPlayerActivity.open(this, m.playableUri(), m.title, 0L);
                    else startActivity(NexusComposeActivity.open(this, NexusComposeActivity.TAB_MODULES));
                }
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
        boolean rare = ExternalPlayers.isRareCodecOrExtension(m.playableUri());
        sb.append("Motor recomendado: ").append(rare ? "VLC (Integrado)" : "ExoPlayer (Hardware)");
        boolean hasVlc = PlayerChooser.isVlcInstalled(this);
        new AlertDialog.Builder(this)
            .setTitle("ℹ Mediainfo PC")
            .setMessage(sb.toString())
            .setPositiveButton("ExoPlayer", (d, w) -> playSingle(m, "exo"))
            .setNeutralButton(hasVlc ? "VLC" : "Módulos", (d, w) -> {
                if (hasVlc) LibVlcPlayerActivity.open(this, m.playableUri(), m.title, 0L);
                else openExternalPlayersCatalog();
            })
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

    /** Abre cualquier archivo descargado o local a través de Nexus Player con subtítulos locales y motor óptimo. */
    static void openLocalFile(android.content.Context c, String uri, String title, String mime, String localPath) {
        if (c == null || uri == null || uri.trim().isEmpty()) return;
        String cleanUri = uri.trim();
        if (cleanUri.startsWith("/")) {
            File f = new File(cleanUri);
            if (!f.exists() || f.length() <= 0L) {
                android.widget.Toast.makeText(c, App.t(R.string.dl_file_missing), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            cleanUri = Uri.fromFile(f).toString();
        } else if (cleanUri.startsWith("file://")) {
            try {
                String p = Uri.parse(cleanUri).getPath();
                if (p != null && !p.isEmpty()) {
                    File f = new File(p);
                    if (!f.exists() || f.length() <= 0L) {
                        android.widget.Toast.makeText(c, App.t(R.string.dl_file_missing), android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                }
            } catch (Throwable ignored) { }
        }
        String safeTitle = (title == null || title.trim().isEmpty()) ? "Video local" : title.trim();
        ArrayList<String> subs = new ArrayList<>();
        boolean autoSubs = App.prefs == null || App.prefs.getBoolean(PREF_AUTO_SUBS, true);
        if (autoSubs && localPath != null && !localPath.isEmpty() && !localPath.startsWith("content://")) {
            subs = NexusMediaOrganizer.findSidecarSubtitles(localPath);
        }
        String resolvedMime = (mime != null && !mime.isEmpty() && !mime.endsWith("/*")) ? mime : "";
        android.content.Intent in = PlayerActivity.open(c, cleanUri, false, new HashMap<>(), subs, safeTitle)
            .putExtra("localFile", true)
            .putExtra("localKey", localPath != null && !localPath.isEmpty() ? localPath : cleanUri);
        if (!resolvedMime.isEmpty()) in.putExtra("mime", resolvedMime);
        if (!(c instanceof android.app.Activity)) in.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(in);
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
        if (url.startsWith("/")) {
            File f = new File(url);
            if (!f.exists() || f.length() <= 0L) {
                toast(App.t(R.string.dl_file_missing));
                return;
            }
            url = Uri.fromFile(f).toString();
        }
        final String finalUrl = url;
        final Runnable launchExo = () -> {
            ArrayList<String> subs = App.prefs.getBoolean(PREF_AUTO_SUBS, true)
                ? NexusMediaOrganizer.findSidecarSubtitles(cur.localPath) : new ArrayList<>();

            Intent in = PlayerActivity.open(this, finalUrl, false, new HashMap<>(), subs, cur.title)
                .putExtra("localFile", true)
                .putExtra("localKey", cur.key);
            if (cur.mime != null && !cur.mime.isEmpty() && !cur.mime.endsWith("/*")) {
                in.putExtra("mime", cur.mime);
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
        };
        if ("vlc".equalsIgnoreCase(engine) && PlayerChooser.isVlcInstalled(this)) {
            LibVlcPlayerActivity.open(this, finalUrl, cur.title, 0L);
        } else if ("exo".equalsIgnoreCase(engine)) {
            launchExo.run();
        } else {
            PlayerChooser.showOrLaunch(this, finalUrl, cur.title, 0L, launchExo);
        }
    }

    // ==================== TAB 2: LARK-STYLE MUSIC HUB (LOCAL + ONLINE + EQ 300% + LYRICS + COVERS) ====================

    private List<NexusMusicEngine.MusicTrack> buildLocalMusicQueue() {
        List<NexusMusicEngine.MusicTrack> localQueue = new ArrayList<>();
        for (NexusMediaOrganizer.MediaItem a : allLocalAudio) {
            NexusMusicEngine.MusicTrack mt = new NexusMusicEngine.MusicTrack();
            mt.id = a.key;
            mt.localPath = a.localPath;
            LocalMediaMeta.TrackMetadata meta = localMetaCache.get(a.key);
            mt.title = (meta != null && !meta.title.isEmpty()) ? meta.title : a.title;
            String rawArtist = (meta != null && !meta.artist.isEmpty()) ? meta.artist
                : (a.artist != null && !a.artist.isEmpty() ? a.artist : "");
            mt.artist = rawArtist.isEmpty() ? (a.folderName.isEmpty() ? "Interno" : a.folderName) : rawArtist;
            mt.album = (meta != null && !meta.album.isEmpty()) ? meta.album : (a.album != null ? a.album : "");
            mt.duration = NearbyMediaIndexer.formatDuration(a.durationMs);
            String br = (meta != null && meta.bitrateKbps > 0) ? (" · " + meta.bitrateKbps + "kbps") : "";
            mt.source = (a.ext.isEmpty() ? "AUDIO" : a.ext.toUpperCase(Locale.ROOT)) + br;
            mt.directAudioUrl = a.playableUri();
            mt.directExt = a.ext.isEmpty() ? "mp3" : a.ext;
            LocalMediaMeta.applyOverridesToTrack(mt);
            localQueue.add(mt);
        }
        return localQueue;
    }

    private void buildMusicTab() {
        // Music Search Bar
        LinearLayout sRow = new LinearLayout(this);
        sRow.setGravity(Gravity.CENTER_VERTICAL);
        sRow.setPadding(0, 0, 0, dp(8));

        if ("ytmusic".equals(musicSourceFilter)) musicSourceFilter = "all";
        EditText qInput = new EditText(this);
        qInput.setHint("Buscar canción, artista, Spotify, SoundCloud o local…");
        qInput.setText(musicQuery);
        qInput.setTextColor(TEXT);
        qInput.setHintTextColor(MUTED);
        qInput.setTextSize(13.5f);
        qInput.setSingleLine(true);
        qInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        qInput.setBackground(roundedCard(CARD, BORDER, dp(14)));
        qInput.setOnEditorActionListener((v, actionId, ev) -> {
            if ("local".equals(musicSourceFilter) || "favs".equals(musicSourceFilter)) {
                musicQuery = qInput.getText().toString().trim();
                build();
            } else {
                searchMusicAsync(qInput.getText().toString());
            }
            return true;
        });
        sRow.addView(qInput, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView goBtn = chip(v -> {
            AppAudioEngine.playTap(v);
            String q = qInput.getText().toString().trim();
            if ("local".equals(musicSourceFilter) || "favs".equals(musicSourceFilter)) {
                musicQuery = q;
                build();
            } else {
                searchMusicAsync(q);
            }
        });
        goBtn.setText("🔍 Buscar");
        goBtn.setTextColor(0xFF042F2E);
        goBtn.setBackground(rounded(GREEN, dp(14)));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
        glp.leftMargin = dp(6);
        sRow.addView(goBtn, glp);
        col.addView(sRow);

        List<NexusMusicEngine.MusicTrack> favs = LocalMediaMeta.favoriteTracks();
        List<LocalMediaMeta.Playlist> pls = LocalMediaMeta.playlists();

        // Source & Lark Library Filter Chips
        HorizontalScrollView srcSc = new HorizontalScrollView(this);
        srcSc.setHorizontalScrollBarEnabled(false);
        srcSc.setPadding(0, 0, 0, dp(8));
        LinearLayout srcRow = new LinearLayout(this);
        String[][] sources = {
            {"all", "🌐 Online"},
            {"local", "📱 Mi Música (" + allLocalAudio.size() + ")"},
            {"favs", "❤ Favoritos (" + favs.size() + ")"},
            {"playlists", "📂 Playlists (" + pls.size() + ")"},
            {"artists", "🎤 Artistas"},
            {"audius", "🎵 Audius"},
            {"soundcloud", "☁ SoundCloud"},
            {"archive", "🏛 Archive.org"},
            {"crunch", "⚡ Crunch"},
            {"flix", "🎧 Flix-Música"}
        };
        for (String[] s : sources) {
            TextView c = chip(v -> {
                AppAudioEngine.playTap(v);
                musicSourceFilter = s[0];
                selectedArtistFilter = "";
                selectedPlaylistId = "";
                if ("local".equals(s[0]) && lastScannedDlVersion != Downloads.version && !scanningMedia) {
                    refreshLocalMedia();
                } else if (!"local".equals(s[0]) && !"favs".equals(s[0]) && !"playlists".equals(s[0]) && !"artists".equals(s[0]) && !musicQuery.isEmpty()) {
                    searchMusicAsync(musicQuery);
                } else {
                    build();
                }
            });
            boolean act = musicSourceFilter.equals(s[0]);
            c.setText(s[1]);
            c.setTextColor(act ? Color.WHITE : TEXT);
            c.setBackground(roundedCard(act ? ACCENT : CARD, act ? ACCENT_LIGHT : BORDER, dp(18)));
            srcRow.addView(c);
        }
        srcSc.addView(srcRow);
        col.addView(srcSc);

        if ("all".equals(musicSourceFilter) || "audius".equals(musicSourceFilter)) {
            HorizontalScrollView moodSc = new HorizontalScrollView(this);
            moodSc.setHorizontalScrollBarEnabled(false);
            moodSc.setPadding(0, 0, 0, dp(8));
            LinearLayout moodRow = new LinearLayout(this);
            String[][] moods = {
                {"trending", "🔥 Éxitos"},
                {"radio", "📻 Radio 24/7"},
                {"lofi", "🎧 Lo-Fi"},
                {"urbano", "💃 Urbano"},
                {"rock", "🎸 Rock"},
                {"anime", "🌸 Anime"},
                {"phonk", "⚡ Phonk"}
            };
            for (String[] m : moods) {
                TextView mc = chip(v -> {
                    AppAudioEngine.playTap(v);
                    musicQuery = "";
                    musicSourceFilter = "all";
                    loadMoodOrRadioAsync(m[0], m[1] + " · Listo para reproducir");
                });
                mc.setText(m[1]);
                mc.setTextColor(TEXT);
                mc.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
                moodRow.addView(mc);
            }
            moodSc.addView(moodRow);
            col.addView(moodSc);
        }

        // Lark Pro Action Strip (Shuffle Mix + EQ 300% + Full Screen Player)
        HorizontalScrollView larkBarSc = new HorizontalScrollView(this);
        larkBarSc.setHorizontalScrollBarEnabled(false);
        larkBarSc.setPadding(0, 0, 0, dp(10));
        LinearLayout larkBar = new LinearLayout(this);

        TextView eqQuick = chip(v -> LarkMusicSheet.showAudioFxDialog(this, NexusMusicService.audioFx(), () -> {
            updateMiniPlayerUi();
            if (larkSheet != null) larkSheet.tick();
        }));
        LocalAudioFx fx = NexusMusicService.audioFx();
        eqQuick.setText("🔊 Vol " + fx.getVolumePercent() + "% · 🎚 EQ (" + LocalAudioFx.PRESET_NAMES[fx.getPresetIndex()] + ")");
        eqQuick.setTextColor(0xFF042F2E);
        eqQuick.setBackground(rounded(GREEN, dp(16)));
        larkBar.addView(eqQuick);

        TextView safMusicBtn = chip(v -> {
            AppAudioEngine.playTap(v);
            launchSafFolderPicker();
        });
        safMusicBtn.setText("📁+ Carpeta");
        safMusicBtn.setTextColor(TEXT);
        safMusicBtn.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
        larkBar.addView(safMusicBtn);

        if (!allLocalAudio.isEmpty()) {
            TextView shufMix = chip(v -> {
                List<NexusMusicEngine.MusicTrack> q = buildLocalMusicQueue();
                if (!q.isEmpty()) {
                    if (!NexusMusicService.isShuffle()) NexusMusicService.toggleShuffle();
                    int r = new java.util.Random().nextInt(q.size());
                    playMusicTrack(q.get(r), q, r);
                    larkSheet.showNowPlaying();
                }
            });
            shufMix.setText("🔀 Mix Local");
            shufMix.setTextColor(Color.WHITE);
            shufMix.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
            larkBar.addView(shufMix);
        }

        if (NexusMusicService.currentTrack() != null) {
            TextView openStage = chip(v -> larkSheet.showNowPlaying());
            openStage.setText("💿 Pantalla Completa");
            openStage.setTextColor(ACCENT_LIGHT);
            openStage.setBackground(roundedCard(CARD_HI, ACCENT_LIGHT, dp(16)));
            larkBar.addView(openStage);
        }
        larkBarSc.addView(larkBar);
        col.addView(larkBarSc);

        // Library Views: Local / Favorites / Playlists / Artists
        if ("local".equals(musicSourceFilter)) {
            List<NexusMusicEngine.MusicTrack> localQueue = buildLocalMusicQueue();
            String qLow = musicQuery.toLowerCase(Locale.ROOT);
            List<NexusMusicEngine.MusicTrack> shown = new ArrayList<>();
            for (NexusMusicEngine.MusicTrack mt : localQueue) {
                if (qLow.isEmpty() || mt.title.toLowerCase(Locale.ROOT).contains(qLow)
                    || mt.artist.toLowerCase(Locale.ROOT).contains(qLow)
                    || mt.album.toLowerCase(Locale.ROOT).contains(qLow)) {
                    shown.add(mt);
                }
            }
            if (shown.isEmpty()) {
                col.addView(text("No hay canciones locales aún. Activa 'Acceso a todos los archivos' o descarga música con ⬇ Gratis.", 13f, MUTED, false));
                return;
            }
            for (int i = 0; i < shown.size(); i++) {
                col.addView(musicTrackCard(shown.get(i), shown, i, true, null));
            }
            return;
        }

        if ("favs".equals(musicSourceFilter)) {
            if (favs.isEmpty()) {
                col.addView(text("Aún no tienes canciones favoritas. Toca el corazón 🤍 en cualquier canción para guardarla aquí.", 13f, MUTED, false));
                return;
            }
            for (int i = 0; i < favs.size(); i++) {
                NexusMusicEngine.MusicTrack t = favs.get(i);
                LocalMediaMeta.applyOverridesToTrack(t);
                boolean isLoc = !t.localPath.isEmpty() || t.directAudioUrl.startsWith("file://") || t.directAudioUrl.startsWith("content://");
                col.addView(musicTrackCard(t, favs, i, isLoc, null));
            }
            return;
        }

        if ("playlists".equals(musicSourceFilter)) {
            buildPlaylistsView(pls);
            return;
        }

        if ("artists".equals(musicSourceFilter)) {
            buildArtistsView();
            return;
        }

        // Quick Addons Banner inside Online Music section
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
            NexusMusicEngine.MusicTrack t = onlineTracks.get(i);
            LocalMediaMeta.applyOverridesToTrack(t);
            col.addView(musicTrackCard(t, onlineTracks, i, false, null));
        }
    }

    private void buildPlaylistsView(List<LocalMediaMeta.Playlist> pls) {
        if (!selectedPlaylistId.isEmpty()) {
            LocalMediaMeta.Playlist chosen = null;
            for (LocalMediaMeta.Playlist p : pls) if (p.id.equals(selectedPlaylistId)) { chosen = p; break; }
            if (chosen == null) {
                selectedPlaylistId = "";
            } else {
                LinearLayout nav = new LinearLayout(this);
                nav.setGravity(Gravity.CENTER_VERTICAL);
                nav.setPadding(dp(10), dp(8), dp(10), dp(10));
                nav.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
                nlp.bottomMargin = dp(8);
                nav.addView(chip(v -> { selectedPlaylistId = ""; build(); }), -2, -2);
                ((TextView) nav.getChildAt(0)).setText("← Listas");
                nav.addView(text("📂 " + chosen.name + " (" + chosen.tracks.size() + ")", 14f, TEXT, true),
                    new LinearLayout.LayoutParams(0, -2, 1f));
                if (!chosen.tracks.isEmpty()) {
                    final LocalMediaMeta.Playlist plRef = chosen;
                    TextView playAll = chip(v -> {
                        playMusicTrack(plRef.tracks.get(0), plRef.tracks, 0);
                        larkSheet.showNowPlaying();
                    });
                    playAll.setText("▶ Todo");
                    playAll.setTextColor(0xFF042F2E);
                    playAll.setBackground(rounded(GREEN, dp(14)));
                    nav.addView(playAll);
                }
                col.addView(nav, nlp);
                for (int i = 0; i < chosen.tracks.size(); i++) {
                    NexusMusicEngine.MusicTrack t = chosen.tracks.get(i);
                    boolean isLoc = !t.localPath.isEmpty() || t.directAudioUrl.startsWith("file://") || t.directAudioUrl.startsWith("content://");
                    col.addView(musicTrackCard(t, chosen.tracks, i, isLoc, chosen.id));
                }
                return;
            }
        }

        TextView newPlBtn = chip(v -> {
            EditText input = new EditText(this);
            input.setHint("Nombre de la playlist");
            new AlertDialog.Builder(this)
                .setTitle("➕ Nueva Lista de Reproducción")
                .setView(input)
                .setPositiveButton("Crear", (d, w) -> {
                    if (LocalMediaMeta.createPlaylist(input.getText().toString()) != null) {
                        toast("✓ Lista creada");
                        build();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
        });
        newPlBtn.setText("➕ Crear Playlist");
        newPlBtn.setTextColor(0xFF042F2E);
        newPlBtn.setBackground(rounded(GREEN, dp(16)));
        LinearLayout.LayoutParams nblp = new LinearLayout.LayoutParams(-2, -2);
        nblp.bottomMargin = dp(8);
        col.addView(newPlBtn, nblp);

        if (pls.isEmpty()) {
            col.addView(text("No has creado listas aún. Crea una o toca ⋮ en cualquier canción → Añadir a Playlist.", 13f, MUTED, false));
            return;
        }
        for (LocalMediaMeta.Playlist p : pls) {
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(12), dp(12), dp(10), dp(12));
            card.setBackground(roundedCard(CARD, BORDER, dp(12)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(6);
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.addView(text("📂 " + p.name, 14.5f, TEXT, true));
            info.addView(text(p.tracks.size() + " canciones", 11.5f, MUTED, false));
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView del = chip(v -> confirm("Eliminar lista", "¿Borrar la lista \"" + p.name + "\"?", "Eliminar", () -> {
                LocalMediaMeta.deletePlaylist(p.id);
                build();
            }));
            del.setText("🗑");
            card.addView(del);
            card.setOnClickListener(v -> { selectedPlaylistId = p.id; build(); });
            col.addView(card, lp);
        }
    }

    private void buildArtistsView() {
        List<NexusMusicEngine.MusicTrack> localQueue = buildLocalMusicQueue();
        java.util.LinkedHashMap<String, List<NexusMusicEngine.MusicTrack>> byArtist = new java.util.LinkedHashMap<>();
        for (NexusMusicEngine.MusicTrack mt : localQueue) {
            String artist = mt.artist == null || mt.artist.trim().isEmpty() ? "Artista Desconocido" : mt.artist.trim();
            byArtist.computeIfAbsent(artist, k -> new ArrayList<>()).add(mt);
        }
        if (!selectedArtistFilter.isEmpty() && byArtist.containsKey(selectedArtistFilter)) {
            List<NexusMusicEngine.MusicTrack> songs = byArtist.get(selectedArtistFilter);
            LinearLayout nav = new LinearLayout(this);
            nav.setGravity(Gravity.CENTER_VERTICAL);
            nav.setPadding(dp(10), dp(8), dp(10), dp(10));
            nav.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
            nlp.bottomMargin = dp(8);
            TextView back = chip(v -> { selectedArtistFilter = ""; build(); });
            back.setText("← Artistas");
            nav.addView(back);
            nav.addView(text("🎤 " + selectedArtistFilter + " (" + songs.size() + ")", 14f, TEXT, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
            TextView playAll = chip(v -> {
                playMusicTrack(songs.get(0), songs, 0);
                larkSheet.showNowPlaying();
            });
            playAll.setText("▶ Todo");
            playAll.setTextColor(0xFF042F2E);
            playAll.setBackground(rounded(GREEN, dp(14)));
            nav.addView(playAll);
            col.addView(nav, nlp);
            for (int i = 0; i < songs.size(); i++) {
                col.addView(musicTrackCard(songs.get(i), songs, i, true, null));
            }
            return;
        }
        if (byArtist.isEmpty()) {
            col.addView(text("No se detectaron canciones locales para agrupar por artista.", 13f, MUTED, false));
            return;
        }
        for (Map.Entry<String, List<NexusMusicEngine.MusicTrack>> e : byArtist.entrySet()) {
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(12), dp(12), dp(10), dp(12));
            card.setBackground(roundedCard(CARD, BORDER, dp(12)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(6);
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.addView(text("🎤 " + e.getKey(), 14.5f, TEXT, true));
            info.addView(text(e.getValue().size() + " canción(es)", 11.5f, MUTED, false));
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView pBtn = chip(v -> {
                playMusicTrack(e.getValue().get(0), e.getValue(), 0);
                larkSheet.showNowPlaying();
            });
            pBtn.setText("▶");
            pBtn.setTextColor(0xFF042F2E);
            pBtn.setBackground(rounded(GREEN, dp(14)));
            card.addView(pBtn);
            card.setOnClickListener(v -> { selectedArtistFilter = e.getKey(); build(); });
            col.addView(card, lp);
        }
    }

    private View musicTrackCard(NexusMusicEngine.MusicTrack t, List<NexusMusicEngine.MusicTrack> queue, int idx, boolean isLocal, String fromPlaylistId) {
        String key = LocalMediaMeta.safeTrackKey(t);
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(9), dp(6), dp(9));
        NexusMusicEngine.MusicTrack cur = NexusMusicService.currentTrack();
        boolean isCurrent = cur != null && LocalMediaMeta.safeTrackKey(cur).equals(key);
        card.setBackground(roundedCard(isCurrent ? 0x2610B981 : CARD, isCurrent ? GREEN : BORDER, dp(14)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);

        // Album Cover Art Thumbnail
        android.widget.FrameLayout artWrap = new android.widget.FrameLayout(this);
        artWrap.setBackground(rounded(isCurrent ? 0x3310B981 : 0xFF1A2540, dp(10)));
        artWrap.setClipToOutline(true);
        TextView noteFallback = text(isCurrent ? "⏸" : "♪", 18f, isCurrent ? GREEN : ACCENT_LIGHT, true);
        noteFallback.setGravity(Gravity.CENTER);
        artWrap.addView(noteFallback, new android.widget.FrameLayout.LayoutParams(-1, -1));

        ImageView coverIv = new ImageView(this);
        coverIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverIv.setTag(key);
        artWrap.addView(coverIv, new android.widget.FrameLayout.LayoutParams(-1, -1));
        loadTrackCoverAsync(t, 160, bmp -> {
            if (bmp != null && !bmp.isRecycled() && key.equals(coverIv.getTag())) {
                coverIv.setImageBitmap(bmp);
                noteFallback.setVisibility(View.GONE);
            }
        });

        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(48), dp(48));
        ilp.rightMargin = dp(10);
        card.addView(artWrap, ilp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(t.title, 13.5f, isCurrent ? GREEN : TEXT, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);
        String subTxt = (t.artist.isEmpty() ? t.source : t.artist + (t.album.isEmpty() ? "" : " · " + t.album) + " · " + t.source)
            + (t.duration.isEmpty() ? "" : " · " + t.duration);
        TextView sub = text(subTxt, 11f, MUTED, false);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(sub);
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

        boolean fav = LocalMediaMeta.isFavorite(key);
        TextView favBtn = chip(v -> {
            AppAudioEngine.playTap(v);
            boolean added = LocalMediaMeta.toggleFavorite(t);
            toast(added ? "❤ Añadida a Favoritos" : "Quitada de Favoritos");
            build();
        });
        favBtn.setText(fav ? "❤️" : "🤍");
        favBtn.setBackground(rounded(0, dp(14)));
        card.addView(favBtn);

        if (!isLocal) {
            TextView dlBtn = chip(v -> downloadMusicTrack(t));
            dlBtn.setText("⬇");
            dlBtn.setTextColor(0xFF04101D);
            dlBtn.setBackground(rounded(ACCENT_LIGHT, dp(14)));
            card.addView(dlBtn);
        }

        TextView moreBtn = chip(v -> showTrackOptionsDialog(t, queue, idx, isLocal, fromPlaylistId));
        moreBtn.setText("⋮");
        moreBtn.setBackground(rounded(0, dp(14)));
        card.addView(moreBtn);

        card.setOnClickListener(v -> {
            if (isCurrent) {
                larkSheet.showNowPlaying();
            } else {
                playMusicTrack(t, queue, idx);
            }
        });
        card.setOnLongClickListener(v -> {
            showTrackOptionsDialog(t, queue, idx, isLocal, fromPlaylistId);
            return true;
        });
        return card;
    }

    private void showTrackOptionsDialog(NexusMusicEngine.MusicTrack t, List<NexusMusicEngine.MusicTrack> queue, int idx, boolean isLocal, String fromPlaylistId) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        labels.add("💿 Reproducir en Pantalla Completa (NEXUS)");
        actions.add(() -> {
            NexusMusicEngine.MusicTrack cur = NexusMusicService.currentTrack();
            if (cur == null || !LocalMediaMeta.safeTrackKey(cur).equals(LocalMediaMeta.safeTrackKey(t))) {
                playMusicTrack(t, queue, idx);
            }
            larkSheet.showNowPlaying();
        });

        boolean fav = LocalMediaMeta.isFavorite(LocalMediaMeta.safeTrackKey(t));
        labels.add(fav ? "💔 Quitar de Favoritos" : "❤ Añadir a Favoritos");
        actions.add(() -> { LocalMediaMeta.toggleFavorite(t); build(); });

        labels.add("📂 Añadir a Playlist…");
        actions.add(() -> LarkMusicSheet.showAddToPlaylistDialog(this, t, this::build));

        labels.add("🖼 Añadir / Cambiar Carátula");
        actions.add(() -> larkSheet.showCoverOptionsDialog(t));

        labels.add("📜 Ver / Añadir / Editar Letra (.lrc)");
        actions.add(() -> larkSheet.showLyricsEditorDialog(t));

        labels.add("🌐 Buscar letra y carátula online");
        actions.add(() -> {
            fetchLyricsOnlineForTrack(t);
            fetchCoverOnlineForTrack(t);
        });

        labels.add("✏ Editar Título / Artista / Álbum");
        actions.add(() -> larkSheet.showEditMetadataDialog(t));

        labels.add("🎚 Ecualizador y Volumen 300%");
        actions.add(() -> LarkMusicSheet.showAudioFxDialog(this, NexusMusicService.audioFx(), this::updateMiniPlayerUi));

        if (!isLocal) {
            labels.add("⬇ Descargar canción gratis");
            actions.add(() -> downloadMusicTrack(t));
        } else {
            labels.add(PlayerChooser.isVlcInstalled(this) ? "🎬 Abrir en VLC (Integrado)" : "⬇ Descargar VLC (Módulos)");
            actions.add(() -> PlayerChooser.showEngineDialog(this, t.directAudioUrl, t.title, 0L, "", null));
        }

        if (fromPlaylistId != null && !fromPlaylistId.isEmpty()) {
            labels.add("➖ Quitar de esta Playlist");
            actions.add(() -> {
                LocalMediaMeta.removeFromPlaylist(fromPlaylistId, LocalMediaMeta.safeTrackKey(t));
                build();
            });
        }

        new AlertDialog.Builder(this)
            .setTitle(t.title)
            .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
            .show();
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

    private void loadTrackCoverAsync(NexusMusicEngine.MusicTrack t, int maxDimPx, java.util.function.Consumer<Bitmap> cb) {
        if (t == null || cb == null) return;
        String baseKey = LocalMediaMeta.safeTrackKey(t);
        String cacheKey = maxDimPx > 250 ? (baseKey + "@600") : baseKey;
        Bitmap cached = coverCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            cb.accept(cached);
            return;
        }
        thumbPool.execute(() -> {
            Bitmap bmp = LocalMediaMeta.loadCoverBitmap(this, t, t.localPath, maxDimPx);
            if (bmp != null) coverCache.put(cacheKey, bmp);
            runOnUiThread(() -> cb.accept(bmp));
        });
    }

    private void launchCoverPicker(NexusMusicEngine.MusicTrack track) {
        pendingPickerTrack = track;
        Intent i;
        if (Build.VERSION.SDK_INT >= 33) {
            i = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);
            i.setType("image/*");
            if (i.resolveActivity(getPackageManager()) == null) {
                i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
            }
        } else {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        }
        try {
            startActivityForResult(i, REQ_PICK_COVER);
        } catch (Exception e) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQ_PICK_COVER);
            } catch (Exception ex) {
                toast("No hay selector de imágenes disponible");
            }
        }
    }

    private void launchLyricsPicker(NexusMusicEngine.MusicTrack track) {
        pendingPickerTrack = track;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*");
        try {
            startActivityForResult(i, REQ_IMPORT_LRC);
        } catch (Exception e) {
            toast("No hay selector de archivos disponible");
        }
    }

    private void showSleepTimerDialog() {
        String[] opts = {"Desactivar temporizador", "15 minutos", "30 minutos", "45 minutos", "60 minutos", "90 minutos"};
        int[] mins = {0, 15, 30, 45, 60, 90};
        new AlertDialog.Builder(this)
            .setTitle("⏱ Temporizador de Apagado")
            .setItems(opts, (d, w) -> {
                NexusMusicService.setSleepTimerMinutes(mins[w]);
                if (larkSheet != null) larkSheet.tick();
            }).show();
    }

    private void playMusicTrack(NexusMusicEngine.MusicTrack t, List<NexusMusicEngine.MusicTrack> queue, int idx) {
        NexusMusicService.playTrack(this, t, queue, idx);
        build();
        if (larkSheet != null) larkSheet.invalidateTrackVisuals();
    }

    private void buildMiniPlayerCard() {
        NexusMusicEngine.MusicTrack track = NexusMusicService.currentTrack();
        if (track == null) return;
        String key = LocalMediaMeta.safeTrackKey(track);
        miniBarBox = new LinearLayout(this);
        miniBarBox.setOrientation(LinearLayout.VERTICAL);
        miniBarBox.setPadding(dp(10), dp(9), dp(10), dp(9));
        miniBarBox.setBackground(roundedCard(0xFF0E1B33, GREEN, dp(16)));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.topMargin = dp(10);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);

        android.widget.FrameLayout artWrap = new android.widget.FrameLayout(this);
        artWrap.setBackground(rounded(0xFF1A2540, dp(10)));
        artWrap.setClipToOutline(true);
        TextView noteFallback = text("♪", 18f, GREEN, true);
        noteFallback.setGravity(Gravity.CENTER);
        artWrap.addView(noteFallback, new android.widget.FrameLayout.LayoutParams(-1, -1));
        miniCover = new ImageView(this);
        miniCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniCover.setTag(key);
        artWrap.addView(miniCover, new android.widget.FrameLayout.LayoutParams(-1, -1));
        loadTrackCoverAsync(track, 160, bmp -> {
            if (bmp != null && !bmp.isRecycled() && key.equals(miniCover.getTag())) {
                miniCover.setImageBitmap(bmp);
                noteFallback.setVisibility(View.GONE);
            }
        });
        LinearLayout.LayoutParams aclp = new LinearLayout.LayoutParams(dp(44), dp(44));
        aclp.rightMargin = dp(10);
        top.addView(artWrap, aclp);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        miniTitle = text(track.title, 13.5f, Color.WHITE, true);
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(miniTitle);

        miniSub = text((track.artist.isEmpty() ? track.source : track.artist) + " · Toca para abrir NEXUS Music", 11f, ACCENT_LIGHT, false);
        miniSub.setSingleLine(true);
        miniSub.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(miniSub);

        miniTime = text("0:00 / 0:00", 10.5f, MUTED, false);
        textCol.addView(miniTime);
        top.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

        miniPlayBtn = chip(v -> NexusMusicService.togglePlayPause(this));
        miniPlayBtn.setTextColor(0xFF042F2E);
        miniPlayBtn.setBackground(rounded(GREEN, dp(16)));
        top.addView(miniPlayBtn);

        TextView nextB = chip(v -> NexusMusicService.playNext(this, true));
        nextB.setText("⏭");
        top.addView(nextB);

        TextView eqB = chip(v -> LarkMusicSheet.showAudioFxDialog(this, NexusMusicService.audioFx(), this::updateMiniPlayerUi));
        eqB.setText("🎚 " + NexusMusicService.audioFx().getVolumePercent() + "%");
        top.addView(eqB);

        TextView closeB = chip(v -> {
            NexusMusicService.stopAndClear(this);
            if (larkSheet != null) larkSheet.dismiss();
            miniBarBox = null;
            build();
        });
        closeB.setText("✕");
        top.addView(closeB);

        top.setOnClickListener(v -> larkSheet.showNowPlaying());
        miniBarBox.addView(top);

        miniSeek = new SeekBar(this);
        miniSeek.setMax(1000);
        miniSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && NexusMusicService.isPrepared()) {
                    int dur = NexusMusicService.durationMs();
                    if (dur > 0) NexusMusicService.seekToMs((int) (dur * (progress / 1000f)));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        miniBarBox.addView(miniSeek);

        col.addView(miniBarBox, mlp);
        updateMiniPlayerUi();
    }

    private void updateMiniPlayerUi() {
        NexusMusicEngine.MusicTrack track = NexusMusicService.currentTrack();
        if (miniBarBox == null || track == null) return;
        boolean prepared = NexusMusicService.isPrepared();
        boolean playing = NexusMusicService.isPlaying();
        if (miniPlayBtn != null) miniPlayBtn.setText(playing ? "⏸" : (prepared ? "▶" : "⏳"));
        if (miniTitle != null) miniTitle.setText(track.title);
        if (miniSub != null) {
            miniSub.setText((track.artist.isEmpty() ? track.source : track.artist) + " · Toca para abrir NEXUS Music");
        }
        if (NexusMusicService.isLiveStream()) {
            if (miniSeek != null) miniSeek.setProgress(1000);
            if (miniTime != null) {
                miniTime.setText("🔴 EN VIVO  ·  Vol " + NexusMusicService.audioFx().getVolumePercent() + "%");
            }
        } else if (prepared) {
            int pos = NexusMusicService.currentPosMs();
            int dur = NexusMusicService.durationMs();
            if (dur > 0 && miniSeek != null) miniSeek.setProgress(Math.min(1000, Math.round((pos * 1000f) / dur)));
            if (miniTime != null) {
                miniTime.setText(NearbyMediaIndexer.formatDuration(pos) + " / " + NearbyMediaIndexer.formatDuration(dur)
                    + "  ·  Vol " + NexusMusicService.audioFx().getVolumePercent() + "%");
            }
        }
    }

    private void downloadMusicTrack(NexusMusicEngine.MusicTrack t) {
        if (t != null && t.isLive) {
            toast("Las emisoras en vivo no son archivos descargables");
            return;
        }
        toast("Preparando descarga de audio: " + t.title + "…");
        App.io.execute(() -> {
            NexusMusicEngine.MusicTrack res = NexusMusicEngine.resolveAudioStream(t, this);
            long sizeBytes = 0L;
            if (res != null && !res.candidates.isEmpty()) {
                sizeBytes = res.candidates.get(0).sizeBytes;
            }
            if (sizeBytes <= 0L && res != null && !res.directAudioUrl.isEmpty() && !res.directAudioUrl.contains(".m3u8")) {
                sizeBytes = Downloads.probeContentLength(res.directAudioUrl, res.headersJson);
            }
            final long finalSize = sizeBytes;
            runOnUiThread(() -> {
                if (res == null || res.directAudioUrl == null || res.directAudioUrl.isEmpty()) {
                    toast("No se encontró enlace de descarga para esta canción");
                    return;
                }
                Downloads.Plan p = new Downloads.Plan();
                p.kind = res.directAudioUrl.contains(".m3u8") ? "hls" : "file";
                p.ext = res.directExt.isEmpty() ? "m4a" : res.directExt;
                p.audioOnly = true;
                if (finalSize > 0L) p.total = finalSize;
                String cleanName = res.title + (res.artist.isEmpty() ? "" : " - " + res.artist);
                Downloads.Item it = Downloads.enqueue(res.directAudioUrl, res.headersJson, cleanName, false, p);
                String szTxt = finalSize > 0L ? (" · " + Downloads.formatSize(finalSize)) : "";
                toast("⬇ Descargando música: " + it.name + "." + it.ext + szTxt);
            });
        });
    }

    // ==================== TAB 3: PC PRO OPTIONS & FULL ADDONS ====================

    private void buildPcProTab() {
        col.addView(text("🧰 Opciones Avanzadas de Reproductor de PC", 16f, TEXT, true));
        TextView sub = text("ExoPlayer/Media3 integrado + módulos bajo demanda VLC, FFmpeg y Traducción.", 12f, MUTED, false);
        sub.setPadding(0, dp(2), 0, dp(10));
        col.addView(sub);

        boolean hasVlc = PlayerChooser.isVlcInstalled(this);
        addToggleCard("🎬 Módulos integrados (VLC · FFmpeg · Traducción)",
            "Descarga códecs extra y paquetes de traducción integrados dentro de la app sin APK externas.",
            hasVlc ? "✓ VLC · Ver" : "Abrir Módulos",
            this::openExternalPlayersCatalog);

        addToggleCard("⚙ Reproductor predeterminado",
            hasVlc ? "Elige ExoPlayer, VLC o preguntar cada vez al reproducir." : "Descarga VLC en Módulos para activar la selección.",
            PlayerChooser.prefLabel(this),
            () -> PlayerChooser.showDefaultEnginePrefDialog(this, this::build));

        boolean autoNext = App.prefs.getBoolean(PREF_AUTO_NEXT, true);
        addToggleCard("⏭ Auto-reproducir siguiente capítulo de la serie/carpeta",
            "Al terminar el capítulo 1, salta automáticamente al 2, 3, 4…",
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

        int safCount = NexusMediaOrganizer.persistedSafFolders(this).size();
        addToggleCard("📁 Vincular Carpeta Local (SAF / Tarjeta SD)",
            "Autoriza acceso persistente a cualquier carpeta o SD sin permisos amplios (" + safCount + " vinculada(s)).",
            safCount > 0 ? (safCount + " + Añadir") : "Elegir carpeta", this::launchSafFolderPicker);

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

        LocalAudioFx proFx = NexusMusicService.audioFx();
        addToggleCard("🎚 Audio Pro NEXUS (Volumen 300% · Ecualizador · Bajos · 3D)",
            "Configura el amplificador anti-distorsión hasta 300% y perfiles de sonido para música y audios locales.",
            proFx.getVolumePercent() + "% · " + LocalAudioFx.PRESET_NAMES[proFx.getPresetIndex()],
            () -> LarkMusicSheet.showAudioFxDialog(this, proFx, this::build));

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

    private void launchSafFolderPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_PICK_SAF_FOLDER);
        } catch (Throwable t) {
            toast("Selector de carpetas no disponible en este dispositivo");
        }
    }

    private void fetchLyricsOnlineForTrack(NexusMusicEngine.MusicTrack t) {
        if (t == null) return;
        toast("🌐 Buscando letra sincronizada (.lrc) en LRCLIB…");
        App.io.execute(() -> {
            long durSec = OnlineMediaMeta.parseDurationSeconds(t.duration);
            String lyrics = OnlineMediaMeta.fetchOnlineLyrics(t.title, t.artist, t.album, durSec);
            String key = LocalMediaMeta.safeTrackKey(t);
            boolean embedded = false;
            if (!lyrics.isEmpty()) {
                LocalMediaMeta.saveCustomLyrics(key, lyrics);
                if (Id3TagWriter.isMp3Target(t.localPath, t.directExt)) {
                    Id3TagWriter.TagPatch p = new Id3TagWriter.TagPatch();
                    p.lyrics = lyrics;
                    embedded = Id3TagWriter.writePatch(this, t.localPath, t.directAudioUrl, p);
                }
            }
            final boolean didEmbed = embedded;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (!lyrics.isEmpty()) {
                    toast(didEmbed ? "✓ Letra encontrada e incrustada en el MP3" : "✓ Letra .lrc descargada y guardada");
                    if (larkSheet != null) larkSheet.invalidateTrackVisuals();
                } else {
                    toast("No se encontró letra en línea para \"" + t.title + "\"");
                }
            });
        });
    }

    private void fetchCoverOnlineForTrack(NexusMusicEngine.MusicTrack t) {
        if (t == null) return;
        toast("🌐 Buscando carátula HD…");
        App.io.execute(() -> {
            String key = LocalMediaMeta.safeTrackKey(t);
            byte[] artBytes = OnlineMediaMeta.fetchAndCacheOnlineCover(this, key, t.title, t.artist, t.thumbnail);
            boolean embedded = false;
            if (artBytes != null && artBytes.length > 0 && Id3TagWriter.isMp3Target(t.localPath, t.directExt)) {
                Id3TagWriter.TagPatch p = new Id3TagWriter.TagPatch();
                p.coverBytes = artBytes;
                p.coverMime = "image/jpeg";
                embedded = Id3TagWriter.writePatch(this, t.localPath, t.directAudioUrl, p);
            }
            final boolean didEmbed = embedded;
            final boolean ok = artBytes != null && artBytes.length > 0;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (ok) {
                    coverCache.remove(key);
                    coverCache.remove(key + "@600");
                    NexusMusicService.refreshArtworkAsync(this, t);
                    toast(didEmbed ? "✓ Carátula HD descargada e incrustada en el MP3" : "✓ Carátula HD guardada");
                    if (larkSheet != null) larkSheet.invalidateTrackVisuals();
                    build();
                } else {
                    toast("No se encontró carátula HD para \"" + t.title + "\"");
                }
            });
        });
    }
}
