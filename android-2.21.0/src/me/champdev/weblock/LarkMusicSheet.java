package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Lark Player-inspired Full-Screen Now Playing stage, Synced .LRC Lyrics Viewer & Editor,
 * Distortion-Free 300% Volume Booster + 5-Band EQ / Bass / 3D Surround sheet,
 * Metadata Editor, Cover Art Manager, and Queue / Playlist sheets for NEXUS Player.
 */
final class LarkMusicSheet {

    interface Bridge {
        NexusMusicEngine.MusicTrack currentTrack();
        boolean isPlaying();
        boolean isPrepared();
        int currentPosMs();
        int durationMs();
        void seekToMs(int ms);
        void togglePlayPause();
        void playPrev();
        void playNext();
        LocalAudioFx audioFx();
        float playbackSpeed();
        void setPlaybackSpeed(float speed);
        int repeatMode(); // 0=OFF, 1=ALL, 2=ONE
        void cycleRepeatMode();
        boolean isShuffle();
        void toggleShuffle();
        int abStartMs();
        int abEndMs();
        void handleAbTap();
        long sleepRemainingMs();
        void openSleepTimerDialog();
        List<NexusMusicEngine.MusicTrack> queue();
        int queueIndex();
        void playQueueIndex(int idx);
        void pickCover(NexusMusicEngine.MusicTrack track);
        void importLyrics(NexusMusicEngine.MusicTrack track);
        void searchOnlineLyrics(NexusMusicEngine.MusicTrack track);
        void searchOnlineCover(NexusMusicEngine.MusicTrack track);
        void loadTrackCover(NexusMusicEngine.MusicTrack track, int maxDimPx, java.util.function.Consumer<Bitmap> cb);
        boolean isLiveStream();
        List<NexusMusicEngine.AudioCandidate> activeCandidates();
        int activeCandidateIndex();
        void switchCandidate(int idx);
        void onTrackMetaUpdated();
        void downloadCurrent();
    }

    private final Activity act;
    private final Bridge bridge;

    private Dialog stageDialog;
    private LinearLayout stageBg;
    private ImageView stageCover;
    private View stageCoverFallback;
    private TextView stageCoverFallbackGlyph;
    private TextView stageTitle, stageArtist, stageAlbumBadge, stageFavBtn, stageLyricPreview;
    private TextView stageCurTime, stageDurTime, stagePlayBtn, stageShuffleBtn, stageRepeatBtn;
    private TextView stageEqBtn, stageSpeedBtn, stageAbBtn, stageSleepBtn;
    private SeekBar stageSeek;
    private LinearLayout artStageBox, lyricsStageBox, lyricsLinesCol;
    private ScrollView lyricsScroll;
    private boolean showLyricsMode;
    private String loadedLyricsTrackKey = "";
    private String loadedCoverTrackKey = "";
    private List<LocalMediaMeta.LyricLine> currentLyrics = new ArrayList<>();
    private final List<TextView> lyricLineViews = new ArrayList<>();
    private int lastHighlightedLine = -2;
    private int currentAccent = Home.ACCENT;

    LarkMusicSheet(Activity act, Bridge bridge) {
        this.act = act;
        this.bridge = bridge;
    }

    boolean isShowing() {
        return stageDialog != null && stageDialog.isShowing();
    }

    void dismiss() {
        if (stageDialog != null) {
            try { stageDialog.dismiss(); } catch (Throwable ignored) { }
            stageDialog = null;
        }
    }

    void invalidateTrackVisuals() {
        loadedCoverTrackKey = "";
        loadedLyricsTrackKey = "";
        lastHighlightedLine = -2;
        if (isShowing()) tick();
    }

    void showNowPlaying() {
        NexusMusicEngine.MusicTrack track = bridge.currentTrack();
        if (track == null || act.isFinishing()) return;
        if (stageDialog != null && stageDialog.isShowing()) {
            invalidateTrackVisuals();
            return;
        }

        stageDialog = new Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        stageDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        stageBg = new LinearLayout(act);
        stageBg.setOrientation(LinearLayout.VERTICAL);
        stageBg.setPadding(dp(16), dp(14), dp(16), dp(16));
        applyStageGradient(currentAccent);

        // Top Bar
        LinearLayout topBar = new LinearLayout(act);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        TextView downBtn = pillBtn("⌄", 0x1FFFFFFF, Color.WHITE, v -> dismiss());
        downBtn.setTextSize(20);
        downBtn.setContentDescription("Minimizar reproductor");
        topBar.addView(downBtn);

        LinearLayout hdrInfo = new LinearLayout(act);
        hdrInfo.setOrientation(LinearLayout.VERTICAL);
        hdrInfo.setGravity(Gravity.CENTER);
        TextView hdrSource = txt("REPRODUCIENDO DESDE NEXUS PLAYER", 10.5f, 0xCCCBD5E1, true);
        hdrSource.setGravity(Gravity.CENTER);
        hdrInfo.addView(hdrSource);
        topBar.addView(hdrInfo, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView coverBtn = pillBtn("🖼 Carátula", 0x22FFFFFF, Color.WHITE, v -> {
            NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
            if (cur != null) showCoverOptionsDialog(cur);
        });
        topBar.addView(coverBtn);

        TextView infoBtn = pillBtn("✏ Info", 0x22FFFFFF, Color.WHITE, v -> {
            NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
            if (cur != null) showEditMetadataDialog(cur);
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
        ilp.leftMargin = dp(6);
        topBar.addView(infoBtn, ilp);
        stageBg.addView(topBar);

        // Mode Switcher: Cover Stage vs Lyrics Stage
        LinearLayout modeRow = new LinearLayout(act);
        modeRow.setGravity(Gravity.CENTER);
        modeRow.setPadding(0, dp(10), 0, dp(8));
        final TextView tabCover = pillBtn("💿 Carátula", 0x33FFFFFF, Color.WHITE, null);
        final TextView tabLyrics = pillBtn("📜 Letras (.lrc)", 0x14FFFFFF, 0xFFCBD5E1, null);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.leftMargin = dp(8);
        modeRow.addView(tabCover);
        modeRow.addView(tabLyrics, tlp);
        stageBg.addView(modeRow);

        tabCover.setOnClickListener(v -> {
            showLyricsMode = false;
            artStageBox.setVisibility(View.VISIBLE);
            lyricsStageBox.setVisibility(View.GONE);
            tabCover.setBackground(Home.rounded(0x38FFFFFF, dp(16)));
            tabCover.setTextColor(Color.WHITE);
            tabLyrics.setBackground(Home.rounded(0x14FFFFFF, dp(16)));
            tabLyrics.setTextColor(0xFFCBD5E1);
        });
        tabLyrics.setOnClickListener(v -> {
            showLyricsMode = true;
            artStageBox.setVisibility(View.GONE);
            lyricsStageBox.setVisibility(View.VISIBLE);
            tabLyrics.setBackground(Home.rounded(0x38FFFFFF, dp(16)));
            tabLyrics.setTextColor(Color.WHITE);
            tabCover.setBackground(Home.rounded(0x14FFFFFF, dp(16)));
            tabCover.setTextColor(0xFFCBD5E1);
            refreshLyricsUi();
        });

        // Center Stage Container
        FrameLayout centerWrap = new FrameLayout(act);

        // --- Mode 0: Cover Art Showcase ---
        artStageBox = new LinearLayout(act);
        artStageBox.setOrientation(LinearLayout.VERTICAL);
        artStageBox.setGravity(Gravity.CENTER);

        FrameLayout artCard = new FrameLayout(act);
        int artSize = dp(248);
        GradientDrawable artBg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{0xFF1E293B, 0xFF0F172A});
        artBg.setCornerRadius(dp(22));
        artBg.setStroke(dp(1), 0x40FFFFFF);
        artCard.setBackground(artBg);
        artCard.setClipToOutline(true);

        stageCoverFallback = new LinearLayout(act);
        ((LinearLayout) stageCoverFallback).setOrientation(LinearLayout.VERTICAL);
        ((LinearLayout) stageCoverFallback).setGravity(Gravity.CENTER);
        stageCoverFallbackGlyph = txt("♪", 64f, 0xAA38BDF8, true);
        stageCoverFallbackGlyph.setGravity(Gravity.CENTER);
        ((LinearLayout) stageCoverFallback).addView(stageCoverFallbackGlyph);
        TextView tapArtHint = txt("Toca para añadir carátula", 11.5f, 0xBB94A3B8, false);
        tapArtHint.setGravity(Gravity.CENTER);
        ((LinearLayout) stageCoverFallback).addView(tapArtHint);
        artCard.addView(stageCoverFallback, new FrameLayout.LayoutParams(-1, -1));

        stageCover = new ImageView(act);
        stageCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artCard.addView(stageCover, new FrameLayout.LayoutParams(-1, -1));

        artCard.setOnClickListener(v -> {
            NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
            if (cur != null) showCoverOptionsDialog(cur);
        });
        LinearLayout.LayoutParams aclp = new LinearLayout.LayoutParams(artSize, artSize);
        aclp.bottomMargin = dp(14);
        artStageBox.addView(artCard, aclp);

        // Live lyric 1-line preview pill
        stageLyricPreview = txt("♪ Toca Letras (.lrc) para ver o añadir letra", 12.5f, 0xFFE2E8F0, false);
        stageLyricPreview.setGravity(Gravity.CENTER);
        stageLyricPreview.setSingleLine(true);
        stageLyricPreview.setEllipsize(TextUtils.TruncateAt.END);
        stageLyricPreview.setPadding(dp(14), dp(7), dp(14), dp(7));
        stageLyricPreview.setBackground(Home.rounded(0x24000000, dp(16)));
        stageLyricPreview.setOnClickListener(v -> tabLyrics.performClick());
        artStageBox.addView(stageLyricPreview);
        centerWrap.addView(artStageBox, new FrameLayout.LayoutParams(-1, -1));

        // --- Mode 1: Synced .LRC Lyrics Stage ---
        lyricsStageBox = new LinearLayout(act);
        lyricsStageBox.setOrientation(LinearLayout.VERTICAL);
        lyricsStageBox.setVisibility(View.GONE);

        HorizontalScrollView lyrActSc = new HorizontalScrollView(act);
        lyrActSc.setHorizontalScrollBarEnabled(false);
        lyrActSc.setPadding(0, 0, 0, dp(8));
        LinearLayout lyrActions = new LinearLayout(act);
        lyrActions.setGravity(Gravity.CENTER_VERTICAL);
        lyrActions.addView(pillBtn("🌐 Buscar letra", Home.GREEN, 0xFF042F2E, v -> {
            NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
            if (cur != null) bridge.searchOnlineLyrics(cur);
        }));
        TextView editLyrBtn = pillBtn("✏ Editar", Home.ACCENT, Color.WHITE, v -> {
            NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
            if (cur != null) showLyricsEditorDialog(cur);
        });
        LinearLayout.LayoutParams ellp = new LinearLayout.LayoutParams(-2, -2);
        ellp.leftMargin = dp(6);
        lyrActions.addView(editLyrBtn, ellp);

        TextView impBtn = pillBtn("📄 .lrc/.txt", 0x24FFFFFF, Color.WHITE, v -> {
            NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
            if (cur != null) bridge.importLyrics(cur);
        });
        LinearLayout.LayoutParams imlp = new LinearLayout.LayoutParams(-2, -2);
        imlp.leftMargin = dp(6);
        lyrActions.addView(impBtn, imlp);
        lyrActSc.addView(lyrActions);
        lyricsStageBox.addView(lyrActSc);

        lyricsScroll = new ScrollView(act);
        lyricsScroll.setBackground(Home.rounded(0x28000000, dp(16)));
        lyricsLinesCol = new LinearLayout(act);
        lyricsLinesCol.setOrientation(LinearLayout.VERTICAL);
        lyricsLinesCol.setPadding(dp(16), dp(18), dp(16), dp(24));
        lyricsScroll.addView(lyricsLinesCol);
        lyricsStageBox.addView(lyricsScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        centerWrap.addView(lyricsStageBox, new FrameLayout.LayoutParams(-1, -1));

        stageBg.addView(centerWrap, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Song Info & Favorite / Playlist Row
        LinearLayout metaRow = new LinearLayout(act);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.setPadding(0, dp(8), 0, dp(6));

        LinearLayout textCol = new LinearLayout(act);
        textCol.setOrientation(LinearLayout.VERTICAL);
        stageTitle = txt(track.title, 19f, Color.WHITE, true);
        stageTitle.setSingleLine(true);
        stageTitle.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        stageTitle.setSelected(true);
        textCol.addView(stageTitle);

        stageArtist = txt(buildArtistSubtitle(track), 13.5f, 0xFFCBD5E1, false);
        stageArtist.setSingleLine(true);
        stageArtist.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(stageArtist);

        stageAlbumBadge = txt("", 11f, Home.GREEN, true);
        stageAlbumBadge.setPadding(0, dp(2), 0, 0);
        textCol.addView(stageAlbumBadge);
        metaRow.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

        stageFavBtn = pillBtn("🤍", 0x1FFFFFFF, Color.WHITE, v -> {
            NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
            if (cur == null) return;
            boolean added = LocalMediaMeta.toggleFavorite(cur);
            Toast.makeText(act, added ? "❤ Guardada en Favoritos" : "Quitada de Favoritos", Toast.LENGTH_SHORT).show();
            tick();
            bridge.onTrackMetaUpdated();
        });
        stageFavBtn.setTextSize(17);
        metaRow.addView(stageFavBtn);

        TextView addPlBtn = pillBtn("➕ Lista", 0x1FFFFFFF, Color.WHITE, v -> {
            NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
            if (cur != null) showAddToPlaylistDialog(act, cur, bridge::onTrackMetaUpdated);
        });
        LinearLayout.LayoutParams aplp = new LinearLayout.LayoutParams(-2, -2);
        aplp.leftMargin = dp(6);
        metaRow.addView(addPlBtn, aplp);
        stageBg.addView(metaRow);

        // SeekBar + Time Labels
        stageSeek = new SeekBar(act);
        stageSeek.setMax(1000);
        stageSeek.setProgressTintList(ColorStateList.valueOf(Home.GREEN));
        stageSeek.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        stageSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && bridge.isPrepared()) {
                    int dur = bridge.durationMs();
                    if (dur > 0) bridge.seekToMs((int) (dur * (progress / 1000f)));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        stageBg.addView(stageSeek);

        LinearLayout timeRow = new LinearLayout(act);
        stageCurTime = txt("0:00", 11.5f, 0xFFCBD5E1, false);
        stageDurTime = txt("0:00", 11.5f, 0xFFCBD5E1, false);
        timeRow.addView(stageCurTime, new LinearLayout.LayoutParams(0, -2, 1f));
        timeRow.addView(stageDurTime);
        stageBg.addView(timeRow);

        // Primary Transport Row
        LinearLayout transport = new LinearLayout(act);
        transport.setGravity(Gravity.CENTER);
        transport.setPadding(0, dp(8), 0, dp(10));

        stageShuffleBtn = pillBtn("🔀", 0x18FFFFFF, 0xFFCBD5E1, v -> {
            bridge.toggleShuffle();
            tick();
        });
        transport.addView(stageShuffleBtn);

        TextView prevBtn = pillBtn("⏮", 0x22FFFFFF, Color.WHITE, v -> bridge.playPrev());
        prevBtn.setTextSize(19);
        LinearLayout.LayoutParams pvlp = new LinearLayout.LayoutParams(-2, -2);
        pvlp.leftMargin = dp(12);
        transport.addView(prevBtn, pvlp);

        stagePlayBtn = new TextView(act);
        stagePlayBtn.setText("▶");
        stagePlayBtn.setTextSize(24);
        stagePlayBtn.setTextColor(0xFF042F2E);
        stagePlayBtn.setGravity(Gravity.CENTER);
        stagePlayBtn.setTypeface(Typeface.DEFAULT_BOLD);
        stagePlayBtn.setBackground(Home.rounded(Home.GREEN, dp(32)));
        stagePlayBtn.setOnClickListener(v -> {
            bridge.togglePlayPause();
            tick();
        });
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(dp(64), dp(64));
        playLp.leftMargin = dp(16);
        playLp.rightMargin = dp(16);
        transport.addView(stagePlayBtn, playLp);

        TextView nextBtn = pillBtn("⏭", 0x22FFFFFF, Color.WHITE, v -> bridge.playNext());
        nextBtn.setTextSize(19);
        LinearLayout.LayoutParams nxlp = new LinearLayout.LayoutParams(-2, -2);
        nxlp.rightMargin = dp(12);
        transport.addView(nextBtn, nxlp);

        stageRepeatBtn = pillBtn("🔁", 0x18FFFFFF, 0xFFCBD5E1, v -> {
            bridge.cycleRepeatMode();
            tick();
        });
        transport.addView(stageRepeatBtn);
        stageBg.addView(transport);

        // Lark Pro Tools Strip (300% Volume + EQ, Speed, A-B Loop, Sleep Timer, Queue, Download/Cast)
        HorizontalScrollView toolsSc = new HorizontalScrollView(act);
        toolsSc.setHorizontalScrollBarEnabled(false);
        LinearLayout toolsRow = new LinearLayout(act);
        toolsRow.setGravity(Gravity.CENTER_VERTICAL);

        stageEqBtn = pillBtn("🔊 100% · EQ", 0x2834D399, Home.GREEN, v ->
            showAudioFxDialog(act, bridge.audioFx(), this::tick));
        toolsRow.addView(stageEqBtn);

        stageSpeedBtn = pillBtn("⚡ 1.0x", 0x20FFFFFF, Color.WHITE, v -> {
            float[] spds = {0.75f, 1.0f, 1.15f, 1.25f, 1.5f, 2.0f};
            String[] labels = {"0.75x", "1.0x (Normal)", "1.15x", "1.25x", "1.5x", "2.0x"};
            new AlertDialog.Builder(act)
                .setTitle("Velocidad de reproducción")
                .setItems(labels, (d, w) -> {
                    bridge.setPlaybackSpeed(spds[w]);
                    tick();
                }).show();
        });
        toolsRow.addView(stageSpeedBtn, toolLp());

        stageAbBtn = pillBtn("🔁 A-B", 0x20FFFFFF, Color.WHITE, v -> {
            bridge.handleAbTap();
            tick();
        });
        toolsRow.addView(stageAbBtn, toolLp());

        stageSleepBtn = pillBtn("⏱ Timer", 0x20FFFFFF, Color.WHITE, v -> bridge.openSleepTimerDialog());
        toolsRow.addView(stageSleepBtn, toolLp());

        toolsRow.addView(pillBtn("📋 Cola (" + bridge.queue().size() + ")", 0x20FFFFFF, Color.WHITE, v -> showQueueDialog()), toolLp());

        toolsRow.addView(pillBtn("🔀 Fuente", 0x20FFFFFF, Color.WHITE, v -> showSourceSwitcherDialog()), toolLp());

        toolsRow.addView(pillBtn("⬇ Guardar", 0x20FFFFFF, Color.WHITE, v -> bridge.downloadCurrent()), toolLp());

        toolsRow.addView(pillBtn("📺 Cast", 0x20FFFFFF, Color.WHITE, v -> {
            NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
            if (cur != null && !cur.directAudioUrl.isEmpty()) {
                Cast.showCastDialog(act, cur.title, cur.directAudioUrl, t ->
                    Toast.makeText(act, "📺 Transmitiendo a " + t[2], Toast.LENGTH_SHORT).show());
            }
        }), toolLp());

        toolsSc.addView(toolsRow);
        stageBg.addView(toolsSc);

        stageDialog.setContentView(stageBg);
        stageDialog.show();
        invalidateTrackVisuals();
    }

    private LinearLayout.LayoutParams toolLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(7);
        return lp;
    }

    void tick() {
        if (!isShowing()) return;
        NexusMusicEngine.MusicTrack cur = bridge.currentTrack();
        if (cur == null) return;

        String key = LocalMediaMeta.safeTrackKey(cur);
        if (!key.equals(loadedCoverTrackKey)) {
            loadedCoverTrackKey = key;
            stageCover.setImageDrawable(null);
            stageCoverFallback.setVisibility(View.VISIBLE);
            String first = cur.title != null && !cur.title.isEmpty()
                ? cur.title.substring(0, 1).toUpperCase(Locale.ROOT) : "♪";
            stageCoverFallbackGlyph.setText(first);
            bridge.loadTrackCover(cur, 600, bmp -> {
                if (!isShowing() || !key.equals(loadedCoverTrackKey)) return;
                if (bmp != null && !bmp.isRecycled()) {
                    stageCover.setImageBitmap(bmp);
                    stageCoverFallback.setVisibility(View.GONE);
                    currentAccent = LocalMediaMeta.extractDominantAccent(bmp, Home.ACCENT);
                    applyStageGradient(currentAccent);
                }
            });
        }

        if (!key.equals(loadedLyricsTrackKey)) {
            loadedLyricsTrackKey = key;
            String raw = LocalMediaMeta.loadLyricsForTrack(key, cur.localPath);
            currentLyrics = LocalMediaMeta.parseLyrics(raw);
            refreshLyricsUi();
        }

        stageTitle.setText(cur.title);
        stageArtist.setText(buildArtistSubtitle(cur));
        String fmt = cur.directExt.isEmpty() ? "" : cur.directExt.toUpperCase(Locale.ROOT);
        String badge = (cur.album != null && !cur.album.isEmpty() ? cur.album + " · " : "")
            + (cur.source != null && !cur.source.isEmpty() ? cur.source : "Local")
            + (fmt.isEmpty() ? "" : " · " + fmt);
        stageAlbumBadge.setText(badge);

        boolean fav = LocalMediaMeta.isFavorite(key);
        stageFavBtn.setText(fav ? "❤️" : "🤍");

        boolean playing = bridge.isPlaying();
        boolean prep = bridge.isPrepared();
        stagePlayBtn.setText(playing ? "⏸" : (prep ? "▶" : "⏳"));

        int pos = bridge.currentPosMs();
        int dur = bridge.durationMs();
        if (bridge.isLiveStream()) {
            stageSeek.setProgress(1000);
            stageCurTime.setText("🔴 EN VIVO");
            stageDurTime.setText("Radio 24/7");
        } else if (prep && dur > 0) {
            stageSeek.setProgress(Math.min(1000, Math.round((pos * 1000f) / dur)));
            stageCurTime.setText(NearbyMediaIndexer.formatDuration(pos));
            stageDurTime.setText(NearbyMediaIndexer.formatDuration(dur));
        } else {
            stageCurTime.setText(prep ? NearbyMediaIndexer.formatDuration(pos) : "0:00");
            stageDurTime.setText(cur.duration != null && !cur.duration.isEmpty() ? cur.duration : "0:00");
        }

        stageShuffleBtn.setBackground(Home.rounded(bridge.isShuffle() ? 0x4434D399 : 0x18FFFFFF, dp(14)));
        stageShuffleBtn.setTextColor(bridge.isShuffle() ? Home.GREEN : 0xFFCBD5E1);

        int rep = bridge.repeatMode();
        stageRepeatBtn.setText(rep == 2 ? "🔂" : "🔁");
        stageRepeatBtn.setBackground(Home.rounded(rep > 0 ? 0x4434D399 : 0x18FFFFFF, dp(14)));
        stageRepeatBtn.setTextColor(rep > 0 ? Home.GREEN : 0xFFCBD5E1);

        LocalAudioFx fx = bridge.audioFx();
        stageEqBtn.setText("🔊 " + fx.getVolumePercent() + "% · " + LocalAudioFx.PRESET_NAMES[fx.getPresetIndex()]);
        stageSpeedBtn.setText(String.format(Locale.US, "⚡ %.2gx", bridge.playbackSpeed()));

        int abS = bridge.abStartMs(), abE = bridge.abEndMs();
        if (abS >= 0 && abE > abS) {
            stageAbBtn.setText("🔁 A-B ON");
            stageAbBtn.setTextColor(Home.GREEN);
        } else if (abS >= 0) {
            stageAbBtn.setText("🔁 A → …");
            stageAbBtn.setTextColor(Home.AMBER);
        } else {
            stageAbBtn.setText("🔁 A-B");
            stageAbBtn.setTextColor(Color.WHITE);
        }

        long sleepRem = bridge.sleepRemainingMs();
        if (sleepRem > 0) {
            long min = Math.max(1L, (sleepRem + 59_999L) / 60_000L);
            stageSleepBtn.setText("⏱ " + min + "m");
            stageSleepBtn.setTextColor(Home.GREEN);
        } else {
            stageSleepBtn.setText("⏱ Timer");
            stageSleepBtn.setTextColor(Color.WHITE);
        }

        // Sync active lyric highlight
        if (!currentLyrics.isEmpty()) {
            int activeIdx = LocalMediaMeta.findActiveLyricLine(currentLyrics, pos);
            if (activeIdx >= 0 && activeIdx < currentLyrics.size()) {
                stageLyricPreview.setText("♪ " + currentLyrics.get(activeIdx).text);
            } else {
                stageLyricPreview.setText("♪ " + currentLyrics.get(0).text);
            }
            if (showLyricsMode && activeIdx != lastHighlightedLine) {
                lastHighlightedLine = activeIdx;
                updateLyricHighlight(activeIdx);
            }
        } else {
            stageLyricPreview.setText("♪ Sin letra — toca para añadir o importar .lrc");
        }
    }

    private void refreshLyricsUi() {
        if (lyricsLinesCol == null) return;
        lyricsLinesCol.removeAllViews();
        lyricLineViews.clear();
        lastHighlightedLine = -2;
        if (currentLyrics.isEmpty()) {
            TextView empty = txt("Aún no hay letra para esta canción.\n\nToca «✏ Añadir / Editar Letra» para escribirla con marcas de tiempo [mm:ss.xx] en vivo o importa un archivo .lrc/.txt.", 14f, 0xFFCBD5E1, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(40), dp(12), dp(40));
            lyricsLinesCol.addView(empty);
            return;
        }
        for (int i = 0; i < currentLyrics.size(); i++) {
            final LocalMediaMeta.LyricLine line = currentLyrics.get(i);
            TextView tv = txt(line.text, 15.5f, 0xFFB8C4D9, false);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(8), dp(9), dp(8), dp(9));
            if (line.timeMs >= 0) {
                tv.setOnClickListener(v -> bridge.seekToMs((int) line.timeMs));
            }
            lyricsLinesCol.addView(tv);
            lyricLineViews.add(tv);
        }
        int active = LocalMediaMeta.findActiveLyricLine(currentLyrics, bridge.currentPosMs());
        updateLyricHighlight(active);
    }

    private void updateLyricHighlight(int activeIdx) {
        for (int i = 0; i < lyricLineViews.size(); i++) {
            TextView tv = lyricLineViews.get(i);
            boolean active = i == activeIdx;
            tv.setTextColor(active ? Home.GREEN : 0xFFB8C4D9);
            tv.setTextSize(active ? 18.5f : 15f);
            tv.setTypeface(active ? Typeface.create("sans-serif-medium", Typeface.BOLD) : Typeface.DEFAULT);
            if (active && lyricsScroll != null) {
                final View target = tv;
                lyricsScroll.post(() -> {
                    int y = Math.max(0, target.getTop() - lyricsScroll.getHeight() / 3);
                    lyricsScroll.smoothScrollTo(0, y);
                });
            }
        }
    }

    private void applyStageGradient(int accentColor) {
        if (stageBg == null) return;
        int darkTop = Color.rgb(
            Math.max(12, Math.round(Color.red(accentColor) * 0.28f)),
            Math.max(16, Math.round(Color.green(accentColor) * 0.28f)),
            Math.max(28, Math.round(Color.blue(accentColor) * 0.34f)));
        GradientDrawable bg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{darkTop, 0xFF080D1A, 0xFF04070F});
        stageBg.setBackground(bg);
    }

    private static String buildArtistSubtitle(NexusMusicEngine.MusicTrack t) {
        if (t == null) return "";
        String artist = t.artist == null ? "" : t.artist.trim();
        if (artist.isEmpty()) return t.source == null || t.source.isEmpty() ? "Artista desconocido" : t.source;
        return artist;
    }

    // ---- Dialogs: Cover Art, Lyrics Editor, Metadata Editor, EQ & 300% Booster, Queue, Playlists ----

    void showCoverOptionsDialog(NexusMusicEngine.MusicTrack track) {
        String key = LocalMediaMeta.safeTrackKey(track);
        boolean hasCustom = LocalMediaMeta.hasCustomCover(act, key);
        List<String> opts = new ArrayList<>();
        opts.add("🖼 Elegir imagen (Galería / Selector sin permisos)");
        opts.add("🌐 Buscar carátula online automáticamente");
        if (hasCustom) opts.add("🗑 Restaurar carátula original del archivo");

        new AlertDialog.Builder(act)
            .setTitle("Carátula: " + track.title)
            .setItems(opts.toArray(new String[0]), (d, w) -> {
                if (w == 0) {
                    bridge.pickCover(track);
                } else if (w == 1) {
                    bridge.searchOnlineCover(track);
                } else {
                    LocalMediaMeta.removeCustomCover(act, key);
                    if (Id3TagWriter.isMp3Target(track.localPath, track.directExt)) {
                        App.io.execute(() -> {
                            Id3TagWriter.TagPatch p = new Id3TagWriter.TagPatch();
                            p.coverBytes = new byte[0];
                            Id3TagWriter.writePatch(act, track.localPath, track.directAudioUrl, p);
                        });
                    }
                    Toast.makeText(act, "✓ Carátula restaurada", Toast.LENGTH_SHORT).show();
                    invalidateTrackVisuals();
                    bridge.onTrackMetaUpdated();
                }
            }).show();
    }

    void showEditMetadataDialog(NexusMusicEngine.MusicTrack track) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(6));

        EditText etTitle = new EditText(act);
        etTitle.setHint("Título de la canción");
        etTitle.setText(track.title);
        box.addView(txt("Título", 12f, Home.MUTED, true));
        box.addView(etTitle);

        EditText etArtist = new EditText(act);
        etArtist.setHint("Artista");
        etArtist.setText(track.artist);
        box.addView(txt("Artista", 12f, Home.MUTED, true));
        box.addView(etArtist);

        EditText etAlbum = new EditText(act);
        etAlbum.setHint("Álbum (opcional)");
        etAlbum.setText(track.album);
        box.addView(txt("Álbum", 12f, Home.MUTED, true));
        box.addView(etAlbum);

        if (Id3TagWriter.isMp3Target(track.localPath, track.directExt)) {
            TextView id3Note = txt("ℹ Los cambios se grabarán físicamente en las etiquetas ID3v2 del MP3.", 11f, Home.GREEN, false);
            id3Note.setPadding(0, dp(8), 0, 0);
            box.addView(id3Note);
        }

        new AlertDialog.Builder(act)
            .setTitle("✏ Editar Información / Etiquetas")
            .setView(box)
            .setPositiveButton("Guardar", (d, w) -> {
                String nt = etTitle.getText().toString().trim();
                String nar = etArtist.getText().toString().trim();
                String nal = etAlbum.getText().toString().trim();
                if (!nt.isEmpty()) track.title = nt;
                track.artist = nar;
                track.album = nal;
                String k = LocalMediaMeta.safeTrackKey(track);
                LocalMediaMeta.saveMetadataOverride(k, track.title, track.artist, track.album);
                if (Id3TagWriter.isMp3Target(track.localPath, track.directExt)) {
                    App.io.execute(() -> {
                        Id3TagWriter.TagPatch patch = new Id3TagWriter.TagPatch();
                        patch.title = track.title;
                        patch.artist = track.artist;
                        patch.album = track.album;
                        boolean physicalOk = Id3TagWriter.writePatch(act, track.localPath, track.directAudioUrl, patch);
                        act.runOnUiThread(() -> Toast.makeText(act,
                            physicalOk ? "✓ Etiquetas ID3v2 guardadas en el MP3" : "✓ Etiquetas guardadas en NEXUS",
                            Toast.LENGTH_SHORT).show());
                    });
                } else {
                    Toast.makeText(act, "✓ Etiquetas guardadas", Toast.LENGTH_SHORT).show();
                }
                invalidateTrackVisuals();
                bridge.onTrackMetaUpdated();
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    void showLyricsEditorDialog(NexusMusicEngine.MusicTrack track) {
        String key = LocalMediaMeta.safeTrackKey(track);
        String existing = LocalMediaMeta.loadLyricsForTrack(key, track.localPath);

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(6));

        HorizontalScrollView barSc = new HorizontalScrollView(act);
        barSc.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(act);
        bar.setPadding(0, 0, 0, dp(8));
        EditText editor = new EditText(act);
        editor.setHint("Pega la letra normal o formato .lrc:\n[00:12.40] Primera línea...\n[00:16.80] Segunda línea...");
        editor.setText(existing);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editor.setMinLines(8);
        editor.setMaxLines(14);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setTextSize(13f);

        TextView stampBtn = pillBtn("🕒 [mm:ss]", Home.GREEN, 0xFF042F2E, v -> {
            String tag = LocalMediaMeta.formatTimestampTag(bridge.currentPosMs());
            int start = Math.max(0, editor.getSelectionStart());
            editor.getText().insert(start, (start > 0 && editor.getText().charAt(start - 1) != '\n' ? "\n" : "") + tag);
        });
        bar.addView(stampBtn);

        TextView onlineBtn = pillBtn("🌐 Buscar online", 0x3338BDF8, Color.WHITE, v -> {
            Toast.makeText(act, "Buscando letra sincronizada…", Toast.LENGTH_SHORT).show();
            App.io.execute(() -> {
                long sec = OnlineMediaMeta.parseDurationSeconds(track.duration);
                String fetched = OnlineMediaMeta.fetchOnlineLyrics(track.title, track.artist, track.album, sec);
                act.runOnUiThread(() -> {
                    if (fetched != null && !fetched.trim().isEmpty()) {
                        editor.setText(fetched);
                        Toast.makeText(act, "✓ Letra encontrada", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(act, "No se encontró letra en línea para este tema", Toast.LENGTH_SHORT).show();
                    }
                });
            });
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-2, -2);
        olp.leftMargin = dp(6);
        bar.addView(onlineBtn, olp);

        TextView impBtn = pillBtn("📄 Importar .lrc", Home.ACCENT, Color.WHITE, v -> bridge.importLyrics(track));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
        ilp.leftMargin = dp(6);
        bar.addView(impBtn, ilp);

        barSc.addView(bar);
        box.addView(barSc);
        box.addView(editor);

        new AlertDialog.Builder(act)
            .setTitle("📜 Letra: " + track.title)
            .setView(box)
            .setPositiveButton("Guardar letra", (d, w) -> {
                String txt = editor.getText().toString();
                LocalMediaMeta.saveCustomLyrics(key, txt);
                if (Id3TagWriter.isMp3Target(track.localPath, track.directExt)) {
                    App.io.execute(() -> {
                        Id3TagWriter.TagPatch p = new Id3TagWriter.TagPatch();
                        p.lyrics = txt;
                        Id3TagWriter.writePatch(act, track.localPath, track.directAudioUrl, p);
                    });
                }
                Toast.makeText(act, "✓ Letra guardada", Toast.LENGTH_SHORT).show();
                invalidateTrackVisuals();
            })
            .setNeutralButton("Borrar letra", (d, w) -> {
                LocalMediaMeta.saveCustomLyrics(key, "");
                if (Id3TagWriter.isMp3Target(track.localPath, track.directExt)) {
                    App.io.execute(() -> {
                        Id3TagWriter.TagPatch p = new Id3TagWriter.TagPatch();
                        p.lyrics = "";
                        Id3TagWriter.writePatch(act, track.localPath, track.directAudioUrl, p);
                    });
                }
                Toast.makeText(act, "Letra eliminada", Toast.LENGTH_SHORT).show();
                invalidateTrackVisuals();
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private void showQueueDialog() {
        List<NexusMusicEngine.MusicTrack> q = bridge.queue();
        if (q.isEmpty()) return;
        int cur = bridge.queueIndex();
        String[] labels = new String[q.size()];
        for (int i = 0; i < q.size(); i++) {
            NexusMusicEngine.MusicTrack t = q.get(i);
            labels[i] = (i == cur ? "▶ " : (i + 1) + ". ") + t.title + (t.artist.isEmpty() ? "" : " — " + t.artist);
        }
        new AlertDialog.Builder(act)
            .setTitle("📋 Cola de Reproducción (" + q.size() + ")")
            .setItems(labels, (d, w) -> {
                bridge.playQueueIndex(w);
                invalidateTrackVisuals();
            }).show();
    }

    private void showSourceSwitcherDialog() {
        List<NexusMusicEngine.AudioCandidate> list = bridge.activeCandidates();
        if (list == null || list.isEmpty()) {
            Toast.makeText(act, "Sin fuentes alternativas cargadas todavía", Toast.LENGTH_SHORT).show();
            return;
        }
        int cur = bridge.activeCandidateIndex();
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            NexusMusicEngine.AudioCandidate c = list.get(i);
            String sz = c.sizeBytes > 0L ? (" · " + Downloads.formatSize(c.sizeBytes)) : "";
            String lbl = !c.sourceLabel.isEmpty() ? c.sourceLabel : c.ext.toUpperCase(Locale.ROOT);
            labels[i] = (i == cur ? "▶ [Activa] " : (i + 1) + ". ") + lbl + sz;
        }
        new AlertDialog.Builder(act)
            .setTitle("🔀 Fuentes de Audio Disponibles")
            .setItems(labels, (d, w) -> {
                bridge.switchCandidate(w);
                invalidateTrackVisuals();
            }).show();
    }

    static void showAudioFxDialog(Activity act, LocalAudioFx fx, Runnable onChanged) {
        if (act == null || fx == null) return;
        ScrollView sc = new ScrollView(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = Home.dp(act, 16);
        root.setPadding(p, Home.dp(act, 10), p, p);

        // 100%-300% Distortion-Free Volume Booster
        final TextView volLbl = new TextView(act);
        volLbl.setTextColor(Home.GREEN);
        volLbl.setTextSize(15f);
        volLbl.setTypeface(Typeface.DEFAULT_BOLD);
        volLbl.setText("🔊 Amplificador de Volumen: " + fx.getVolumePercent() + "% (Anti-distorsión activo)");
        root.addView(volLbl);

        TextView volSub = new TextView(act);
        volSub.setText("Curva logarítmica + limitador dinámico: potencia audio local hasta 300% sin saturación.");
        volSub.setTextColor(Home.MUTED);
        volSub.setTextSize(11.5f);
        root.addView(volSub);

        SeekBar volBar = new SeekBar(act);
        volBar.setMax(200); // 100..300
        volBar.setProgress(Math.max(0, fx.getVolumePercent() - 100));
        volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int prog, boolean fromUser) {
                int pct = 100 + prog;
                volLbl.setText("🔊 Amplificador de Volumen: " + pct + "% (Anti-distorsión activo)");
                if (fromUser) {
                    fx.setVolumePercent(pct);
                    if (onChanged != null) onChanged.run();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        root.addView(volBar);

        // EQ Presets
        TextView preTitle = new TextView(act);
        preTitle.setText("\n🎛 Perfiles de Ecualizador (5 Bandas)");
        preTitle.setTextColor(Color.WHITE);
        preTitle.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(preTitle);

        HorizontalScrollView preSc = new HorizontalScrollView(act);
        preSc.setHorizontalScrollBarEnabled(false);
        preSc.setPadding(0, Home.dp(act, 6), 0, Home.dp(act, 8));
        LinearLayout preRow = new LinearLayout(act);
        final SeekBar[] bandBars = new SeekBar[5];
        final TextView[] bandLbls = new TextView[5];
        final String[] freqNames = {"60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz"};
        final TextView[] presetBtns = new TextView[LocalAudioFx.PRESET_NAMES.length];

        Runnable syncUi = () -> {
            for (int i = 0; i < presetBtns.length; i++) {
                boolean on = i == fx.getPresetIndex();
                presetBtns[i].setBackground(Home.rounded(on ? Home.ACCENT : Home.CARD_HI, Home.dp(act, 14)));
                presetBtns[i].setTextColor(on ? Color.WHITE : 0xFFCBD5E1);
            }
            for (int b = 0; b < 5; b++) {
                if (bandBars[b] != null) {
                    int mb = fx.getBandLevelMb(b);
                    bandBars[b].setProgress(Math.max(0, Math.min(24, (mb + 1200) / 100)));
                    bandLbls[b].setText(freqNames[b] + ": " + String.format(Locale.US, "%+.1f dB", mb / 100f));
                }
            }
        };

        for (int i = 0; i < LocalAudioFx.PRESET_NAMES.length; i++) {
            final int idx = i;
            TextView pb = new TextView(act);
            pb.setText(LocalAudioFx.PRESET_NAMES[i]);
            pb.setTextSize(12f);
            pb.setTypeface(Typeface.DEFAULT_BOLD);
            pb.setPadding(Home.dp(act, 11), Home.dp(act, 7), Home.dp(act, 11), Home.dp(act, 7));
            pb.setOnClickListener(v -> {
                fx.setPresetIndex(idx);
                syncUi.run();
                if (onChanged != null) onChanged.run();
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.rightMargin = Home.dp(act, 6);
            preRow.addView(pb, blp);
            presetBtns[i] = pb;
        }
        preSc.addView(preRow);
        root.addView(preSc);

        // 5-Band Manual Sliders
        for (int b = 0; b < 5; b++) {
            final int bandIdx = b;
            TextView bl = new TextView(act);
            bl.setTextColor(0xFFCBD5E1);
            bl.setTextSize(11.5f);
            root.addView(bl);
            bandLbls[b] = bl;

            SeekBar sb = new SeekBar(act);
            sb.setMax(24); // -12dB..+12dB in 1dB steps
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int prog, boolean fromUser) {
                    if (fromUser) {
                        int mb = (prog - 12) * 100;
                        fx.setUserBandMb(bandIdx, mb);
                        syncUi.run();
                        if (onChanged != null) onChanged.run();
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) { }
                @Override public void onStopTrackingTouch(SeekBar seekBar) { }
            });
            root.addView(sb);
            bandBars[b] = sb;
        }

        // BassBoost & Virtualizer
        final TextView bassLbl = new TextView(act);
        bassLbl.setTextColor(Color.WHITE);
        bassLbl.setTextSize(12.5f);
        bassLbl.setText("\n🔥 Refuerzo de Bajos (BassBoost): " + (fx.getBassStrength() / 10) + "%");
        root.addView(bassLbl);
        SeekBar bassBar = new SeekBar(act);
        bassBar.setMax(100);
        bassBar.setProgress(fx.getBassStrength() / 10);
        bassBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int prog, boolean fromUser) {
                bassLbl.setText("\n🔥 Refuerzo de Bajos (BassBoost): " + prog + "%");
                if (fromUser) fx.setBassStrength(prog * 10);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        root.addView(bassBar);

        final TextView virtLbl = new TextView(act);
        virtLbl.setTextColor(Color.WHITE);
        virtLbl.setTextSize(12.5f);
        virtLbl.setText("\n🎧 Sonido Envolvente 3D (Virtualizer): " + (fx.getVirtualizerStrength() / 10) + "%");
        root.addView(virtLbl);
        SeekBar virtBar = new SeekBar(act);
        virtBar.setMax(100);
        virtBar.setProgress(fx.getVirtualizerStrength() / 10);
        virtBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int prog, boolean fromUser) {
                virtLbl.setText("\n🎧 Sonido Envolvente 3D (Virtualizer): " + prog + "%");
                if (fromUser) fx.setVirtualizerStrength(prog * 10);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        root.addView(virtBar);

        syncUi.run();
        sc.addView(root);
        new AlertDialog.Builder(act)
            .setTitle("🎚 Audio Pro NEXUS · 300% & Ecualizador")
            .setView(sc)
            .setPositiveButton("Listo", null)
            .setNeutralButton("Reset 100%", (d, w) -> {
                fx.setVolumePercent(100);
                fx.setPresetIndex(0);
                fx.setBassStrength(0);
                fx.setVirtualizerStrength(0);
                if (onChanged != null) onChanged.run();
            }).show();
    }

    static void showAddToPlaylistDialog(Activity act, NexusMusicEngine.MusicTrack track, Runnable onDone) {
        List<LocalMediaMeta.Playlist> lists = LocalMediaMeta.playlists();
        List<String> labels = new ArrayList<>();
        labels.add("➕ Crear nueva lista de reproducción…");
        for (LocalMediaMeta.Playlist pl : lists) {
            labels.add("📂 " + pl.name + " (" + pl.tracks.size() + " canciones)");
        }
        new AlertDialog.Builder(act)
            .setTitle("Añadir a Playlist")
            .setItems(labels.toArray(new String[0]), (d, w) -> {
                if (w == 0) {
                    EditText input = new EditText(act);
                    input.setHint("Ej: Favoritas Gym, Anime OP, Camino…");
                    new AlertDialog.Builder(act)
                        .setTitle("Nueva Lista de Reproducción")
                        .setView(input)
                        .setPositiveButton("Crear y añadir", (d2, w2) -> {
                            LocalMediaMeta.Playlist created = LocalMediaMeta.createPlaylist(input.getText().toString());
                            if (created != null) {
                                LocalMediaMeta.addToPlaylist(created.id, track);
                                Toast.makeText(act, "✓ Añadida a «" + created.name + "»", Toast.LENGTH_SHORT).show();
                                if (onDone != null) onDone.run();
                            }
                        })
                        .setNegativeButton("Cancelar", null)
                        .show();
                } else {
                    LocalMediaMeta.Playlist target = lists.get(w - 1);
                    boolean added = LocalMediaMeta.addToPlaylist(target.id, track);
                    Toast.makeText(act, added ? ("✓ Añadida a «" + target.name + "»") : "Ya estaba en esa lista", Toast.LENGTH_SHORT).show();
                    if (onDone != null) onDone.run();
                }
            }).show();
    }

    private TextView txt(String s, float spSize, int color, boolean bold) {
        TextView t = new TextView(act);
        t.setText(s == null ? "" : s);
        t.setTextColor(color);
        t.setTextSize(spSize);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private TextView pillBtn(String s, int bg, int fg, View.OnClickListener click) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextColor(fg);
        t.setTextSize(12.5f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setBackground(Home.rounded(bg, dp(16)));
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setMinimumHeight(dp(44));
        t.setGravity(Gravity.CENTER);
        if (click != null) t.setOnClickListener(click);
        return t;
    }

    private int dp(int v) {
        return Home.dp(act, v);
    }
}
