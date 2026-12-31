package me.champdev.weblock;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import kotlin.Pair;

/**
 * YouTube-style Local Watch Party Activity:
 * - Requires BOTH Wi-Fi and Bluetooth active to create or join a room.
 * - Host chooses a local video (Downloads or device picker via zero-permission ACTION_OPEN_DOCUMENT).
 * - Guests enter immediately showing "Preparando…" while receiving the exact same video file over LAN TCP.
 * - Play / Pause / Seek stay synchronized with 2s host heartbeat drift correction.
 * - Live comments/chat (text, quick emojis, images, voice notes) below the video.
 * - Optional immersive fullscreen with toggleable floating live comments drawer.
 */
public class WatchPartyActivity extends Activity implements LocalWatchPartyManager.Listener {

    private static final int BG = 0xFF090F1D;
    private static final int SURFACE = 0xFF111827;
    private static final int SURFACE_ALT = 0xFF1E293B;
    private static final int BORDER = 0xFF243248;
    private static final int ACCENT = 0xFFA855F7;
    private static final int CYAN = 0xFF38BDF8;
    private static final int GREEN = 0xFF22C55E;
    private static final int RED = 0xFFEF4444;
    private static final int AMBER = 0xFFF59E0B;
    private static final int TEXT = 0xFFF8FAFC;
    private static final int MUTED = 0xFF94A3B8;

    private static final int REQ_PICK_VIDEO = 981;
    private static final int REQ_PICK_IMAGE = 982;
    private static final int REQ_PERM_BT = 983;
    private static final int REQ_PERM_AUDIO = 984;
    private static final int REQ_ENABLE_BT = 985;

    private static final String[] QUICK_EMOJIS = {"😂", "❤️", "🔥", "👏", "😍", "😮", "😢", "🎉"};
    private static final int[] AVATAR_COLORS = {0xFF0EA5E9, 0xFFA855F7, 0xFF22C55E, 0xFFF59E0B, 0xFFEC4899, 0xFF14B8A6};
    private static final SimpleDateFormat TIME_FMT = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "watch-party-ui-io");
        t.setDaemon(true);
        return t;
    });

    // Root views
    private FrameLayout rootFrame;
    private LinearLayout lobbyView;
    private FrameLayout roomRoot;
    private LinearLayout roomPortraitCol;

    // Lobby status views
    private TextView wifiStatusTv;
    private TextView btStatusTv;
    private TextView wifiActionBtn;
    private TextView btActionBtn;
    private TextView btPermBtn;
    private TextView hwGateHintTv;
    private TextView lobbyIpTv;
    private TextView createRoomBtn;
    private TextView joinWifiBtn;
    private TextView joinIpBtn;
    private TextView joinBtBtn;

    // Room video views
    private FrameLayout videoBox;
    private SurfaceView surfaceView;
    private ProgressBar bufferingSpinner;
    private FrameLayout controlsOverlay;
    private TextView overlayTitleTv;
    private TextView overlayLivePill;
    private ImageButton overlayCommentsBtn;
    private ImageButton playPauseBtn;
    private ImageButton fullscreenBtn;
    private TextView timeCurTv;
    private TextView timeDurTv;
    private SeekBar seekBar;

    // Preparing overlay (shown on guest until exact file completes)
    private LinearLayout preparingOverlay;
    private ProgressBar prepSpinner;
    private TextView prepHeadingTv;
    private TextView prepTitleTv;
    private ProgressBar prepProgressBar;
    private TextView prepStatsTv;
    private TextView prepHintTv;
    private TextView prepRetryBtn;

    // Room info bar
    private LinearLayout infoBar;
    private TextView roomTitleTv;
    private TextView roomRoleBadge;
    private TextView roomPeersTv;
    private TextView roomNetPill;
    private TextView roomSyncPill;
    private TextView roomIpTv;
    private TextView changeVideoBtn;
    private TextView leaveRoomBtn;

    // Live comments section
    private LinearLayout commentsBox;
    private ScrollView msgScroll;
    private LinearLayout msgList;
    private EditText msgInput;
    private ImageButton micBtn;

    // Player & state
    private ExoPlayer player;
    private boolean videoReady = false;
    private boolean isFullscreen = false;
    private boolean showFullscreenComments = false;
    private boolean controlsVisible = true;
    private boolean isSeeking = false;
    private boolean suppressSync = false;
    private boolean isRateNudging = false;
    private float appliedRate = 1.0f;
    private int videoWidth = 16;
    private int videoHeight = 9;
    private boolean hasPendingRoomStart = false;
    private LocalWatchPartyManager.SyncState pendingSync = null;
    private boolean shouldLoadCurrentVideoOnCreate = false;

    // Voice notes
    private boolean isRecording = false;
    private MediaRecorder recorder;
    private File currentRecFile;
    private long recStartMs = 0L;
    private MediaPlayer audioPlayer;
    private String playingMsgId = "";

    // Radio state receiver
    private final BroadcastReceiver hwReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            updateHardwareBanner();
        }
    };
    private boolean hwReceiverRegistered = false;

    private final Runnable hideControlsTask = () -> {
        if (player != null && player.isPlaying() && !isSeeking && videoReady) {
            setControlsVisible(false);
        }
    };

    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            if (player != null && !isSeeking && videoReady) {
                long pos = Math.max(0L, player.getCurrentPosition());
                long dur = Math.max(0L, player.getDuration());
                if (dur > 0L) {
                    seekBar.setMax((int) Math.min(dur, Integer.MAX_VALUE));
                    seekBar.setProgress((int) Math.min(pos, Integer.MAX_VALUE));
                    timeDurTv.setText(fmtTime(dur));
                } else {
                    timeDurTv.setText("00:00");
                }
                timeCurTv.setText(fmtTime(pos));
                updatePlayPauseIcon();
            }
            handler.postDelayed(this, 500L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(BG);
            getWindow().setNavigationBarColor(BG);
        }

        buildRootUi();
        setContentView(rootFrame);
        initPlayer();

        LocalWatchPartyManager.addListener(this);
        LocalWatchPartyManager.setPlaybackStateSupplier(() -> {
            if (player == null || !videoReady) return new Pair<>(0L, false);
            return new Pair<>(Math.max(0L, player.getCurrentPosition()), player.isPlaying());
        });

        updateHardwareBanner();

        if (LocalWatchPartyManager.isActive()) {
            enterRoomUi(false);
            LocalWatchPartyManager.VideoOffer existingOffer = LocalWatchPartyManager.currentVideoOffer();
            File received = LocalWatchPartyManager.currentReceivedVideoFile();
            if (LocalWatchPartyManager.isHost() && existingOffer != null) {
                roomTitleTv.setText(existingOffer.getTitle());
                overlayTitleTv.setText(existingOffer.getTitle());
                hidePreparingOverlay();
            } else if (!LocalWatchPartyManager.isHost()) {
                if (received != null && received.exists() && existingOffer != null) {
                    onVideoReady(received, existingOffer);
                } else {
                    showPreparingOverlay(existingOffer != null ? existingOffer.getTitle() : "Esperando video del anfitrión…");
                }
            }
            reloadChatHistory();
        } else {
            showLobbyUi();
        }
        handler.post(progressTick);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!hwReceiverRegistered) {
            IntentFilter f = new IntentFilter();
            f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
            f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            ContextCompat.registerReceiver(this, hwReceiver, f, ContextCompat.RECEIVER_EXPORTED);
            hwReceiverRegistered = true;
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (hwReceiverRegistered) {
            try { unregisterReceiver(hwReceiver); } catch (Throwable ignored) {}
            hwReceiverRegistered = false;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateHardwareBanner();
        if (isFullscreen) applySystemBars(true);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isRecording) stopRecordingAndSend();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        LocalWatchPartyManager.removeListener(this);
        LocalWatchPartyManager.setPlaybackStateSupplier(null);
        stopAudioPlayback();
        releaseRecorder();
        if (player != null) {
            try { player.release(); } catch (Throwable ignored) {}
            player = null;
        }
        ioExec.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (isFullscreen) {
            setFullscreen(false);
            return;
        }
        if (roomRoot.getVisibility() == View.VISIBLE && LocalWatchPartyManager.isActive()) {
            confirmLeaveRoom();
            return;
        }
        super.onBackPressed();
    }

    // ---- UI Building ----

    private void buildRootUi() {
        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(BG);
        buildLobbyView();
        buildRoomView();
        rootFrame.addView(lobbyView, new FrameLayout.LayoutParams(-1, -1));
        rootFrame.addView(roomRoot, new FrameLayout.LayoutParams(-1, -1));
    }

    private void buildLobbyView() {
        lobbyView = new LinearLayout(this);
        lobbyView.setOrientation(LinearLayout.VERTICAL);
        lobbyView.setBackgroundColor(BG);

        // Top app bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(8), dp(10), dp(16), dp(10));
        topBar.setBackgroundColor(SURFACE);

        ImageButton backBtn = makeIconBtn(R.drawable.ic_p_back, Color.WHITE, "Volver", v -> finish());
        topBar.addView(backBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(dp(6), 0, 0, 0);
        TextView titleTv = label("Salas Party", 19f, TEXT, true);
        TextView subTv = label("Video local sincronizado con comentarios en vivo", 12f, MUTED, false);
        titleCol.addView(titleTv);
        titleCol.addView(subTv);
        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageButton refreshBtn = makeIconBtn(R.drawable.ic_refresh, CYAN, "Actualizar estado", v -> updateHardwareBanner());
        topBar.addView(refreshBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        lobbyView.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));

        // 1. Mandatory Wi-Fi + Bluetooth Status Card
        LinearLayout hwCard = makeCard(SURFACE, BORDER);
        hwCard.addView(label("Requisitos obligatorios", 14.5f, TEXT, true));
        TextView hwDesc = label("Activa Wi-Fi y Bluetooth para crear o entrar a una sala local.", 12.5f, MUTED, false);
        hwDesc.setPadding(0, dp(2), 0, dp(10));
        hwCard.addView(hwDesc);

        LinearLayout wifiRow = new LinearLayout(this);
        wifiRow.setGravity(Gravity.CENTER_VERTICAL);
        wifiRow.setPadding(0, dp(4), 0, dp(4));
        wifiStatusTv = label("Wi-Fi: Comprobando…", 13.5f, TEXT, true);
        wifiRow.addView(wifiStatusTv, new LinearLayout.LayoutParams(0, -2, 1f));
        wifiActionBtn = makePillBtn("Activar Wi-Fi", SURFACE_ALT, CYAN, v -> openWifiSettings());
        wifiRow.addView(wifiActionBtn);
        hwCard.addView(wifiRow);

        LinearLayout btRow = new LinearLayout(this);
        btRow.setGravity(Gravity.CENTER_VERTICAL);
        btRow.setPadding(0, dp(6), 0, dp(4));
        btStatusTv = label("Bluetooth: Comprobando…", 13.5f, TEXT, true);
        btRow.addView(btStatusTv, new LinearLayout.LayoutParams(0, -2, 1f));
        btActionBtn = makePillBtn("Activar BT", SURFACE_ALT, ACCENT, v -> requestEnableBluetooth());
        btRow.addView(btActionBtn);
        hwCard.addView(btRow);

        btPermBtn = makePillBtn("Conceder permisos de Bluetooth", 0xFF312E81, Color.WHITE, v -> requestBluetoothPermissions());
        btPermBtn.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bplp = new LinearLayout.LayoutParams(-1, dp(48));
        bplp.topMargin = dp(8);
        hwCard.addView(btPermBtn, bplp);

        hwGateHintTv = label("", 12f, AMBER, false);
        hwGateHintTv.setPadding(0, dp(8), 0, 0);
        hwCard.addView(hwGateHintTv);

        lobbyIpTv = label("", 11.5f, MUTED, false);
        lobbyIpTv.setPadding(0, dp(4), 0, 0);
        hwCard.addView(lobbyIpTv);

        LinearLayout.LayoutParams hwLp = new LinearLayout.LayoutParams(-1, -2);
        hwLp.bottomMargin = dp(14);
        content.addView(hwCard, hwLp);

        // 2. Host Card: Create Room & Pick Local Video
        LinearLayout hostCard = makeCard(0xFF16112C, 0xFF4C1D95);
        LinearLayout hostHead = new LinearLayout(this);
        hostHead.setGravity(Gravity.CENTER_VERTICAL);
        ImageView movieIcon = new ImageView(this);
        movieIcon.setImageResource(R.drawable.ic_movie);
        movieIcon.setColorFilter(ACCENT);
        movieIcon.setContentDescription("Crear sala");
        hostHead.addView(movieIcon, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView hostTitle = label("Crear sala con video local", 16f, TEXT, true);
        hostTitle.setPadding(dp(10), 0, 0, 0);
        hostHead.addView(hostTitle);
        hostCard.addView(hostHead);

        TextView hostSub = label(
            "Elige una película, serie o video descargado. Quien entre verá «Preparando…», recibirá el mismo archivo y se sincronizará con pausa, play y comentarios en vivo.",
            12.5f, 0xFFCBD5E1, false
        );
        hostSub.setPadding(0, dp(6), 0, dp(12));
        hostCard.addView(hostSub);

        createRoomBtn = makePrimaryBtn("Elegir video y crear sala", ACCENT, Color.WHITE, v -> {
            if (!requireWifiAndBt()) return;
            showPickVideoSourceDialog(true);
        });
        createRoomBtn.setContentDescription("Elegir video y crear sala party");
        hostCard.addView(createRoomBtn, new LinearLayout.LayoutParams(-1, dp(50)));

        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(-1, -2);
        hostLp.bottomMargin = dp(14);
        content.addView(hostCard, hostLp);

        // 3. Guest Card: Join Room
        LinearLayout joinCard = makeCard(SURFACE, BORDER);
        LinearLayout joinHead = new LinearLayout(this);
        joinHead.setGravity(Gravity.CENTER_VERTICAL);
        ImageView nearbyIcon = new ImageView(this);
        nearbyIcon.setImageResource(R.drawable.ic_nearby);
        nearbyIcon.setColorFilter(CYAN);
        nearbyIcon.setContentDescription("Unirse a sala");
        joinHead.addView(nearbyIcon, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView joinTitle = label("Unirse a una sala", 16f, TEXT, true);
        joinTitle.setPadding(dp(10), 0, 0, 0);
        joinHead.addView(joinTitle);
        joinCard.addView(joinHead);

        TextView joinSub = label(
            "Conéctate al anfitrión. Verás «Preparando…» mientras se descarga el video y luego comenzará la reproducción sincronizada.",
            12.5f, MUTED, false
        );
        joinSub.setPadding(0, dp(6), 0, dp(12));
        joinCard.addView(joinSub);

        joinWifiBtn = makePrimaryBtn("Buscar salas por Wi-Fi", 0xFF0284C7, Color.WHITE, v -> {
            if (!requireWifiAndBt()) return;
            discoverWifiRooms();
        });
        joinWifiBtn.setContentDescription("Buscar salas por Wi-Fi");
        LinearLayout.LayoutParams jwLp = new LinearLayout.LayoutParams(-1, dp(48));
        jwLp.bottomMargin = dp(8);
        joinCard.addView(joinWifiBtn, jwLp);

        LinearLayout joinRow = new LinearLayout(this);
        joinRow.setOrientation(LinearLayout.HORIZONTAL);
        joinIpBtn = makePrimaryBtn("IP manual", SURFACE_ALT, TEXT, v -> {
            if (!requireWifiAndBt()) return;
            showManualIpDialog();
        });
        joinIpBtn.setContentDescription("Unirse por IP manual");
        LinearLayout.LayoutParams jiLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        jiLp.rightMargin = dp(8);
        joinRow.addView(joinIpBtn, jiLp);

        joinBtBtn = makePrimaryBtn("Bluetooth", SURFACE_ALT, 0xFFC4B5FD, v -> {
            if (!requireWifiAndBt()) return;
            showBluetoothJoinDialog();
        });
        joinBtBtn.setContentDescription("Unirse por Bluetooth");
        joinRow.addView(joinBtBtn, new LinearLayout.LayoutParams(0, dp(48), 1f));
        joinCard.addView(joinRow);

        content.addView(joinCard, new LinearLayout.LayoutParams(-1, -2));

        scroll.addView(content);
        lobbyView.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    private void buildRoomView() {
        roomRoot = new FrameLayout(this);
        roomRoot.setBackgroundColor(BG);

        roomPortraitCol = new LinearLayout(this);
        roomPortraitCol.setOrientation(LinearLayout.VERTICAL);
        roomPortraitCol.setBackgroundColor(BG);

        // Video player container (16:9 in portrait, MATCH_PARENT in fullscreen)
        videoBox = new FrameLayout(this);
        videoBox.setBackgroundColor(Color.BLACK);
        videoBox.setClickable(true);
        videoBox.setOnClickListener(v -> {
            if (preparingOverlay.getVisibility() == View.VISIBLE) return;
            setControlsVisible(!controlsVisible);
        });

        surfaceView = new SurfaceView(this);
        surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(@NonNull SurfaceHolder holder) {
                if (player != null) player.setVideoSurfaceView(surfaceView);
            }
            @Override public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {}
            @Override public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
                if (player != null) player.clearVideoSurfaceView(surfaceView);
            }
        });
        videoBox.addView(surfaceView, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        videoBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (!isFullscreen) {
                int w = r - l;
                if (w > 0) {
                    int desiredH = Math.max(dp(180), (int) (w * 9L / 16L));
                    ViewGroup.LayoutParams lp = videoBox.getLayoutParams();
                    if (lp != null && lp.height != desiredH) {
                        lp.height = desiredH;
                        videoBox.setLayoutParams(lp);
                    }
                }
            }
            adjustSurfaceAspect();
        });

        bufferingSpinner = new ProgressBar(this);
        bufferingSpinner.setVisibility(View.GONE);
        videoBox.addView(bufferingSpinner, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));

        // Controls overlay
        controlsOverlay = new FrameLayout(this);
        controlsOverlay.setBackgroundColor(0x55000000);

        // Top controls row
        LinearLayout ctrlTop = new LinearLayout(this);
        ctrlTop.setGravity(Gravity.CENTER_VERTICAL);
        ctrlTop.setPadding(dp(4), dp(4), dp(8), dp(4));
        ctrlTop.setBackground(gradientTop());

        ImageButton backOverlayBtn = makeIconBtn(R.drawable.ic_p_back, Color.WHITE, "Salir o minimizar", v -> onBackPressed());
        ctrlTop.addView(backOverlayBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        overlayTitleTv = label("Sala Party", 14f, Color.WHITE, true);
        overlayTitleTv.setSingleLine(true);
        overlayTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        ctrlTop.addView(overlayTitleTv, new LinearLayout.LayoutParams(0, -2, 1f));

        overlayLivePill = label("EN VIVO", 10.5f, Color.WHITE, true);
        overlayLivePill.setPadding(dp(8), dp(3), dp(8), dp(3));
        overlayLivePill.setBackground(roundRect(0xFFDC2626, 0x00000000, dp(10)));
        LinearLayout.LayoutParams liveLp = new LinearLayout.LayoutParams(-2, -2);
        liveLp.rightMargin = dp(4);
        ctrlTop.addView(overlayLivePill, liveLp);

        overlayCommentsBtn = makeIconBtn(R.drawable.ic_yt_comment, Color.WHITE, "Mostrar u ocultar comentarios en vivo", v -> toggleFullscreenComments());
        overlayCommentsBtn.setVisibility(View.GONE);
        ctrlTop.addView(overlayCommentsBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        controlsOverlay.addView(ctrlTop, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // Center playback controls
        LinearLayout ctrlCenter = new LinearLayout(this);
        ctrlCenter.setGravity(Gravity.CENTER);
        ctrlCenter.setOrientation(LinearLayout.HORIZONTAL);

        ImageButton rwBtn = makeIconBtn(R.drawable.ic_p_replay, Color.WHITE, "Retroceder 10 segundos", v -> {
            if (!videoReady || player == null) return;
            long target = Math.max(0L, player.getCurrentPosition() - 10_000L);
            player.seekTo(target);
            LocalWatchPartyManager.broadcastSync("seek", target, player.isPlaying(), 1.0f);
            scheduleHideControls();
        });
        ctrlCenter.addView(rwBtn, new LinearLayout.LayoutParams(dp(56), dp(56)));

        playPauseBtn = makeIconBtn(R.drawable.ic_p_play, Color.WHITE, "Reproducir o pausar", v -> {
            if (!videoReady || player == null) return;
            if (player.isPlaying()) {
                player.pause();
                LocalWatchPartyManager.broadcastSync("pause", player.getCurrentPosition(), false, 1.0f);
            } else {
                player.play();
                LocalWatchPartyManager.broadcastSync("play", player.getCurrentPosition(), true, 1.0f);
            }
            updatePlayPauseIcon();
            scheduleHideControls();
        });
        playPauseBtn.setBackground(circle(0xAA0F172A, 0x55FFFFFF));
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(dp(64), dp(64));
        ppLp.leftMargin = dp(20);
        ppLp.rightMargin = dp(20);
        ctrlCenter.addView(playPauseBtn, ppLp);

        ImageButton ffBtn = makeIconBtn(R.drawable.ic_p_forward, Color.WHITE, "Adelantar 10 segundos", v -> {
            if (!videoReady || player == null) return;
            long dur = Math.max(0L, player.getDuration());
            long target = player.getCurrentPosition() + 10_000L;
            if (dur > 0L) target = Math.min(dur, target);
            player.seekTo(target);
            LocalWatchPartyManager.broadcastSync("seek", target, player.isPlaying(), 1.0f);
            scheduleHideControls();
        });
        ctrlCenter.addView(ffBtn, new LinearLayout.LayoutParams(dp(56), dp(56)));

        controlsOverlay.addView(ctrlCenter, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // Bottom controls bar
        LinearLayout ctrlBot = new LinearLayout(this);
        ctrlBot.setGravity(Gravity.CENTER_VERTICAL);
        ctrlBot.setPadding(dp(12), dp(6), dp(4), dp(4));
        ctrlBot.setBackground(gradientBottom());

        timeCurTv = label("00:00", 11.5f, Color.WHITE, true);
        ctrlBot.addView(timeCurTv);

        seekBar = new SeekBar(this);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) timeCurTv.setText(fmtTime(progress));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {
                isSeeking = true;
                handler.removeCallbacks(hideControlsTask);
            }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                isSeeking = false;
                if (videoReady && player != null) {
                    long pos = sb.getProgress();
                    player.seekTo(pos);
                    LocalWatchPartyManager.broadcastSync("seek", pos, player.isPlaying(), 1.0f);
                }
                scheduleHideControls();
            }
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, -2, 1f);
        sbLp.leftMargin = dp(6);
        sbLp.rightMargin = dp(6);
        ctrlBot.addView(seekBar, sbLp);

        timeDurTv = label("00:00", 11.5f, 0xFFCBD5E1, false);
        ctrlBot.addView(timeDurTv);

        fullscreenBtn = makeIconBtn(R.drawable.ic_p_fullscreen, Color.WHITE, "Pantalla completa", v -> setFullscreen(!isFullscreen));
        ctrlBot.addView(fullscreenBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        controlsOverlay.addView(ctrlBot, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        videoBox.addView(controlsOverlay, new FrameLayout.LayoutParams(-1, -1));

        // Guest "Preparando…" overlay (shows transfer progress while keeping chat live below!)
        preparingOverlay = new LinearLayout(this);
        preparingOverlay.setOrientation(LinearLayout.VERTICAL);
        preparingOverlay.setGravity(Gravity.CENTER);
        preparingOverlay.setBackgroundColor(0xE8090F1D);
        preparingOverlay.setPadding(dp(24), dp(16), dp(24), dp(16));
        preparingOverlay.setVisibility(View.GONE);
        preparingOverlay.setClickable(true);

        prepSpinner = new ProgressBar(this);
        preparingOverlay.addView(prepSpinner, new LinearLayout.LayoutParams(dp(38), dp(38)));

        prepHeadingTv = label("Preparando…", 19f, Color.WHITE, true);
        prepHeadingTv.setPadding(0, dp(8), 0, dp(2));
        preparingOverlay.addView(prepHeadingTv);

        prepTitleTv = label("Esperando el video del anfitrión…", 13f, CYAN, true);
        prepTitleTv.setGravity(Gravity.CENTER);
        prepTitleTv.setMaxLines(2);
        prepTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        preparingOverlay.addView(prepTitleTv);

        prepProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        prepProgressBar.setMax(100);
        prepProgressBar.setProgress(0);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(-1, dp(8));
        pbLp.topMargin = dp(10);
        pbLp.leftMargin = dp(16);
        pbLp.rightMargin = dp(16);
        preparingOverlay.addView(prepProgressBar, pbLp);

        prepStatsTv = label("Conectando con el anfitrión…", 11.5f, 0xFFE2E8F0, false);
        prepStatsTv.setPadding(0, dp(6), 0, 0);
        preparingOverlay.addView(prepStatsTv);

        prepHintTv = label("Recibiendo el mismo archivo · Comentarios en vivo activos", 11f, MUTED, false);
        prepHintTv.setGravity(Gravity.CENTER);
        prepHintTv.setPadding(0, dp(4), 0, 0);
        preparingOverlay.addView(prepHintTv);

        prepRetryBtn = makePillBtn("Reintentar descarga", 0xFF0284C7, Color.WHITE, v -> {
            if (LocalWatchPartyManager.retryVideoTransfer()) {
                prepRetryBtn.setVisibility(View.GONE);
                prepSpinner.setVisibility(View.VISIBLE);
                prepHeadingTv.setText("Preparando…");
                prepStatsTv.setText("Reintentando transferencia…");
            }
        });
        prepRetryBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, dp(48));
        retryLp.topMargin = dp(10);
        preparingOverlay.addView(prepRetryBtn, retryLp);

        videoBox.addView(preparingOverlay, new FrameLayout.LayoutParams(-1, -1));
        roomPortraitCol.addView(videoBox, new LinearLayout.LayoutParams(-1, dp(220)));

        // Room Info Strip (below video, YouTube-style)
        infoBar = new LinearLayout(this);
        infoBar.setOrientation(LinearLayout.VERTICAL);
        infoBar.setBackgroundColor(SURFACE);
        infoBar.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout infoRow1 = new LinearLayout(this);
        infoRow1.setGravity(Gravity.CENTER_VERTICAL);

        roomTitleTv = label("Sala Party", 15f, TEXT, true);
        roomTitleTv.setMaxLines(1);
        roomTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        infoRow1.addView(roomTitleTv, new LinearLayout.LayoutParams(0, -2, 1f));

        roomRoleBadge = label("INVITADO", 10f, Color.WHITE, true);
        roomRoleBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        roomRoleBadge.setBackground(roundRect(ACCENT, 0x00000000, dp(8)));
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(-2, -2);
        rbLp.leftMargin = dp(6);
        infoRow1.addView(roomRoleBadge, rbLp);

        roomNetPill = label("Wi-Fi + BT", 10f, 0xFF86EFAC, true);
        roomNetPill.setPadding(dp(8), dp(3), dp(8), dp(3));
        roomNetPill.setBackground(roundRect(0xFF14532D, 0x5522C55E, dp(8)));
        LinearLayout.LayoutParams npLp = new LinearLayout.LayoutParams(-2, -2);
        npLp.leftMargin = dp(6);
        infoRow1.addView(roomNetPill, npLp);

        roomSyncPill = label("En espera", 10f, MUTED, true);
        roomSyncPill.setPadding(dp(8), dp(3), dp(8), dp(3));
        roomSyncPill.setBackground(roundRect(SURFACE_ALT, BORDER, dp(8)));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(-2, -2);
        spLp.leftMargin = dp(6);
        infoRow1.addView(roomSyncPill, spLp);
        infoBar.addView(infoRow1);

        LinearLayout infoRow2 = new LinearLayout(this);
        infoRow2.setGravity(Gravity.CENTER_VERTICAL);
        infoRow2.setPadding(0, dp(6), 0, 0);

        LinearLayout metaCol = new LinearLayout(this);
        metaCol.setOrientation(LinearLayout.VERTICAL);
        roomPeersTv = label("0 conectados", 11.5f, CYAN, true);
        roomIpTv = label("", 11f, MUTED, false);
        roomIpTv.setMaxLines(1);
        roomIpTv.setEllipsize(TextUtils.TruncateAt.END);
        metaCol.addView(roomPeersTv);
        metaCol.addView(roomIpTv);
        infoRow2.addView(metaCol, new LinearLayout.LayoutParams(0, -2, 1f));

        changeVideoBtn = makePillBtn("Cambiar video", SURFACE_ALT, CYAN, v -> showPickVideoSourceDialog(false));
        LinearLayout.LayoutParams cvLp = new LinearLayout.LayoutParams(-2, dp(48));
        cvLp.rightMargin = dp(6);
        infoRow2.addView(changeVideoBtn, cvLp);

        leaveRoomBtn = makePillBtn("Salir", 0xFF450A0A, 0xFFFCA5A5, v -> confirmLeaveRoom());
        infoRow2.addView(leaveRoomBtn, new LinearLayout.LayoutParams(-2, dp(48)));
        infoBar.addView(infoRow2);

        roomPortraitCol.addView(infoBar, new LinearLayout.LayoutParams(-1, -2));

        // Thin divider
        View div = new View(this);
        div.setBackgroundColor(BORDER);
        roomPortraitCol.addView(div, new LinearLayout.LayoutParams(-1, dp(1)));

        // Live Comments Section (fills remaining space below info bar)
        buildCommentsSection();
        roomPortraitCol.addView(commentsBox, new LinearLayout.LayoutParams(-1, 0, 1f));

        roomRoot.addView(roomPortraitCol, new FrameLayout.LayoutParams(-1, -1));
    }

    private void buildCommentsSection() {
        commentsBox = new LinearLayout(this);
        commentsBox.setOrientation(LinearLayout.VERTICAL);
        commentsBox.setBackgroundColor(BG);

        // Header
        LinearLayout cHead = new LinearLayout(this);
        cHead.setGravity(Gravity.CENTER_VERTICAL);
        cHead.setPadding(dp(12), dp(8), dp(8), dp(8));
        cHead.setBackgroundColor(SURFACE);

        ImageView cIcon = new ImageView(this);
        cIcon.setImageResource(R.drawable.ic_yt_comment);
        cIcon.setColorFilter(CYAN);
        cIcon.setContentDescription("Comentarios en vivo");
        cHead.addView(cIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));

        TextView cTitle = label("Comentarios en vivo", 13.5f, TEXT, true);
        cTitle.setPadding(dp(8), 0, 0, 0);
        cHead.addView(cTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        View dot = new View(this);
        dot.setBackground(circle(0xFFEF4444, 0));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(6);
        cHead.addView(dot, dlp);
        cHead.addView(label("En directo", 11f, MUTED, false));
        commentsBox.addView(cHead, new LinearLayout.LayoutParams(-1, -2));

        // Message list
        msgScroll = new ScrollView(this);
        msgScroll.setFillViewport(true);
        msgList = new LinearLayout(this);
        msgList.setOrientation(LinearLayout.VERTICAL);
        msgList.setPadding(dp(10), dp(8), dp(10), dp(8));
        msgScroll.addView(msgList);
        commentsBox.addView(msgScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Quick emojis strip
        HorizontalScrollView emojiScroll = new HorizontalScrollView(this);
        emojiScroll.setHorizontalScrollBarEnabled(false);
        emojiScroll.setBackgroundColor(SURFACE);
        LinearLayout emojiRow = new LinearLayout(this);
        emojiRow.setPadding(dp(8), dp(4), dp(8), dp(4));
        for (String em : QUICK_EMOJIS) {
            TextView eb = label(em, 19f, Color.WHITE, false);
            eb.setGravity(Gravity.CENTER);
            eb.setBackground(roundRect(SURFACE_ALT, BORDER, dp(16)));
            eb.setPadding(dp(10), dp(4), dp(10), dp(4));
            eb.setMinimumWidth(dp(48));
            eb.setMinimumHeight(dp(48));
            eb.setContentDescription("Enviar reacción " + em);
            eb.setOnClickListener(v -> LocalWatchPartyManager.sendTextMessage(em));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-2, -2);
            elp.rightMargin = dp(6);
            emojiRow.addView(eb, elp);
        }
        emojiScroll.addView(emojiRow);
        commentsBox.addView(emojiScroll, new LinearLayout.LayoutParams(-1, -2));

        // Bottom composer bar
        LinearLayout comp = new LinearLayout(this);
        comp.setGravity(Gravity.CENTER_VERTICAL);
        comp.setPadding(dp(6), dp(6), dp(6), dp(8));
        comp.setBackgroundColor(SURFACE);

        ImageButton imgBtn = makeIconBtn(R.drawable.ic_folder, CYAN, "Enviar imagen", v -> pickImage());
        comp.addView(imgBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        micBtn = makeIconBtn(R.drawable.ic_mic, ACCENT, "Grabar nota de voz", v -> toggleVoiceRecord());
        comp.addView(micBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        msgInput = new EditText(this);
        msgInput.setHint("Comentar en vivo…");
        msgInput.setHintTextColor(MUTED);
        msgInput.setTextColor(Color.WHITE);
        msgInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        msgInput.setMaxLines(3);
        msgInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        msgInput.setBackground(roundRect(SURFACE_ALT, BORDER, dp(20)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -2, 1f);
        ilp.leftMargin = dp(4);
        ilp.rightMargin = dp(4);
        comp.addView(msgInput, ilp);

        ImageButton sendBtn = makeIconBtn(R.drawable.ic_yt_send, Color.WHITE, "Enviar comentario", v -> {
            String t = msgInput.getText().toString().trim();
            if (!t.isEmpty()) {
                LocalWatchPartyManager.sendTextMessage(t);
                msgInput.setText("");
            }
        });
        sendBtn.setBackground(circle(0xFF0284C7, 0));
        comp.addView(sendBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        commentsBox.addView(comp, new LinearLayout.LayoutParams(-1, -2));
    }

    // ---- Player ----

    private void initPlayer() {
        player = new ExoPlayer.Builder(this).build();
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int playbackState) {
                boolean buffering = playbackState == Player.STATE_BUFFERING && videoReady;
                bufferingSpinner.setVisibility(buffering ? View.VISIBLE : View.GONE);
                LocalWatchPartyManager.reportLocalBuffering(buffering);
                if (playbackState == Player.STATE_READY && videoReady && pendingSync != null) {
                    LocalWatchPartyManager.SyncState st = pendingSync;
                    pendingSync = null;
                    applyRemoteSync(st);
                }
                updatePlayPauseIcon();
            }
            @Override public void onIsPlayingChanged(boolean isPlaying) {
                updatePlayPauseIcon();
                if (isPlaying) scheduleHideControls();
                else setControlsVisible(true);
            }
            @Override public void onVideoSizeChanged(@NonNull VideoSize videoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoWidth = videoSize.width;
                    videoHeight = videoSize.height;
                    adjustSurfaceAspect();
                }
            }
            @Override public void onPlayerError(@NonNull PlaybackException error) {
                toast("Error al reproducir el video: " + (error.getMessage() != null ? error.getMessage() : "códec no compatible"));
            }
        });
        player.setVideoSurfaceView(surfaceView);
    }

    private void loadLocalUri(Uri uri, String title, boolean autoPlay) {
        if (player == null || uri == null) return;
        videoReady = true;
        hidePreparingOverlay();
        roomTitleTv.setText(title);
        overlayTitleTv.setText(title);
        player.setMediaItem(MediaItem.fromUri(uri));
        player.prepare();
        player.setPlayWhenReady(autoPlay);
        updatePlayPauseIcon();
        setControlsVisible(true);
        scheduleHideControls();
    }

    private void adjustSurfaceAspect() {
        if (videoBox == null || surfaceView == null) return;
        int boxW = videoBox.getWidth();
        int boxH = videoBox.getHeight();
        if (boxW <= 0 || boxH <= 0 || videoWidth <= 0 || videoHeight <= 0) return;
        float videoAspect = (float) videoWidth / videoHeight;
        float boxAspect = (float) boxW / boxH;
        int w = boxW;
        int h = boxH;
        if (videoAspect > boxAspect) {
            h = Math.round(boxW / videoAspect);
        } else {
            w = Math.round(boxH * videoAspect);
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surfaceView.getLayoutParams();
        if (lp.width != w || lp.height != h) {
            lp.width = w;
            lp.height = h;
            lp.gravity = Gravity.CENTER;
            surfaceView.setLayoutParams(lp);
        }
    }

    private void setControlsVisible(boolean visible) {
        controlsVisible = visible;
        controlsOverlay.setVisibility(visible ? View.VISIBLE : View.GONE);
        handler.removeCallbacks(hideControlsTask);
        if (visible) scheduleHideControls();
    }

    private void scheduleHideControls() {
        handler.removeCallbacks(hideControlsTask);
        if (player != null && player.isPlaying() && !isSeeking && videoReady) {
            handler.postDelayed(hideControlsTask, 3500L);
        }
    }

    private void updatePlayPauseIcon() {
        if (playPauseBtn == null) return;
        boolean playing = player != null && player.isPlaying();
        playPauseBtn.setImageResource(playing ? R.drawable.ic_p_pause : R.drawable.ic_p_play);
    }

    // ---- Fullscreen Toggle (Optional) ----

    private void setFullscreen(boolean enable) {
        isFullscreen = enable;
        if (enable) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            infoBar.setVisibility(View.GONE);
            ViewGroup.LayoutParams vlp = videoBox.getLayoutParams();
            vlp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            vlp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            videoBox.setLayoutParams(vlp);
            fullscreenBtn.setImageResource(R.drawable.ic_p_fullscreen_exit);
            fullscreenBtn.setContentDescription("Salir de pantalla completa");
            overlayCommentsBtn.setVisibility(View.VISIBLE);
            showFullscreenComments = false;
            moveCommentsToParent(false);
            commentsBox.setVisibility(View.GONE);
            applySystemBars(true);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            showFullscreenComments = false;
            moveCommentsToParent(true);
            commentsBox.setVisibility(View.VISIBLE);
            commentsBox.setBackgroundColor(BG);
            infoBar.setVisibility(View.VISIBLE);
            overlayCommentsBtn.setVisibility(View.GONE);
            fullscreenBtn.setImageResource(R.drawable.ic_p_fullscreen);
            fullscreenBtn.setContentDescription("Pantalla completa");
            int w = getResources().getDisplayMetrics().widthPixels;
            ViewGroup.LayoutParams vlp = videoBox.getLayoutParams();
            vlp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            vlp.height = Math.max(dp(180), w * 9 / 16);
            videoBox.setLayoutParams(vlp);
            applySystemBars(false);
        }
        videoBox.post(this::adjustSurfaceAspect);
    }

    private void toggleFullscreenComments() {
        if (!isFullscreen) return;
        showFullscreenComments = !showFullscreenComments;
        if (showFullscreenComments) {
            moveCommentsToParent(false);
            commentsBox.setBackgroundColor(0xDD090F1D);
            commentsBox.setVisibility(View.VISIBLE);
            msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
        } else {
            commentsBox.setVisibility(View.GONE);
        }
    }

    private void moveCommentsToParent(boolean portrait) {
        ViewGroup parent = (ViewGroup) commentsBox.getParent();
        if (parent != null) parent.removeView(commentsBox);
        if (portrait) {
            roomPortraitCol.addView(commentsBox, new LinearLayout.LayoutParams(-1, 0, 1f));
        } else {
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
            roomRoot.addView(commentsBox, flp);
        }
    }

    private void applySystemBars(boolean hide) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController ctl = getWindow().getInsetsController();
            if (ctl != null) {
                if (hide) {
                    ctl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    ctl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    ctl.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                }
            }
        } else {
            View decor = getWindow().getDecorView();
            if (hide) {
                decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                );
            } else {
                decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            }
        }
    }

    // ---- Hardware Gate (Mandatory Wi-Fi AND Bluetooth) ----

    private boolean hasBluetoothPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        return ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
            && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ActivityCompat.requestPermissions(this, new String[]{
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE
            }, REQ_PERM_BT);
        }
    }

    private void updateHardwareBanner() {
        boolean wifiOn = LocalWatchPartyManager.isWifiEnabled(this);
        boolean btOn = LocalWatchPartyManager.isBluetoothEnabled(this);
        boolean btPermOk = hasBluetoothPermissions();

        wifiStatusTv.setText("Wi-Fi: " + (wifiOn ? "Activo" : "Apagado"));
        wifiStatusTv.setTextColor(wifiOn ? GREEN : RED);
        wifiActionBtn.setText(wifiOn ? "Listo" : "Activar Wi-Fi");
        wifiActionBtn.setTextColor(wifiOn ? GREEN : CYAN);

        btStatusTv.setText("Bluetooth: " + (btOn ? "Activo" : "Apagado"));
        btStatusTv.setTextColor(btOn ? GREEN : RED);
        btActionBtn.setText(btOn ? "Listo" : "Activar BT");
        btActionBtn.setTextColor(btOn ? GREEN : ACCENT);

        btPermBtn.setVisibility(btPermOk ? View.GONE : View.VISIBLE);

        boolean bothOk = wifiOn && btOn;
        if (!bothOk) {
            hwGateHintTv.setText("Wi-Fi y Bluetooth deben estar activos al mismo tiempo para crear o entrar a una sala.");
            hwGateHintTv.setTextColor(AMBER);
        } else if (!btPermOk) {
            hwGateHintTv.setText("Concede permisos de Bluetooth para conectar dispositivos cercanos.");
            hwGateHintTv.setTextColor(AMBER);
        } else {
            hwGateHintTv.setText("Wi-Fi y Bluetooth listos. Ya puedes crear o unirte a una sala.");
            hwGateHintTv.setTextColor(GREEN);
        }

        String ip = LocalWatchPartyManager.getLocalIpv4();
        lobbyIpTv.setText(ip.isEmpty() ? "IP local: sin asignar (conéctate a la misma red Wi-Fi)" : "Tu IP local: " + ip);

        float alpha = bothOk ? 1f : 0.65f;
        createRoomBtn.setAlpha(alpha);
        joinWifiBtn.setAlpha(alpha);
        joinIpBtn.setAlpha(alpha);
        joinBtBtn.setAlpha(alpha);

        if (roomNetPill != null) {
            if (bothOk) {
                roomNetPill.setText("Wi-Fi + BT");
                roomNetPill.setTextColor(0xFF86EFAC);
                roomNetPill.setBackground(roundRect(0xFF14532D, 0x5522C55E, dp(8)));
            } else {
                roomNetPill.setText(!wifiOn ? "Sin Wi-Fi" : "Sin BT");
                roomNetPill.setTextColor(0xFFFCA5A5);
                roomNetPill.setBackground(roundRect(0xFF450A0A, 0x55EF4444, dp(8)));
            }
        }
    }

    private boolean requireWifiAndBt() {
        boolean wifiOn = LocalWatchPartyManager.isWifiEnabled(this);
        boolean btOn = LocalWatchPartyManager.isBluetoothEnabled(this);
        if (wifiOn && btOn) return true;

        String msg;
        if (!wifiOn && !btOn) {
            msg = "Debes activar Wi-Fi y Bluetooth obligatoriamente para usar Salas Party.";
        } else if (!wifiOn) {
            msg = "Debes activar el Wi-Fi obligatoriamente para usar Salas Party.";
        } else {
            msg = "Debes activar el Bluetooth obligatoriamente para usar Salas Party.";
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this)
            .setTitle("Wi-Fi y Bluetooth requeridos")
            .setMessage(msg)
            .setNegativeButton("Cerrar", null);
        if (!wifiOn) b.setPositiveButton("Activar Wi-Fi", (d, w) -> openWifiSettings());
        if (!btOn) b.setNeutralButton("Activar Bluetooth", (d, w) -> requestEnableBluetooth());
        b.show();
        return false;
    }

    private void openWifiSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startActivity(new Intent(Settings.Panel.ACTION_WIFI));
            } else {
                startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
            }
        } catch (Throwable t) {
            try { startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); } catch (Throwable ignored) {}
        }
    }

    private void requestEnableBluetooth() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBluetoothPermissions()) {
            requestBluetoothPermissions();
            return;
        }
        try {
            Intent enable = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
            startActivityForResult(enable, REQ_ENABLE_BT);
        } catch (Throwable t) {
            try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Throwable ignored) {}
        }
    }

    // ---- Host Video Picking ----

    private void showPickVideoSourceDialog(boolean startNewRoom) {
        List<Downloads.Item> dlVideos = new ArrayList<>();
        try {
            for (Downloads.Item it : Downloads.items) {
                if ("done".equals(it.status) && !it.isAudioItem() && it.out != null && !it.out.isEmpty()) {
                    dlVideos.add(it);
                }
            }
        } catch (Throwable ignored) {}

        String[] options = new String[dlVideos.size() + 1];
        options[0] = "Elegir video del dispositivo (galería / archivos)";
        for (int i = 0; i < dlVideos.size(); i++) {
            Downloads.Item it = dlVideos.get(i);
            String title = it.name != null && !it.name.isEmpty() ? it.name : "Video descargado";
            options[i + 1] = title + (it.total > 0L ? " (" + fmtBytes(it.total) + ")" : "");
        }

        new AlertDialog.Builder(this)
            .setTitle(startNewRoom ? "Elige el video para la sala" : "Cambiar video de la sala")
            .setItems(options, (d, which) -> {
                hasPendingRoomStart = startNewRoom;
                if (which == 0) {
                    launchDeviceVideoPicker();
                } else {
                    Downloads.Item chosen = dlVideos.get(which - 1);
                    startHostWithDownloadItem(chosen, startNewRoom);
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private void launchDeviceVideoPicker() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("video/*");
        pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(pick, REQ_PICK_VIDEO);
        } catch (Throwable t) {
            toast("No se encontró un selector de videos en este dispositivo.");
        }
    }

    private void startHostWithDownloadItem(Downloads.Item it, boolean startNewRoom) {
        String out = it.out;
        String title = it.name != null && !it.name.isEmpty() ? it.name : "Video Local";
        String ext = it.ext != null && !it.ext.isEmpty() ? it.ext : guessExt(title, "mp4");
        String mime = "video/" + LocalWatchPartyManager.sanitizeVideoExt(ext);
        File localFile = null;
        Uri contentUri = null;
        long size = Math.max(0L, it.total);

        if (out.startsWith("content://")) {
            contentUri = Uri.parse(out);
            size = queryUriSize(contentUri, size);
        } else {
            localFile = new File(out);
            if (!localFile.exists()) {
                toast("El archivo ya no existe en el dispositivo.");
                return;
            }
            size = localFile.length();
        }
        String fileName = localFile != null ? localFile.getName() : (title + "." + ext);
        if (startNewRoom) {
            LocalWatchPartyManager.startHost(this, title, true, true);
        }
        LocalWatchPartyManager.setSharedVideo(this, title, fileName, ext, mime, size, localFile, contentUri);
        enterRoomUi(true);
        Uri playUri = localFile != null ? Uri.fromFile(localFile) : contentUri;
        loadLocalUri(playUri, title, false);
        reloadChatHistory();
        updateRoomStatusHeader();
    }

    private void handlePickedVideoUri(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {}

        String displayName = "Video Local";
        long size = 0L;
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && !c.isNull(ni)) displayName = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) size = Math.max(0L, c.getLong(si));
            }
        } catch (Throwable ignored) {}

        String mime = getContentResolver().getType(uri);
        if (mime == null || mime.isEmpty()) mime = "video/mp4";
        String ext = guessExt(displayName, mime.contains("/") ? mime.substring(mime.indexOf('/') + 1) : "mp4");
        String title = displayName.replaceFirst("\\.[^.]+$", "").trim();
        if (title.isEmpty()) title = displayName;

        if (hasPendingRoomStart || !LocalWatchPartyManager.isActive()) {
            LocalWatchPartyManager.startHost(this, title, true, true);
        }
        LocalWatchPartyManager.setSharedVideo(this, title, displayName, ext, mime, size, null, uri);
        enterRoomUi(true);
        loadLocalUri(uri, title, false);
        reloadChatHistory();
        updateRoomStatusHeader();
    }

    // ---- Guest Join Flows ----

    private void discoverWifiRooms() {
        Toast.makeText(this, "Buscando salas en tu red Wi-Fi…", Toast.LENGTH_SHORT).show();
        LocalWatchPartyManager.discoverRoomsWifi(2400L, rooms -> {
            if (isFinishing() || isDestroyed()) return kotlin.Unit.INSTANCE;
            if (rooms == null || rooms.isEmpty()) {
                new AlertDialog.Builder(this)
                    .setTitle("Sin salas encontradas")
                    .setMessage("No se detectaron salas Wi-Fi automáticas en tu red.\nPuedes unirte escribiendo la IP del anfitrión.")
                    .setPositiveButton("IP manual", (d, w) -> showManualIpDialog())
                    .setNegativeButton("Cerrar", null)
                    .show();
                return kotlin.Unit.INSTANCE;
            }
            String[] labels = new String[rooms.size()];
            for (int i = 0; i < rooms.size(); i++) {
                LocalWatchPartyManager.DiscoveredRoom r = rooms.get(i);
                labels[i] = r.getHostName() + (r.getTitle().isEmpty() ? "" : " · " + r.getTitle()) + "\n" + r.getIp();
            }
            new AlertDialog.Builder(this)
                .setTitle("Salas encontradas (" + rooms.size() + ")")
                .setItems(labels, (d, which) -> {
                    LocalWatchPartyManager.DiscoveredRoom chosen = rooms.get(which);
                    joinWifiAndShowPreparing(chosen.getIp(), chosen.getPort(), chosen.getTitle());
                })
                .setNegativeButton("Cancelar", null)
                .show();
            return kotlin.Unit.INSTANCE;
        });
    }

    private void showManualIpDialog() {
        EditText input = new EditText(this);
        input.setHint("Ej: 192.168.1.25");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setPadding(dp(16), dp(14), dp(16), dp(14));
        String myIp = LocalWatchPartyManager.getLocalIpv4();
        new AlertDialog.Builder(this)
            .setTitle("Unirse por IP Wi-Fi")
            .setMessage(myIp.isEmpty() ? "Introduce la IP que muestra el anfitrión:" : "Tu IP: " + myIp + "\nIntroduce la IP del anfitrión:")
            .setView(input)
            .setPositiveButton("Conectar", (d, w) -> {
                String raw = input.getText().toString().trim();
                if (!raw.isEmpty()) {
                    joinWifiAndShowPreparing(raw, LocalWatchPartyManager.TCP_PORT, "");
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private void joinWifiAndShowPreparing(String ip, int port, String knownTitle) {
        if (!requireWifiAndBt()) return;
        videoReady = false;
        pendingSync = null;
        LocalWatchPartyManager.joinWifi(this, ip, port);
        enterRoomUi(false);
        showPreparingOverlay(knownTitle == null || knownTitle.isEmpty() ? "Esperando video del anfitrión…" : knownTitle);
        reloadChatHistory();
        updateRoomStatusHeader();
    }

    private void showBluetoothJoinDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBluetoothPermissions()) {
            requestBluetoothPermissions();
            return;
        }
        List<BluetoothDevice> devs = LocalWatchPartyManager.pairedBluetoothDevices(this);
        if (devs.isEmpty()) {
            new AlertDialog.Builder(this)
                .setTitle("Bluetooth")
                .setMessage("No hay dispositivos vinculados todavía. Vincula el teléfono del anfitrión en Ajustes de Bluetooth.")
                .setPositiveButton("Abrir Bluetooth", (d, w) -> {
                    try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Throwable ignored) {}
                })
                .setNegativeButton("Cerrar", null)
                .show();
            return;
        }
        String[] names = new String[devs.size()];
        for (int i = 0; i < devs.size(); i++) {
            BluetoothDevice d = devs.get(i);
            String n;
            try { n = d.getName(); } catch (SecurityException e) { n = null; }
            names[i] = (n != null && !n.isEmpty() ? n : "Dispositivo") + " · " + d.getAddress();
        }
        new AlertDialog.Builder(this)
            .setTitle("Elegir anfitrión por Bluetooth")
            .setItems(names, (d, which) -> {
                videoReady = false;
                pendingSync = null;
                LocalWatchPartyManager.joinBluetooth(this, devs.get(which));
                enterRoomUi(false);
                showPreparingOverlay("Conectando por Bluetooth y esperando video…");
                reloadChatHistory();
                updateRoomStatusHeader();
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    // ---- View Mode Transitions ----

    private void showLobbyUi() {
        lobbyView.setVisibility(View.VISIBLE);
        roomRoot.setVisibility(View.GONE);
        if (isFullscreen) setFullscreen(false);
        updateHardwareBanner();
    }

    private void enterRoomUi(boolean isHostMode) {
        lobbyView.setVisibility(View.GONE);
        roomRoot.setVisibility(View.VISIBLE);
        changeVideoBtn.setVisibility(isHostMode ? View.VISIBLE : View.GONE);
        updateRoomStatusHeader();
        if (isHostMode) hidePreparingOverlay();
    }

    private void showPreparingOverlay(String titleText) {
        preparingOverlay.setVisibility(View.VISIBLE);
        controlsOverlay.setVisibility(View.GONE);
        prepSpinner.setVisibility(View.VISIBLE);
        prepRetryBtn.setVisibility(View.GONE);
        prepHeadingTv.setText("Preparando…");
        prepTitleTv.setText(titleText != null && !titleText.isEmpty() ? titleText : "Esperando video del anfitrión…");
        prepProgressBar.setProgress(0);
        prepStatsTv.setText("Conectando con el anfitrión…");
        prepHintTv.setText("Recibiendo el mismo archivo · Comentarios en vivo activos");
        roomTitleTv.setText(titleText != null && !titleText.isEmpty() ? titleText : "Preparando…");
        overlayTitleTv.setText(roomTitleTv.getText());
    }

    private void hidePreparingOverlay() {
        preparingOverlay.setVisibility(View.GONE);
        setControlsVisible(true);
    }

    private void updateRoomStatusHeader() {
        boolean host = LocalWatchPartyManager.isHost();
        int peers = LocalWatchPartyManager.peerCount();
        roomRoleBadge.setText(host ? "ANFITRIÓN" : "INVITADO");
        roomRoleBadge.setBackground(roundRect(host ? ACCENT : 0xFF0284C7, 0x00000000, dp(8)));
        roomPeersTv.setText(peers + (peers == 1 ? " conectado en vivo" : " conectados en vivo"));
        roomIpTv.setText(LocalWatchPartyManager.roomLabel());
        changeVideoBtn.setVisibility(host ? View.VISIBLE : View.GONE);
    }

    private void confirmLeaveRoom() {
        new AlertDialog.Builder(this)
            .setTitle("¿Salir de la sala?")
            .setMessage(LocalWatchPartyManager.isHost()
                ? "Si sales, se cerrará la sala para todos los invitados."
                : "Dejarás de recibir el video y la sincronización en vivo.")
            .setPositiveButton("Salir", (d, w) -> {
                if (player != null) {
                    player.stop();
                    player.clearMediaItems();
                }
                videoReady = false;
                pendingSync = null;
                isRateNudging = false;
                appliedRate = 1.0f;
                LocalWatchPartyManager.leave();
                if (isFullscreen) setFullscreen(false);
                showLobbyUi();
            })
            .setNegativeButton("Seguir viendo", null)
            .show();
    }

    // ---- LocalWatchPartyManager.Listener ----

    @Override
    public void onStatusChanged(boolean active, boolean isHost, int peerCount, @NonNull String roomLabel) {
        updateRoomStatusHeader();
        if (!active && roomRoot.getVisibility() == View.VISIBLE && !isFinishing()) {
            showLobbyUi();
        }
    }

    @Override
    public void onSyncReceived(@NonNull LocalWatchPartyManager.SyncState state) {
        if (LocalWatchPartyManager.isHost()) return;
        if (!videoReady || player == null || player.getPlaybackState() == Player.STATE_IDLE) {
            pendingSync = state;
            return;
        }
        applyRemoteSync(state);
    }

    private void applyRemoteSync(LocalWatchPartyManager.SyncState st) {
        if (player == null || st == null || suppressSync) return;
        suppressSync = true;
        try {
            long target = LocalWatchPartyManager.computeCompensatedTarget(st, System.currentTimeMillis());
            long currentPos = Math.max(0L, player.getCurrentPosition());
            long signedDrift = target - currentPos;
            boolean forceSeek = "seek".equals(st.getAction());
            boolean shouldPlay = "play".equals(st.getAction())
                || ("heartbeat".equals(st.getAction()) && st.getPlaying())
                || (forceSeek && st.getPlaying());

            if (!shouldPlay) {
                if (player.isPlaying()) player.pause();
                if (Math.abs(signedDrift) > 250L || forceSeek) {
                    player.seekTo(target);
                }
                if (appliedRate != 1.0f) {
                    player.setPlaybackParameters(new PlaybackParameters(1.0f));
                    appliedRate = 1.0f;
                }
                isRateNudging = false;
                LocalWatchPartyManager.reportSyncDrift(0L, LocalWatchPartyManager.SyncHealth.SYNCED);
            } else {
                LocalWatchPartyManager.DriftCorrection corr = LocalWatchPartyManager.computeDriftCorrection(
                    signedDrift, st.getRate(), forceSeek, isRateNudging
                );
                if (corr.getMode() == LocalWatchPartyManager.DriftMode.HARD_SEEK) {
                    player.seekTo(target);
                    if (appliedRate != corr.getPlaybackRate()) {
                        player.setPlaybackParameters(new PlaybackParameters(corr.getPlaybackRate()));
                        appliedRate = corr.getPlaybackRate();
                    }
                    isRateNudging = false;
                } else if (corr.getMode() == LocalWatchPartyManager.DriftMode.RATE_NUDGE) {
                    if (Math.abs(appliedRate - corr.getPlaybackRate()) > 0.005f) {
                        player.setPlaybackParameters(new PlaybackParameters(corr.getPlaybackRate()));
                        appliedRate = corr.getPlaybackRate();
                    }
                    isRateNudging = true;
                } else {
                    if (Math.abs(appliedRate - corr.getPlaybackRate()) > 0.005f) {
                        player.setPlaybackParameters(new PlaybackParameters(corr.getPlaybackRate()));
                        appliedRate = corr.getPlaybackRate();
                    }
                    isRateNudging = false;
                }
                if (!player.isPlaying()) player.play();
                LocalWatchPartyManager.reportSyncDrift(signedDrift, corr.getHealth());
            }
            updatePlayPauseIcon();
        } finally {
            suppressSync = false;
        }
    }

    @Override
    public void onTelemetryUpdated(@NonNull LocalWatchPartyManager.Telemetry t) {
        updateSyncPill(t);
    }

    private void updateSyncPill(LocalWatchPartyManager.Telemetry t) {
        if (roomSyncPill == null || t == null) return;
        String rttPart = t.getRttMs() >= 0L ? " · " + t.getRttMs() + " ms" : "";
        String label;
        int fg;
        int bg;
        int stroke;
        switch (t.getHealth()) {
            case SYNCED:
                label = "Sincronizado" + rttPart;
                fg = 0xFF86EFAC;
                bg = 0xFF14532D;
                stroke = 0x5522C55E;
                break;
            case DRIFTING:
                label = "Ajustando" + rttPart;
                fg = 0xFFFDE68A;
                bg = 0xFF451A03;
                stroke = 0x55F59E0B;
                break;
            case SYNCING:
                label = "Sincronizando" + rttPart;
                fg = 0xFF7DD3FC;
                bg = 0xFF0C4A6E;
                stroke = 0x5538BDF8;
                break;
            case BUFFERING:
                String who = t.getBufferingPeer();
                label = who.isEmpty() ? "Bufereando…" : "Bufereando: " + who;
                fg = 0xFFFDE68A;
                bg = 0xFF451A03;
                stroke = 0x55F59E0B;
                break;
            case RECONNECTING:
                label = "Reconectando…";
                fg = 0xFFFCA5A5;
                bg = 0xFF450A0A;
                stroke = 0x55EF4444;
                break;
            default:
                label = rttPart.isEmpty() ? "En espera" : "Sala" + rttPart;
                fg = MUTED;
                bg = SURFACE_ALT;
                stroke = BORDER;
                break;
        }
        roomSyncPill.setText(label);
        roomSyncPill.setTextColor(fg);
        roomSyncPill.setBackground(roundRect(bg, stroke, dp(8)));
    }

    @Override
    public void onVideoOffer(@NonNull LocalWatchPartyManager.VideoOffer offer) {
        if (LocalWatchPartyManager.isHost()) return;
        videoReady = false;
        pendingSync = null;
        if (player != null) {
            player.stop();
            player.clearMediaItems();
        }
        showPreparingOverlay(offer.getTitle());
        prepStatsTv.setText("Iniciando descarga · " + fmtBytes(offer.getSizeBytes()));
    }

    @Override
    public void onVideoTransferProgress(@NonNull String fileId, long receivedBytes, long totalBytes, long speedBps) {
        if (LocalWatchPartyManager.isHost()) return;
        if (preparingOverlay.getVisibility() != View.VISIBLE) {
            preparingOverlay.setVisibility(View.VISIBLE);
        }
        prepSpinner.setVisibility(View.VISIBLE);
        prepRetryBtn.setVisibility(View.GONE);
        prepHeadingTv.setText("Preparando…");
        int pct = totalBytes > 0L ? (int) Math.min(100L, (receivedBytes * 100L) / totalBytes) : 0;
        prepProgressBar.setProgress(pct);
        String speedStr = speedBps > 0L ? fmtBytes(speedBps) + "/s" : "calculando…";
        String totalStr = totalBytes > 0L ? fmtBytes(totalBytes) : "?";
        prepStatsTv.setText(pct + "% · " + fmtBytes(receivedBytes) + " / " + totalStr + " · " + speedStr);
    }

    @Override
    public void onVideoReady(@NonNull File localFile, @NonNull LocalWatchPartyManager.VideoOffer offer) {
        if (LocalWatchPartyManager.isHost()) return;
        loadLocalUri(Uri.fromFile(localFile), offer.getTitle(), false);
        toast("¡Video listo! Sincronizando con la sala…");
    }

    @Override
    public void onVideoTransferError(@NonNull String message) {
        if (LocalWatchPartyManager.isHost()) return;
        preparingOverlay.setVisibility(View.VISIBLE);
        prepSpinner.setVisibility(View.GONE);
        prepHeadingTv.setText("Error al preparar video");
        prepStatsTv.setText(message);
        prepRetryBtn.setVisibility(View.VISIBLE);
    }

    @Override
    public void onChatMessage(@NonNull LocalWatchPartyManager.ChatMessage msg) {
        appendMessageView(msg);
        msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
    }

    @Override
    public void onError(@NonNull String message) {
        toast(message);
    }

    // ---- Chat / Live Comments ----

    private void reloadChatHistory() {
        msgList.removeAllViews();
        for (LocalWatchPartyManager.ChatMessage m : LocalWatchPartyManager.history()) {
            appendMessageView(m);
        }
        msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void appendMessageView(LocalWatchPartyManager.ChatMessage m) {
        if (m.getType() == LocalWatchPartyManager.MsgType.SYSTEM) {
            TextView sys = label(m.getText(), 11.5f, MUTED, false);
            sys.setGravity(Gravity.CENTER);
            sys.setPadding(dp(10), dp(4), dp(10), dp(4));
            sys.setBackground(roundRect(0x331E293B, 0, dp(10)));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
            slp.gravity = Gravity.CENTER_HORIZONTAL;
            slp.topMargin = dp(4);
            slp.bottomMargin = dp(4);
            msgList.addView(sys, slp);
            return;
        }

        // YouTube-Live-style horizontal comment row with avatar badge
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(dp(6), dp(6), dp(6), dp(6));

        String sender = m.getSender() != null && !m.getSender().isEmpty() ? m.getSender() : "U";
        int colorIdx = Math.abs(sender.hashCode()) % AVATAR_COLORS.length;
        TextView avatar = label(sender.substring(0, 1).toUpperCase(Locale.ROOT), 12f, Color.WHITE, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(circle(AVATAR_COLORS[colorIdx], 0));
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        avLp.rightMargin = dp(10);
        avLp.topMargin = dp(2);
        row.addView(avatar, avLp);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView nameTv = label(sender, 12f, m.getFromSelf() ? CYAN : 0xFFE2E8F0, true);
        metaRow.addView(nameTv);
        TextView tsTv = label(" · " + TIME_FMT.format(new Date(m.getTimestampMs())), 11f, MUTED, false);
        metaRow.addView(tsTv);
        body.addView(metaRow);

        if (m.getType() == LocalWatchPartyManager.MsgType.TEXT) {
            TextView tv = label(m.getText(), 13.5f, Color.WHITE, false);
            tv.setPadding(0, dp(2), 0, 0);
            body.addView(tv);
        } else if (m.getType() == LocalWatchPartyManager.MsgType.IMAGE) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setContentDescription("Imagen enviada por " + sender);
            Bitmap bm = decodeSampled(m.getLocalFilePath(), 480);
            if (bm != null) iv.setImageBitmap(bm);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(200), dp(150));
            ilp.topMargin = dp(4);
            body.addView(iv, ilp);
        } else if (m.getType() == LocalWatchPartyManager.MsgType.AUDIO) {
            long sec = Math.max(1L, m.getDurationMs() / 1000L);
            TextView playTv = label(
                (playingMsgId.equals(m.getId()) ? "Detener nota (" : "Reproducir voz (") + sec + " s)",
                12.5f, 0xFFFDE047, true
            );
            playTv.setMinimumHeight(dp(48));
            playTv.setGravity(Gravity.CENTER_VERTICAL);
            playTv.setPadding(dp(10), dp(4), dp(10), dp(4));
            playTv.setBackground(roundRect(SURFACE_ALT, BORDER, dp(10)));
            playTv.setOnClickListener(v -> togglePlayAudio(m, playTv, sec));
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, -2);
            al.topMargin = dp(4);
            body.addView(playTv, al);
        }

        row.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));
        msgList.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    // ---- Image Picker & Voice Recorder ----

    private void pickImage() {
        Intent doc = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*");
        try {
            startActivityForResult(doc, REQ_PICK_IMAGE);
        } catch (Throwable t) {
            toast("No hay selector de imágenes disponible.");
        }
    }

    private void sendImageFromUri(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return;
            Bitmap orig = BitmapFactory.decodeStream(in);
            if (orig == null) return;
            int maxDim = 960;
            int w = orig.getWidth(), h = orig.getHeight();
            Bitmap scaled = orig;
            if (w > maxDim || h > maxDim) {
                float r = Math.min((float) maxDim / w, (float) maxDim / h);
                scaled = Bitmap.createScaledBitmap(orig, Math.max(1, Math.round(w * r)), Math.max(1, Math.round(h * r)), true);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int q = 80;
            scaled.compress(Bitmap.CompressFormat.JPEG, q, out);
            while (out.size() > LocalWatchPartyManager.MAX_MEDIA_BYTES - 4096 && q > 35) {
                out.reset();
                q -= 15;
                scaled.compress(Bitmap.CompressFormat.JPEG, q, out);
            }
            byte[] bytes = out.toByteArray();
            if (scaled != orig) scaled.recycle();
            orig.recycle();
            LocalWatchPartyManager.sendMediaBytes(LocalWatchPartyManager.MsgType.IMAGE, bytes, "jpg", 0L);
        } catch (Throwable t) {
            runOnUiThread(() -> toast("No se pudo enviar la imagen."));
        }
    }

    private void toggleVoiceRecord() {
        if (isRecording) {
            stopRecordingAndSend();
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_AUDIO);
            return;
        }
        startRecording();
    }

    private void startRecording() {
        try {
            File outFile = new File(LocalWatchPartyManager.mediaDir(this), "rec_" + System.currentTimeMillis() + ".m4a");
            recorder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? new MediaRecorder(this) : new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioEncodingBitRate(64_000);
            recorder.setAudioSamplingRate(22_050);
            recorder.setMaxDuration(45_000);
            recorder.setOutputFile(outFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            currentRecFile = outFile;
            recStartMs = System.currentTimeMillis();
            isRecording = true;
            micBtn.setColorFilter(RED);
            toast("Grabando nota de voz… pulsa de nuevo para enviar.");
        } catch (Throwable t) {
            releaseRecorder();
            toast("No se pudo iniciar la grabación.");
        }
    }

    private void stopRecordingAndSend() {
        long dur = Math.max(0L, System.currentTimeMillis() - recStartMs);
        File f = currentRecFile;
        releaseRecorder();
        isRecording = false;
        micBtn.setColorFilter(ACCENT);
        if (f == null || !f.exists() || f.length() == 0L) return;
        ioExec.execute(() -> {
            try {
                byte[] bytes = readAllBytes(f);
                f.delete();
                LocalWatchPartyManager.sendMediaBytes(LocalWatchPartyManager.MsgType.AUDIO, bytes, "m4a", dur);
            } catch (Throwable t) {
                runOnUiThread(() -> toast("No se pudo enviar la nota de voz."));
            }
        });
    }

    private void releaseRecorder() {
        if (recorder != null) {
            try { recorder.stop(); } catch (Throwable ignored) {}
            try { recorder.release(); } catch (Throwable ignored) {}
            recorder = null;
        }
    }

    private void togglePlayAudio(LocalWatchPartyManager.ChatMessage m, TextView labelTv, long sec) {
        if (playingMsgId.equals(m.getId())) {
            stopAudioPlayback();
            labelTv.setText("Reproducir voz (" + sec + " s)");
            return;
        }
        stopAudioPlayback();
        try {
            audioPlayer = new MediaPlayer();
            audioPlayer.setDataSource(m.getLocalFilePath());
            audioPlayer.setOnCompletionListener(mp -> {
                stopAudioPlayback();
                labelTv.setText("Reproducir voz (" + sec + " s)");
            });
            audioPlayer.prepare();
            audioPlayer.start();
            playingMsgId = m.getId();
            labelTv.setText("Detener nota (" + sec + " s)");
        } catch (Throwable t) {
            stopAudioPlayback();
            toast("No se pudo reproducir el audio.");
        }
    }

    private void stopAudioPlayback() {
        playingMsgId = "";
        if (audioPlayer != null) {
            try { audioPlayer.stop(); } catch (Throwable ignored) {}
            try { audioPlayer.release(); } catch (Throwable ignored) {}
            audioPlayer = null;
        }
    }

    // ---- Activity Results & Permissions ----

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE_BT) {
            updateHardwareBanner();
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_PICK_VIDEO) {
            handlePickedVideoUri(uri);
        } else if (requestCode == REQ_PICK_IMAGE) {
            ioExec.execute(() -> sendImageFromUri(uri));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM_BT) {
            updateHardwareBanner();
        } else if (requestCode == REQ_PERM_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startRecording();
            } else {
                toast("Permiso de micrófono denegado.");
            }
        }
    }

    // ---- Small UI & Format Helpers ----

    private TextView label(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private ImageButton makeIconBtn(int resId, int tint, String desc, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(resId);
        b.setColorFilter(tint);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        b.setContentDescription(desc);
        b.setOnClickListener(click);
        return b;
    }

    private TextView makePillBtn(String text, int bg, int fg, View.OnClickListener click) {
        TextView b = label(text, 12f, fg, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setMinimumHeight(dp(48));
        b.setBackground(roundRect(bg, BORDER, dp(12)));
        b.setOnClickListener(click);
        return b;
    }

    private TextView makePrimaryBtn(String text, int bg, int fg, View.OnClickListener click) {
        TextView b = label(text, 13.5f, fg, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setBackground(roundRect(bg, 0x33FFFFFF, dp(12)));
        b.setOnClickListener(click);
        return b;
    }

    private LinearLayout makeCard(int bg, int stroke) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(roundRect(bg, stroke, dp(14)));
        return card;
    }

    private GradientDrawable roundRect(int fill, int stroke, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private GradientDrawable circle(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private GradientDrawable gradientTop() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xCC000000, 0x00000000});
    }

    private GradientDrawable gradientBottom() {
        return new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xDD000000, 0x00000000});
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private long queryUriSize(Uri uri, long fallback) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return Math.max(0L, c.getLong(0));
        } catch (Throwable ignored) {}
        return fallback;
    }

    private static String guessExt(String name, String fallback) {
        if (name != null) {
            int idx = name.lastIndexOf('.');
            if (idx >= 0 && idx < name.length() - 1) {
                return LocalWatchPartyManager.sanitizeVideoExt(name.substring(idx + 1));
            }
        }
        return LocalWatchPartyManager.sanitizeVideoExt(fallback);
    }

    private static String fmtTime(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0L) return String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.ROOT, "%02d:%02d", m, s);
    }

    private static String fmtBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private static Bitmap decodeSampled(String path, int maxDim) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, opts);
            int sample = 1;
            while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readAllBytes(File f) throws java.io.IOException {
        try (java.io.FileInputStream fis = new java.io.FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }
}
