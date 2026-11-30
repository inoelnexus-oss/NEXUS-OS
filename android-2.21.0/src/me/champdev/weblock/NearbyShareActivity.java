package me.champdev.weblock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSpecifier;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pDeviceList;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.webkit.MimeTypeMap;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * High-Speed Nearby Transfer Center for NEXUS OS:
 * 1. Built-in 5-Tab Local Media Browser (Aplicaciones · Galería · Video · Audio · Buscar) without leaving to external file managers
 * 2. 3x Turbo Multi-Stream Parallel TCP Transfer (NXSH4 / 4x parallel sockets + 1 MB TCP buffers + HTTP Range) & 128 KB Bluetooth RFCOMM
 * 3. Wi-Fi / Hotspot Radar (NSD mDNS + UDP Beacon :45921 + Direct QR) & Mutual Simultaneous Profiles
 * 4. Cross-Version Compatible (NXSH1 / NXSH2 / NXSH3 / NXSH4) + External Share & Web Portal (:45922)
 */
public class NearbyShareActivity extends Home {
    @Override boolean tabs() { return false; }

    static final int TCP_PORT = 45920;
    static final int UDP_PORT = 45921;
    static final int HTTP_PORT = 45922;
    static final int BUF_TCP = 512 * 1024;
    static final int BUF_BT = 128 * 1024;
    static final int PROTO_VER = 4;
    static final String MAGIC = "NXSH1";
    static final String MAGIC_V2 = "NXSH2";
    static final String MAGIC_V3 = "NXSH3";
    static final String MAGIC_V4 = NearbyTurboProtocol.MAGIC_V4;
    static final String MAGIC_V4_RES = NearbyTurboProtocol.MAGIC_V4_RES;
    static final String MAGIC_V4_DATA = NearbyTurboProtocol.MAGIC_V4_DATA;
    static final String MAGIC_BT_RES = "NXSHBR";
    static final String MAGIC_CHAT = "NXSH_CHAT";
    static final String MAGIC_PARTY = "NXSH_PARTY";
    static final String MAGIC_WHO = "NXSH_WHO";
    static final String SERVICE_TYPE = "_nexusshare._tcp.";
    static final UUID BT_SPP_UUID = UUID.fromString("8ce255c0-200a-11e0-ac64-0800200c9a66");
    private static final String[] EXTERNAL_SHARE_PKGS = {
        "com.dewmobile.kuaiya.play", "com.dewmobile.kuaiya.huawei", "com.dewmobile.kuaiya"
    };

    private static final int REQ_PICK_FILES = 911;
    private static final int REQ_PERM_WIFI = 912;
    private static final int REQ_PERM_BT = 913;
    private static final int REQ_PERM_CAMERA = 914;
    private static final int REQ_LINK_FOLDER = 915;
    private static final String PREF_RECEIVED = "nearby_received_v1";
    private static final String PREF_PENDING_TX = "nearby_pending_tx_v1";
    private static final String PREF_NEARBY_CHAT = "nearby_chat_v1";
    private static final String PREF_SAF_PROMPTED = "nearby_saf_prompted";

    private boolean showChecklist = false;
    private boolean highSpeedMode = true;
    private int activeSection = 0; // 0 = Explorar y Elegir (5 tabs), 1 = Conectar (QR/Radar/Recibidos)
    private String activeMediaTab = "app"; // app, gallery, video, audio, search
    private String mediaSearchQuery = "";
    private final String groupPin = String.format(Locale.ROOT, "%04d", Math.abs(UUID.randomUUID().hashCode()) % 9000 + 1000);

    static final class QueueItem {
        final String id = UUID.randomUUID().toString();
        String key = "";
        String name = "";
        String mime = "application/octet-stream";
        long size = -1L;
        Uri contentUri;
        File localFile;
    }

    static final class PeerDevice {
        String id = "";
        String name = "";
        String kind = "wifi"; // wifi, p2p, bt
        String host = "";
        int port = TCP_PORT;
        WifiP2pDevice p2pDevice;
        BluetoothDevice btDevice;
        long lastSeen;
        String profileName = "";
        int profileLevel = 0;
        String profileRank = "";
        String profileTitle = "";
        int profileColor = 0;
        String profileIcon = "";
        String profileFrame = "default";
        int profileAvIdx = -1;
        int protoVer = 2;
        String deviceModel = "";
    }

    static final class ReceivedItem {
        String name = "";
        String uriOrPath = "";
        String mime = "application/octet-stream";
        long size;
        long ts;
    }

    static final class ParsedQr {
        String kind = ""; // nexus, wifi_qr, zapya_url, url, unknown
        String host = "";
        int tcpPort = TCP_PORT;
        int httpPort = HTTP_PORT;
        String name = "";
        String pin = "";
        String profileB64 = "";
        String ssid = "";
        String password = "";
        String raw = "";
    }

    static final class PendingTx {
        String id = "";
        String key = "";
        String name = "";
        String uriOrPath = "";
        String mime = "application/octet-stream";
        long totalSize;
        long sentBytes;
        String peerKey = "";
        String peerName = "";
        String kind = "wifi";
        String host = "";
        int port = TCP_PORT;
        long updatedAt;

        int percent() {
            if (totalSize <= 0L) return 0;
            return (int) Math.min(99L, Math.max(0L, sentBytes * 100L / totalSize));
        }
    }

    static final class ChatMsg {
        String peerKey = "";
        String senderName = "";
        String text = "";
        long ts;
        boolean incoming;
    }

    private final List<QueueItem> queue = new CopyOnWriteArrayList<>();
    private final List<PeerDevice> wifiPeers = new CopyOnWriteArrayList<>();
    private final List<PeerDevice> p2pPeers = new CopyOnWriteArrayList<>();
    private final List<PeerDevice> btPeers = new CopyOnWriteArrayList<>();
    private final List<ReceivedItem> received = new CopyOnWriteArrayList<>();
    private final List<PendingTx> pendingTx = new CopyOnWriteArrayList<>();
    private final Map<String, List<ChatMsg>> chatByPeer = Collections.synchronizedMap(new HashMap<>());
    private final Map<String, Integer> unreadChat = Collections.synchronizedMap(new HashMap<>());
    private final java.util.Set<String> promptedResumePeers = Collections.synchronizedSet(new java.util.HashSet<>());

    private final ExecutorService serverPool = Executors.newCachedThreadPool();
    // Concurrent fixed pool so multiple outgoing TX and incoming RX transfers happen simultaneously
    private final ExecutorService transferPool = Executors.newFixedThreadPool(4);
    private final ExecutorService btProbePool = Executors.newSingleThreadExecutor();
    private final java.util.Set<String> probingTcp = Collections.synchronizedSet(new java.util.HashSet<>());
    private final java.util.Set<String> probingBt = Collections.synchronizedSet(new java.util.HashSet<>());
    private final String instanceTag = Build.MODEL + " #" + (Math.abs(UUID.randomUUID().hashCode()) % 900 + 100);
    private final AtomicLong txBytesWindow = new AtomicLong(0L);
    private final AtomicLong rxBytesWindow = new AtomicLong(0L);
    private final Handler speedHandler = new Handler(Looper.getMainLooper());
    private volatile long lastTxBps = 0L, lastRxBps = 0L;

    private volatile boolean alive = true;
    private volatile boolean beaconPaused = false;
    private ServerSocket tcpServer, httpServer;
    private DatagramSocket udpSocket;
    private BluetoothServerSocket btServer;
    private NsdManager nsdManager;
    private NsdManager.RegistrationListener regListener;
    private NsdManager.DiscoveryListener discListener;
    private WifiP2pManager p2pManager;
    private WifiP2pManager.Channel p2pChannel;
    private BroadcastReceiver p2pReceiver, btReceiver;
    private ConnectivityManager.NetworkCallback zapyaNetCb;
    private boolean p2pReg, btReg;
    private String p2pGroupInfo = "";
    private String p2pSsid = "";
    private String p2pPass = "";
    private String transferStatus = "";
    private int transferPct = -1;
    private String transferSpeed = "";

    private TextView statusTitleTv, speedTv, webUrlTv, radarBadgeTv, txSpeedPillTv, rxSpeedPillTv, dialogSpeedTv;
    private TextView footerCountTv, footerSendBtn, footerTabLocalTv, footerTabConnectTv;
    private LinearLayout stickyFooterBar, mediaListBox, pendingResumeBox;
    private ProgressBar progressBar;
    private LinearLayout queueBox, peersBox, receivedBox, mutualProfilesBox;
    private LinearLayout activeChatContainer;
    private AlertDialog activeChatDialog;
    private String activeChatPeerKey = "";

    private final java.util.concurrent.atomic.AtomicBoolean aliveFlag = new java.util.concurrent.atomic.AtomicBoolean(true);
    private final Map<String, List<NearbyMediaIndexer.Entry>> indexedCache = new HashMap<>();
    private final Map<String, Bitmap> thumbCache = Collections.synchronizedMap(new HashMap<>());
    private volatile boolean indexingBusy = false;

    private final Runnable speedTick = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            lastTxBps = txBytesWindow.getAndSet(0L);
            lastRxBps = rxBytesWindow.getAndSet(0L);
            String txTxt = "\u2191 " + formatBps(lastTxBps);
            String rxTxt = "\u2193 " + formatBps(lastRxBps);
            if (txSpeedPillTv != null) txSpeedPillTv.setText(txTxt);
            if (rxSpeedPillTv != null) rxSpeedPillTv.setText(rxTxt);
            if (dialogSpeedTv != null) dialogSpeedTv.setText(txTxt + "   \u00B7   " + rxTxt);
            speedHandler.postDelayed(this, 1000L);
        }
    };

    private static String formatBps(long bps) {
        if (bps <= 0L) return "0.0KB/s";
        if (bps < 1024L * 1024L) return String.format(Locale.ROOT, "%.1fKB/s", bps / 1024.0);
        return String.format(Locale.ROOT, "%.1fMB/s", bps / (1024.0 * 1024.0));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Detach ScrollView page and wrap with sticky bottom transfer/navigation bar
        if (page != null && page.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) page.getParent()).removeView(page);
            LinearLayout rootWrap = new LinearLayout(this);
            rootWrap.setOrientation(LinearLayout.VERTICAL);
            rootWrap.setBackgroundColor(BG);
            rootWrap.addView(page, new LinearLayout.LayoutParams(-1, 0, 1f));
            stickyFooterBar = createStickyFooterBar();
            rootWrap.addView(stickyFooterBar, new LinearLayout.LayoutParams(-1, -2));
            setContentView(rootWrap);
        }
        loadReceivedHistory();
        loadPendingTx();
        loadChatHistory();
        startTcpServer();
        startHttpServer();
        startUdpRadar();
        startNsd();
        initWifiP2p();
        startBtAcceptIfAllowed();
        speedHandler.postDelayed(speedTick, 1000L);
        preloadMediaTabsAsync();
        build();
        if (!NearbyMediaIndexer.hasFullStorageAccess(this)
                && App.prefs != null && !App.prefs.getBoolean(PREF_SAF_PROMPTED, false)) {
            App.prefs.edit().putBoolean(PREF_SAF_PROMPTED, true).apply();
            speedHandler.postDelayed(() -> {
                if (alive && !isFinishing()) promptGrantStorageFolders(true);
            }, 350L);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        beaconPaused = false;
        startBtAcceptIfAllowed();
        if (NearbyMediaIndexer.hasFullStorageAccess(this)) preloadMediaTabsAsync();
        if (showChecklist || activeSection == 0) build();
    }

    @Override protected void onPause() {
        beaconPaused = true;
        super.onPause();
    }

    @Override protected void onDestroy() {
        alive = false;
        aliveFlag.set(false);
        speedHandler.removeCallbacksAndMessages(null);
        if (zapyaNetCb != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(zapyaNetCb);
            } catch (Exception ignored) { }
            zapyaNetCb = null;
        }
        try { if (tcpServer != null) tcpServer.close(); } catch (Exception ignored) { }
        try { if (httpServer != null) httpServer.close(); } catch (Exception ignored) { }
        try { if (udpSocket != null) udpSocket.close(); } catch (Exception ignored) { }
        try { if (btServer != null) btServer.close(); } catch (Exception ignored) { }
        stopNsd();
        if (p2pReg && p2pReceiver != null) {
            try { unregisterReceiver(p2pReceiver); } catch (Exception ignored) { }
            p2pReg = false;
        }
        if (btReg && btReceiver != null) {
            try { unregisterReceiver(btReceiver); } catch (Exception ignored) { }
            btReg = false;
        }
        serverPool.shutdownNow();
        transferPool.shutdownNow();
        btProbePool.shutdownNow();
        super.onDestroy();
    }

    @Override void build() {
        col.removeAllViews();
        firstCard = null;
        if (stickyFooterBar != null) {
            stickyFooterBar.setVisibility(showChecklist ? View.GONE : View.VISIBLE);
            refreshStickyFooter();
        }
        if (showChecklist) {
            buildPreTransferChecklist();
            return;
        }

        // Top Bar
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, 0, 0, dp(6));
        TextView back = chip(v -> finish());
        back.setText("← " + App.t(R.string.home_close));
        back.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
        top.addView(back);
        TextView ttl = text(App.t(R.string.nearby_share_title), sp(20, 17f), TEXT, true);
        ttl.setPadding(dp(8), 0, 0, 0);
        top.addView(ttl, new LinearLayout.LayoutParams(0, -2, 1));
        TextView prepChip = chip(v -> { showChecklist = true; build(); });
        prepChip.setText("⚙ Checklist");
        prepChip.setBackground(roundedCard(CARD_HI, BORDER, dp(14)));
        LinearLayout.LayoutParams pclp = new LinearLayout.LayoutParams(-2, -2);
        pclp.rightMargin = dp(6);
        top.addView(prepChip, pclp);
        radarBadgeTv = text(App.t(R.string.nearby_radar_on), 11, GREEN, true);
        radarBadgeTv.setPadding(dp(10), dp(5), dp(10), dp(5));
        radarBadgeTv.setBackground(rounded(0x2234D399, dp(12)));
        top.addView(radarBadgeTv);
        col.addView(top);

        // Live Dual TX/RX Speed Telemetry + 3x Turbo Engine Strip
        LinearLayout spdBar = new LinearLayout(this);
        spdBar.setGravity(Gravity.CENTER_VERTICAL);
        spdBar.setPadding(0, 0, 0, dp(8));
        txSpeedPillTv = text("↑ " + formatBps(lastTxBps), 11.5f, 0xFF38BDF8, true);
        txSpeedPillTv.setPadding(dp(10), dp(4), dp(10), dp(4));
        txSpeedPillTv.setBackground(rounded(0x220EA5E9, dp(12)));
        LinearLayout.LayoutParams txlp = new LinearLayout.LayoutParams(-2, -2);
        txlp.rightMargin = dp(6);
        spdBar.addView(txSpeedPillTv, txlp);
        rxSpeedPillTv = text("↓ " + formatBps(lastRxBps), 11.5f, GREEN, true);
        rxSpeedPillTv.setPadding(dp(10), dp(4), dp(10), dp(4));
        rxSpeedPillTv.setBackground(rounded(0x2234D399, dp(12)));
        LinearLayout.LayoutParams rxlp = new LinearLayout.LayoutParams(-2, -2);
        rxlp.rightMargin = dp(8);
        spdBar.addView(rxSpeedPillTv, rxlp);
        TextView compatTag = text("Turbo 3× · v1–v4 · " + instanceTag, sp(11, 10.5f), MUTED, false);
        compatTag.setSingleLine();
        compatTag.setEllipsize(TextUtils.TruncateAt.END);
        spdBar.addView(compatTag, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(spdBar);

        // Live Transfer Banner (Compact when idle, prominent during TX/RX)
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(12), dp(9), dp(12), dp(9));
        statusCard.setBackground(roundedCard(CARD, BORDER, dp(12)));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.bottomMargin = dp(8);
        col.addView(statusCard, slp);

        LinearLayout stRow = new LinearLayout(this);
        stRow.setGravity(Gravity.CENTER_VERTICAL);
        statusTitleTv = text("", sp(12.5f, 11.5f), TEXT, true);
        stRow.addView(statusTitleTv, new LinearLayout.LayoutParams(0, -2, 1));
        speedTv = text("", sp(12, 11), ACCENT_LIGHT, true);
        stRow.addView(speedTv);
        statusCard.addView(stRow);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN));
        progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x26FFFFFF));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, dp(5));
        pblp.topMargin = dp(6);
        statusCard.addView(progressBar, pblp);
        updateTransferCard();

        pendingResumeBox = new LinearLayout(this);
        pendingResumeBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(pendingResumeBox);
        renderPendingResumeBox();

        if (activeSection == 0) {
            buildInlineMediaBrowser();
            return;
        }

        // ---- SECTION 1: CONECTAR (Mutual Profiles + QR + Wi-Fi Direct / BT Radar + Web Portal + Cola + Recibidos) ----
        mutualProfilesBox = new LinearLayout(this);
        mutualProfilesBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(mutualProfilesBox);
        renderMutualProfiles();

        // Hero Dual Buttons: CREAR GRUPO (QR) & UNIRSE A GRUPO (Scan QR)
        LinearLayout heroRow = new LinearLayout(this);
        heroRow.setOrientation(LinearLayout.HORIZONTAL);
        heroRow.setGravity(Gravity.CENTER);
        heroRow.setPadding(dp(12), dp(14), dp(12), dp(14));
        heroRow.setBackground(roundedCard(CARD, BORDER, dp(16)));
        LinearLayout.LayoutParams hrlp = new LinearLayout.LayoutParams(-1, -2);
        hrlp.bottomMargin = dp(10);
        col.addView(heroRow, hrlp);

        LinearLayout createCol = heroCircleBtn("📡", App.t(R.string.nearby_create_group), "QR · Wi-Fi Direct", 0xFF2563EB, 0x3338BDF8, v -> showCreateGroupDialog());
        LinearLayout joinCol = heroCircleBtn("📷", App.t(R.string.nearby_join_group), "Escanear QR · PIN", 0xFF0891B2, 0x3322D3EE, v -> openJoinGroupWithPermission());
        heroRow.addView(createCol, new LinearLayout.LayoutParams(0, -2, 1));
        heroRow.addView(joinCol, new LinearLayout.LayoutParams(0, -2, 1));

        // Queue Section
        queueBox = new LinearLayout(this);
        queueBox.setOrientation(LinearLayout.VERTICAL);
        queueBox.setPadding(0, dp(4), 0, dp(8));
        col.addView(queueBox);
        renderQueue();

        // Discovery & Nearby Peers (Wi-Fi Direct + Bluetooth + Direct IP)
        LinearLayout peerHead = new LinearLayout(this);
        peerHead.setGravity(Gravity.CENTER_VERTICAL);
        peerHead.setPadding(0, dp(6), 0, dp(6));
        peerHead.addView(text("Radar Wi-Fi, Bluetooth y Dispositivos Cercanos", sp(16, 14.5f), TEXT, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        TextView ipQuick = chip(v -> promptManualIpSend());
        ipQuick.setText("🔌 IP");
        ipQuick.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        peerHead.addView(ipQuick);
        col.addView(peerHead);

        LinearLayout discBtns = new LinearLayout(this);
        TextView bP2p = actionBtn(App.t(R.string.nearby_wifi_direct), 0xFF6366F1, v -> triggerWifiDirectScan());
        TextView bBt = actionBtn(App.t(R.string.nearby_bluetooth), 0xFF2563EB, v -> triggerBluetoothScan());
        discBtns.addView(bP2p, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams btlp = new LinearLayout.LayoutParams(0, -2, 1);
        btlp.leftMargin = dp(8);
        discBtns.addView(bBt, btlp);
        col.addView(discBtns);

        peersBox = new LinearLayout(this);
        peersBox.setOrientation(LinearLayout.VERTICAL);
        peersBox.setPadding(0, dp(8), 0, dp(8));
        col.addView(peersBox);
        renderPeers();

        // Embedded Fast HTTP Web Server Card (Range 206 supported for 3x multi-conn web download)
        LinearLayout webCard = new LinearLayout(this);
        webCard.setOrientation(LinearLayout.VERTICAL);
        webCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        webCard.setBackground(roundedCard(CARD, BORDER, dp(14)));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2);
        wlp.topMargin = dp(4);
        wlp.bottomMargin = dp(10);
        col.addView(webCard, wlp);

        webCard.addView(text(App.t(R.string.nearby_web_title), sp(14.5f, 13.5f), TEXT, true));
        TextView webSub = text("Abre este enlace o escanea el QR en el otro teléfono / PC (mismo Wi-Fi o Zona Wi-Fi):", sp(12, 11), MUTED, false);
        webSub.setPadding(0, dp(3), 0, dp(6));
        webCard.addView(webSub);

        String ip = getLocalIpAddress();
        String webUrl = "http://" + (ip.isEmpty() ? "192.168.43.1" : ip) + ":" + HTTP_PORT;
        webUrlTv = text(webUrl, sp(15, 14), ACCENT_LIGHT, true);
        webUrlTv.setPadding(dp(10), dp(8), dp(10), dp(8));
        webUrlTv.setBackground(roundedCard(CARD_HI, BORDER, dp(10)));
        webUrlTv.setTextIsSelectable(true);
        webCard.addView(webUrlTv);

        LinearLayout webActions = new LinearLayout(this);
        webActions.setPadding(0, dp(8), 0, 0);
        TextView copyBtn = actionBtn("📋 Copiar enlace", CARD_HI, v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("NEXUS Web Share", webUrlTv.getText().toString()));
            toast(App.t(R.string.home_copied));
        });
        TextView openWebBtn = actionBtn("📱 Mostrar QR", ACCENT, v -> showCreateGroupDialog());
        webActions.addView(copyBtn, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams owlp = new LinearLayout.LayoutParams(0, -2, 1);
        owlp.leftMargin = dp(8);
        webActions.addView(openWebBtn, owlp);
        webCard.addView(webActions);

        // Received Files Section
        receivedBox = new LinearLayout(this);
        receivedBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(receivedBox);
        renderReceived();
    }

    private LinearLayout createStickyFooterBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xFF0B1220);
        bar.setPadding(dp(12), dp(8), dp(12), dp(10));

        // Top row of sticky bar: selected queue summary + big Enviar button
        LinearLayout sendRow = new LinearLayout(this);
        sendRow.setGravity(Gravity.CENTER_VERTICAL);
        sendRow.setPadding(0, 0, 0, dp(8));

        footerCountTv = text("Cola vacía", sp(12.5f, 11.5f), TEXT, true);
        sendRow.addView(footerCountTv, new LinearLayout.LayoutParams(0, -2, 1));

        TextView clearMini = chip(v -> {
            queue.clear();
            refreshStickyFooter();
            if (activeSection == 0) renderMediaBrowserList();
            else renderQueue();
        });
        clearMini.setText("Vaciar");
        clearMini.setBackground(roundedCard(CARD_HI, BORDER, dp(12)));
        LinearLayout.LayoutParams cmlp = new LinearLayout.LayoutParams(-2, -2);
        cmlp.rightMargin = dp(8);
        sendRow.addView(clearMini, cmlp);

        footerSendBtn = text("⚡ Enviar (0)", sp(13.5f, 12.5f), Color.WHITE, true);
        footerSendBtn.setGravity(Gravity.CENTER);
        footerSendBtn.setPadding(dp(16), dp(9), dp(16), dp(9));
        footerSendBtn.setBackground(rounded(0xFF2563EB, dp(18)));
        focusable(footerSendBtn, dp(18));
        footerSendBtn.setOnClickListener(v -> onStickySendClicked());
        sendRow.addView(footerSendBtn);
        bar.addView(sendRow);

        // Bottom mode switcher: Local (5-tab browser) vs Conectar (Radar / QR / Recibidos)
        LinearLayout navRow = new LinearLayout(this);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        footerTabLocalTv = text("📂 Explorar (Apps / Media)", sp(12.5f, 11.5f), Color.WHITE, true);
        footerTabLocalTv.setGravity(Gravity.CENTER);
        footerTabLocalTv.setPadding(dp(8), dp(10), dp(8), dp(10));
        focusable(footerTabLocalTv, dp(12));
        footerTabLocalTv.setOnClickListener(v -> {
            if (activeSection != 0) { activeSection = 0; build(); }
        });

        footerTabConnectTv = text("📡 Conectar · Radar / QR", sp(12.5f, 11.5f), MUTED, true);
        footerTabConnectTv.setGravity(Gravity.CENTER);
        footerTabConnectTv.setPadding(dp(8), dp(10), dp(8), dp(10));
        focusable(footerTabConnectTv, dp(12));
        footerTabConnectTv.setOnClickListener(v -> {
            if (activeSection != 1) { activeSection = 1; build(); }
        });

        navRow.addView(footerTabLocalTv, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams n2lp = new LinearLayout.LayoutParams(0, -2, 1);
        n2lp.leftMargin = dp(8);
        navRow.addView(footerTabConnectTv, n2lp);
        bar.addView(navRow);
        return bar;
    }

    private void refreshStickyFooter() {
        if (footerCountTv == null || footerSendBtn == null) return;
        long totalBytes = 0L;
        for (QueueItem q : queue) {
            long s = resolveSize(q);
            if (s > 0) totalBytes += s;
        }
        String sz = totalBytes > 0 ? " · " + Formatter.formatFileSize(this, totalBytes) : "";
        footerCountTv.setText(queue.isEmpty()
            ? "Toca archivos arriba para agregar"
            : "Seleccionados: " + queue.size() + sz);
        footerSendBtn.setText("⚡ Enviar (" + queue.size() + ")");
        footerSendBtn.setBackground(rounded(queue.isEmpty() ? CARD_HI : 0xFFE11D48, dp(18)));

        int peerCount = wifiPeers.size() + btPeers.size() + p2pPeers.size();
        if (footerTabLocalTv != null && footerTabConnectTv != null) {
            footerTabLocalTv.setBackground(rounded(activeSection == 0 ? 0xFF1E3A8A : CARD, dp(12)));
            footerTabLocalTv.setTextColor(activeSection == 0 ? Color.WHITE : MUTED);
            footerTabConnectTv.setText("📡 Conectar" + (peerCount > 0 ? " (" + peerCount + ")" : "") + " · Recibidos (" + received.size() + ")");
            footerTabConnectTv.setBackground(rounded(activeSection == 1 ? 0xFF1E3A8A : CARD, dp(12)));
            footerTabConnectTv.setTextColor(activeSection == 1 ? Color.WHITE : MUTED);
        }
    }

    private void onStickySendClicked() {
        if (queue.isEmpty()) {
            toast("Selecciona apps, fotos, videos o audio primero");
            return;
        }
        List<PeerDevice> directPeers = new ArrayList<>();
        directPeers.addAll(wifiPeers);
        directPeers.addAll(btPeers);

        if (directPeers.size() == 1 && "wifi".equals(directPeers.get(0).kind)) {
            PeerDevice p = directPeers.get(0);
            String lbl = !p.profileName.isEmpty() ? p.profileName : p.name;
            sendQueueOverTcp(p.host, p.port, lbl);
            return;
        }

        List<String> labels = new ArrayList<>();
        final List<PeerDevice> peerRefs = new ArrayList<>();
        for (PeerDevice p : directPeers) {
            String nm = !p.profileName.isEmpty() ? p.profileName : p.name;
            labels.add(("bt".equals(p.kind) ? "🔵 BT · " : "📡 Wi-Fi Turbo 3× · ") + nm);
            peerRefs.add(p);
        }
        final int peerOptions = peerRefs.size();
        labels.add("📡 Crear Grupo (QR Wi-Fi)");
        labels.add("📷 Escanear QR / Unirse a Grupo");
        labels.add("🔌 Enviar directo por IP");
        labels.add("📤 Compartir con otras apps");

        new AlertDialog.Builder(this)
            .setTitle("⚡ Enviar " + queue.size() + " elemento(s)")
            .setItems(labels.toArray(new String[0]), (d, w) -> {
                if (w < peerOptions) {
                    PeerDevice chosen = peerRefs.get(w);
                    if ("bt".equals(chosen.kind)) sendQueueOverBluetooth(chosen);
                    else sendQueueOverTcp(chosen.host, chosen.port, !chosen.profileName.isEmpty() ? chosen.profileName : chosen.name);
                } else if (w == peerOptions) {
                    showCreateGroupDialog();
                } else if (w == peerOptions + 1) {
                    openJoinGroupWithPermission();
                } else if (w == peerOptions + 2) {
                    promptManualIpSend();
                } else {
                    shareToExternalApps(new ArrayList<>(queue));
                }
            })
            .show();
    }

    private void preloadMediaTabsAsync() {
        if (indexingBusy) return;
        indexingBusy = true;
        App.io.execute(() -> {
            try {
                indexedCache.put("app", NearbyMediaIndexer.loadInstalledApps(this));
                indexedCache.put("gallery", NearbyMediaIndexer.loadMediaTab(this, "gallery", received));
                indexedCache.put("video", NearbyMediaIndexer.loadMediaTab(this, "video", received));
                indexedCache.put("audio", NearbyMediaIndexer.loadMediaTab(this, "audio", received));
            } finally {
                indexingBusy = false;
                runOnUiThread(() -> {
                    if (activeSection == 0 && !showChecklist && mediaListBox != null) renderMediaBrowserList();
                });
            }
        });
    }

    private void buildInlineMediaBrowser() {
        // Horizontal 5-Tab Selector: Aplicaciones | Galería | Video | Audio | Buscar
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setPadding(0, dp(2), 0, dp(8));

        String[][] tabs = {
            {"app", "📱 Aplicaciones"},
            {"gallery", "🖼 Galería"},
            {"video", "🎬 Video"},
            {"audio", "🎵 Audio"},
            {"search", "🔍 Buscar"}
        };
        for (String[] t : tabs) {
            boolean sel = t[0].equals(activeMediaTab);
            TextView tv = text(t[1], sp(13, 12), sel ? Color.WHITE : MUTED, sel);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(14), dp(9), dp(14), dp(9));
            tv.setBackground(rounded(sel ? 0xFF2563EB : CARD, dp(16)));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
            tlp.rightMargin = dp(6);
            focusable(tv, dp(16));
            tv.setOnClickListener(v -> {
                if (!t[0].equals(activeMediaTab)) {
                    activeMediaTab = t[0];
                    build();
                }
            });
            tabBar.addView(tv, tlp);
        }
        hsv.addView(tabBar);
        col.addView(hsv);

        mediaListBox = new LinearLayout(this);
        mediaListBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(mediaListBox);
        renderMediaBrowserList();
    }

    private void renderMediaBrowserList() {
        if (mediaListBox == null) return;
        mediaListBox.removeAllViews();

        if ("search".equals(activeMediaTab)) {
            buildSearchAndStorageTab();
            return;
        }

        if (!NearbyMediaIndexer.hasFullStorageAccess(this)) {
            LinearLayout safCard = new LinearLayout(this);
            safCard.setOrientation(LinearLayout.VERTICAL);
            safCard.setPadding(dp(12), dp(10), dp(12), dp(10));
            safCard.setBackground(roundedCard(0xFF0F2547, 0xFF38BDF8, dp(14)));
            LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(-1, -2);
            sclp.bottomMargin = dp(8);
            safCard.addView(text("🔓 Conceder acceso a todos los archivos", sp(13.5f, 12.5f), TEXT, true));
            TextView ssub = text("Activa «Acceso a todos los archivos» o vincula carpetas para leer y enviar todas tus fotos, videos, música y APKs.",
                sp(11.5f, 10.5f), MUTED, false);
            ssub.setPadding(0, dp(3), 0, dp(8));
            safCard.addView(ssub);
            LinearLayout sbtns = new LinearLayout(this);
            sbtns.addView(actionBtn("🔓 Todos los archivos", 0xFF2563EB, v -> { AppAudioEngine.playTap(v); openAllFilesAccess(); }),
                new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(0, -2, 1);
            sp2.leftMargin = dp(8);
            sbtns.addView(actionBtn("📁 Carpetas SAF", 0xFF0EA5E9, v -> { AppAudioEngine.playTap(v); promptGrantStorageFolders(false); }), sp2);
            safCard.addView(sbtns);
            mediaListBox.addView(safCard, sclp);
        }

        // Top quick-access bar for Galería / Video / Audio so users can also link folders or pick via System Photo Picker
        if ("gallery".equals(activeMediaTab) || "video".equals(activeMediaTab) || "audio".equals(activeMediaTab)) {
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setPadding(0, 0, 0, dp(8));

            String pickLabel = "gallery".equals(activeMediaTab) ? "🖼 Elegir Fotos/Videos"
                : ("video".equals(activeMediaTab) ? "🎬 Elegir Videos" : "🎧 Elegir Audio");
            TextView sysPick = actionBtn(pickLabel, 0xFF0EA5E9, v -> openCategoryPicker(activeMediaTab));
            bar.addView(sysPick, new LinearLayout.LayoutParams(0, -2, 1));

            TextView linkDir = actionBtn("📁 Vincular Carpeta", CARD_HI, v -> openLinkFolderTree(activeMediaTab));
            LinearLayout.LayoutParams ldlp = new LinearLayout.LayoutParams(0, -2, 1);
            ldlp.leftMargin = dp(8);
            bar.addView(linkDir, ldlp);
            mediaListBox.addView(bar);
        }

        List<NearbyMediaIndexer.Entry> items = indexedCache.get(activeMediaTab);
        if (items == null) {
            TextView loading = text("Cargando " + activeMediaTab + " del dispositivo…", sp(13, 12), MUTED, false);
            loading.setGravity(Gravity.CENTER);
            loading.setPadding(dp(16), dp(28), dp(16), dp(28));
            mediaListBox.addView(loading);
            if (!indexingBusy) preloadMediaTabsAsync();
            return;
        }

        if (items.isEmpty()) {
            LinearLayout emptyCard = new LinearLayout(this);
            emptyCard.setOrientation(LinearLayout.VERTICAL);
            emptyCard.setGravity(Gravity.CENTER_HORIZONTAL);
            emptyCard.setPadding(dp(18), dp(24), dp(18), dp(24));
            emptyCard.setBackground(roundedCard(CARD, BORDER, dp(16)));
            String msg = "audio".equals(activeMediaTab)
                ? "Conecta tu carpeta de Música o elige pistas para verlas y enviarlas al instante desde aquí."
                : ("video".equals(activeMediaTab)
                    ? "Vincula tu carpeta Movies/Download o usa «Elegir Videos» para ver todos tus videos aquí."
                    : "Usa «Elegir Fotos/Videos» o vincula una carpeta (DCIM/Pictures) para explorar tu galería aquí.");
            emptyCard.addView(text("🎵 " + ("audio".equals(activeMediaTab) ? "Permitir acceso a Música" : "Explorar archivos del teléfono"),
                sp(16, 14.5f), TEXT, true));
            TextView sub = text(msg, sp(12.5f, 11.5f), MUTED, false);
            sub.setGravity(Gravity.CENTER);
            sub.setPadding(0, dp(6), 0, dp(14));
            emptyCard.addView(sub);
            TextView btn = actionBtn("audio".equals(activeMediaTab) ? "📁 Conectar Carpeta Música" : "📁 Vincular Carpeta ahora",
                0xFF2563EB, v -> openLinkFolderTree(activeMediaTab));
            emptyCard.addView(btn, new LinearLayout.LayoutParams(-1, -2));
            mediaListBox.addView(emptyCard);
            return;
        }

        TextView countHdr = text(items.size() + " elemento(s) · Toca para seleccionar", sp(11.5f, 10.5f), MUTED, false);
        countHdr.setPadding(0, 0, 0, dp(6));
        mediaListBox.addView(countHdr);

        for (NearbyMediaIndexer.Entry e : items) {
            mediaListBox.addView(buildMediaEntryRow(e));
        }
    }

    private void buildSearchAndStorageTab() {
        // Storage bar
        try {
            StatFs sf = new StatFs(Environment.getDataDirectory().getPath());
            long totalBytes = sf.getTotalBytes(), freeBytes = sf.getAvailableBytes();
            long usedBytes = Math.max(0L, totalBytes - freeBytes);
            int usedPct = totalBytes > 0 ? (int) Math.min(100L, usedBytes * 100L / totalBytes) : 0;
            LinearLayout stCard = new LinearLayout(this);
            stCard.setOrientation(LinearLayout.VERTICAL);
            stCard.setPadding(dp(12), dp(10), dp(12), dp(10));
            stCard.setBackground(roundedCard(CARD, BORDER, dp(12)));
            LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(-1, -2);
            sclp.bottomMargin = dp(8);
            stCard.addView(text("💾 Almacenamiento libre: " + Formatter.formatFileSize(this, freeBytes) + " de " + Formatter.formatFileSize(this, totalBytes),
                sp(12, 11), TEXT, true));
            ProgressBar stBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            stBar.setMax(100);
            stBar.setProgress(usedPct);
            stBar.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT_LIGHT));
            stBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x22FFFFFF));
            LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-1, dp(5));
            sblp.topMargin = dp(6);
            stCard.addView(stBar, sblp);
            mediaListBox.addView(stCard, sclp);
        } catch (Exception ignored) { }

        // Quick shortcuts
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setPadding(0, 0, 0, dp(8));
        quickRow.addView(actionBtn("📱 APK NEXUS", ACCENT, v -> addNexusApk()), new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams q2 = new LinearLayout.LayoutParams(0, -2, 1); q2.leftMargin = dp(6);
        quickRow.addView(actionBtn("⬇ Descargas", CARD_HI, v -> pickFromDownloads()), q2);
        LinearLayout.LayoutParams q3 = new LinearLayout.LayoutParams(0, -2, 1); q3.leftMargin = dp(6);
        quickRow.addView(actionBtn("📄 Otros", CARD_HI, v -> openDocumentPicker()), q3);
        mediaListBox.addView(quickRow);

        // Search input + Filter button
        LinearLayout srRow = new LinearLayout(this);
        srRow.setGravity(Gravity.CENTER_VERTICAL);
        srRow.setPadding(0, 0, 0, dp(8));
        final EditText qIn = WebActivity.field(this, "Buscar app, video, foto o canción…", InputType.TYPE_CLASS_TEXT);
        qIn.setText(mediaSearchQuery);
        srRow.addView(qIn, new LinearLayout.LayoutParams(0, -2, 1));
        TextView goBtn = actionBtn("🔍", 0xFF2563EB, v -> {
            mediaSearchQuery = qIn.getText().toString().trim();
            renderMediaBrowserList();
        });
        LinearLayout.LayoutParams gblp = new LinearLayout.LayoutParams(-2, -2);
        gblp.leftMargin = dp(6);
        srRow.addView(goBtn, gblp);
        mediaListBox.addView(srRow);

        String needle = mediaSearchQuery.toLowerCase(Locale.ROOT);
        List<NearbyMediaIndexer.Entry> hits = new ArrayList<>();
        String[] pools = {"app", "video", "gallery", "audio"};
        for (String pk : pools) {
            List<NearbyMediaIndexer.Entry> list = indexedCache.get(pk);
            if (list == null) continue;
            for (NearbyMediaIndexer.Entry e : list) {
                if (needle.isEmpty() || e.title.toLowerCase(Locale.ROOT).contains(needle) || e.sub.toLowerCase(Locale.ROOT).contains(needle)) {
                    hits.add(e);
                    if (hits.size() >= 80) break;
                }
            }
            if (hits.size() >= 80) break;
        }
        if (hits.isEmpty()) {
            mediaListBox.addView(text("Sin coincidencias. Toca «Vincular Carpeta» en Galería/Video/Audio o usa «Otros».", sp(12, 11), MUTED, false));
        } else {
            for (NearbyMediaIndexer.Entry e : hits) mediaListBox.addView(buildMediaEntryRow(e));
        }
    }

    private LinearLayout buildMediaEntryRow(final NearbyMediaIndexer.Entry e) {
        final boolean selected = isEntryQueued(e);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackground(roundedCard(selected ? 0xFF13264A : CARD, selected ? 0xFF38BDF8 : BORDER, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);

        // Icon / Thumbnail
        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int iconSz = dp(44);
        LinearLayout.LayoutParams ivlp = new LinearLayout.LayoutParams(iconSz, iconSz);
        ivlp.rightMargin = dp(10);
        if (e.appIcon != null) {
            iv.setImageDrawable(e.appIcon);
        } else {
            Bitmap cached = thumbCache.get(e.key);
            if (cached != null) {
                iv.setImageBitmap(cached);
            } else {
                iv.setImageResource("audio".equals(e.tab) ? R.drawable.ic_pb_play : R.drawable.ic_movie);
                iv.setColorFilter(ACCENT_LIGHT);
                if ("gallery".equals(e.tab) || "video".equals(e.tab)) {
                    App.io.execute(() -> {
                        Bitmap bmp = NearbyMediaIndexer.loadThumbnailBitmap(this, e, 128);
                        if (bmp != null) {
                            thumbCache.put(e.key, bmp);
                            runOnUiThread(() -> {
                                iv.clearColorFilter();
                                iv.setImageBitmap(bmp);
                            });
                        }
                    });
                }
            }
        }
        row.addView(iv, ivlp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView nm = text(e.title, sp(13.5f, 12.5f), TEXT, true);
        nm.setSingleLine();
        nm.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        info.addView(nm);
        String dur = NearbyMediaIndexer.formatDuration(e.durationMs);
        String sz = e.size > 0 ? Formatter.formatFileSize(this, e.size) : "";
        String meta = (sz.isEmpty() ? "" : sz) + (dur.isEmpty() ? "" : " · " + dur) + (e.sub.isEmpty() ? "" : " · " + e.sub);
        TextView mt = text(meta, sp(11, 10), MUTED, false);
        mt.setSingleLine();
        mt.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(mt);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView check = text(selected ? "✓" : "+", sp(14, 13), selected ? 0xFF042F2E : Color.WHITE, true);
        check.setGravity(Gravity.CENTER);
        check.setBackground(rounded(selected ? GREEN : CARD_HI, dp(16)));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(32), dp(32));
        clp.leftMargin = dp(8);
        row.addView(check, clp);

        focusable(row, dp(12));
        row.setOnClickListener(v -> { AppAudioEngine.playTap(v); toggleEntryInQueue(e); });
        return row;
    }

    private boolean isEntryQueued(NearbyMediaIndexer.Entry e) {
        for (QueueItem q : queue) {
            if (!q.key.isEmpty() && q.key.equals(e.key)) return true;
        }
        return false;
    }

    private void toggleEntryInQueue(NearbyMediaIndexer.Entry e) {
        for (QueueItem q : queue) {
            if (!q.key.isEmpty() && q.key.equals(e.key)) {
                queue.remove(q);
                refreshStickyFooter();
                renderMediaBrowserList();
                return;
            }
        }
        QueueItem qi = new QueueItem();
        qi.key = e.key;
        String nm = e.title;
        if ("app".equals(e.tab) && !nm.toLowerCase(Locale.ROOT).endsWith(".apk")) nm = nm + ".apk";
        qi.name = nm;
        qi.mime = e.mime;
        qi.size = e.size;
        qi.contentUri = e.contentUri;
        qi.localFile = e.localFile;
        queue.add(qi);
        refreshStickyFooter();
        renderMediaBrowserList();
    }

    private LinearLayout heroCircleBtn(String icon, String title, String sub, int coreColor, int haloColor, View.OnClickListener click) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(dp(8), dp(8), dp(8), dp(6));

        FrameLayout ring = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable halo = new android.graphics.drawable.GradientDrawable();
        halo.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        halo.setColor(haloColor);
        ring.setBackground(halo);
        int ringSz = dp(92);
        TextView circle = text(icon, 28, Color.WHITE, true);
        circle.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable core = new android.graphics.drawable.GradientDrawable();
        core.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        core.setColor(coreColor);
        circle.setBackground(core);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(74), dp(74), Gravity.CENTER);
        ring.addView(circle, clp);
        wrap.addView(ring, new LinearLayout.LayoutParams(ringSz, ringSz));

        TextView ttl = text(title, sp(13.5f, 12.5f), TEXT, true);
        ttl.setGravity(Gravity.CENTER);
        ttl.setPadding(0, dp(8), 0, dp(2));
        wrap.addView(ttl);

        TextView sb = text(sub, sp(11, 10.5f), ACCENT_LIGHT, false);
        sb.setGravity(Gravity.CENTER);
        wrap.addView(sb);

        focusable(wrap, dp(14));
        wrap.setOnClickListener(click);
        return wrap;
    }

    private void buildPreTransferChecklist() {
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, 0, 0, dp(10));
        TextView back = chip(v -> finish());
        back.setText("← " + App.t(R.string.home_close));
        back.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
        top.addView(back);
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TextView skip = chip(v -> { showChecklist = false; build(); });
        skip.setText("Saltar →");
        skip.setBackground(roundedCard(CARD_HI, BORDER, dp(16)));
        top.addView(skip);
        col.addView(top);

        col.addView(text(App.t(R.string.nearby_prep_title), sp(28, 25), TEXT, true));
        TextView sub = text(App.t(R.string.nearby_prep_sub), sp(14, 13), MUTED, false);
        sub.setPadding(0, dp(4), 0, dp(16));
        col.addView(sub);

        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        boolean wifiOn = wm != null && wm.isWifiEnabled();
        boolean scanPermOk = hasWifiScanPermission();
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        boolean btOn = bt != null && bt.isEnabled() && hasBtPermissions();
        boolean battOptIgnored = true;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && Build.VERSION.SDK_INT >= 23) {
            battOptIgnored = pm.isIgnoringBatteryOptimizations(getPackageName());
        }
        boolean vpnActive = isVpnActive();

        boolean hasAllFiles = Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager() : hasStoragePerm();
        boolean hasSaf = NearbyMediaIndexer.hasFullStorageAccess(this);
        // Card 1: Permisos Requeridos
        LinearLayout reqCard = checklistCard(App.t(R.string.nearby_req_perms), 0xFF2563EB);
        reqCard.addView(checklistRow("🔓 Acceso a todos los archivos",
            hasAllFiles ? "Acceso completo a archivos del teléfono concedido" : "Actívalo en Acceso especial para leer y enviar cualquier archivo, APK, foto o video",
            hasAllFiles ? "✓ Listo" : (hasSaf ? "SAF ✓" : "Permitir"), (hasAllFiles || hasSaf) ? GREEN : 0xFF0EA5E9,
            v -> { AppAudioEngine.playTap(v); if (Build.VERSION.SDK_INT >= 30 && !hasAllFiles) openAllFilesAccess(); else promptGrantStorageFolders(false); }));
        reqCard.addView(checklistRow("📶 Activar Wi-Fi",
            wifiOn ? "Wi-Fi encendido y listo para conectar" : "Active Wi-Fi para conectar y transferir archivos a máxima velocidad",
            wifiOn ? "✓ Listo" : "Activar", wifiOn ? GREEN : 0xFF0EA5E9,
            v -> openWifiQuickSettings()));
        reqCard.addView(checklistRow("📍 Permiso Wi-Fi Direct / Cercanos",
            scanPermOk ? "Permiso de búsqueda de dispositivos concedido" : "Necesario para detectar teléfonos cercanos automáticamente",
            scanPermOk ? "✓ Listo" : "Permitir", scanPermOk ? GREEN : 0xFF0EA5E9,
            v -> triggerWifiDirectScan()));
        reqCard.addView(checklistRow("🔵 Bluetooth",
            bt == null ? "Sin adaptador Bluetooth" : (btOn ? "Bluetooth activo y con permisos listos" : "Permite descubrir dispositivos y emparejar sin internet"),
            bt == null ? "N/A" : (btOn ? "✓ Listo" : "Activar"), btOn ? GREEN : 0xFF0EA5E9,
            v -> triggerBluetoothScan()));
        col.addView(reqCard);

        // Card 2: Permisos Opcionales
        LinearLayout optCard = checklistCard(App.t(R.string.nearby_opt_perms), 0xFF0EA5E9);
        optCard.addView(checklistRow("🔋 Ignorar optimización de batería",
            battOptIgnored ? "El sistema no cortará transferencias grandes" : "Ignorar optimización de batería hace la conexión y transferencia más estables",
            battOptIgnored ? "✓ Listo" : "Ajustar", battOptIgnored ? GREEN : 0xFF0EA5E9,
            v -> openBatteryOptimizationSettings()));
        optCard.addView(checklistRow("🛡 Apagar VPN",
            vpnActive ? "¡La VPN está activa! Apágala si otro teléfono no puede conectarse a tu IP local." : "Sin VPN activa: enlace directo local despejado.",
            vpnActive ? "Ajustar" : "✓ Sin VPN", vpnActive ? AMBER : GREEN,
            v -> {
                try { startActivity(new Intent(Settings.ACTION_VPN_SETTINGS)); }
                catch (Exception e) { toast("Abre Ajustes -> VPN para desactivarla temporalmente"); }
            }));
        col.addView(optCard);

        // Crimson SIGUIENTE Pill Button
        TextView nextBtn = text(App.t(R.string.nearby_next_btn), sp(16, 15), 0xFFFFFFFF, true);
        nextBtn.setGravity(Gravity.CENTER);
        nextBtn.setPadding(dp(20), dp(14), dp(20), dp(14));
        nextBtn.setBackground(rounded(0xFFE11D48, dp(26)));
        focusable(nextBtn, dp(26));
        nextBtn.setOnClickListener(v -> {
            showChecklist = false;
            build();
        });
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
        nlp.topMargin = dp(8);
        nlp.bottomMargin = dp(16);
        col.addView(nextBtn, nlp);
    }

    private LinearLayout checklistCard(String tagTitle, int tagBg) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(roundedCard(CARD, BORDER, dp(16)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);

        TextView tag = text(tagTitle, sp(13, 12), Color.WHITE, true);
        tag.setPadding(dp(12), dp(4), dp(12), dp(4));
        tag.setBackground(rounded(tagBg, dp(12)));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.bottomMargin = dp(10);
        card.addView(tag, tlp);
        return card;
    }

    private LinearLayout checklistRow(String title, String desc, String btnLabel, int btnColor, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(6), 0, dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(text(title, sp(15, 14), TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView btn = text(btnLabel, sp(12, 11.5f), btnColor == GREEN || btnColor == AMBER ? 0xFF042F2E : Color.WHITE, true);
        btn.setPadding(dp(14), dp(6), dp(14), dp(6));
        btn.setBackground(rounded(btnColor, dp(16)));
        focusable(btn, dp(16));
        btn.setOnClickListener(click);
        top.addView(btn);
        row.addView(top);

        TextView d = text(desc, sp(12.5f, 11.5f), MUTED, false);
        d.setPadding(0, dp(4), 0, 0);
        row.addView(d);
        return row;
    }

    private boolean isVpnActive() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities nc = cm.getNetworkCapabilities(net);
            return nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Exception ignored) {
            return false;
        }
    }

    private void openWifiQuickSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startActivity(new Intent(Settings.Panel.ACTION_WIFI));
            else startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); } catch (Exception ignored) { }
        }
    }

    private void openBatteryOptimizationSettings() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
                return;
            }
        } catch (Exception ignored) { }
        try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) { }
    }

    private TextView actionBtn(String label, int bg, View.OnClickListener click) {
        TextView b = text(label, sp(12.5f, 11.5f), 0xFFFFFFFF, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(11), dp(10), dp(11));
        b.setBackground(rounded(bg, dp(12)));
        focusable(b, dp(12));
        b.setOnClickListener(click);
        return b;
    }

    private void updateTransferCard() {
        if (statusTitleTv == null || progressBar == null) return;
        String ip = getLocalIpAddress();
        if (transferStatus.isEmpty()) {
            statusTitleTv.setText("Listo para enviar y recibir · IP: " + (ip.isEmpty() ? "Activa Wi-Fi / Hotspot" : ip + ":" + TCP_PORT));
            speedTv.setText("");
            progressBar.setVisibility(View.GONE);
        } else {
            statusTitleTv.setText(transferStatus);
            speedTv.setText(transferSpeed);
            progressBar.setVisibility(transferPct >= 0 ? View.VISIBLE : View.GONE);
            if (transferPct >= 0) progressBar.setProgress(Math.min(100, transferPct));
        }
    }

    private void setTransferUi(String status, int pct, String speed) {
        transferStatus = status == null ? "" : status;
        transferPct = pct;
        transferSpeed = speed == null ? "" : speed;
        runOnUiThread(this::updateTransferCard);
    }

    private void renderQueue() {
        if (queueBox == null) return;
        queueBox.removeAllViews();
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(text("Cola de envío (" + queue.size() + ")", sp(14, 13), ACCENT_LIGHT, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        if (!queue.isEmpty()) {
            TextView clear = chip(v -> { queue.clear(); refreshStickyFooter(); renderQueue(); });
            clear.setText("Vaciar");
            clear.setBackground(rounded(CARD_HI, dp(14)));
            head.addView(clear);
        }
        queueBox.addView(head);

        if (queue.isEmpty()) {
            TextView emp = text(App.t(R.string.nearby_queue_empty), sp(12, 11), MUTED, false);
            emp.setPadding(dp(12), dp(10), dp(12), dp(10));
            emp.setBackground(rounded(CARD, dp(10)));
            queueBox.addView(emp);
            return;
        }
        for (QueueItem q : queue) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(9), dp(8), dp(9));
            row.setBackground(rounded(CARD, dp(10)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(5);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView nm = text(q.name, sp(13, 12), TEXT, true);
            nm.setSingleLine();
            nm.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            info.addView(nm);
            String sz = q.size > 0 ? Formatter.formatFileSize(this, q.size) : "Archivo";
            info.addView(text(sz + " · " + q.mime, sp(11, 10), MUTED, false));
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            TextView del = text("✕", sp(14, 13), ACCENT, true);
            del.setPadding(dp(10), dp(6), dp(10), dp(6));
            del.setFocusable(true);
            del.setClickable(true);
            del.setOnClickListener(v -> { queue.remove(q); refreshStickyFooter(); renderQueue(); });
            row.addView(del);
            queueBox.addView(row, lp);
        }
    }

    private int resolvePeerBundledRes(PeerDevice p, String dispName) {
        if (p.profileAvIdx >= 0) {
            return Profiles.BUNDLED_RES[Math.abs(p.profileAvIdx) % Profiles.BUNDLED_RES.length];
        }
        return Profiles.BUNDLED_RES[Math.abs(dispName.hashCode()) % Profiles.BUNDLED_RES.length];
    }

    private void renderMutualProfiles() {
        if (mutualProfilesBox == null) return;
        mutualProfilesBox.removeAllViews();
        Profiles.Profile me = Profiles.current();

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(roundedCard(CARD, me.frameColor(true) & 0x55FFFFFF | 0x22000000, dp(14)));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(10);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(0, 0, 0, dp(8));
        hdr.addView(text("👥 Perfiles Mutuos en Vivo (Envío/Recepción simultánea)", sp(12.5f, 11.5f), ACCENT_LIGHT, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        TextView swChip = chip(v -> Profiles.showPicker(this, () -> {
            build();
            toast("Perfil actualizado para todos los dispositivos cercanos");
        }));
        swChip.setText("Cambiar");
        swChip.setBackground(roundedCard(CARD_HI, BORDER, dp(10)));
        hdr.addView(swChip);
        card.addView(hdr);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);

        // Local user tile with equipped ornate frame
        LinearLayout meTile = new LinearLayout(this);
        meTile.setOrientation(LinearLayout.VERTICAL);
        meTile.setGravity(Gravity.CENTER_HORIZONTAL);
        meTile.setPadding(dp(10), dp(8), dp(10), dp(8));
        meTile.setBackground(roundedCard(CARD_HI, me.frameColor(true) & 0x66FFFFFF | 0x22000000, dp(12)));
        FrameLayout myAv = Profiles.circularAvatar(this, me.hasCustomPhoto() ? me.photoPath : null,
            me.bundledRes(), me.frameColor(true), 46, 2, me.level(), LevelsRewards.equippedFrameId());
        meTile.addView(myAv, new LinearLayout.LayoutParams(dp(46), dp(46)));
        TextView meNm = text("TÚ · " + me.name, sp(11.5f, 10.5f), TEXT, true);
        meNm.setPadding(0, dp(4), 0, dp(1));
        meNm.setMaxWidth(dp(96));
        meNm.setSingleLine();
        meNm.setEllipsize(TextUtils.TruncateAt.END);
        meTile.addView(meNm);
        meTile.addView(LevelsRewards.createLevelTagView(this, me.level(), true));
        strip.addView(meTile);

        List<PeerDevice> nearbyAll = new ArrayList<>();
        nearbyAll.addAll(wifiPeers);
        nearbyAll.addAll(btPeers);

        if (nearbyAll.isEmpty()) {
            LinearLayout waitTile = new LinearLayout(this);
            waitTile.setOrientation(LinearLayout.VERTICAL);
            waitTile.setPadding(dp(12), dp(8), dp(12), dp(8));
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-2, -2);
            wlp.leftMargin = dp(10);
            waitTile.addView(text("🏷 " + LevelsRewards.equippedTitleText() + " · " + me.rank(), sp(12, 11), TEXT, true));
            waitTile.addView(text("Cuando otro dispositivo esté cerca,\nverás aquí su perfil en tiempo real y podrás enviar/recibir a la vez.", sp(10.5f, 10f), MUTED, false));
            strip.addView(waitTile, wlp);
        } else {
            for (PeerDevice p : nearbyAll) {
                String pName = !p.profileName.isEmpty() ? p.profileName : p.name;
                int avCol = p.profileColor != 0 ? p.profileColor : ("bt".equals(p.kind) ? 0xFF2563EB : 0xFF0EA5E9);
                LinearLayout pTile = new LinearLayout(this);
                pTile.setOrientation(LinearLayout.VERTICAL);
                pTile.setGravity(Gravity.CENTER_HORIZONTAL);
                pTile.setPadding(dp(10), dp(8), dp(10), dp(8));
                pTile.setBackground(roundedCard(CARD_HI, (avCol & 0x00FFFFFF) | 0x55000000, dp(12)));
                LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(-2, -2);
                ptlp.leftMargin = dp(8);
                FrameLayout pAv = Profiles.circularAvatar(this, null, resolvePeerBundledRes(p, pName),
                    avCol, 46, 2, Math.max(1, p.profileLevel), p.profileFrame);
                pTile.addView(pAv, new LinearLayout.LayoutParams(dp(46), dp(46)));
                TextView pNm = text(("bt".equals(p.kind) ? "🔵 " : "📡 ") + pName, sp(11.5f, 10.5f), TEXT, true);
                pNm.setPadding(0, dp(4), 0, dp(1));
                pNm.setMaxWidth(dp(104));
                pNm.setSingleLine();
                pNm.setEllipsize(TextUtils.TruncateAt.END);
                pTile.addView(pNm);
                if (p.profileLevel > 0) {
                    pTile.addView(LevelsRewards.createLevelTagView(this, p.profileLevel, true));
                } else {
                    pTile.addView(text("Ver perfil", sp(10, 9.5f), ACCENT_LIGHT, true));
                }
                focusable(pTile, dp(12));
                pTile.setOnClickListener(v -> showPeerProfileDialog(p));
                strip.addView(pTile, ptlp);
            }
        }
        hsv.addView(strip);
        card.addView(hsv);
        mutualProfilesBox.addView(card, clp);
    }

    private void renderPeers() {
        renderMutualProfiles();
        if (peersBox == null) return;
        peersBox.removeAllViews();
        if (!p2pGroupInfo.isEmpty()) {
            TextView gi = text("Wi-Fi Direct: " + p2pGroupInfo, sp(12, 11), GREEN, true);
            gi.setPadding(dp(10), dp(7), dp(10), dp(7));
            gi.setBackground(rounded(0x1E34D399, dp(10)));
            LinearLayout.LayoutParams gilp = new LinearLayout.LayoutParams(-1, -2);
            gilp.bottomMargin = dp(6);
            peersBox.addView(gi, gilp);
        }
        long now = System.currentTimeMillis();
        wifiPeers.removeIf(p -> now - p.lastSeen > 12000L);

        List<PeerDevice> all = new ArrayList<>();
        all.addAll(wifiPeers);
        all.addAll(p2pPeers);
        all.addAll(btPeers);

        if (all.isEmpty()) {
            TextView empty = text("Buscando dispositivos con NEXUS OS (v1–v4 Turbo 3×) en Wi-Fi, Zona Wi-Fi o Bluetooth…\nTambién puedes usar Wi-Fi Direct, Escaneo QR o el Servidor Web de abajo.", sp(12, 11), MUTED, false);
            empty.setPadding(dp(12), dp(10), dp(12), dp(10));
            empty.setBackground(rounded(CARD, dp(10)));
            peersBox.addView(empty);
            return;
        }
        for (PeerDevice p : all) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            int borderCol = p.profileColor != 0 ? ((p.profileColor & 0x00FFFFFF) | 0x55000000) : BORDER;
            row.setBackground(roundedCard(CARD, borderCol, dp(12)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(6);

            String primaryName = !p.profileName.isEmpty() ? p.profileName : p.name;
            int avCol = p.profileColor != 0 ? p.profileColor
                : ("bt".equals(p.kind) ? 0xFF2563EB : "p2p".equals(p.kind) ? 0xFF6366F1 : 0xFF0EA5E9);
            FrameLayout avFrame = Profiles.circularAvatar(this, null, resolvePeerBundledRes(p, primaryName),
                avCol, 44, 2, Math.max(1, p.profileLevel), p.profileFrame);
            LinearLayout.LayoutParams avlp = new LinearLayout.LayoutParams(dp(44), dp(44));
            avlp.rightMargin = dp(10);
            row.addView(avFrame, avlp);

            String tag = "wifi".equals(p.kind) ? "📡 Wi-Fi" : "p2p".equals(p.kind) ? "📶 Wi-Fi Direct" : "🔵 Bluetooth";
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);

            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView nmTv = text(primaryName, sp(14, 13), TEXT, true);
            nmTv.setSingleLine();
            nmTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nmlp = new LinearLayout.LayoutParams(-2, -2);
            nmlp.rightMargin = dp(6);
            titleRow.addView(nmTv, nmlp);
            if (p.profileLevel > 0) {
                titleRow.addView(LevelsRewards.createLevelTagView(this, p.profileLevel, true));
            }
            info.addView(titleRow);

            if (!p.profileTitle.isEmpty() || !p.profileRank.isEmpty()) {
                String profSub = (!p.profileTitle.isEmpty() ? "🏷 " + p.profileTitle : "")
                    + (!p.profileTitle.isEmpty() && !p.profileRank.isEmpty() ? " · " : "")
                    + p.profileRank;
                TextView pSubTv = text(profSub, sp(11, 10.5f), ACCENT_LIGHT, false);
                pSubTv.setSingleLine();
                pSubTv.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(pSubTv);
            }

            String devPart = !p.deviceModel.isEmpty() ? (" · " + p.deviceModel) : (!p.profileName.isEmpty() && !p.name.equals(p.profileName) ? (" · " + p.name) : "");
            String meta = tag + " (v" + p.protoVer + ")" + devPart + (p.host.isEmpty() ? "" : " · " + p.host);
            TextView metaTv = text(meta, sp(10.5f, 10f), MUTED, false);
            metaTv.setSingleLine();
            metaTv.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(metaTv);
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            if (!"p2p".equals(p.kind)) {
                String pKey = peerChatKey(p);
                int unread = unreadChat.containsKey(pKey) ? unreadChat.get(pKey) : 0;
                TextView chatBtn = text(unread > 0 ? "💬 " + unread : "💬", 12f, Color.WHITE, true);
                chatBtn.setGravity(Gravity.CENTER);
                chatBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
                chatBtn.setBackground(rounded(unread > 0 ? 0xFFE11D48 : CARD_HI, dp(10)));
                LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(-2, -2);
                cblp.rightMargin = dp(6);
                focusable(chatBtn, dp(10));
                chatBtn.setOnClickListener(v -> showPeerChatDialog(p));
                row.addView(chatBtn, cblp);
            }

            TextView act = text("p2p".equals(p.kind) ? "Conectar P2P" : (queue.isEmpty() ? "Ver perfil" : "Enviar (" + queue.size() + ")"), 11.5f, 0xFFFFFFFF, true);
            act.setPadding(dp(11), dp(7), dp(11), dp(7));
            act.setBackground(rounded("bt".equals(p.kind) ? 0xFF2563EB : "p2p".equals(p.kind) ? 0xFF6366F1 : GREEN, dp(10)));
            if ("wifi".equals(p.kind)) act.setTextColor(0xFF042F2E);
            row.addView(act);

            focusable(row, dp(12));
            row.setOnClickListener(v -> onPeerClicked(p));
            peersBox.addView(row, lp);
        }
    }

    private void renderReceived() {
        if (receivedBox == null) return;
        receivedBox.removeAllViews();
        receivedBox.addView(heading(App.t(R.string.nearby_received_title, received.size())));
        if (received.isEmpty()) {
            TextView emp = text("Los videos, APKs, mangas y fotos que recibas aparecerán aquí listos para abrir o instalar.", sp(12, 11), MUTED, false);
            emp.setPadding(dp(12), dp(10), dp(12), dp(10));
            emp.setBackground(rounded(CARD, dp(10)));
            receivedBox.addView(emp);
            return;
        }
        for (ReceivedItem r : received) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(10), dp(10));
            row.setBackground(rounded(CARD, dp(12)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(6);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView nm = text(r.name, sp(13.5f, 12.5f), TEXT, true);
            nm.setSingleLine();
            nm.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            info.addView(nm);
            String sz = r.size > 0 ? Formatter.formatFileSize(this, r.size) : "";
            info.addView(text((sz.isEmpty() ? "" : sz + " · ") + r.mime, sp(11, 10), MUTED, false));
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            TextView openBtn = text("Abrir", 11.5f, 0xFFFFFFFF, true);
            openBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
            openBtn.setBackground(rounded(ACCENT, dp(10)));
            row.addView(openBtn);

            focusable(row, dp(12));
            row.setOnClickListener(v -> openReceivedItem(r));
            receivedBox.addView(row, lp);
        }
    }

    // ---- File Queue Pickers ----

    private void openCategoryPicker(String kind) {
        try {
            Intent i;
            if ("gallery".equals(kind)) {
                if (Build.VERSION.SDK_INT >= 33) {
                    i = new Intent(MediaStore.ACTION_PICK_IMAGES);
                    i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 50);
                } else {
                    i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
            } else if ("video".equals(kind)) {
                i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            } else {
                i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }
            startActivityForResult(i, REQ_PICK_FILES);
        } catch (Exception e) {
            openDocumentPicker();
        }
    }

    private void openDocumentPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_PICK_FILES);
        } catch (Exception e) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), REQ_PICK_FILES);
            } catch (Exception ex) {
                toast("No se pudo abrir el selector de archivos");
            }
        }
    }

    private void openLinkFolderTree(String tab) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            if (Build.VERSION.SDK_INT >= 26) {
                String docSub = "download".equals(tab) ? "primary:Download"
                    : ("audio".equals(tab) ? "primary:Music"
                    : ("video".equals(tab) ? "primary:Movies" : "primary:DCIM"));
                Uri initial = android.provider.DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents", docSub);
                i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, initial);
            }
            startActivityForResult(i, REQ_LINK_FOLDER);
        } catch (Exception e) {
            openCategoryPicker(tab);
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_LINK_FOLDER && res == RESULT_OK && data != null && data.getData() != null) {
            Uri tree = data.getData();
            try {
                int takeFlags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
                if (takeFlags == 0) takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
                getContentResolver().takePersistableUriPermission(tree, takeFlags);
            } catch (Exception ignored) { }
            toast("✓ Carpeta vinculada correctamente");
            indexedCache.clear();
            preloadMediaTabsAsync();
            if (showChecklist || activeSection == 0) build();
            return;
        }
        if (req == REQ_PICK_FILES && res == RESULT_OK && data != null) {
            int added = 0;
            if (data.getClipData() != null) {
                ClipData cd = data.getClipData();
                for (int i = 0; i < cd.getItemCount(); i++) {
                    if (addContentUriToQueue(cd.getItemAt(i).getUri())) added++;
                }
            } else if (data.getData() != null) {
                if (addContentUriToQueue(data.getData())) added++;
            }
            if (added > 0) {
                toast(added + " archivo(s) añadidos a la cola");
                refreshStickyFooter();
                if (activeSection == 0) {
                    indexedCache.remove("gallery");
                    indexedCache.remove("video");
                    indexedCache.remove("audio");
                    preloadMediaTabsAsync();
                } else {
                    renderQueue();
                    renderPeers();
                }
            }
        }
    }

    private boolean addContentUriToQueue(Uri uri) {
        if (uri == null) return false;
        QueueItem qi = new QueueItem();
        qi.contentUri = uri;
        String mime = getContentResolver().getType(uri);
        if (mime != null) qi.mime = mime;
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && c.getString(ni) != null) qi.name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) qi.size = c.getLong(si);
            }
        } catch (Exception ignored) { }
        if (qi.name.isEmpty()) {
            String seg = uri.getLastPathSegment();
            qi.name = seg != null && !seg.isEmpty() ? new File(seg).getName() : ("archivo_" + System.currentTimeMillis());
        }
        queue.add(qi);
        return true;
    }

    private void addNexusApk() {
        String src = getApplicationInfo() != null ? getApplicationInfo().sourceDir : "";
        File apk = src.isEmpty() ? null : new File(src);
        if (apk == null || !apk.exists()) {
            toast("No se encontró el APK instalado");
            return;
        }
        for (QueueItem q : queue) {
            if (q.localFile != null && q.localFile.equals(apk)) {
                toast("El APK de NEXUS OS ya está en la cola");
                return;
            }
        }
        QueueItem qi = new QueueItem();
        qi.localFile = apk;
        qi.name = "NEXUS_OS_V1.0.apk";
        qi.mime = "application/vnd.android.package-archive";
        qi.size = apk.length();
        queue.add(qi);
        refreshStickyFooter();
        toast("APK de NEXUS OS añadido (" + Formatter.formatFileSize(this, qi.size) + ")");
        renderQueue();
        renderPeers();
    }

    private void pickFromDownloads() {
        List<Downloads.Item> done = new ArrayList<>();
        for (Downloads.Item it : Downloads.list()) {
            if ("done".equals(it.status) && !it.out.isEmpty()) done.add(it);
        }
        if (done.isEmpty()) {
            toast("No hay videos/archivos completados en Descargas");
            return;
        }
        String[] labels = new String[done.size()];
        boolean[] checked = new boolean[done.size()];
        for (int i = 0; i < done.size(); i++) {
            Downloads.Item it = done.get(i);
            labels[i] = it.name + "." + it.ext + (it.total > 0 ? " (" + Formatter.formatFileSize(this, it.total) + ")" : "");
        }
        new AlertDialog.Builder(this)
            .setTitle(App.t(R.string.nearby_pick_dl))
            .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
            .setPositiveButton(App.t(R.string.home_add), (d, w) -> {
                int added = 0;
                for (int i = 0; i < done.size(); i++) {
                    if (!checked[i]) continue;
                    Downloads.Item it = done.get(i);
                    QueueItem qi = new QueueItem();
                    qi.name = it.name + (it.ext.isEmpty() ? "" : "." + it.ext);
                    qi.mime = Downloads.mimeOf(it.ext);
                    if (it.out.startsWith("content://")) {
                        qi.contentUri = Uri.parse(it.out);
                        qi.size = it.total;
                        queue.add(qi);
                        added++;
                    } else {
                        File f = new File(it.out);
                        if (f.exists()) {
                            qi.localFile = f;
                            qi.size = f.length();
                            queue.add(qi);
                            added++;
                        }
                    }
                }
                if (added > 0) {
                    toast(added + " elemento(s) añadidos");
                    refreshStickyFooter();
                    renderQueue();
                    renderPeers();
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void promptManualIpSend() {
        if (queue.isEmpty()) {
            toast(App.t(R.string.nearby_queue_empty));
            return;
        }
        EditText in = WebActivity.field(this, "Ej: 192.168.43.1 o 192.168.1.55", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this)
            .setTitle("Enviar directo por IP (Puerto " + TCP_PORT + ")")
            .setView(WebActivity.box(this, in))
            .setPositiveButton("Enviar", (d, w) -> {
                String ip = in.getText().toString().trim();
                if (!ip.isEmpty()) sendQueueOverTcp(ip, TCP_PORT, ip);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    // ---- Wi-Fi LAN TCP Server + Transfer ----

    private void startTcpServer() {
        serverPool.execute(() -> {
            try {
                tcpServer = new ServerSocket(TCP_PORT);
                while (alive) {
                    Socket sock = tcpServer.accept();
                    serverPool.execute(() -> handleIncomingTcp(sock));
                }
            } catch (IOException ignored) { }
        });
    }

    private String localProfileJson() {
        Profiles.Profile p = Profiles.current();
        try {
            return new JSONObject()
                .put("n", p.name)
                .put("l", p.level())
                .put("r", p.rank())
                .put("t", LevelsRewards.equippedTitleText())
                .put("c", p.color())
                .put("i", p.icon())
                .put("d", instanceTag)
                .put("a", p.avatarIndex)
                .put("f", LevelsRewards.equippedFrameId())
                .put("pv", PROTO_VER)
                .toString();
        } catch (Exception e) {
            return "{\"n\":\"" + p.name.replace("\"", "") + "\",\"l\":" + p.level() + ",\"pv\":" + PROTO_VER + ",\"d\":\"" + instanceTag.replace("\"", "") + "\"}";
        }
    }

    private String localProfileB64() {
        try {
            return android.util.Base64.encodeToString(
                localProfileJson().getBytes(StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE);
        } catch (Exception e) {
            return "";
        }
    }

    static boolean applyProfileJson(PeerDevice pd, String rawJson) {
        if (pd == null || rawJson == null || rawJson.trim().isEmpty()) return false;
        try {
            JSONObject o = new JSONObject(rawJson.trim());
            String n = o.optString("n", "");
            int l = o.optInt("l", 0);
            String r = o.optString("r", "");
            String t = o.optString("t", "");
            int c = o.optInt("c", 0);
            String ic = o.optString("i", "");
            String d = o.optString("d", "");
            String fr = o.optString("f", "");
            int av = o.optInt("a", -1);
            int pv = o.optInt("pv", pd.protoVer > 0 ? pd.protoVer : 2);
            boolean changed = !n.equals(pd.profileName) || l != pd.profileLevel
                || !r.equals(pd.profileRank) || !t.equals(pd.profileTitle)
                || c != pd.profileColor || !ic.equals(pd.profileIcon)
                || (!fr.isEmpty() && !fr.equals(pd.profileFrame))
                || (av >= 0 && av != pd.profileAvIdx)
                || pv != pd.protoVer
                || (!d.isEmpty() && !d.equals(pd.deviceModel));
            if (!n.isEmpty()) pd.profileName = n;
            if (l > 0) pd.profileLevel = l;
            if (!r.isEmpty()) pd.profileRank = r;
            if (!t.isEmpty()) pd.profileTitle = t;
            if (c != 0) pd.profileColor = c;
            if (!ic.isEmpty()) pd.profileIcon = ic;
            if (!fr.isEmpty()) pd.profileFrame = fr;
            if (av >= 0) pd.profileAvIdx = av;
            if (pv > 0) pd.protoVer = pv;
            if (!d.isEmpty()) pd.deviceModel = d;
            return changed;
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean applyProfileB64(PeerDevice pd, String b64) {
        if (pd == null || b64 == null || b64.trim().isEmpty()) return false;
        try {
            byte[] raw;
            try {
                raw = android.util.Base64.decode(b64.trim(), android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE);
            } catch (Exception e) {
                raw = android.util.Base64.decode(b64.trim(), android.util.Base64.DEFAULT);
            }
            return applyProfileJson(pd, new String(raw, StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return false;
        }
    }

    private void handleIncomingTcp(Socket sock) {
        try {
            sock.setTcpNoDelay(true);
            sock.setReceiveBufferSize(NearbyTurboProtocol.SOCK_BUF);
            sock.setSoTimeout(45000);
            DataInputStream dis = new DataInputStream(new BufferedInputStream(sock.getInputStream(), BUF_TCP));
            String magic = dis.readUTF();
            String remoteIp = sock.getInetAddress() != null ? sock.getInetAddress().getHostAddress() : "";
            if (MAGIC_WHO.equals(magic)) {
                String peerJson = dis.readUTF();
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                dos.writeUTF(localProfileJson());
                dos.flush();
                if (!remoteIp.isEmpty()) upsertWifiPeerWithJson("who:" + remoteIp, remoteIp, TCP_PORT, peerJson);
                return;
            }
            if (MAGIC_CHAT.equals(magic)) {
                String peerJson = dis.readUTF();
                String msgText = dis.readUTF();
                long ts = dis.readLong();
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                dos.writeUTF("OK");
                dos.flush();
                PeerDevice rp = !remoteIp.isEmpty() ? upsertWifiPeerWithJson("chat:" + remoteIp, remoteIp, TCP_PORT, peerJson) : null;
                onIncomingPeerChat(rp, parsePeerLabel(remoteIp, peerJson, remoteIp), remoteIp, msgText, ts);
                return;
            }
            if (MAGIC_PARTY.equals(magic)) {
                String peerJson = dis.readUTF();
                String partyJson = dis.readUTF();
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                dos.writeUTF("OK");
                dos.flush();
                PeerDevice rp = !remoteIp.isEmpty() ? upsertWifiPeerWithJson("party:" + remoteIp, remoteIp, TCP_PORT, peerJson) : null;
                onIncomingLocalWatchPartyInvite(rp, parsePeerLabel(remoteIp, peerJson, remoteIp), partyJson);
                return;
            }
            if (MAGIC_BT_RES.equals(magic)) {
                handleIncomingResumableStream(sock.getInputStream(), sock.getOutputStream(), dis, remoteIp);
                return;
            }
            if (MAGIC_V4_DATA.equals(magic)) {
                NearbyTurboProtocol.handleIncomingDataV4(
                    sock,
                    dis,
                    aliveFlag,
                    n -> rxBytesWindow.addAndGet(n),
                    (st, pct, doneB, totB, bps) -> setTransferUi(st, pct, formatBps(bps))
                );
                return;
            }
            if (MAGIC_V4_RES.equals(magic)) {
                String fromDevice = dis.readUTF();
                String peerJson = dis.readUTF();
                String fromLabel = parsePeerLabel(fromDevice, peerJson, remoteIp);
                try {
                    List<NearbyTurboProtocol.ReceivedSpec> saved = NearbyTurboProtocol.handleIncomingControlV4Resumable(
                        this,
                        sock,
                        dis,
                        fromLabel,
                        aliveFlag,
                        n -> rxBytesWindow.addAndGet(n),
                        (name, tempFile, sizeHint, from) -> commitReceivedTempFile(name, tempFile, sizeHint),
                        (st, pct, doneB, totB, bps) -> setTransferUi(st, pct, formatBps(bps))
                    );
                    setTransferUi("✓ Turbo 4× recibido " + saved.size() + " archivo(s) de " + fromLabel, -1, "");
                    runOnUiThread(() -> {
                        toast("Recibidos " + saved.size() + " archivo(s) a 3× velocidad de " + fromLabel);
                        renderPendingResumeBox();
                        renderReceived();
                        refreshStickyFooter();
                    });
                } catch (Exception resErr) {
                    setTransferUi("⏸ Recepción guardada para reanudar luego (" + fromLabel + ")", -1, "");
                    runOnUiThread(this::renderPendingResumeBox);
                }
                return;
            }
            if (MAGIC_V4.equals(magic)) {
                String fromDevice = dis.readUTF();
                String peerJson = dis.readUTF();
                String fromLabel = parsePeerLabel(fromDevice, peerJson, remoteIp);
                List<NearbyTurboProtocol.ReceivedSpec> saved = NearbyTurboProtocol.handleIncomingControlV4(
                    this,
                    sock,
                    dis,
                    fromLabel,
                    aliveFlag,
                    n -> rxBytesWindow.addAndGet(n),
                    (name, tempFile, sizeHint, from) -> commitReceivedTempFile(name, tempFile, sizeHint),
                    (st, pct, doneB, totB, bps) -> setTransferUi(st, pct, formatBps(bps))
                );
                setTransferUi("✓ Turbo 4× recibido " + saved.size() + " archivo(s) de " + fromLabel, -1, "");
                runOnUiThread(() -> {
                    toast("Recibidos " + saved.size() + " archivo(s) a 3× velocidad de " + fromLabel);
                    renderReceived();
                    refreshStickyFooter();
                });
                return;
            }

            boolean isV2OrV3 = MAGIC_V2.equals(magic) || MAGIC_V3.equals(magic);
            if (!MAGIC.equals(magic) && !isV2OrV3) return;
            String fromDevice = dis.readUTF();
            String peerJson = isV2OrV3 ? dis.readUTF() : "";
            String fromLabel = parsePeerLabel(fromDevice, peerJson, remoteIp);
            int count = dis.readInt();
            for (int i = 0; i < count && alive; i++) {
                String name = dis.readUTF();
                long total = dis.readLong();
                receiveStreamFile(name, total, dis, fromLabel, i + 1, count);
            }
            try {
                sock.getOutputStream().write("OK\n".getBytes(StandardCharsets.UTF_8));
                sock.getOutputStream().flush();
            } catch (Exception ignored) { }
            final String doneFrom = fromLabel;
            setTransferUi("✓ Recibido " + count + " archivo(s) de " + doneFrom, -1, "");
            runOnUiThread(() -> {
                toast("Recibidos " + count + " archivo(s) de " + doneFrom);
                renderPendingResumeBox();
                renderReceived();
                refreshStickyFooter();
            });
        } catch (Exception e) {
            setTransferUi("⏸ Transferencia interrumpida: " + e.getMessage(), -1, "");
            runOnUiThread(this::renderPendingResumeBox);
        } finally {
            try { sock.close(); } catch (Exception ignored) { }
        }
    }

    private String parsePeerLabel(String fromDevice, String peerJson, String remoteIp) {
        String fromLabel = fromDevice;
        if (peerJson != null && !peerJson.isEmpty()) {
            try {
                JSONObject o = new JSONObject(peerJson);
                String pn = o.optString("n", "");
                int pl = o.optInt("l", 0);
                if (!pn.isEmpty()) fromLabel = pn + (pl > 0 ? " (Nv." + pl + ")" : "");
            } catch (Exception ignored) { }
            if (remoteIp != null && !remoteIp.isEmpty()) upsertWifiPeerWithJson("tx:" + remoteIp, remoteIp, TCP_PORT, peerJson);
        } else if (remoteIp != null && !remoteIp.isEmpty()) {
            for (PeerDevice wp : wifiPeers) {
                if (remoteIp.equals(wp.host) && !wp.profileName.isEmpty()) {
                    fromLabel = wp.profileName + (wp.profileLevel > 0 ? " (Nv." + wp.profileLevel + ")" : "");
                    break;
                }
            }
        }
        return fromLabel;
    }

    private void probeTcpProfile(String host, int port) {
        if (host == null || host.isEmpty() || host.equals(getLocalIpAddress())) return;
        String key = host + ":" + port;
        if (!probingTcp.add(key)) return;
        serverPool.execute(() -> {
            Socket s = null;
            try {
                s = new Socket();
                s.connect(new InetSocketAddress(host, port), 3500);
                s.setSoTimeout(3500);
                DataOutputStream dos = new DataOutputStream(s.getOutputStream());
                dos.writeUTF(MAGIC_WHO);
                dos.writeUTF(localProfileJson());
                dos.flush();
                DataInputStream dis = new DataInputStream(s.getInputStream());
                String reply = dis.readUTF();
                upsertWifiPeerWithJson("who:" + host, host, port, reply);
            } catch (Exception ignored) {
            } finally {
                probingTcp.remove(key);
                try { if (s != null) s.close(); } catch (Exception ignored) { }
            }
        });
    }

    private void sendQueueOverTcp(String host, int port, String peerName) {
        if (queue.isEmpty()) {
            toast(App.t(R.string.nearby_queue_empty));
            return;
        }
        probeTcpProfile(host, port);
        final List<QueueItem> snap = new ArrayList<>(queue);
        final String peerKey = "wifi:" + host;
        final List<PendingTx> tracked = recordPendingTxBatch(snap, peerKey, peerName, "wifi", host, port);
        transferPool.execute(() -> {
            int peerProto = PROTO_VER;
            for (PeerDevice wp : wifiPeers) {
                if (host.equals(wp.host) && wp.protoVer > 0) { peerProto = wp.protoVer; break; }
            }
            if (highSpeedMode && peerProto >= 4) {
                List<NearbyTurboProtocol.SourceItem> srcItems = new ArrayList<>(snap.size());
                for (QueueItem q : snap) {
                    NearbyTurboProtocol.SourceItem si = new NearbyTurboProtocol.SourceItem();
                    si.name = q.name;
                    si.mime = q.mime;
                    si.size = resolveSize(q);
                    si.localFile = q.localFile;
                    si.contentUri = q.contentUri;
                    srcItems.add(si);
                }
                boolean declinedResumable = false;
                try {
                    setTransferUi("Iniciando Turbo 4× hacia " + peerName + "…", 0, "⚡ 4×");
                    boolean ok = NearbyTurboProtocol.sendV4Resumable(
                        this,
                        host,
                        port,
                        instanceTag,
                        localProfileJson(),
                        srcItems,
                        aliveFlag,
                        n -> txBytesWindow.addAndGet(n),
                        (st, pct, doneB, totB, bps) -> setTransferUi(st, pct, formatBps(bps)),
                        (fileIdx, key, sentSoFar) -> {
                            if (fileIdx >= 0 && fileIdx < tracked.size()) {
                                tracked.get(fileIdx).sentBytes = sentSoFar;
                                tracked.get(fileIdx).updatedAt = System.currentTimeMillis();
                                savePendingTx();
                            }
                        }
                    );
                    if (ok) {
                        clearPendingTxBatch(tracked);
                        LevelsRewards.recordStat("shared", 1);
                        Profiles.awardXp(25, false);
                        setTransferUi("✓ Turbo 4× enviado (" + snap.size() + " archivos) a " + peerName, -1, "+25 XP");
                        runOnUiThread(() -> {
                            renderPendingResumeBox();
                            toast("¡Enviado a 3× velocidad a " + peerName + "! (+25 XP)");
                        });
                        return;
                    }
                } catch (Exception resErr) {
                    String msg = resErr.getMessage() == null ? "" : resErr.getMessage();
                    if (msg.contains("declined resumable")) {
                        declinedResumable = true;
                    } else {
                        savePendingTx();
                        setTransferUi("⏸ Envío pausado (" + peerName + "). Se reanudará al reconectar.", -1, "");
                        runOnUiThread(() -> {
                            renderPendingResumeBox();
                            toast("Envío guardado en progreso parcial para reanudar luego");
                        });
                        return;
                    }
                }
                if (declinedResumable) {
                    try {
                        boolean ok = NearbyTurboProtocol.sendV4Parallel(
                            this, host, port, instanceTag, localProfileJson(), srcItems,
                            aliveFlag, n -> txBytesWindow.addAndGet(n),
                            (st, pct, doneB, totB, bps) -> setTransferUi(st, pct, formatBps(bps)));
                        if (ok) {
                            clearPendingTxBatch(tracked);
                            LevelsRewards.recordStat("shared", 1);
                            Profiles.awardXp(25, false);
                            setTransferUi("✓ Turbo 4× enviado (" + snap.size() + " archivos) a " + peerName, -1, "+25 XP");
                            runOnUiThread(() -> toast("¡Enviado a 3× velocidad a " + peerName + "! (+25 XP)"));
                            return;
                        }
                    } catch (Exception ignored) { }
                }
            }

            String wireMagic = peerProto >= 3 ? MAGIC_V3 : (peerProto == 1 ? MAGIC : MAGIC_V2);
            try {
                executeTcpTransfer(host, port, peerName, snap, wireMagic);
                clearPendingTxBatch(tracked);
                runOnUiThread(this::renderPendingResumeBox);
            } catch (Exception firstErr) {
                if (!MAGIC.equals(wireMagic)) {
                    try {
                        executeTcpTransfer(host, port, peerName, snap, MAGIC);
                        clearPendingTxBatch(tracked);
                        runOnUiThread(this::renderPendingResumeBox);
                        return;
                    } catch (Exception legacyErr) {
                        savePendingTx();
                        setTransferUi("Error al enviar a " + peerName + ": " + legacyErr.getMessage(), -1, "");
                        runOnUiThread(() -> {
                            renderPendingResumeBox();
                            toast("Error al enviar: " + legacyErr.getMessage());
                        });
                        return;
                    }
                }
                savePendingTx();
                setTransferUi("Error al enviar a " + peerName + ": " + firstErr.getMessage(), -1, "");
                runOnUiThread(() -> {
                    renderPendingResumeBox();
                    toast("Error al enviar: " + firstErr.getMessage());
                });
            }
        });
    }

    private void executeTcpTransfer(String host, int port, String peerName, List<QueueItem> snap, String wireMagic) throws IOException {
        Socket sock = null;
        try {
            int txBuf = highSpeedMode ? 1024 * 1024 : 256 * 1024;
            setTransferUi("Conectando con " + peerName + "…", 0, highSpeedMode ? "⚡ Turbo" : "");
            sock = new Socket();
            sock.setTcpNoDelay(true);
            sock.setSendBufferSize(txBuf);
            sock.connect(new InetSocketAddress(host, port), 8000);
            sock.setSoTimeout(30000);
            DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream(), txBuf));
            dos.writeUTF(wireMagic);
            dos.writeUTF(instanceTag);
            if (!MAGIC.equals(wireMagic)) dos.writeUTF(localProfileJson());
            dos.writeInt(snap.size());

            byte[] buf = new byte[Math.min(txBuf, 512 * 1024)];
            for (int i = 0; i < snap.size() && alive; i++) {
                QueueItem q = snap.get(i);
                long sz = resolveSize(q);
                dos.writeUTF(q.name);
                dos.writeLong(sz);
                try (InputStream in = openQueueInput(q)) {
                    if (in == null) throw new IOException("No se pudo leer " + q.name);
                    long sent = 0L, t0 = System.currentTimeMillis(), lastUi = t0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        dos.write(buf, 0, n);
                        sent += n;
                        txBytesWindow.addAndGet(n);
                        long now = System.currentTimeMillis();
                        if (now - lastUi > 300) {
                            lastUi = now;
                            long dt = Math.max(1L, now - t0);
                            String spd = Formatter.formatFileSize(this, sent * 1000L / dt) + "/s";
                            int pct = sz > 0 ? (int) Math.min(100, sent * 100L / sz) : 50;
                            setTransferUi("Enviando (" + (i + 1) + "/" + snap.size() + "): " + q.name, pct, spd);
                        }
                    }
                }
            }
            dos.flush();
            try { sock.shutdownOutput(); } catch (Exception ignored) { }
            int ack = sock.getInputStream().read();
            if (ack == -1 && !MAGIC.equals(wireMagic)) {
                throw new IOException("Compat fallback required");
            }
            LevelsRewards.recordStat("shared", 1);
            Profiles.awardXp(25, false);
            setTransferUi("✓ Enviados " + snap.size() + " archivo(s) a " + peerName, -1, "+25 XP");
            runOnUiThread(() -> toast("¡Enviado con éxito a " + peerName + "! (+25 XP)"));
        } finally {
            try { if (sock != null) sock.close(); } catch (Exception ignored) { }
        }
    }

    // ---- UDP Broadcast Beacon + mDNS NSD ----

    private void startUdpRadar() {
        serverPool.execute(() -> {
            try {
                udpSocket = new DatagramSocket(UDP_PORT);
                udpSocket.setBroadcast(true);
                udpSocket.setSoTimeout(2000);
                byte[] rx = new byte[4096];
                while (alive) {
                    try {
                        DatagramPacket pkt = new DatagramPacket(rx, rx.length);
                        udpSocket.receive(pkt);
                        String msg = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
                        if (msg.startsWith("NXSH_HELLO|")) {
                            String[] parts = msg.split("\\|", 6);
                            if (parts.length >= 3) {
                                String nm = parts[1];
                                if (instanceTag.equals(nm)) continue;
                                String host = pkt.getAddress().getHostAddress();
                                int port = TCP_PORT;
                                try { port = Integer.parseInt(parts[2]); } catch (Exception ignored) { }
                                String b64 = parts.length >= 5 ? parts[4] : null;
                                int pv = 2;
                                if (parts.length >= 6) {
                                    try { pv = Integer.parseInt(parts[5].trim()); } catch (Exception ignored) { }
                                }
                                upsertWifiPeer("udp:" + host, nm, host, port, b64, pv);
                                if (b64 == null || b64.isEmpty()) probeTcpProfile(host, port);
                            }
                        }
                    } catch (IOException ignored) { }
                }
            } catch (Exception ignored) { }
        });

        serverPool.execute(() -> {
            while (alive) {
                if (!beaconPaused) {
                    byte[] payload = ("NXSH_HELLO|" + instanceTag + "|" + TCP_PORT + "|" + HTTP_PORT + "|" + localProfileB64() + "|" + PROTO_VER)
                        .getBytes(StandardCharsets.UTF_8);
                    try (DatagramSocket tx = new DatagramSocket()) {
                        tx.setBroadcast(true);
                        try { tx.send(new DatagramPacket(payload, payload.length, InetAddress.getByName("255.255.255.255"), UDP_PORT)); } catch (Exception ignored) { }
                        Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
                        while (ifaces != null && ifaces.hasMoreElements()) {
                            NetworkInterface ni = ifaces.nextElement();
                            if (ni.isLoopback() || !ni.isUp()) continue;
                            for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                                InetAddress bcast = ia.getBroadcast();
                                if (bcast != null) {
                                    try { tx.send(new DatagramPacket(payload, payload.length, bcast, UDP_PORT)); } catch (Exception ignored) { }
                                }
                            }
                        }
                    } catch (Exception ignored) { }
                }
                try { Thread.sleep(beaconPaused ? 4000 : 2200); } catch (InterruptedException e) { break; }
            }
        });
    }

    private void startNsd() {
        try {
            nsdManager = (NsdManager) getSystemService(Context.NSD_SERVICE);
            if (nsdManager == null) return;
            NsdServiceInfo info = new NsdServiceInfo();
            String nsdName = "NEXUS_" + instanceTag;
            if (nsdName.length() > 60) nsdName = nsdName.substring(0, 60);
            info.setServiceName(nsdName);
            info.setServiceType(SERVICE_TYPE);
            info.setPort(TCP_PORT);
            String profB64 = localProfileB64();
            if (!profB64.isEmpty() && profB64.length() <= 240) {
                try { info.setAttribute("p", profB64); } catch (Exception ignored) { }
            }
            regListener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo n) { }
                @Override public void onRegistrationFailed(NsdServiceInfo n, int e) { }
                @Override public void onServiceUnregistered(NsdServiceInfo n) { }
                @Override public void onUnregistrationFailed(NsdServiceInfo n, int e) { }
            };
            nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener);

            discListener = new NsdManager.DiscoveryListener() {
                @Override public void onDiscoveryStarted(String regType) { }
                @Override public void onServiceFound(NsdServiceInfo service) {
                    if (!service.getServiceType().contains("_nexusshare")) return;
                    if (service.getServiceName().contains(instanceTag)) return;
                    nsdManager.resolveService(service, new NsdManager.ResolveListener() {
                        @Override public void onResolveFailed(NsdServiceInfo s, int e) { }
                        @Override public void onServiceResolved(NsdServiceInfo s) {
                            if (s.getHost() == null) return;
                            String host = s.getHost().getHostAddress();
                            int port = s.getPort() > 0 ? s.getPort() : TCP_PORT;
                            String label = s.getServiceName().replaceFirst("^NEXUS_", "");
                            String b64 = null;
                            try {
                                Map<String, byte[]> attrs = s.getAttributes();
                                if (attrs != null && attrs.get("p") != null) {
                                    b64 = new String(attrs.get("p"), StandardCharsets.UTF_8);
                                }
                            } catch (Exception ignored) { }
                            upsertWifiPeer("nsd:" + host, label, host, port, b64);
                            if (b64 == null) probeTcpProfile(host, port);
                        }
                    });
                }
                @Override public void onServiceLost(NsdServiceInfo service) { }
                @Override public void onDiscoveryStopped(String serviceType) { }
                @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) { }
                @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) { }
            };
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener);
        } catch (Exception ignored) { }
    }

    private void stopNsd() {
        if (nsdManager == null) return;
        try { if (regListener != null) nsdManager.unregisterService(regListener); } catch (Exception ignored) { }
        try { if (discListener != null) nsdManager.stopServiceDiscovery(discListener); } catch (Exception ignored) { }
    }

    private void upsertWifiPeer(String id, String name, String host, int port, String profileB64) {
        upsertWifiPeer(id, name, host, port, profileB64, 2);
    }

    private void upsertWifiPeer(String id, String name, String host, int port, String profileB64, int protoVer) {
        if (host == null || host.isEmpty() || host.equals(getLocalIpAddress())) return;
        PeerDevice target = null;
        for (PeerDevice p : wifiPeers) {
            if (host.equals(p.host)) { target = p; break; }
        }
        boolean added = target == null;
        if (added) {
            target = new PeerDevice();
            target.id = id;
            target.kind = "wifi";
            target.host = host;
            wifiPeers.add(target);
        }
        if (name != null && !name.isEmpty()) target.name = name;
        target.port = port;
        if (protoVer > 0) target.protoVer = protoVer;
        target.lastSeen = System.currentTimeMillis();
        boolean profChanged = applyProfileB64(target, profileB64);
        if (added || profChanged) runOnUiThread(this::renderPeers);
        maybePromptResumeForPeer(target);
    }

    private PeerDevice upsertWifiPeerWithJson(String id, String host, int port, String peerJson) {
        if (host == null || host.isEmpty() || host.equals(getLocalIpAddress())) return null;
        PeerDevice target = null;
        for (PeerDevice p : wifiPeers) {
            if (host.equals(p.host)) { target = p; break; }
        }
        boolean added = target == null;
        if (added) {
            target = new PeerDevice();
            target.id = id;
            target.kind = "wifi";
            target.host = host;
            target.name = host;
            wifiPeers.add(target);
        }
        target.port = port;
        target.lastSeen = System.currentTimeMillis();
        boolean changed = applyProfileJson(target, peerJson);
        if (!target.deviceModel.isEmpty() && target.name.equals(host)) target.name = target.deviceModel;
        if (added || changed) runOnUiThread(this::renderPeers);
        maybePromptResumeForPeer(target);
        return target;
    }

    // ---- Wi-Fi Direct (WifiP2pManager) ----

    private void initWifiP2p() {
        try {
            p2pManager = (WifiP2pManager) getSystemService(Context.WIFI_P2P_SERVICE);
            if (p2pManager == null) return;
            p2pChannel = p2pManager.initialize(this, getMainLooper(), null);
            p2pReceiver = new BroadcastReceiver() {
                @SuppressLint("MissingPermission")
                @Override public void onReceive(Context c, Intent intent) {
                    String action = intent.getAction();
                    if (WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION.equals(action)) {
                        if (hasWifiScanPermission() && p2pManager != null && p2pChannel != null) {
                            p2pManager.requestPeers(p2pChannel, (WifiP2pDeviceList list) -> {
                                p2pPeers.clear();
                                if (list != null) {
                                    for (WifiP2pDevice d : list.getDeviceList()) {
                                        PeerDevice pd = new PeerDevice();
                                        pd.id = "p2p:" + d.deviceAddress;
                                        pd.name = (d.deviceName == null || d.deviceName.isEmpty()) ? d.deviceAddress : d.deviceName;
                                        pd.kind = "p2p";
                                        pd.p2pDevice = d;
                                        pd.lastSeen = System.currentTimeMillis();
                                        p2pPeers.add(pd);
                                    }
                                }
                                renderPeers();
                            });
                        }
                    } else if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(action)) {
                        NetworkInfo ni = intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO);
                        if (ni != null && ni.isConnected() && p2pManager != null && p2pChannel != null) {
                            p2pManager.requestConnectionInfo(p2pChannel, (WifiP2pInfo info) -> {
                                if (info != null && info.groupFormed && info.groupOwnerAddress != null) {
                                    String goIp = info.groupOwnerAddress.getHostAddress();
                                    p2pGroupInfo = info.isGroupOwner ? "Anfitrión P2P listo" : ("Conectado a " + goIp);
                                    renderPeers();
                                    if (!info.isGroupOwner && goIp != null) {
                                        probeTcpProfile(goIp, TCP_PORT);
                                        if (!queue.isEmpty()) sendQueueOverTcp(goIp, TCP_PORT, "Wi-Fi Direct (" + goIp + ")");
                                    }
                                }
                            });
                        } else {
                            p2pGroupInfo = "";
                            renderPeers();
                        }
                    }
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
            f.addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION);
            f.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(p2pReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(p2pReceiver, f);
            p2pReg = true;
        } catch (Exception ignored) { }
    }

    private boolean hasWifiScanPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    private void triggerWifiDirectScan() {
        if (p2pManager == null || p2pChannel == null) {
            toast("Wi-Fi Direct no disponible en este dispositivo");
            return;
        }
        if (!hasWifiScanPermission()) {
            String perm = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.NEARBY_WIFI_DEVICES : Manifest.permission.ACCESS_FINE_LOCATION;
            requestPermissions(new String[]{perm}, REQ_PERM_WIFI);
            return;
        }
        p2pManager.discoverPeers(p2pChannel, new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() { toast("Buscando dispositivos por Wi-Fi Direct…"); }
            @Override public void onFailure(int reason) { toast("Activa el Wi-Fi para usar Wi-Fi Direct"); }
        });
    }

    @SuppressLint("MissingPermission")
    private void connectWifiDirect(PeerDevice p) {
        if (p2pManager == null || p2pChannel == null || p.p2pDevice == null) return;
        if (!hasWifiScanPermission()) {
            triggerWifiDirectScan();
            return;
        }
        WifiP2pConfig cfg = new WifiP2pConfig();
        cfg.deviceAddress = p.p2pDevice.deviceAddress;
        p2pManager.connect(p2pChannel, cfg, new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() { toast("Conectando por Wi-Fi Direct con " + p.name + "…"); }
            @Override public void onFailure(int reason) { toast("No se pudo enlazar Wi-Fi Direct (" + reason + ")"); }
        });
    }

    // ---- Bluetooth Classic SPP + System Share ----

    private boolean hasBtPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    private void startBtAcceptIfAllowed() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled() || !hasBtPermissions()) return;
        if (btServer != null) return;
        serverPool.execute(() -> {
            try {
                btServer = adapter.listenUsingRfcommWithServiceRecord("NEXUS_SHARE", BT_SPP_UUID);
                while (alive) {
                    BluetoothSocket sock = btServer.accept();
                    serverPool.execute(() -> handleIncomingBt(sock));
                }
            } catch (Exception ignored) { }
        });
    }

    @SuppressLint("MissingPermission")
    private void triggerBluetoothScan() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            toast("Bluetooth no disponible");
            return;
        }
        if (!hasBtPermissions()) {
            if (Build.VERSION.SDK_INT >= 31) {
                requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE
                }, REQ_PERM_BT);
            } else {
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_PERM_BT);
            }
            return;
        }
        startBtAcceptIfAllowed();
        btPeers.clear();
        for (BluetoothDevice d : adapter.getBondedDevices()) {
            addBtDevice(d);
        }
        if (!btReg) {
            btReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent intent) {
                    String act = intent.getAction();
                    if (BluetoothDevice.ACTION_FOUND.equals(act)) {
                        BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                        if (d != null) addBtDevice(d);
                    } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(act)) {
                        probeAllBtProfiles();
                    }
                }
            };
            IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_FOUND);
            f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(btReceiver, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(btReceiver, f);
            btReg = true;
        }
        try {
            if (!adapter.isEnabled()) startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            if (adapter.isDiscovering()) adapter.cancelDiscovery();
            adapter.startDiscovery();
            toast("Buscando dispositivos Bluetooth y perfiles NEXUS cercanos…");
        } catch (Exception e) {
            toast("Emparejados cargados (" + btPeers.size() + ")");
            probeAllBtProfiles();
        }
        renderPeers();
    }

    @SuppressLint("MissingPermission")
    private void addBtDevice(BluetoothDevice d) {
        if (d == null) return;
        for (PeerDevice p : btPeers) {
            if (d.getAddress().equals(p.id.replace("bt:", ""))) return;
        }
        PeerDevice pd = new PeerDevice();
        pd.id = "bt:" + d.getAddress();
        String nm = d.getName();
        pd.name = (nm == null || nm.isEmpty()) ? d.getAddress() : nm;
        pd.kind = "bt";
        pd.host = d.getAddress();
        pd.btDevice = d;
        pd.lastSeen = System.currentTimeMillis();
        btPeers.add(pd);
        runOnUiThread(this::renderPeers);
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        if (ad == null || !ad.isDiscovering()) probeBtProfile(pd);
    }

    @SuppressLint("MissingPermission")
    private void probeAllBtProfiles() {
        for (PeerDevice pd : btPeers) {
            if (pd.profileLevel == 0) probeBtProfile(pd);
        }
    }

    @SuppressLint("MissingPermission")
    private void probeBtProfile(PeerDevice peer) {
        if (peer == null || peer.btDevice == null || !hasBtPermissions()) return;
        final String addr = peer.btDevice.getAddress();
        if (addr == null || !probingBt.add(addr)) return;
        btProbePool.execute(() -> {
            BluetoothSocket sock = null;
            try {
                BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
                if (ad == null || !ad.isEnabled() || ad.isDiscovering()) return;
                sock = peer.btDevice.createRfcommSocketToServiceRecord(BT_SPP_UUID);
                sock.connect();
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                dos.writeUTF(MAGIC_WHO);
                dos.writeUTF(localProfileJson());
                dos.flush();
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                String reply = dis.readUTF();
                if (applyProfileJson(peer, reply)) {
                    runOnUiThread(this::renderPeers);
                }
            } catch (Exception ignored) {
            } finally {
                probingBt.remove(addr);
                try { if (sock != null) sock.close(); } catch (Exception ignored) { }
            }
        });
    }

    @SuppressLint("MissingPermission")
    private PeerDevice upsertBtPeerFromSocket(BluetoothSocket sock, String peerJson) {
        if (sock == null || sock.getRemoteDevice() == null) return null;
        BluetoothDevice d = sock.getRemoteDevice();
        String addr = d.getAddress();
        PeerDevice target = null;
        for (PeerDevice p : btPeers) {
            if (addr != null && addr.equals(p.host)) { target = p; break; }
        }
        boolean added = target == null;
        if (added) {
            target = new PeerDevice();
            target.id = "bt:" + addr;
            String nm = null;
            try { nm = d.getName(); } catch (Exception ignored) { }
            target.name = (nm == null || nm.isEmpty()) ? addr : nm;
            target.kind = "bt";
            target.host = addr;
            target.btDevice = d;
            btPeers.add(target);
        }
        target.lastSeen = System.currentTimeMillis();
        boolean changed = applyProfileJson(target, peerJson);
        if (added || changed) runOnUiThread(this::renderPeers);
        maybePromptResumeForPeer(target);
        return target;
    }

    @SuppressLint("MissingPermission")
    private void handleIncomingBt(BluetoothSocket sock) {
        try {
            DataInputStream dis = new DataInputStream(new BufferedInputStream(sock.getInputStream(), BUF_BT));
            String magic = dis.readUTF();
            if (MAGIC_WHO.equals(magic)) {
                String peerJson = dis.readUTF();
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                dos.writeUTF(localProfileJson());
                dos.flush();
                upsertBtPeerFromSocket(sock, peerJson);
                return;
            }
            if (MAGIC_CHAT.equals(magic)) {
                String peerJson = dis.readUTF();
                String msgText = dis.readUTF();
                long ts = dis.readLong();
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                dos.writeUTF("OK");
                dos.flush();
                PeerDevice rp = upsertBtPeerFromSocket(sock, peerJson);
                String fromLabel = (rp != null && !rp.profileName.isEmpty()) ? rp.profileName : (rp != null ? rp.name : "Bluetooth");
                onIncomingPeerChat(rp, fromLabel, rp != null ? rp.host : "", msgText, ts);
                return;
            }
            if (MAGIC_PARTY.equals(magic)) {
                String peerJson = dis.readUTF();
                String partyJson = dis.readUTF();
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                dos.writeUTF("OK");
                dos.flush();
                PeerDevice rp = upsertBtPeerFromSocket(sock, peerJson);
                String fromLabel = (rp != null && !rp.profileName.isEmpty()) ? rp.profileName : (rp != null ? rp.name : "Bluetooth");
                onIncomingLocalWatchPartyInvite(rp, fromLabel, partyJson);
                return;
            }
            if (MAGIC_BT_RES.equals(magic)) {
                handleIncomingResumableStream(sock.getInputStream(), sock.getOutputStream(), dis, "");
                return;
            }
            boolean isV2OrV3 = MAGIC_V2.equals(magic) || MAGIC_V3.equals(magic);
            if (!MAGIC.equals(magic) && !isV2OrV3) return;
            String fromDevice = dis.readUTF();
            String peerJson = isV2OrV3 ? dis.readUTF() : "";
            PeerDevice remote = upsertBtPeerFromSocket(sock, peerJson);
            String fromLabel = (remote != null && !remote.profileName.isEmpty())
                ? (remote.profileName + (remote.profileLevel > 0 ? " (Nv." + remote.profileLevel + ")" : ""))
                : fromDevice;
            int count = dis.readInt();
            for (int i = 0; i < count && alive; i++) {
                String name = dis.readUTF();
                long total = dis.readLong();
                receiveStreamFile(name, total, dis, fromLabel, i + 1, count);
            }
            final String doneFrom = fromLabel;
            setTransferUi("✓ Bluetooth: Recibidos " + count + " archivo(s) de " + doneFrom, -1, "");
            runOnUiThread(() -> {
                toast("Recibidos " + count + " archivo(s) por Bluetooth de " + doneFrom);
                renderPendingResumeBox();
                renderReceived();
            });
        } catch (Exception ignored) {
            runOnUiThread(this::renderPendingResumeBox);
        } finally {
            try { sock.close(); } catch (Exception ignored) { }
        }
    }

    @SuppressLint("MissingPermission")
    private void sendQueueOverBluetooth(PeerDevice peer) {
        if (queue.isEmpty()) {
            toast(App.t(R.string.nearby_queue_empty));
            return;
        }
        probeBtProfile(peer);
        final List<QueueItem> snap = new ArrayList<>(queue);
        String peerName = !peer.profileName.isEmpty() ? peer.profileName : peer.name;
        final List<PendingTx> tracked = recordPendingTxBatch(snap, peerChatKey(peer), peerName, "bt", peer.host, 0);
        transferPool.execute(() -> {
            if (peer.protoVer >= 4) {
                try {
                    executeBtResumableTransfer(peer, snap, tracked);
                    clearPendingTxBatch(tracked);
                    runOnUiThread(this::renderPendingResumeBox);
                    return;
                } catch (Exception resErr) {
                    String m = resErr.getMessage() == null ? "" : resErr.getMessage();
                    if (!m.contains("declined")) {
                        savePendingTx();
                        setTransferUi("⏸ Bluetooth pausado — se reanudará al reconectar", -1, "");
                        runOnUiThread(() -> {
                            renderPendingResumeBox();
                            toast("Envío Bluetooth guardado en punto medio para reanudar luego");
                        });
                        return;
                    }
                }
            }
            String wireMagic = peer.protoVer >= 3 ? MAGIC_V3 : (peer.protoVer == 1 ? MAGIC : MAGIC_V2);
            try {
                executeBtTransfer(peer, snap, wireMagic);
                clearPendingTxBatch(tracked);
                runOnUiThread(this::renderPendingResumeBox);
            } catch (Exception firstErr) {
                if (!MAGIC.equals(wireMagic)) {
                    try {
                        executeBtTransfer(peer, snap, MAGIC);
                        clearPendingTxBatch(tracked);
                        runOnUiThread(this::renderPendingResumeBox);
                        return;
                    } catch (Exception ignored) { }
                }
                savePendingTx();
                setTransferUi("", -1, "");
                runOnUiThread(() -> {
                    renderPendingResumeBox();
                    fallbackSystemBluetoothShare(snap);
                });
            }
        });
    }

    @SuppressLint("MissingPermission")
    private void executeBtTransfer(PeerDevice peer, List<QueueItem> snap, String wireMagic) throws IOException {
        BluetoothSocket sock = null;
        try {
            String label = !peer.profileName.isEmpty() ? peer.profileName : peer.name;
            setTransferUi("Conectando Bluetooth a " + label + "…", 0, "");
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            if (ad != null && ad.isDiscovering()) ad.cancelDiscovery();
            sock = peer.btDevice.createRfcommSocketToServiceRecord(BT_SPP_UUID);
            sock.connect();
            DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream(), BUF_BT));
            dos.writeUTF(wireMagic);
            dos.writeUTF(instanceTag);
            if (!MAGIC.equals(wireMagic)) dos.writeUTF(localProfileJson());
            dos.writeInt(snap.size());
            byte[] buf = new byte[BUF_BT];
            for (int i = 0; i < snap.size(); i++) {
                QueueItem q = snap.get(i);
                long sz = resolveSize(q);
                dos.writeUTF(q.name);
                dos.writeLong(sz);
                try (InputStream in = openQueueInput(q)) {
                    if (in == null) throw new IOException("No se pudo abrir " + q.name);
                    long sent = 0L, t0 = System.currentTimeMillis(), lastUi = t0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        dos.write(buf, 0, n);
                        sent += n;
                        txBytesWindow.addAndGet(n);
                        long now = System.currentTimeMillis();
                        if (now - lastUi > 350) {
                            lastUi = now;
                            String spd = Formatter.formatFileSize(this, sent * 1000L / Math.max(1L, now - t0)) + "/s";
                            int pct = sz > 0 ? (int) Math.min(100, sent * 100L / sz) : 50;
                            setTransferUi("Bluetooth (" + (i + 1) + "/" + snap.size() + "): " + q.name, pct, spd);
                        }
                    }
                }
            }
            dos.flush();
            LevelsRewards.recordStat("shared", 1);
            Profiles.awardXp(25, false);
            setTransferUi("✓ Enviados " + snap.size() + " archivo(s) por Bluetooth a " + label, -1, "+25 XP");
        } finally {
            try { if (sock != null) sock.close(); } catch (Exception ignored) { }
        }
    }

    private void fallbackSystemBluetoothShare(List<QueueItem> snap) {
        try {
            ArrayList<Uri> uris = new ArrayList<>();
            for (QueueItem q : snap) {
                if (q.contentUri != null) uris.add(q.contentUri);
                else if (q.localFile != null && q.localFile.getName().endsWith(".apk")) uris.add(ApkProvider.apkUri());
            }
            if (uris.isEmpty()) {
                toast("El otro teléfono debe tener NEXUS Cercanos abierto para recibir este archivo por Bluetooth");
                return;
            }
            Intent i = uris.size() == 1
                ? new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.get(0))
                : new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            i.setType("*/*");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Enviar por Bluetooth / Cercanos"));
        } catch (Exception ignored) {
            toast("No se pudo iniciar transferencia Bluetooth");
        }
    }

    private void onPeerClicked(PeerDevice p) {
        if ("p2p".equals(p.kind)) {
            connectWifiDirect(p);
            return;
        }
        if (queue.isEmpty()) {
            showPeerProfileDialog(p);
            return;
        }
        if ("bt".equals(p.kind)) {
            sendQueueOverBluetooth(p);
        } else {
            String lbl = !p.profileName.isEmpty() ? p.profileName : p.name;
            sendQueueOverTcp(p.host, p.port, lbl);
        }
    }

    private void showPeerProfileDialog(PeerDevice p) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundedCard(0xFF0B1120, p.profileColor != 0 ? ((p.profileColor & 0x00FFFFFF) | 0x66000000) : BORDER, dp(18)));

        String dispName = !p.profileName.isEmpty() ? p.profileName : p.name;
        int avCol = p.profileColor != 0 ? p.profileColor : ("bt".equals(p.kind) ? 0xFF2563EB : 0xFF0EA5E9);
        FrameLayout av = Profiles.circularAvatar(this, null, resolvePeerBundledRes(p, dispName),
            avCol, 74, 3, Math.max(1, p.profileLevel), p.profileFrame);
        LinearLayout.LayoutParams avlp = new LinearLayout.LayoutParams(dp(74), dp(74));
        avlp.bottomMargin = dp(10);
        box.addView(av, avlp);

        box.addView(text(dispName, sp(18, 16.5f), TEXT, true));
        if (p.profileLevel > 0) {
            LinearLayout lvWrap = LevelsRewards.createLevelTagView(this, p.profileLevel, false);
            LinearLayout.LayoutParams lvp = new LinearLayout.LayoutParams(-2, -2);
            lvp.topMargin = dp(6);
            box.addView(lvWrap, lvp);
        }
        String details = (!p.profileTitle.isEmpty() ? "🏷 " + p.profileTitle + "\n" : "")
            + (!p.profileRank.isEmpty() ? "🎖 Rango: " + p.profileRank + "\n" : "")
            + (!p.deviceModel.isEmpty() ? "📱 Equipo: " + p.deviceModel + " (v" + p.protoVer + ")\n" : "")
            + ("bt".equals(p.kind) ? "🔵 Bluetooth: " : "📡 Wi-Fi: ") + p.host;
        TextView detTv = text(details, sp(12.5f, 11.5f), MUTED, false);
        detTv.setGravity(Gravity.CENTER);
        detTv.setPadding(0, dp(10), 0, dp(14));
        box.addView(detTv);

        final AlertDialog dlg = new AlertDialog.Builder(this).setView(box).create();
        LinearLayout btns = new LinearLayout(this);
        TextView refreshBtn = actionBtn("🔄 Perfil", CARD_HI, v -> {
            if ("bt".equals(p.kind)) probeBtProfile(p);
            else probeTcpProfile(p.host, p.port);
            toast("Consultando perfil NEXUS…");
            dlg.dismiss();
        });
        TextView addBtn = actionBtn(queue.isEmpty() ? "📂 Elegir archivos" : "⚡ Enviar (" + queue.size() + ")", ACCENT, v -> {
            dlg.dismiss();
            if (queue.isEmpty()) openDocumentPicker();
            else if ("bt".equals(p.kind)) sendQueueOverBluetooth(p);
            else sendQueueOverTcp(p.host, p.port, dispName);
        });
        btns.addView(refreshBtn, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(0, -2, 1);
        ablp.leftMargin = dp(8);
        btns.addView(addBtn, ablp);
        box.addView(btns, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout socialBtns = new LinearLayout(this);
        socialBtns.setPadding(0, dp(8), 0, 0);
        TextView chatBtn = actionBtn("💬 Chat Wi-Fi/BT", 0xFF0EA5E9, v -> {
            dlg.dismiss();
            showPeerChatDialog(p);
        });
        TextView wpBtn = actionBtn("🍿 Watch Party local", 0xFF7C3AED, v -> {
            dlg.dismiss();
            startLocalWatchPartyWithPeer(p);
        });
        socialBtns.addView(chatBtn, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams wplp = new LinearLayout.LayoutParams(0, -2, 1);
        wplp.leftMargin = dp(8);
        socialBtns.addView(wpBtn, wplp);
        box.addView(socialBtns, new LinearLayout.LayoutParams(-1, -2));

        dlg.show();
        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == REQ_PERM_WIFI && hasWifiScanPermission()) {
            triggerWifiDirectScan();
            if (showChecklist) build();
        } else if (code == REQ_PERM_BT && hasBtPermissions()) {
            triggerBluetoothScan();
            if (showChecklist) build();
        } else if (code == REQ_PERM_CAMERA) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
                showJoinGroupQrDialog();
            } else {
                promptJoinManualFallback("Permiso de cámara denegado: ingresa la IP o enlace manualmente.");
            }
        }
    }

    // ---- Zapya CREAR GRUPO (ZXing QR + Wi-Fi Direct SSID/Pass + Zapya Interop) & UNIRSE A GRUPO ----

    static String buildWifiQrPayload(String ssid, String pass) {
        String s = ssid == null ? "" : ssid.replace("\\", "\\\\").replace(";", "\\;").replace(":", "\\:").replace(",", "\\,");
        String p = pass == null ? "" : pass.replace("\\", "\\\\").replace(";", "\\;").replace(":", "\\:").replace(",", "\\,");
        return "WIFI:T:WPA;S:" + s + ";P:" + p + ";;";
    }

    static ParsedQr parseZapyaOrNexusQr(String raw) {
        ParsedQr out = new ParsedQr();
        if (raw == null) return out;
        String t = raw.trim();
        out.raw = t;
        if (t.isEmpty()) return out;

        if (t.startsWith("{")) {
            try {
                JSONObject o = new JSONObject(t);
                out.kind = "nexus";
                out.host = o.optString("host", "");
                out.tcpPort = o.optInt("tcp", TCP_PORT);
                out.httpPort = o.optInt("http", HTTP_PORT);
                out.name = o.optString("name", out.host);
                out.pin = o.optString("pin", "");
                out.profileB64 = o.optString("p", "");
                out.ssid = o.optString("ssid", "");
                out.password = o.optString("pass", "");
                return out;
            } catch (Exception ignored) { }
        }

        if (t.toUpperCase(Locale.ROOT).startsWith("WIFI:")) {
            out.kind = "wifi_qr";
            String body = t.substring(5);
            StringBuilder cur = new StringBuilder();
            List<String> segs = new ArrayList<>();
            boolean esc = false;
            for (int i = 0; i < body.length(); i++) {
                char c = body.charAt(i);
                if (esc) { cur.append(c); esc = false; }
                else if (c == '\\') { esc = true; }
                else if (c == ';') { segs.add(cur.toString()); cur.setLength(0); }
                else cur.append(c);
            }
            if (cur.length() > 0) segs.add(cur.toString());
            for (String seg : segs) {
                if (seg.startsWith("S:")) out.ssid = seg.substring(2);
                else if (seg.startsWith("P:")) out.password = seg.substring(2);
            }
            out.name = out.ssid.isEmpty() ? "Zapya / Wi-Fi Direct" : out.ssid;
            return out;
        }

        try {
            Uri u = Uri.parse(t);
            if (u.getScheme() != null && u.getScheme().toLowerCase(Locale.ROOT).contains("zapya")) {
                out.kind = "zapya_url";
                out.ssid = u.getQueryParameter("ssid") != null ? u.getQueryParameter("ssid") : "";
                out.password = u.getQueryParameter("pwd") != null ? u.getQueryParameter("pwd") : (u.getQueryParameter("p") != null ? u.getQueryParameter("p") : "");
                out.host = u.getHost() != null ? u.getHost() : "";
                out.name = !out.ssid.isEmpty() ? out.ssid : (!out.host.isEmpty() ? out.host : "Zapya");
                return out;
            }
            if (u.getHost() != null && !u.getHost().isEmpty()) {
                out.kind = "url";
                out.host = u.getHost();
                out.name = "QR " + out.host;
                return out;
            }
        } catch (Exception ignored) { }

        out.kind = "unknown";
        return out;
    }

    private void shareToExternalApps(List<QueueItem> snap) {
        ArrayList<Uri> uris = new ArrayList<>();
        for (QueueItem q : snap) {
            if (q.contentUri != null) uris.add(q.contentUri);
            else if (q.localFile != null && q.localFile.getName().endsWith(".apk")) uris.add(ApkProvider.apkUri());
        }
        if (uris.isEmpty()) {
            try { uris.add(ApkProvider.apkUri()); } catch (Exception ignored) { }
        }
        if (uris.isEmpty()) {
            toast("Añade archivos o usa el Portal Web / QR Wi-Fi");
            return;
        }
        String matchedPkg = null;
        PackageManager pm = getPackageManager();
        for (String pkg : EXTERNAL_SHARE_PKGS) {
            try { pm.getPackageInfo(pkg, 0); matchedPkg = pkg; break; } catch (Exception ignored) { }
        }
        try {
            Intent i = uris.size() == 1
                ? new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.get(0))
                : new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            i.setType("*/*");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (matchedPkg != null) {
                i.setPackage(matchedPkg);
                startActivity(i);
            } else {
                startActivity(Intent.createChooser(i, "Enviar archivos"));
            }
        } catch (Exception e) {
            toast("Usa «Crear grupo» o «Unirse a grupo» para transferencia directa");
        }
    }

    @SuppressLint("MissingPermission")
    private void showCreateGroupDialog() {
        String ip0 = getLocalIpAddress();
        if (ip0.isEmpty()) ip0 = "192.168.43.1";
        final String ip = ip0;
        final String defaultSsid = p2pSsid.isEmpty() ? ("DIRECT-NX-" + Build.MODEL.replaceAll("[^A-Za-z0-9]", "").replaceAll("^(.{0,8}).*$", "$1")) : p2pSsid;
        final String defaultPass = p2pPass.isEmpty() ? ("1234" + groupPin) : p2pPass;
        final String[] curSsid = {defaultSsid};
        final String[] curPass = {defaultPass};
        final boolean[] zapyaQrMode = {false};

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(roundedCard(0xFF0B1120, 0x552563EB, dp(18)));

        // Top live TX/RX telemetry strip (matching Zapya group layout)
        dialogSpeedTv = text("↑ " + formatBps(lastTxBps) + "   ·   ↓ " + formatBps(lastRxBps), sp(13.5f, 12.5f), 0xFFCBD5E1, true);
        dialogSpeedTv.setPadding(dp(10), dp(4), dp(10), dp(8));
        box.addView(dialogSpeedTv);

        box.addView(text("📡 " + App.t(R.string.nearby_create_group), sp(19, 17.5f), TEXT, true));

        // White Zapya-style SSID + Password + QR container
        LinearLayout zapyaCard = new LinearLayout(this);
        zapyaCard.setOrientation(LinearLayout.VERTICAL);
        zapyaCard.setGravity(Gravity.CENTER_HORIZONTAL);
        zapyaCard.setPadding(dp(12), dp(10), dp(12), dp(12));
        zapyaCard.setBackground(rounded(Color.WHITE, dp(14)));
        LinearLayout.LayoutParams zclp = new LinearLayout.LayoutParams(-2, -2);
        zclp.topMargin = dp(10);
        zclp.bottomMargin = dp(10);

        final TextView credsTv = text("📶 " + curSsid[0] + "\n🔒 " + curPass[0], sp(14, 13), 0xFF0F172A, true);
        credsTv.setGravity(Gravity.CENTER_VERTICAL);
        credsTv.setPadding(dp(8), dp(2), dp(8), dp(8));
        zapyaCard.addView(credsTv);

        final ImageView qrIv = new ImageView(this);
        zapyaCard.addView(qrIv, new LinearLayout.LayoutParams(dp(208), dp(208)));
        box.addView(zapyaCard, zclp);

        Runnable refreshQr = () -> {
            credsTv.setText("📶 " + curSsid[0] + "\n🔒 " + curPass[0]);
            String payload = zapyaQrMode[0]
                ? buildWifiQrPayload(curSsid[0], curPass[0])
                : ("{\"nexus\":" + PROTO_VER + ",\"host\":\"" + ip + "\",\"tcp\":" + TCP_PORT + ",\"http\":" + HTTP_PORT
                    + ",\"pin\":\"" + groupPin + "\",\"ssid\":\"" + curSsid[0].replace("\"", "")
                    + "\",\"pass\":\"" + curPass[0].replace("\"", "")
                    + "\",\"name\":\"" + instanceTag.replace("\"", "") + "\",\"p\":\"" + localProfileB64() + "\"}");
            Bitmap bmp = generateQrBitmap(payload, 520);
            if (bmp != null) qrIv.setImageBitmap(bmp);
        };
        refreshQr.run();

        if (p2pManager != null && p2pChannel != null && hasWifiScanPermission()) {
            try {
                p2pManager.createGroup(p2pChannel, new WifiP2pManager.ActionListener() {
                    @Override public void onSuccess() {
                        p2pGroupInfo = "Grupo P2P activo · PIN " + groupPin;
                        p2pManager.requestGroupInfo(p2pChannel, (WifiP2pGroup grp) -> {
                            if (grp != null && grp.getNetworkName() != null) {
                                p2pSsid = grp.getNetworkName();
                                p2pPass = grp.getPassphrase() != null ? grp.getPassphrase() : defaultPass;
                                curSsid[0] = p2pSsid;
                                curPass[0] = p2pPass;
                                runOnUiThread(refreshQr);
                            }
                        });
                        runOnUiThread(() -> renderPeers());
                    }
                    @Override public void onFailure(int reason) { }
                });
            } catch (Exception ignored) { }
        }

        // Toggle between NEXUS QR & Standard Wi-Fi QR
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setPadding(0, 0, 0, dp(8));
        final TextView[] modeBtns = new TextView[2];
        modeBtns[0] = actionBtn("📡 QR NEXUS", 0xFF2563EB, v -> {
            zapyaQrMode[0] = false;
            modeBtns[0].setBackground(rounded(0xFF2563EB, dp(10)));
            modeBtns[1].setBackground(rounded(CARD_HI, dp(10)));
            refreshQr.run();
        });
        modeBtns[1] = actionBtn("📶 QR Wi-Fi Estándar", CARD_HI, v -> {
            zapyaQrMode[0] = true;
            modeBtns[1].setBackground(rounded(0xFF0EA5E9, dp(10)));
            modeBtns[0].setBackground(rounded(CARD_HI, dp(10)));
            refreshQr.run();
        });
        modeRow.addView(modeBtns[0], new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams m2lp = new LinearLayout.LayoutParams(0, -2, 1); m2lp.leftMargin = dp(6);
        modeRow.addView(modeBtns[1], m2lp);
        box.addView(modeRow, new LinearLayout.LayoutParams(-1, -2));

        String webUrl = "http://" + ip + ":" + HTTP_PORT;
        TextView info = text("IP: " + ip + ":" + TCP_PORT + "  ·  Portal Web: " + webUrl, sp(12, 11), ACCENT_LIGHT, true);
        info.setGravity(Gravity.CENTER);
        info.setPadding(dp(10), dp(7), dp(10), dp(7));
        info.setBackground(roundedCard(CARD_HI, BORDER, dp(10)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, -2);
        ilp.bottomMargin = dp(8);
        box.addView(info, ilp);

        LinearLayout hsRow = new LinearLayout(this);
        hsRow.setGravity(Gravity.CENTER_VERTICAL);
        hsRow.setPadding(dp(12), dp(7), dp(12), dp(7));
        hsRow.setBackground(roundedCard(CARD, BORDER, dp(12)));
        LinearLayout.LayoutParams hslp = new LinearLayout.LayoutParams(-1, -2);
        hslp.bottomMargin = dp(8);
        hsRow.addView(text("🚀 " + App.t(R.string.nearby_high_speed), sp(13, 12), TEXT, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(highSpeedMode);
        sw.setOnCheckedChangeListener((b, checked) -> {
            highSpeedMode = checked;
            toast(checked ? "⚡ Modo Turbo 3× activado (4 flujos TCP)" : "Modo estándar activado");
        });
        hsRow.addView(sw);
        box.addView(hsRow, hslp);

        final AlertDialog dlg = new AlertDialog.Builder(this).setView(box).create();
        LinearLayout footRow = new LinearLayout(this);
        TextView zapBtn = actionBtn("📤 Compartir App", 0xFF0EA5E9, v -> shareToExternalApps(new ArrayList<>(queue)));
        TextView close = actionBtn(App.t(R.string.home_close), ACCENT, v -> dlg.dismiss());
        footRow.addView(zapBtn, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(0, -2, 1); clp2.leftMargin = dp(8);
        footRow.addView(close, clp2);
        box.addView(footRow, new LinearLayout.LayoutParams(-1, -2));

        dlg.setOnDismissListener(d -> dialogSpeedTv = null);
        dlg.show();
        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
    }

    private Bitmap generateQrBitmap(String text, int sizePx) {
        try {
            BitMatrix bm = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx);
            Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565);
            for (int x = 0; x < sizePx; x++) {
                for (int y = 0; y < sizePx; y++) {
                    bmp.setPixel(x, y, bm.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    private void openJoinGroupWithPermission() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_PERM_CAMERA);
            return;
        }
        showJoinGroupQrDialog();
    }

    @SuppressLint("MissingPermission")
    private void showJoinGroupQrDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(14));
        box.setBackground(roundedCard(0xFF0B1120, 0x5506B6D4, dp(18)));

        box.addView(text("📷 " + App.t(R.string.nearby_join_group), sp(19, 17.5f), TEXT, true));
        TextView sub = text("Apunta la cámara al código QR de «Crear grupo» para conectar al instante", sp(12.5f, 11.5f), MUTED, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(4), 0, dp(10));
        box.addView(sub);

        FrameLayout camBox = new FrameLayout(this);
        camBox.setBackgroundColor(Color.BLACK);
        TextureView tv = new TextureView(this);
        camBox.addView(tv, new FrameLayout.LayoutParams(-1, -1));

        // Cyan corner reticle view
        View reticle = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            { p.setColor(0xFF22D3EE); p.setStrokeWidth(dp(4)); p.setStyle(Paint.Style.STROKE); }
            @Override protected void onDraw(Canvas c) {
                super.onDraw(c);
                int w = getWidth(), h = getHeight(), boxSz = Math.min(w, h) * 65 / 100;
                int l = (w - boxSz) / 2, t = (h - boxSz) / 2, r = l + boxSz, b = t + boxSz, corner = dp(24);
                c.drawLine(l, t, l + corner, t, p); c.drawLine(l, t, l, t + corner, p);
                c.drawLine(r - corner, t, r, t, p); c.drawLine(r, t, r, t + corner, p);
                c.drawLine(l, b, l + corner, b, p); c.drawLine(l, b - corner, l, b, p);
                c.drawLine(r - corner, b, r, b, p); c.drawLine(r, b - corner, r, b, p);
            }
        };
        camBox.addView(reticle, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(260));
        clp.bottomMargin = dp(10);
        box.addView(camBox, clp);

        TextView camStatus = text("Iniciando cámara…", sp(12, 11), ACCENT_LIGHT, true);
        camStatus.setGravity(Gravity.CENTER);
        camStatus.setPadding(0, 0, 0, dp(10));
        box.addView(camStatus);

        final AlertDialog dlg = new AlertDialog.Builder(this).setView(box).create();

        final CameraDevice[] camRef = new CameraDevice[1];
        final CameraCaptureSession[] sessRef = new CameraCaptureSession[1];
        final ImageReader[] readerRef = new ImageReader[1];
        final HandlerThread bgThread = new HandlerThread("NexusQrCam");
        bgThread.start();
        final Handler bgHandler = new Handler(bgThread.getLooper());
        final boolean[] decoded = {false};
        final boolean[] torchOn = {false};
        final CaptureRequest.Builder[] reqRef = new CaptureRequest.Builder[1];

        Runnable releaseCam = () -> {
            try { if (sessRef[0] != null) sessRef[0].close(); } catch (Exception ignored) { }
            try { if (camRef[0] != null) camRef[0].close(); } catch (Exception ignored) { }
            try { if (readerRef[0] != null) readerRef[0].close(); } catch (Exception ignored) { }
            try { bgThread.quitSafely(); } catch (Exception ignored) { }
        };
        dlg.setOnDismissListener(d -> releaseCam.run());

        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
                try {
                    CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                    if (cm == null) { camStatus.setText("Cámara no disponible — usa entrada manual"); return; }
                    String camId = null;
                    for (String id : cm.getCameraIdList()) {
                        Integer facing = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                        if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) { camId = id; break; }
                        if (camId == null) camId = id;
                    }
                    if (camId == null) { camStatus.setText("No se encontró cámara — usa entrada manual"); return; }
                    st.setDefaultBufferSize(640, 480);
                    ImageReader reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2);
                    readerRef[0] = reader;
                    final MultiFormatReader qrReader = new MultiFormatReader();
                    reader.setOnImageAvailableListener(ir -> {
                        try (Image img = ir.acquireLatestImage()) {
                            if (img == null || decoded[0]) return;
                            Image.Plane yPlane = img.getPlanes()[0];
                            java.nio.ByteBuffer yb = yPlane.getBuffer();
                            byte[] yBytes = new byte[yb.remaining()];
                            yb.get(yBytes);
                            int iw = img.getWidth(), ih = img.getHeight();
                            PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(yBytes, iw, ih, 0, 0, iw, ih, false);
                            BinaryBitmap bmp = new BinaryBitmap(new HybridBinarizer(src));
                            Result res = qrReader.decodeWithState(bmp);
                            if (res != null && res.getText() != null && !res.getText().isEmpty()) {
                                decoded[0] = true;
                                String raw = res.getText();
                                runOnUiThread(() -> {
                                    dlg.dismiss();
                                    handleJoinedQrPayload(raw);
                                });
                            }
                        } catch (Throwable ignored) {
                        } finally {
                            try { qrReader.reset(); } catch (Throwable ignored) { }
                        }
                    }, bgHandler);

                    cm.openCamera(camId, new CameraDevice.StateCallback() {
                        @Override public void onOpened(CameraDevice camera) {
                            camRef[0] = camera;
                            try {
                                Surface previewSurface = new Surface(st);
                                Surface yuvSurface = reader.getSurface();
                                CaptureRequest.Builder b = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                b.addTarget(previewSurface);
                                b.addTarget(yuvSurface);
                                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                reqRef[0] = b;
                                camera.createCaptureSession(java.util.Arrays.asList(previewSurface, yuvSurface),
                                    new CameraCaptureSession.StateCallback() {
                                        @Override public void onConfigured(CameraCaptureSession session) {
                                            sessRef[0] = session;
                                            try {
                                                session.setRepeatingRequest(b.build(), null, bgHandler);
                                                runOnUiThread(() -> camStatus.setText("Escaneando QR automáticamente…"));
                                            } catch (Exception ignored) { }
                                        }
                                        @Override public void onConfigureFailed(CameraCaptureSession session) { }
                                    }, bgHandler);
                            } catch (Exception e) {
                                runOnUiThread(() -> camStatus.setText("Error iniciando vista previa"));
                            }
                        }
                        @Override public void onDisconnected(CameraDevice camera) { camera.close(); }
                        @Override public void onError(CameraDevice camera, int error) {
                            camera.close();
                            runOnUiThread(() -> camStatus.setText("Cámara ocupada — usa ingreso manual"));
                        }
                    }, bgHandler);
                } catch (Exception e) {
                    camStatus.setText("No se pudo abrir cámara — usa ingreso manual");
                }
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });

        LinearLayout btns = new LinearLayout(this);
        TextView torchBtn = actionBtn("🔦 Linterna", CARD_HI, v -> {
            if (reqRef[0] == null || sessRef[0] == null) return;
            try {
                torchOn[0] = !torchOn[0];
                reqRef[0].set(CaptureRequest.FLASH_MODE, torchOn[0] ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
                sessRef[0].setRepeatingRequest(reqRef[0].build(), null, bgHandler);
            } catch (Exception ignored) { }
        });
        TextView manualBtn = actionBtn("⌨ IP / PIN Manual", 0xFF0891B2, v -> {
            dlg.dismiss();
            promptJoinManualFallback(null);
        });
        btns.addView(torchBtn, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, -2, 1);
        mlp.leftMargin = dp(8);
        btns.addView(manualBtn, mlp);
        box.addView(btns, new LinearLayout.LayoutParams(-1, -2));

        TextView cancelBtn = text(App.t(R.string.home_close), sp(13, 12), MUTED, true);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setPadding(dp(12), dp(12), dp(12), dp(2));
        cancelBtn.setOnClickListener(v -> dlg.dismiss());
        box.addView(cancelBtn);

        dlg.show();
        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
    }

    private void handleJoinedQrPayload(String raw) {
        ParsedQr qr = parseZapyaOrNexusQr(raw);
        if (("nexus".equals(qr.kind) || "url".equals(qr.kind)) && !qr.host.isEmpty()) {
            upsertWifiPeer("qr:" + qr.host, qr.name, qr.host, qr.tcpPort, qr.profileB64);
            probeTcpProfile(qr.host, qr.tcpPort);
            renderPeers();
            toast("✓ Grupo conectado: " + qr.name + " (" + qr.host + ")");
            if (!queue.isEmpty()) sendQueueOverTcp(qr.host, qr.tcpPort, qr.name);
            return;
        }
        if (("wifi_qr".equals(qr.kind) || "zapya_url".equals(qr.kind)) && !qr.ssid.isEmpty()) {
            connectZapyaWifiQr(qr.ssid, qr.password);
            return;
        }
        promptJoinManualFallback("Código detectado: " + raw);
    }

    private void connectZapyaWifiQr(String ssid, String password) {
        ClipboardManager cmClip = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cmClip != null && password != null && !password.isEmpty()) {
            cmClip.setPrimaryClip(ClipData.newPlainText("Wi-Fi Pass", password));
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                WifiNetworkSpecifier.Builder spec = new WifiNetworkSpecifier.Builder().setSsid(ssid);
                if (password != null && !password.isEmpty()) spec.setWpa2Passphrase(password);
                NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .setNetworkSpecifier(spec.build())
                    .build();
                ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    if (zapyaNetCb != null) {
                        try { cm.unregisterNetworkCallback(zapyaNetCb); } catch (Exception ignored) { }
                    }
                    toast("Conectando al grupo Wi-Fi Direct: " + ssid + "…");
                    zapyaNetCb = new ConnectivityManager.NetworkCallback() {
                        @Override public void onAvailable(Network net) {
                            runOnUiThread(() -> {
                                p2pGroupInfo = "Conectado a Wi-Fi Direct (" + ssid + ")";
                                toast("✓ Conectado a " + ssid + " — buscando perfiles y archivos");
                                upsertWifiPeer("wifi:" + ssid, ssid, "192.168.49.1", TCP_PORT, null);
                                probeTcpProfile("192.168.49.1", TCP_PORT);
                                probeTcpProfile("192.168.43.1", TCP_PORT);
                                renderPeers();
                                if (!queue.isEmpty()) sendQueueOverTcp("192.168.49.1", TCP_PORT, ssid);
                            });
                        }
                        @Override public void onUnavailable() {
                            runOnUiThread(() -> showZapyaWifiFallbackDialog(ssid, password));
                        }
                    };
                    cm.requestNetwork(req, zapyaNetCb, 12000);
                    return;
                }
            } catch (Exception ignored) { }
        }
        showZapyaWifiFallbackDialog(ssid, password);
    }

    private void showZapyaWifiFallbackDialog(String ssid, String password) {
        new AlertDialog.Builder(this)
            .setTitle("📲 Conectar por Wi-Fi Direct")
            .setMessage("Red Wi-Fi detectada:\n📶 Red: " + ssid + "\n🔒 Contraseña: " + (password.isEmpty() ? "(Abierta)" : password + " (copiada)")
                + "\n\nConéctate a esa red Wi-Fi y luego toca el peer o usa http://192.168.49.1:" + HTTP_PORT + " / Enviar por IP.")
            .setPositiveButton("Abrir Ajustes Wi-Fi", (d, w) -> {
                openWifiQuickSettings();
                upsertWifiPeer("wifi:" + ssid, ssid, "192.168.49.1", TCP_PORT, null);
                renderPeers();
            })
            .setNeutralButton("📤 Compartir archivo", (d, w) -> shareToExternalApps(new ArrayList<>(queue)))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void promptJoinManualFallback(String note) {
        EditText hostIn = WebActivity.field(this, "IP del grupo (ej: 192.168.43.1)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText pinIn = WebActivity.field(this, "PIN (opcional)", InputType.TYPE_CLASS_NUMBER);
        if (note != null && !note.isEmpty()) toast(note);
        new AlertDialog.Builder(this)
            .setTitle(App.t(R.string.nearby_join_group))
            .setView(WebActivity.box(this, hostIn, pinIn))
            .setPositiveButton("Conectar", (d, w) -> {
                String h = hostIn.getText().toString().trim();
                if (h.isEmpty()) return;
                upsertWifiPeer("manual:" + h, "Grupo " + h, h, TCP_PORT, null);
                probeTcpProfile(h, TCP_PORT);
                renderPeers();
                toast("✓ Añadido grupo en " + h);
                if (!queue.isEmpty()) sendQueueOverTcp(h, TCP_PORT, h);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    // ---- Embedded HTTP Web Server (Port 45922) ----

    private void startHttpServer() {
        serverPool.execute(() -> {
            try {
                httpServer = new ServerSocket(HTTP_PORT);
                while (alive) {
                    Socket sock = httpServer.accept();
                    serverPool.execute(() -> handleHttpRequest(sock));
                }
            } catch (IOException ignored) { }
        });
    }

    private void handleHttpRequest(Socket sock) {
        try {
            sock.setTcpNoDelay(true);
            sock.setSendBufferSize(NearbyTurboProtocol.SOCK_BUF);
            sock.setSoTimeout(30000);
            BufferedInputStream bis = new BufferedInputStream(sock.getInputStream(), 64 * 1024);
            OutputStream out = new BufferedOutputStream(sock.getOutputStream(), BUF_TCP);

            // Read HTTP request line and headers byte-by-byte until \r\n\r\n
            ByteArrayOutputStream hdrBuf = new ByteArrayOutputStream();
            int prev3 = 0, prev2 = 0, prev1 = 0, cur;
            while ((cur = bis.read()) != -1) {
                hdrBuf.write(cur);
                if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && cur == '\n') break;
                if (hdrBuf.size() > 32768) return;
                prev3 = prev2; prev2 = prev1; prev1 = cur;
            }
            String hdrText = hdrBuf.toString("ISO-8859-1");
            String[] lines = hdrText.split("\r\n");
            if (lines.length == 0) return;
            String[] reqParts = lines[0].split(" ");
            if (reqParts.length < 2) return;
            String method = reqParts[0].toUpperCase(Locale.ROOT);
            String path = reqParts[1];
            int qIdx = path.indexOf('?');
            if (qIdx >= 0) path = path.substring(0, qIdx);

            Map<String, String> headers = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int col = lines[i].indexOf(':');
                if (col > 0) {
                    headers.put(lines[i].substring(0, col).trim().toLowerCase(Locale.ROOT),
                        lines[i].substring(col + 1).trim());
                }
            }

            if ("GET".equals(method) && "/".equals(path)) {
                byte[] html = buildWebPortalHtml().getBytes(StandardCharsets.UTF_8);
                writeHttpHeaders(out, "200 OK", "text/html; charset=utf-8", html.length, null);
                out.write(html);
                out.flush();
            } else if ("GET".equals(method) && "/apk".equals(path)) {
                String src = getApplicationInfo() != null ? getApplicationInfo().sourceDir : "";
                File apk = src.isEmpty() ? null : new File(src);
                if (apk == null || !apk.exists()) {
                    writeSimpleHttp(out, "404 Not Found", "APK not found");
                    return;
                }
                serveFileWithRange(out, headers.get("range"), "application/vnd.android.package-archive", "NEXUS_OS_V1.0.apk", apk.length(),
                    () -> new BufferedInputStream(new FileInputStream(apk), BUF_TCP));
                out.flush();
            } else if ("GET".equals(method) && path.startsWith("/file/")) {
                int idx = -1;
                try { idx = Integer.parseInt(path.substring(6)); } catch (Exception ignored) { }
                if (idx < 0 || idx >= queue.size()) {
                    writeSimpleHttp(out, "404 Not Found", "Archivo no encontrado");
                    return;
                }
                final QueueItem qi = queue.get(idx);
                long sz = resolveSize(qi);
                serveFileWithRange(out, headers.get("range"), qi.mime, qi.name, sz, () -> openQueueInput(qi));
                out.flush();
            } else if ("POST".equals(method) && "/upload".equals(path)) {
                String ct = headers.getOrDefault("content-type", "");
                long cl = -1;
                try { cl = Long.parseLong(headers.getOrDefault("content-length", "-1")); } catch (Exception ignored) { }
                int saved = handleMultipartUpload(bis, ct, cl);
                String resp = "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<style>body{background:#070B14;color:#F1F5F9;font-family:sans-serif;padding:24px;text-align:center}"
                    + "a{display:inline-block;margin-top:16px;padding:12px 22px;background:#2979FF;color:#fff;border-radius:10px;text-decoration:none;font-weight:bold}</style></head>"
                    + "<body><h2>✓ Enviado (" + saved + " archivo/s)</h2><p>Ya apareció en el otro teléfono.</p><a href='/'>Volver</a></body></html>";
                byte[] b = resp.getBytes(StandardCharsets.UTF_8);
                writeHttpHeaders(out, "200 OK", "text/html; charset=utf-8", b.length, null);
                out.write(b);
                out.flush();
            } else {
                writeSimpleHttp(out, "404 Not Found", "Not found");
            }
        } catch (Exception ignored) {
        } finally {
            try { sock.close(); } catch (Exception ignored) { }
        }
    }

    private interface InputSupplier {
        InputStream open() throws IOException;
    }

    private void serveFileWithRange(OutputStream out, String rangeHdr, String mime, String name, long totalLen, InputSupplier opener) throws IOException {
        long start = 0L;
        long end = totalLen > 0 ? totalLen - 1 : -1L;
        boolean partial = false;
        if (totalLen > 0 && rangeHdr != null && rangeHdr.startsWith("bytes=")) {
            String spec = rangeHdr.substring(6).trim();
            int comma = spec.indexOf(',');
            if (comma >= 0) spec = spec.substring(0, comma).trim();
            int dash = spec.indexOf('-');
            if (dash >= 0) {
                String sPart = spec.substring(0, dash).trim();
                String ePart = spec.substring(dash + 1).trim();
                if (!sPart.isEmpty()) start = Math.max(0L, Long.parseLong(sPart));
                if (!ePart.isEmpty()) end = Math.min(totalLen - 1, Long.parseLong(ePart));
                if (start <= end && start < totalLen) partial = true;
            }
        }
        long sendLen = partial ? (end - start + 1) : totalLen;
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(partial ? "206 Partial Content" : "200 OK").append("\r\n");
        h.append("Content-Type: ").append(mime).append("\r\n");
        h.append("Accept-Ranges: bytes\r\n");
        if (sendLen >= 0) h.append("Content-Length: ").append(sendLen).append("\r\n");
        if (partial) h.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(totalLen).append("\r\n");
        if (name != null && !name.isEmpty()) h.append("Content-Disposition: attachment; filename=\"").append(name.replace("\"", "_")).append("\"\r\n");
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.ISO_8859_1));

        try (InputStream in = opener.open()) {
            if (in == null) return;
            long toSkip = start;
            while (toSkip > 0) {
                long sk = in.skip(toSkip);
                if (sk <= 0) break;
                toSkip -= sk;
            }
            byte[] buf = new byte[BUF_TCP];
            long rem = sendLen >= 0 ? sendLen : Long.MAX_VALUE;
            while (rem > 0) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, rem));
                if (r <= 0) break;
                out.write(buf, 0, r);
                rem -= r;
                txBytesWindow.addAndGet(r);
            }
        }
    }

    private String buildWebPortalHtml() {
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>")
          .append("<title>NEXUS OS · Enviar y Recibir</title>")
          .append("<style>body{background:#070B14;color:#F1F5F9;font-family:-apple-system,sans-serif;margin:0;padding:18px;max-width:640px;margin:auto}")
          .append("h1{font-size:20px;color:#38BDF8;margin:0 0 6px}p{color:#94A3B8;font-size:13px;margin:0 0 16px}")
          .append(".card{background:#111A2E;border:1px solid #1E3A5F;border-radius:14px;padding:14px;margin-bottom:14px}")
          .append(".row{display:flex;align-items:center;justify-content:space-between;padding:10px 0;border-bottom:1px solid #1B2845}")
          .append(".row:last-child{border-bottom:none}.btn{background:#2979FF;color:#fff;padding:8px 14px;border-radius:10px;text-decoration:none;font-weight:600;font-size:13px;border:none}")
          .append(".green{background:#10B981}input[type=file]{width:100%;margin:10px 0;color:#CBD5E1}</style></head><body>")
          .append("<h1>⚡ NEXUS OS · Transferencia Rápida</h1>")
          .append("<p>Conectado a ").append(escHtml(instanceTag)).append("</p>");

        sb.append("<div class='card'><div class='row'><div><b>📱 App NEXUS OS V1.0 (APK)</b><br><small style='color:#94A3B8'>Instalar o compartir en este teléfono</small></div>")
          .append("<a class='btn green' href='/apk'>Descargar APK</a></div></div>");

        sb.append("<div class='card'><b>📂 Archivos listos para descargar (").append(queue.size()).append(")</b>");
        if (queue.isEmpty()) {
            sb.append("<p style='margin-top:8px'>No hay archivos en la cola aún. Añade videos o archivos en la app NEXUS.</p>");
        } else {
            for (int i = 0; i < queue.size(); i++) {
                QueueItem q = queue.get(i);
                String sz = q.size > 0 ? Formatter.formatFileSize(this, q.size) : "";
                sb.append("<div class='row'><div style='overflow:hidden;text-overflow:ellipsis;margin-right:10px'><b>")
                  .append(escHtml(q.name)).append("</b><br><small style='color:#94A3B8'>").append(sz).append("</small></div>")
                  .append("<a class='btn' href='/file/").append(i).append("'>Descargar</a></div>");
            }
        }
        sb.append("</div>");

        sb.append("<div class='card'><b>📤 Enviar archivos a este teléfono</b>")
          .append("<form method='POST' action='/upload' enctype='multipart/form-data'>")
          .append("<input type='file' name='files' multiple required>")
          .append("<button class='btn' style='width:100%;padding:12px' type='submit'>Enviar ahora por Wi-Fi</button>")
          .append("</form></div></body></html>");
        return sb.toString();
    }

    private int handleMultipartUpload(InputStream rawIn, String contentType, long contentLength) throws IOException {
        String boundary = null;
        for (String part : contentType.split(";")) {
            part = part.trim();
            if (part.toLowerCase(Locale.ROOT).startsWith("boundary=")) {
                boundary = part.substring(9).replace("\"", "").trim();
            }
        }
        if (boundary == null || boundary.isEmpty()) return 0;

        byte[] dashBoundary = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        byte[] crlfBoundary = ("\r\n--" + boundary).getBytes(StandardCharsets.ISO_8859_1);

        InputStream bounded = contentLength > 0 ? new LimitedInputStream(rawIn, contentLength) : rawIn;
        byte[] buf = new byte[64 * 1024];
        int filled = readUpTo(bounded, buf, buf.length);
        int pos = indexOfBytes(buf, filled, dashBoundary, 0);
        if (pos < 0) return 0;
        pos += dashBoundary.length;

        int saved = 0;
        while (alive) {
            // Refill window if near end
            if (filled - pos < 4096) {
                System.arraycopy(buf, pos, buf, 0, filled - pos);
                filled = (filled - pos) + readUpTo(bounded, buf, filled - pos, buf.length - (filled - pos));
                pos = 0;
            }
            if (pos + 2 <= filled && buf[pos] == '-' && buf[pos + 1] == '-') break; // end boundary
            if (pos + 2 <= filled && buf[pos] == '\r' && buf[pos + 1] == '\n') pos += 2;

            // Find end of part headers \r\n\r\n
            int hdrEnd = -1;
            for (int i = pos; i + 3 < filled; i++) {
                if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n') {
                    hdrEnd = i;
                    break;
                }
            }
            if (hdrEnd < 0) break;
            String partHdr = new String(buf, pos, hdrEnd - pos, StandardCharsets.UTF_8);
            pos = hdrEnd + 4;

            String fileName = "archivo_" + System.currentTimeMillis();
            int fnIdx = partHdr.indexOf("filename=\"");
            if (fnIdx >= 0) {
                int endQ = partHdr.indexOf('"', fnIdx + 10);
                if (endQ > fnIdx + 10) {
                    fileName = new File(partHdr.substring(fnIdx + 10, endQ)).getName();
                }
            }
            boolean hasFile = fnIdx >= 0 && !fileName.isEmpty();

            // Stream part body until \r\n--boundary
            File tmp = hasFile ? File.createTempFile("nxup_", ".tmp", getCacheDir()) : null;
            try (FileOutputStream fos = tmp != null ? new FileOutputStream(tmp) : null) {
                long totalWritten = 0;
                while (true) {
                    int bIdx = indexOfBytes(buf, filled, crlfBoundary, pos);
                    if (bIdx >= 0) {
                        int chunkLen = bIdx - pos;
                        if (fos != null && chunkLen > 0) {
                            fos.write(buf, pos, chunkLen);
                            totalWritten += chunkLen;
                        }
                        pos = bIdx + 2 + dashBoundary.length; // skip \r\n + --boundary
                        break;
                    }
                    int safeKeep = crlfBoundary.length + 4;
                    if (filled - pos > safeKeep) {
                        int flushLen = filled - pos - safeKeep;
                        if (fos != null && flushLen > 0) {
                            fos.write(buf, pos, flushLen);
                            totalWritten += flushLen;
                        }
                        System.arraycopy(buf, pos + flushLen, buf, 0, filled - (pos + flushLen));
                        filled = filled - (pos + flushLen);
                        pos = 0;
                    } else if (pos > 0) {
                        System.arraycopy(buf, pos, buf, 0, filled - pos);
                        filled -= pos;
                        pos = 0;
                    }
                    int more = bounded.read(buf, filled, buf.length - filled);
                    if (more <= 0) break;
                    filled += more;
                }
                if (fos != null) fos.flush();
                if (hasFile && tmp != null && totalWritten > 0) {
                    try (InputStream fis = new BufferedInputStream(new FileInputStream(tmp), BUF_TCP)) {
                        saveReceivedStream(fileName, totalWritten, fis, "Navegador Web");
                        saved++;
                    }
                }
            } finally {
                if (tmp != null) tmp.delete();
            }
        }
        if (saved > 0) {
            final int totalSaved = saved;
            runOnUiThread(() -> {
                toast("Recibidos " + totalSaved + " archivo(s) desde Web");
                renderReceived();
            });
        }
        return saved;
    }

    // ---- Shared Stream Storage & Receiving ----

    private void receiveStreamFile(String rawName, long totalBytes, InputStream in, String from, int idx, int count) throws IOException {
        final String name = new File(rawName == null || rawName.isEmpty() ? ("archivo_" + System.currentTimeMillis()) : rawName).getName();
        InputStream limited = totalBytes >= 0 ? new LimitedInputStream(in, totalBytes) : in;
        if (totalBytes <= 0L) {
            saveReceivedStream(name, totalBytes, limited, from);
            return;
        }
        String key = NearbyTurboProtocol.transferKey(name, totalBytes);
        File partFile = NearbyTurboProtocol.partialPartFile(this, key);
        byte[] buf = new byte[BUF_TCP];
        long got = 0L, t0 = System.currentTimeMillis(), lastUi = t0;
        boolean completed = false;
        try (FileOutputStream fos = new FileOutputStream(partFile, false)) {
            int n;
            while (got < totalBytes && (n = limited.read(buf, 0, (int) Math.min(buf.length, totalBytes - got))) > 0) {
                fos.write(buf, 0, n);
                got += n;
                rxBytesWindow.addAndGet(n);
                long now = System.currentTimeMillis();
                if (now - lastUi > 300) {
                    lastUi = now;
                    String spd = Formatter.formatFileSize(this, got * 1000L / Math.max(1L, now - t0)) + "/s";
                    int pct = (int) Math.min(100, got * 100L / totalBytes);
                    setTransferUi("Recibiendo de " + from + " (" + idx + "/" + count + "): " + name, pct, spd);
                }
            }
            fos.flush();
            if (got >= totalBytes) {
                completed = true;
            }
        } finally {
            if (!completed && got > 0L) {
                NearbyTurboProtocol.savePartialMeta(this, key, name, totalBytes,
                    NearbyTurboProtocol.CHUNK_SIZE,
                    Math.max(1, (int) ((totalBytes + NearbyTurboProtocol.CHUNK_SIZE - 1L) / NearbyTurboProtocol.CHUNK_SIZE)),
                    "", got, from);
            }
        }
        if (!completed) {
            throw new IOException("Conexión interrumpida en " + Formatter.formatFileSize(this, got) + " / " + Formatter.formatFileSize(this, totalBytes));
        }
        commitReceivedTempFile(name, partFile, totalBytes);
        NearbyTurboProtocol.deletePartial(this, key);
    }

    // ---- SAF Storage Onboarding, Resumable BT/Next-Day Engine, Wi-Fi/BT Chat & Local Watch Party ----

    private void openAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
                return;
            } catch (Exception ignored) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    return;
                } catch (Exception ignored2) { }
            }
        }
        promptGrantStorageFolders(false);
    }

    private void promptGrantStorageFolders(boolean onboarding) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(BG);
        card.setPadding(dp(18), dp(16), dp(18), dp(14));
        card.addView(text("🔓 Permitir Acceso a Archivos", sp(17, 15.5f), TEXT, true));
        TextView info = text(onboarding
            ? "Concede «Acceso a todos los archivos» para ver y enviar todas tus Fotos, Videos, Descargas, Música y APKs al instante, o elige carpetas manuales:"
            : "Activa el acceso completo o vincula carpetas del teléfono:",
            sp(12.5f, 11.5f), MUTED, false);
        info.setPadding(0, dp(6), 0, dp(12));
        card.addView(info);

        final AlertDialog dlg = new AlertDialog.Builder(this)
            .setView(card)
            .setNegativeButton(onboarding ? "Ahora no" : App.t(R.string.home_close), null)
            .create();

        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            TextView allFiles = actionBtn("🔓 Acceso a todos los archivos (Recomendado)", 0xFF2563EB, v -> {
                AppAudioEngine.playUnlock(v);
                dlg.dismiss();
                openAllFilesAccess();
            });
            LinearLayout.LayoutParams afp = new LinearLayout.LayoutParams(-1, -2);
            afp.bottomMargin = dp(10);
            card.addView(allFiles, afp);
        }

        String[][] folders = {
            {"⬇ Descargas (Download)", "download"},
            {"📸 Fotos y Cámara (DCIM)", "gallery"},
            {"🎬 Videos y Películas (Movies)", "video"},
            {"🎵 Música y Audios (Music)", "audio"}
        };
        for (String[] f : folders) {
            TextView b = actionBtn(f[0], CARD_HI, v -> {
                AppAudioEngine.playTap(v);
                dlg.dismiss();
                openLinkFolderTree(f[1]);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            card.addView(b, lp);
        }
        TextView pickMedia = actionBtn("🖼 Elegir Fotos/Videos rápido", 0xFF0EA5E9, v -> {
            AppAudioEngine.playTap(v);
            dlg.dismiss();
            openCategoryPicker("gallery");
        });
        card.addView(pickMedia, new LinearLayout.LayoutParams(-1, -2));
        dlg.show();
    }

    private void renderPendingResumeBox() {
        if (pendingResumeBox == null) return;
        pendingResumeBox.removeAllViews();
        List<NearbyTurboProtocol.PartialTransfer> rxPartials = NearbyTurboProtocol.listPendingPartials(this);
        if (pendingTx.isEmpty() && rxPartials.isEmpty()) return;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(10), dp(12), dp(10));
        box.setBackground(roundedCard(0xFF1F162A, 0xFFF59E0B, dp(14)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.bottomMargin = dp(8);

        box.addView(text("⏳ Transferencias interrumpidas guardadas (Continuar)", sp(13, 12), 0xFFFBBF24, true));

        for (PendingTx pt : pendingTx) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(4));
            LinearLayout inf = new LinearLayout(this);
            inf.setOrientation(LinearLayout.VERTICAL);
            inf.addView(text("↑ " + pt.name + " (" + pt.percent() + "%)", sp(12.5f, 11.5f), TEXT, true));
            inf.addView(text("Para: " + pt.peerName + " · " + Formatter.formatFileSize(this, pt.sentBytes) + " / " + Formatter.formatFileSize(this, pt.totalSize),
                sp(10.5f, 10f), MUTED, false));
            row.addView(inf, new LinearLayout.LayoutParams(0, -2, 1));

            TextView contBtn = text("▶ Continuar", 11.5f, 0xFF042F2E, true);
            contBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
            contBtn.setBackground(rounded(GREEN, dp(10)));
            contBtn.setOnClickListener(v -> { AppAudioEngine.playUnlock(v); resumePendingTxInteractive(pt); });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.rightMargin = dp(6);
            row.addView(contBtn, clp);

            TextView delBtn = text("✕", 12f, Color.WHITE, true);
            delBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
            delBtn.setBackground(rounded(CARD_HI, dp(10)));
            delBtn.setOnClickListener(v -> {
                pendingTx.remove(pt);
                savePendingTx();
                renderPendingResumeBox();
            });
            row.addView(delBtn);
            box.addView(row);
        }

        for (NearbyTurboProtocol.PartialTransfer rx : rxPartials) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(4));
            LinearLayout inf = new LinearLayout(this);
            inf.setOrientation(LinearLayout.VERTICAL);
            inf.addView(text("↓ " + rx.name + " (" + rx.percent() + "% recibido)", sp(12.5f, 11.5f), TEXT, true));
            inf.addView(text((rx.fromLabel.isEmpty() ? "" : "De: " + rx.fromLabel + " · ")
                + Formatter.formatFileSize(this, rx.receivedBytes) + " / " + Formatter.formatFileSize(this, rx.totalSize)
                + " · Se reanudará al recibir de nuevo",
                sp(10.5f, 10f), MUTED, false));
            row.addView(inf, new LinearLayout.LayoutParams(0, -2, 1));

            TextView delBtn = text("✕", 12f, Color.WHITE, true);
            delBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
            delBtn.setBackground(rounded(CARD_HI, dp(10)));
            delBtn.setOnClickListener(v -> {
                NearbyTurboProtocol.deletePartial(this, rx.transferKey);
                renderPendingResumeBox();
            });
            row.addView(delBtn);
            box.addView(row);
        }

        pendingResumeBox.addView(box, blp);
    }

    private List<PendingTx> recordPendingTxBatch(List<QueueItem> snap, String peerKey, String peerName, String kind, String host, int port) {
        List<PendingTx> created = new ArrayList<>();
        for (QueueItem q : snap) {
            long sz = resolveSize(q);
            if (sz <= 0L) continue;
            String ref = q.localFile != null ? q.localFile.getAbsolutePath() : (q.contentUri != null ? q.contentUri.toString() : "");
            if (ref.isEmpty()) continue;
            String key = NearbyTurboProtocol.transferKey(q.name, sz);
            PendingTx pt = null;
            for (PendingTx existing : pendingTx) {
                if (key.equals(existing.key) && peerKey.equals(existing.peerKey)) {
                    pt = existing;
                    break;
                }
            }
            if (pt == null) {
                pt = new PendingTx();
                pt.id = UUID.randomUUID().toString();
                pt.key = key;
                pendingTx.add(0, pt);
            }
            pt.name = q.name;
            pt.uriOrPath = ref;
            pt.mime = q.mime;
            pt.totalSize = sz;
            pt.peerKey = peerKey;
            pt.peerName = peerName;
            pt.kind = kind;
            pt.host = host;
            pt.port = port > 0 ? port : TCP_PORT;
            pt.updatedAt = System.currentTimeMillis();
            created.add(pt);
        }
        savePendingTx();
        runOnUiThread(this::renderPendingResumeBox);
        return created;
    }

    private void clearPendingTxBatch(List<PendingTx> batch) {
        if (batch == null || batch.isEmpty()) return;
        pendingTx.removeAll(batch);
        savePendingTx();
    }

    private void loadPendingTx() {
        pendingTx.clear();
        if (App.prefs == null) return;
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_PENDING_TX, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                PendingTx pt = new PendingTx();
                pt.id = o.optString("id");
                pt.key = o.optString("key");
                pt.name = o.optString("name");
                pt.uriOrPath = o.optString("uri");
                pt.mime = o.optString("mime", "application/octet-stream");
                pt.totalSize = o.optLong("size", 0L);
                pt.sentBytes = o.optLong("sent", 0L);
                pt.peerKey = o.optString("pk");
                pt.peerName = o.optString("pn");
                pt.kind = o.optString("kind", "wifi");
                pt.host = o.optString("host");
                pt.port = o.optInt("port", TCP_PORT);
                pt.updatedAt = o.optLong("ts", 0L);
                if (!pt.name.isEmpty() && pt.totalSize > 0L && !pt.uriOrPath.isEmpty()) {
                    pendingTx.add(pt);
                }
            }
        } catch (Exception ignored) { }
    }

    private void savePendingTx() {
        if (App.prefs == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < Math.min(25, pendingTx.size()); i++) {
                PendingTx pt = pendingTx.get(i);
                arr.put(new JSONObject()
                    .put("id", pt.id)
                    .put("key", pt.key)
                    .put("name", pt.name)
                    .put("uri", pt.uriOrPath)
                    .put("mime", pt.mime)
                    .put("size", pt.totalSize)
                    .put("sent", pt.sentBytes)
                    .put("pk", pt.peerKey)
                    .put("pn", pt.peerName)
                    .put("kind", pt.kind)
                    .put("host", pt.host)
                    .put("port", pt.port)
                    .put("ts", pt.updatedAt));
            }
            App.prefs.edit().putString(PREF_PENDING_TX, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void maybePromptResumeForPeer(PeerDevice peer) {
        if (peer == null || pendingTx.isEmpty()) return;
        String pKey = peerChatKey(peer);
        String disp = !peer.profileName.isEmpty() ? peer.profileName : peer.name;
        PendingTx matched = null;
        for (PendingTx pt : pendingTx) {
            if (pt.peerKey.equals(pKey) || (!peer.host.isEmpty() && peer.host.equals(pt.host))
                    || (!disp.isEmpty() && disp.equalsIgnoreCase(pt.peerName))) {
                matched = pt;
                break;
            }
        }
        if (matched == null) return;
        if (!promptedResumePeers.add(pKey + ":" + matched.key)) return;
        final PendingTx hit = matched;
        runOnUiThread(() -> {
            if (isFinishing() || !alive) return;
            new AlertDialog.Builder(this)
                .setTitle("⏳ Envío interrumpido encontrado")
                .setMessage("¿Deseas continuar el envío de «" + hit.name + "» hacia " + disp + " desde donde se quedó (" + hit.percent() + "% · " + Formatter.formatFileSize(this, hit.sentBytes) + " / " + Formatter.formatFileSize(this, hit.totalSize) + ")?")
                .setPositiveButton("▶ Continuar envío", (d, w) -> dispatchPendingTxToPeer(hit, peer))
                .setNegativeButton("Más tarde", null)
                .setNeutralButton("Descartar", (d, w) -> {
                    pendingTx.remove(hit);
                    savePendingTx();
                    renderPendingResumeBox();
                })
                .show();
        });
    }

    private void resumePendingTxInteractive(PendingTx pt) {
        PeerDevice direct = null;
        for (PeerDevice p : wifiPeers) {
            if (p.host.equals(pt.host) || peerChatKey(p).equals(pt.peerKey) || (!p.profileName.isEmpty() && p.profileName.equalsIgnoreCase(pt.peerName))) {
                direct = p;
                break;
            }
        }
        if (direct == null) {
            for (PeerDevice p : btPeers) {
                if (p.host.equals(pt.host) || peerChatKey(p).equals(pt.peerKey) || (!p.profileName.isEmpty() && p.profileName.equalsIgnoreCase(pt.peerName))) {
                    direct = p;
                    break;
                }
            }
        }
        if (direct != null) {
            dispatchPendingTxToPeer(pt, direct);
            return;
        }
        List<PeerDevice> avail = new ArrayList<>();
        avail.addAll(wifiPeers);
        avail.addAll(btPeers);
        if (avail.isEmpty()) {
            if ("wifi".equals(pt.kind) && !pt.host.isEmpty()) {
                PeerDevice ghost = new PeerDevice();
                ghost.kind = "wifi";
                ghost.host = pt.host;
                ghost.port = pt.port > 0 ? pt.port : TCP_PORT;
                ghost.name = pt.peerName;
                dispatchPendingTxToPeer(pt, ghost);
                return;
            }
            toast("Conecta al dispositivo receptor (" + pt.peerName + ") por Wi-Fi o Bluetooth y toca ▶ Continuar");
            return;
        }
        String[] labels = new String[avail.size()];
        for (int i = 0; i < avail.size(); i++) {
            PeerDevice p = avail.get(i);
            labels[i] = ("bt".equals(p.kind) ? "🔵 " : "📡 ") + (!p.profileName.isEmpty() ? p.profileName : p.name);
        }
        new AlertDialog.Builder(this)
            .setTitle("Continuar «" + pt.name + "» (" + pt.percent() + "%) con:")
            .setItems(labels, (d, w) -> dispatchPendingTxToPeer(pt, avail.get(w)))
            .show();
    }

    private void dispatchPendingTxToPeer(PendingTx pt, PeerDevice target) {
        QueueItem qi = new QueueItem();
        qi.name = pt.name;
        qi.mime = pt.mime;
        qi.size = pt.totalSize;
        if (pt.uriOrPath.startsWith("content://")) {
            qi.contentUri = Uri.parse(pt.uriOrPath);
        } else {
            File f = new File(pt.uriOrPath);
            if (!f.exists()) {
                toast("El archivo original ya no existe: " + pt.name);
                pendingTx.remove(pt);
                savePendingTx();
                renderPendingResumeBox();
                return;
            }
            qi.localFile = f;
        }
        if (!isItemInQueue(qi)) queue.add(0, qi);
        refreshStickyFooter();
        if ("bt".equals(target.kind)) {
            sendQueueOverBluetooth(target);
        } else {
            String lbl = !target.profileName.isEmpty() ? target.profileName : target.name;
            sendQueueOverTcp(target.host, target.port > 0 ? target.port : TCP_PORT, lbl);
        }
    }

    private boolean isItemInQueue(QueueItem cand) {
        for (QueueItem q : queue) {
            if (cand.name.equals(q.name) && cand.size == q.size) return true;
        }
        return false;
    }

    @SuppressLint("MissingPermission")
    private void executeBtResumableTransfer(PeerDevice peer, List<QueueItem> snap, List<PendingTx> tracked) throws IOException {
        BluetoothSocket sock = null;
        try {
            String label = !peer.profileName.isEmpty() ? peer.profileName : peer.name;
            setTransferUi("Conectando Bluetooth reanudable a " + label + "…", 0, "");
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            if (ad != null && ad.isDiscovering()) ad.cancelDiscovery();
            sock = peer.btDevice.createRfcommSocketToServiceRecord(BT_SPP_UUID);
            sock.connect();
            DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream(), BUF_BT));
            dos.writeUTF(MAGIC_BT_RES);
            dos.writeUTF(instanceTag);
            dos.writeUTF(localProfileJson());
            dos.writeInt(snap.size());
            for (QueueItem q : snap) {
                long sz = resolveSize(q);
                dos.writeUTF(NearbyTurboProtocol.transferKey(q.name, sz));
                dos.writeUTF(q.name);
                dos.writeLong(sz);
            }
            dos.flush();

            DataInputStream dis = new DataInputStream(sock.getInputStream());
            String resp = dis.readUTF();
            if (!"READY_BT_RES".equals(resp)) throw new IOException("Peer declined resumable BT");
            int cnt = dis.readInt();
            long[] resumeOffsets = new long[snap.size()];
            for (int i = 0; i < cnt; i++) {
                long off = dis.readLong();
                if (i < resumeOffsets.length) resumeOffsets[i] = Math.max(0L, off);
            }

            byte[] buf = new byte[BUF_BT];
            for (int i = 0; i < snap.size(); i++) {
                QueueItem q = snap.get(i);
                long sz = resolveSize(q);
                long startOff = Math.min(Math.max(0L, sz), resumeOffsets[i]);
                if (i < tracked.size()) {
                    tracked.get(i).sentBytes = Math.max(tracked.get(i).sentBytes, startOff);
                    savePendingTx();
                }
                if (startOff >= sz) continue;
                try (InputStream in = openQueueInput(q)) {
                    if (in == null) throw new IOException("No se pudo abrir " + q.name);
                    long skipped = 0L;
                    while (skipped < startOff) {
                        long sk = in.skip(startOff - skipped);
                        if (sk <= 0) {
                            int d = in.read(buf, 0, (int) Math.min(buf.length, startOff - skipped));
                            if (d <= 0) break;
                            skipped += d;
                        } else {
                            skipped += sk;
                        }
                    }
                    long sent = startOff, t0 = System.currentTimeMillis(), lastUi = t0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        dos.write(buf, 0, n);
                        sent += n;
                        txBytesWindow.addAndGet(n);
                        long now = System.currentTimeMillis();
                        if (now - lastUi > 350) {
                            lastUi = now;
                            if (i < tracked.size()) {
                                tracked.get(i).sentBytes = sent;
                                tracked.get(i).updatedAt = now;
                                savePendingTx();
                            }
                            String spd = Formatter.formatFileSize(this, Math.max(0L, sent - startOff) * 1000L / Math.max(1L, now - t0)) + "/s";
                            int pct = sz > 0 ? (int) Math.min(100, sent * 100L / sz) : 50;
                            setTransferUi((startOff > 0 ? "▶ Reanudando BT " : "Bluetooth ") + "(" + (i + 1) + "/" + snap.size() + "): " + q.name, pct, spd);
                        }
                    }
                    if (i < tracked.size()) {
                        tracked.get(i).sentBytes = sent;
                        savePendingTx();
                    }
                }
            }
            dos.flush();
            try { dis.readUTF(); } catch (Exception ignored) { }
            LevelsRewards.recordStat("shared", 1);
            Profiles.awardXp(25, false);
            setTransferUi("✓ Enviados " + snap.size() + " archivo(s) por Bluetooth a " + label, -1, "+25 XP");
        } finally {
            try { if (sock != null) sock.close(); } catch (Exception ignored) { }
        }
    }

    private void handleIncomingResumableStream(InputStream rawIn, OutputStream rawOut, DataInputStream dis, String remoteIp) throws IOException {
        String fromDevice = dis.readUTF();
        String peerJson = dis.readUTF();
        String fromLabel = parsePeerLabel(fromDevice, peerJson, remoteIp);
        int count = dis.readInt();
        if (count <= 0 || count > 2000) throw new IOException("Invalid stream count");
        String[] keys = new String[count];
        String[] names = new String[count];
        long[] totals = new long[count];
        long[] offsets = new long[count];
        File[] partFiles = new File[count];
        for (int i = 0; i < count; i++) {
            String key = dis.readUTF();
            String nm = new File(dis.readUTF()).getName();
            if (nm.isEmpty()) nm = "archivo_" + i;
            long total = dis.readLong();
            if (key == null || key.isEmpty()) key = NearbyTurboProtocol.transferKey(nm, total);
            keys[i] = key;
            names[i] = nm;
            totals[i] = total;
            File pf = NearbyTurboProtocol.partialPartFile(this, key);
            partFiles[i] = pf;
            NearbyTurboProtocol.PartialTransfer meta = NearbyTurboProtocol.loadPartial(this, key);
            long off = (meta != null && meta.totalSize == total && pf.exists() && pf.length() > 0L && pf.length() <= total)
                ? pf.length() : 0L;
            if (off == 0L && pf.exists()) pf.delete();
            offsets[i] = off;
        }
        DataOutputStream dos = new DataOutputStream(rawOut);
        dos.writeUTF("READY_BT_RES");
        dos.writeInt(count);
        for (int i = 0; i < count; i++) dos.writeLong(offsets[i]);
        dos.flush();

        byte[] buf = new byte[BUF_BT];
        for (int i = 0; i < count && alive; i++) {
            long total = totals[i];
            long got = offsets[i];
            File pf = partFiles[i];
            if (got < total) {
                boolean append = got > 0L;
                long t0 = System.currentTimeMillis(), lastUi = t0;
                try (FileOutputStream fos = new FileOutputStream(pf, append)) {
                    while (got < total) {
                        int want = (int) Math.min(buf.length, total - got);
                        int r = dis.read(buf, 0, want);
                        if (r <= 0) throw new IOException("EOF en " + Formatter.formatFileSize(this, got));
                        fos.write(buf, 0, r);
                        got += r;
                        rxBytesWindow.addAndGet(r);
                        long now = System.currentTimeMillis();
                        if (now - lastUi > 300) {
                            lastUi = now;
                            String spd = Formatter.formatFileSize(this, Math.max(0L, got - offsets[i]) * 1000L / Math.max(1L, now - t0)) + "/s";
                            int pct = total > 0 ? (int) Math.min(100, got * 100L / total) : 50;
                            setTransferUi("Recibiendo de " + fromLabel + " (" + (i + 1) + "/" + count + "): " + names[i], pct, spd);
                        }
                    }
                    fos.flush();
                } finally {
                    if (got < total && got > 0L) {
                        NearbyTurboProtocol.savePartialMeta(this, keys[i], names[i], total,
                            NearbyTurboProtocol.CHUNK_SIZE, 1, "", got, fromLabel);
                    }
                }
            }
            commitReceivedTempFile(names[i], pf, total);
            NearbyTurboProtocol.deletePartial(this, keys[i]);
        }
        try {
            dos.writeUTF("OK");
            dos.flush();
        } catch (Exception ignored) { }
        setTransferUi("✓ Recibidos " + count + " archivo(s) de " + fromLabel, -1, "");
        runOnUiThread(() -> {
            toast("Recibidos " + count + " archivo(s) de " + fromLabel);
            renderPendingResumeBox();
            renderReceived();
            refreshStickyFooter();
        });
    }

    // ---- Wi-Fi & Bluetooth Chat ----

    private String peerChatKey(PeerDevice p) {
        if (p == null) return "unknown";
        if (p.host != null && !p.host.isEmpty()) return p.kind + ":" + p.host;
        return p.id != null && !p.id.isEmpty() ? p.id : p.name;
    }

    private void loadChatHistory() {
        chatByPeer.clear();
        if (App.prefs == null) return;
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_NEARBY_CHAT, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                ChatMsg m = new ChatMsg();
                m.peerKey = o.optString("pk");
                m.senderName = o.optString("sn");
                m.text = o.optString("txt");
                m.ts = o.optLong("ts", 0L);
                m.incoming = o.optBoolean("in", true);
                if (!m.peerKey.isEmpty() && !m.text.isEmpty()) {
                    chatByPeer.computeIfAbsent(m.peerKey, k -> Collections.synchronizedList(new ArrayList<>())).add(m);
                }
            }
        } catch (Exception ignored) { }
    }

    private void saveChatHistory() {
        if (App.prefs == null) return;
        try {
            JSONArray arr = new JSONArray();
            synchronized (chatByPeer) {
                for (List<ChatMsg> list : chatByPeer.values()) {
                    int start = Math.max(0, list.size() - 30);
                    for (int i = start; i < list.size(); i++) {
                        ChatMsg m = list.get(i);
                        arr.put(new JSONObject()
                            .put("pk", m.peerKey)
                            .put("sn", m.senderName)
                            .put("txt", m.text)
                            .put("ts", m.ts)
                            .put("in", m.incoming));
                    }
                }
            }
            App.prefs.edit().putString(PREF_NEARBY_CHAT, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void onIncomingPeerChat(PeerDevice rp, String fromLabel, String hostFallback, String text, long ts) {
        if (text == null || text.trim().isEmpty()) return;
        String key = rp != null ? peerChatKey(rp) : ("wifi:" + hostFallback);
        ChatMsg m = new ChatMsg();
        m.peerKey = key;
        m.senderName = fromLabel == null || fromLabel.isEmpty() ? "Amigo" : fromLabel;
        m.text = text.trim();
        m.ts = ts > 0L ? ts : System.currentTimeMillis();
        m.incoming = true;
        chatByPeer.computeIfAbsent(key, k -> Collections.synchronizedList(new ArrayList<>())).add(m);
        saveChatHistory();
        if (!key.equals(activeChatPeerKey)) {
            int cur = unreadChat.containsKey(key) ? unreadChat.get(key) : 0;
            unreadChat.put(key, cur + 1);
        }
        runOnUiThread(() -> {
            renderPeers();
            if (key.equals(activeChatPeerKey) && activeChatContainer != null) {
                populateChatMessages(key);
            } else {
                toast("💬 " + m.senderName + ": " + m.text);
            }
        });
    }

    private void showPeerChatDialog(PeerDevice p) {
        final String key = peerChatKey(p);
        unreadChat.remove(key);
        activeChatPeerKey = key;
        renderPeers();
        final String dispName = !p.profileName.isEmpty() ? p.profileName : p.name;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B1120);
        root.setPadding(dp(14), dp(14), dp(14), dp(12));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(0, 0, 0, dp(10));
        hdr.addView(text(("bt".equals(p.kind) ? "🔵 " : "📡 ") + "Chat · " + dispName, sp(16, 14.5f), TEXT, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        TextView wpQuick = actionBtn("🍿 Watch Party", 0xFF7C3AED, v -> startLocalWatchPartyWithPeer(p));
        hdr.addView(wpQuick);
        root.addView(hdr);

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        activeChatContainer = new LinearLayout(this);
        activeChatContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(activeChatContainer);
        root.addView(sv, new LinearLayout.LayoutParams(-1, dp(260)));

        populateChatMessages(key);

        LinearLayout sendRow = new LinearLayout(this);
        sendRow.setGravity(Gravity.CENTER_VERTICAL);
        sendRow.setPadding(0, dp(10), 0, 0);
        final EditText input = WebActivity.field(this, "Escribe un mensaje…", InputType.TYPE_CLASS_TEXT);
        sendRow.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        TextView sendBtn = actionBtn("Enviar", ACCENT, v -> {
            String txt = input.getText().toString().trim();
            if (txt.isEmpty()) return;
            input.setText("");
            sendChatOverPeer(p, txt);
        });
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-2, -2);
        sblp.leftMargin = dp(8);
        sendRow.addView(sendBtn, sblp);
        root.addView(sendRow);

        activeChatDialog = new AlertDialog.Builder(this)
            .setView(root)
            .setOnDismissListener(d -> {
                activeChatPeerKey = "";
                activeChatContainer = null;
                activeChatDialog = null;
            })
            .create();
        activeChatDialog.show();
    }

    private void populateChatMessages(String key) {
        if (activeChatContainer == null) return;
        activeChatContainer.removeAllViews();
        List<ChatMsg> msgs = chatByPeer.get(key);
        if (msgs == null || msgs.isEmpty()) {
            TextView emp = text("Empieza a chatear o inicia un Watch Party local con este dispositivo.", sp(12.5f, 11.5f), MUTED, false);
            emp.setPadding(dp(8), dp(24), dp(8), dp(24));
            emp.setGravity(Gravity.CENTER);
            activeChatContainer.addView(emp);
            return;
        }
        synchronized (msgs) {
            for (ChatMsg m : msgs) {
                LinearLayout wrap = new LinearLayout(this);
                wrap.setOrientation(LinearLayout.VERTICAL);
                wrap.setGravity(m.incoming ? Gravity.START : Gravity.END);
                wrap.setPadding(0, dp(3), 0, dp(3));

                TextView bubble = text((m.incoming ? m.senderName + ": " : "Tú: ") + m.text,
                    sp(13, 12), Color.WHITE, false);
                bubble.setPadding(dp(12), dp(8), dp(12), dp(8));
                bubble.setBackground(rounded(m.incoming ? CARD_HI : 0xFF2563EB, dp(12)));
                wrap.addView(bubble, new LinearLayout.LayoutParams(-2, -2));
                activeChatContainer.addView(wrap);
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void sendChatOverPeer(PeerDevice peer, String txt) {
        final String key = peerChatKey(peer);
        ChatMsg local = new ChatMsg();
        local.peerKey = key;
        local.senderName = Profiles.current().name;
        local.text = txt;
        local.ts = System.currentTimeMillis();
        local.incoming = false;
        chatByPeer.computeIfAbsent(key, k -> Collections.synchronizedList(new ArrayList<>())).add(local);
        saveChatHistory();
        populateChatMessages(key);

        App.io.execute(() -> {
            if ("bt".equals(peer.kind)) {
                BluetoothSocket sock = null;
                try {
                    BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
                    if (ad != null && ad.isDiscovering()) ad.cancelDiscovery();
                    sock = peer.btDevice.createRfcommSocketToServiceRecord(BT_SPP_UUID);
                    sock.connect();
                    DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                    dos.writeUTF(MAGIC_CHAT);
                    dos.writeUTF(localProfileJson());
                    dos.writeUTF(txt);
                    dos.writeLong(local.ts);
                    dos.flush();
                    try { new DataInputStream(sock.getInputStream()).readUTF(); } catch (Exception ignored) { }
                } catch (Exception e) {
                    runOnUiThread(() -> toast("No se pudo enviar mensaje Bluetooth: " + e.getMessage()));
                } finally {
                    try { if (sock != null) sock.close(); } catch (Exception ignored) { }
                }
            } else {
                Socket sock = null;
                try {
                    sock = new Socket();
                    sock.connect(new InetSocketAddress(peer.host, peer.port > 0 ? peer.port : TCP_PORT), 4500);
                    sock.setSoTimeout(4500);
                    DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                    dos.writeUTF(MAGIC_CHAT);
                    dos.writeUTF(localProfileJson());
                    dos.writeUTF(txt);
                    dos.writeLong(local.ts);
                    dos.flush();
                    try { new DataInputStream(sock.getInputStream()).readUTF(); } catch (Exception ignored) { }
                } catch (Exception e) {
                    runOnUiThread(() -> toast("No se pudo enviar mensaje Wi-Fi: " + e.getMessage()));
                } finally {
                    try { if (sock != null) sock.close(); } catch (Exception ignored) { }
                }
            }
        });
    }

    // ---- Local-File Watch Party Sync over Wi-Fi / Bluetooth ----

    static JSONObject buildLocalWatchPartyPayload(String code, String lanIp, int lanPort, String hostName, String fileName, long fileSize) {
        try {
            return new JSONObject()
                .put("code", code == null ? "" : code)
                .put("ip", lanIp == null ? "" : lanIp)
                .put("port", lanPort)
                .put("host", hostName == null ? "" : hostName)
                .put("file", fileName == null ? "" : fileName)
                .put("size", fileSize);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static String normalizeVideoMatchKey(String name) {
        if (name == null) return "";
        String base = new File(name).getName().toLowerCase(Locale.ROOT);
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        return base.replaceAll("\\(\\d+\\)$", "").replaceAll("[^a-z0-9]", "");
    }

    private NearbyMediaIndexer.Entry findMatchingLocalVideo(String remoteName, long remoteSize) {
        List<NearbyMediaIndexer.Entry> videos = NearbyMediaIndexer.loadMediaTab(this, "video", received);
        if (videos.isEmpty()) return null;
        String targetNorm = normalizeVideoMatchKey(remoteName);
        String targetRaw = new File(remoteName == null ? "" : remoteName).getName().toLowerCase(Locale.ROOT);
        for (NearbyMediaIndexer.Entry e : videos) {
            String eRaw = new File(e.title == null ? "" : e.title).getName().toLowerCase(Locale.ROOT);
            if (!targetRaw.isEmpty() && targetRaw.equals(eRaw)) return e;
        }
        for (NearbyMediaIndexer.Entry e : videos) {
            if (!targetNorm.isEmpty() && targetNorm.equals(normalizeVideoMatchKey(e.title))) return e;
        }
        if (remoteSize > 0L) {
            for (NearbyMediaIndexer.Entry e : videos) {
                if (e.size == remoteSize) return e;
            }
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    private void startLocalWatchPartyWithPeer(PeerDevice peer) {
        App.io.execute(() -> {
            List<NearbyMediaIndexer.Entry> videos = NearbyMediaIndexer.loadMediaTab(this, "video", received);
            runOnUiThread(() -> {
                if (videos.isEmpty()) {
                    toast("Primero vincula tu carpeta de Videos o descarga/recibe una película local");
                    return;
                }
                String[] labels = new String[videos.size()];
                for (int i = 0; i < videos.size(); i++) {
                    NearbyMediaIndexer.Entry e = videos.get(i);
                    labels[i] = e.title + (e.size > 0 ? " (" + Formatter.formatFileSize(this, e.size) + ")" : "");
                }
                new AlertDialog.Builder(this)
                    .setTitle("🍿 Elige video local para Watch Party")
                    .setItems(labels, (d, w) -> {
                        NearbyMediaIndexer.Entry chosen = videos.get(w);
                        String localRef = chosen.contentUri != null ? chosen.contentUri.toString()
                            : (chosen.localFile != null ? Uri.fromFile(chosen.localFile).toString() : "");
                        if (localRef.isEmpty()) return;
                        String code = WatchPartyManager.createRoom(chosen.title, localRef, 0L, true);
                        String lanIp = WatchPartyManager.lanHostIp;
                        if (lanIp.isEmpty()) lanIp = getLocalIpAddress();
                        JSONObject invite = buildLocalWatchPartyPayload(
                            code, lanIp, WatchPartyManager.lanPort, Profiles.current().name, chosen.title, chosen.size);
                        sendWatchPartyInviteOverPeer(peer, invite.toString());
                        startActivity(PlayerActivity.open(this, localRef, false, new HashMap<>(), new ArrayList<>(), chosen.title)
                            .putExtra("localFile", true));
                    })
                    .setNegativeButton(R.string.home_close, null)
                    .show();
            });
        });
    }

    @SuppressLint("MissingPermission")
    private void sendWatchPartyInviteOverPeer(PeerDevice peer, String partyJson) {
        App.io.execute(() -> {
            if ("bt".equals(peer.kind)) {
                BluetoothSocket sock = null;
                try {
                    BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
                    if (ad != null && ad.isDiscovering()) ad.cancelDiscovery();
                    sock = peer.btDevice.createRfcommSocketToServiceRecord(BT_SPP_UUID);
                    sock.connect();
                    DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                    dos.writeUTF(MAGIC_PARTY);
                    dos.writeUTF(localProfileJson());
                    dos.writeUTF(partyJson);
                    dos.flush();
                } catch (Exception e) {
                    runOnUiThread(() -> toast("No se pudo invitar por Bluetooth: " + e.getMessage()));
                } finally {
                    try { if (sock != null) sock.close(); } catch (Exception ignored) { }
                }
            } else {
                Socket sock = null;
                try {
                    sock = new Socket();
                    sock.connect(new InetSocketAddress(peer.host, peer.port > 0 ? peer.port : TCP_PORT), 4500);
                    sock.setSoTimeout(4500);
                    DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                    dos.writeUTF(MAGIC_PARTY);
                    dos.writeUTF(localProfileJson());
                    dos.writeUTF(partyJson);
                    dos.flush();
                } catch (Exception e) {
                    runOnUiThread(() -> toast("No se pudo invitar por Wi-Fi: " + e.getMessage()));
                } finally {
                    try { if (sock != null) sock.close(); } catch (Exception ignored) { }
                }
            }
        });
    }

    private void onIncomingLocalWatchPartyInvite(PeerDevice remotePeer, String fromLabel, String partyJson) {
        try {
            JSONObject o = new JSONObject(partyJson);
            String code = o.optString("code");
            String lanIp = o.optString("ip");
            if (lanIp.isEmpty() && remotePeer != null && "wifi".equals(remotePeer.kind)) lanIp = remotePeer.host;
            int lanPort = o.optInt("port", WatchPartyManager.LAN_PORT);
            String hostName = o.optString("host", fromLabel);
            String fileName = o.optString("file", "Video");
            long fileSize = o.optLong("size", 0L);

            NearbyMediaIndexer.Entry localMatch = findMatchingLocalVideo(fileName, fileSize);
            String joinTarget = !lanIp.isEmpty() ? (lanIp + ":" + lanPort) : code;

            runOnUiThread(() -> {
                if (isFinishing() || !alive) return;
                if (localMatch != null) {
                    String localUri = localMatch.contentUri != null ? localMatch.contentUri.toString()
                        : (localMatch.localFile != null ? Uri.fromFile(localMatch.localFile).toString() : "");
                    new AlertDialog.Builder(this)
                        .setTitle("🍿 Watch Party local de " + hostName)
                        .setMessage(hostName + " te invita a ver sincronizados:\n\n🎬 " + fileName + "\n✓ Encontrado en tu teléfono (" + localMatch.title + ")")
                        .setPositiveButton("▶ Unirse y Reproducir", (d, w) -> {
                            WatchPartyManager.joinRoom(joinTarget);
                            startActivity(PlayerActivity.open(this, localUri, false, new HashMap<>(), new ArrayList<>(), localMatch.title)
                                .putExtra("localFile", true));
                        })
                        .setNegativeButton("Cancelar", null)
                        .show();
                } else {
                    new AlertDialog.Builder(this)
                        .setTitle("🍿 Watch Party local de " + hostName)
                        .setMessage(hostName + " quiere iniciar una sala sincronizada con:\n🎬 " + fileName + "\n\nAmbos deben tener este video en el teléfono. No se encontró automáticamente; puedes elegir tu copia local o pedirle que te la envíe.")
                        .setPositiveButton("📂 Elegir mi copia local", (d, w) -> chooseLocalVideoForParty(joinTarget, fileName))
                        .setNegativeButton("Cerrar", null)
                        .show();
                }
            });
        } catch (Exception ignored) { }
    }

    private void chooseLocalVideoForParty(String joinTarget, String titleHint) {
        App.io.execute(() -> {
            List<NearbyMediaIndexer.Entry> videos = NearbyMediaIndexer.loadMediaTab(this, "video", received);
            runOnUiThread(() -> {
                if (videos.isEmpty()) {
                    toast("No se encontraron videos locales");
                    return;
                }
                String[] labels = new String[videos.size()];
                for (int i = 0; i < videos.size(); i++) labels[i] = videos.get(i).title;
                new AlertDialog.Builder(this)
                    .setTitle("Elige copia local para «" + titleHint + "»")
                    .setItems(labels, (d, w) -> {
                        NearbyMediaIndexer.Entry chosen = videos.get(w);
                        String localUri = chosen.contentUri != null ? chosen.contentUri.toString()
                            : (chosen.localFile != null ? Uri.fromFile(chosen.localFile).toString() : "");
                        if (localUri.isEmpty()) return;
                        WatchPartyManager.joinRoom(joinTarget);
                        startActivity(PlayerActivity.open(this, localUri, false, new HashMap<>(), new ArrayList<>(), chosen.title)
                            .putExtra("localFile", true));
                    })
                    .show();
            });
        });
    }

    private NearbyTurboProtocol.ReceivedSpec commitReceivedTempFile(String rawName, File tempFile, long sizeHint) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(tempFile), BUF_TCP)) {
            ReceivedItem ri = saveReceivedStreamInternal(rawName, sizeHint, in);
            NearbyTurboProtocol.ReceivedSpec spec = new NearbyTurboProtocol.ReceivedSpec();
            spec.name = ri.name;
            spec.uriOrPath = ri.uriOrPath;
            spec.mime = ri.mime;
            spec.size = ri.size;
            return spec;
        }
    }

    private void saveReceivedStream(String name, long sizeHint, InputStream in, String from) throws IOException {
        saveReceivedStreamInternal(name, sizeHint, in);
    }

    private ReceivedItem saveReceivedStreamInternal(String name, long sizeHint, InputStream in) throws IOException {
        String mime = guessMime(name);
        String outRef = "";
        long finalSize = 0L;

        if (Build.VERSION.SDK_INT >= 29) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/NEXUS/Recibidos");
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out != null) finalSize = streamCopy(in, out);
                    }
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(uri, done, null, null);
                    outRef = uri.toString();
                }
            } catch (Exception ignored) { }
        }

        if (outRef.isEmpty()) {
            File dir = new File(getFilesDir(), "recibidos");
            if (!dir.exists()) dir.mkdirs();
            File outFile = new File(dir, name);
            if (outFile.exists()) {
                outFile = new File(dir, System.currentTimeMillis() + "_" + name);
            }
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(outFile), BUF_TCP)) {
                finalSize = streamCopy(in, out);
            }
            outRef = ApkProvider.receivedFileUri(outFile.getName()).toString();
        }

        ReceivedItem ri = new ReceivedItem();
        ri.name = name;
        ri.uriOrPath = outRef;
        ri.mime = mime;
        ri.size = finalSize > 0 ? finalSize : Math.max(0L, sizeHint);
        ri.ts = System.currentTimeMillis();
        received.add(0, ri);
        saveReceivedHistory();
        return ri;
    }

    private void openReceivedItem(ReceivedItem r) {
        if (r.uriOrPath.isEmpty()) return;
        String low = r.name.toLowerCase(Locale.ROOT);
        if (low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm") || low.endsWith(".ts") || low.endsWith(".mov") || r.mime.startsWith("video/")) {
            startActivity(PlayerActivity.open(this, r.uriOrPath, false, new HashMap<>(), new ArrayList<>(), r.name)
                .putExtra("mime", r.mime));
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse(r.uriOrPath), r.mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            toast("Guardado en Descargas/NEXUS/Recibidos: " + r.name);
        }
    }

    // ---- Helper Utilities ----

    private InputStream openQueueInput(QueueItem q) throws IOException {
        if (q.localFile != null && q.localFile.exists()) {
            return new BufferedInputStream(new FileInputStream(q.localFile), BUF_TCP);
        }
        if (q.contentUri != null) {
            return getContentResolver().openInputStream(q.contentUri);
        }
        return null;
    }

    private long resolveSize(QueueItem q) {
        if (q.localFile != null && q.localFile.exists()) return q.localFile.length();
        return q.size;
    }

    private long streamCopy(InputStream in, OutputStream out) throws IOException {
        return streamCopy(in, out, false);
    }

    private long streamCopy(InputStream in, OutputStream out, boolean isTx) throws IOException {
        byte[] buf = new byte[BUF_TCP];
        long total = 0L;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            total += n;
            if (isTx) txBytesWindow.addAndGet(n);
            else rxBytesWindow.addAndGet(n);
        }
        out.flush();
        return total;
    }

    private static void writeHttpHeaders(OutputStream out, String status, String mime, long len, String downloadName) throws IOException {
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(status).append("\r\n");
        h.append("Content-Type: ").append(mime).append("\r\n");
        if (len >= 0) h.append("Content-Length: ").append(len).append("\r\n");
        if (downloadName != null && !downloadName.isEmpty()) {
            h.append("Content-Disposition: attachment; filename=\"").append(downloadName.replace("\"", "_")).append("\"\r\n");
        }
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private static void writeSimpleHttp(OutputStream out, String status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        writeHttpHeaders(out, status, "text/plain; charset=utf-8", b.length, null);
        out.write(b);
        out.flush();
    }

    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String guessMime(String name) {
        if (name == null) return "application/octet-stream";
        String low = name.toLowerCase(Locale.ROOT);
        if (low.endsWith(".apk")) return "application/vnd.android.package-archive";
        int dot = low.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < low.length()) {
            String ext = low.substring(dot + 1);
            String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (m != null) return m;
        }
        return "application/octet-stream";
    }

    static String getLocalIpAddress() {
        try {
            String fallback = "";
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis != null && nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String nm = ni.getName().toLowerCase(Locale.ROOT);
                boolean pref = nm.contains("wlan") || nm.contains("ap") || nm.contains("p2p") || nm.contains("swlan");
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress ia = addrs.nextElement();
                    if (ia instanceof Inet4Address && !ia.isLoopbackAddress()) {
                        String ip = ia.getHostAddress();
                        if (pref) return ip;
                        if (fallback.isEmpty()) fallback = ip;
                    }
                }
            }
            return fallback;
        } catch (Exception ignored) {
            return "";
        }
    }

    private void loadReceivedHistory() {
        received.clear();
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_RECEIVED, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                ReceivedItem ri = new ReceivedItem();
                ri.name = o.optString("name");
                ri.uriOrPath = o.optString("uriOrPath");
                ri.mime = o.optString("mime", "application/octet-stream");
                ri.size = o.optLong("size");
                ri.ts = o.optLong("ts");
                if (!ri.name.isEmpty()) received.add(ri);
            }
        } catch (Exception ignored) { }
    }

    private void saveReceivedHistory() {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < Math.min(40, received.size()); i++) {
                ReceivedItem r = received.get(i);
                arr.put(new JSONObject()
                    .put("name", r.name)
                    .put("uriOrPath", r.uriOrPath)
                    .put("mime", r.mime)
                    .put("size", r.size)
                    .put("ts", r.ts));
            }
            App.prefs.edit().putString(PREF_RECEIVED, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    private static int readUpTo(InputStream in, byte[] buf, int max) throws IOException {
        return readUpTo(in, buf, 0, max);
    }

    private static int readUpTo(InputStream in, byte[] buf, int off, int max) throws IOException {
        int tot = 0;
        while (tot < max) {
            int n = in.read(buf, off + tot, max - tot);
            if (n <= 0) break;
            tot += n;
        }
        return tot;
    }

    private static int indexOfBytes(byte[] hay, int hayLen, byte[] needle, int from) {
        outer:
        for (int i = Math.max(0, from); i <= hayLen - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static final class LimitedInputStream extends InputStream {
        private final InputStream in;
        private long rem;
        LimitedInputStream(InputStream in, long max) { this.in = in; this.rem = max; }
        @Override public int read() throws IOException {
            if (rem <= 0) return -1;
            int r = in.read();
            if (r >= 0) rem--;
            return r;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (rem <= 0) return -1;
            int r = in.read(b, off, (int) Math.min(len, rem));
            if (r > 0) rem -= r;
            return r;
        }
    }
}
