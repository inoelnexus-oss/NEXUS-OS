package me.champdev.weblock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * In-player Local Wi-Fi / Bluetooth Watch Party panel UI.
 * Supports hosting/joining rooms, auto-discovery, text + emoji chat,
 * Photo Picker images (no broad storage permission needed), and AAC voice notes.
 */
final class LocalWatchPartyUi implements LocalWatchPartyManager.Listener {

    static final int REQ_PICK_PARTY_IMAGE = 971;
    static final int REQ_PERM_PARTY_AUDIO = 972;
    static final int REQ_PERM_PARTY_BT = 973;

    private static final String[] QUICK_EMOJIS = {"😂", "❤️", "🔥", "👏", "😍", "😮", "😢", "🎉"};
    private static final SimpleDateFormat TIME_FMT = new SimpleDateFormat("HH:mm", Locale.getDefault());

    interface HostCallbacks {
        String currentTitle();
        long currentPositionMs();
        boolean isPlayingNow();
        void onRemoteSync(LocalWatchPartyManager.SyncState state);
    }

    private final Activity activity;
    private final HostCallbacks callbacks;
    private final FrameLayout rootContainer;

    private View panelView;
    private TextView statusTv;
    private LinearLayout setupBox;
    private LinearLayout chatBox;
    private ScrollView msgScroll;
    private LinearLayout msgList;
    private TextView leaveBtn;
    private TextView micBtn;
    private EditText msgInput;

    private MediaRecorder recorder;
    private File currentAudioFile;
    private long recordStartMs = 0L;
    private boolean isRecording = false;
    private MediaPlayer audioPlayer;
    private String playingMsgId = "";

    private final Runnable autoStopRec = this::stopRecordingAndSend;

    LocalWatchPartyUi(Activity activity, FrameLayout rootContainer, HostCallbacks callbacks) {
        this.activity = activity;
        this.rootContainer = rootContainer;
        this.callbacks = callbacks;
        LocalWatchPartyManager.setPlaybackStateSupplier(() ->
            new kotlin.Pair<>(callbacks.currentPositionMs(), callbacks.isPlayingNow()));
        LocalWatchPartyManager.addListener(this);
    }

    boolean isShowing() {
        return panelView != null && panelView.getVisibility() == View.VISIBLE;
    }

    private static LocalWatchPartyUi activeStandalone;

    static void showStandaloneDialog(Activity act) {
        if (act == null || act.isFinishing()) return;
        final FrameLayout container = new FrameLayout(act);
        final AlertDialog dlg = new AlertDialog.Builder(act)
            .setView(container)
            .setCancelable(true)
            .create();
        final LocalWatchPartyUi ui = new LocalWatchPartyUi(act, container, new HostCallbacks() {
            @Override public String currentTitle() { return "NEXUS Party"; }
            @Override public long currentPositionMs() { return 0L; }
            @Override public boolean isPlayingNow() { return false; }
            @Override public void onRemoteSync(LocalWatchPartyManager.SyncState state) { }
        });
        activeStandalone = ui;
        ui.ensurePanel();
        if (ui.panelView != null) {
            FrameLayout.LayoutParams fullLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(460 * act.getResources().getDisplayMetrics().density));
            fullLp.setMargins(0, 0, 0, 0);
            ui.panelView.setLayoutParams(fullLp);
            ui.panelView.setVisibility(View.VISIBLE);
        }
        dlg.setOnDismissListener(d -> {
            ui.destroy();
            if (activeStandalone == ui) activeStandalone = null;
        });
        dlg.show();
        ui.refreshUi();
    }

    static boolean handleStandaloneResult(int req, int res, Intent data) {
        LocalWatchPartyUi ui = activeStandalone;
        if (ui != null && (req == REQ_PICK_PARTY_IMAGE)) {
            ui.onActivityResult(req, res, data);
            return true;
        }
        return false;
    }

    static boolean handleStandalonePermResult(int req, int[] grantResults) {
        LocalWatchPartyUi ui = activeStandalone;
        if (ui != null && (req == REQ_PERM_PARTY_AUDIO || req == REQ_PERM_PARTY_BT)) {
            ui.onRequestPermissionsResult(req, grantResults);
            return true;
        }
        return false;
    }

    void toggle() {
        if (isShowing()) hide();
        else show();
    }

    void show() {
        ensurePanel();
        LocalWatchPartyManager.setCurrentTitle(callbacks.currentTitle());
        panelView.setVisibility(View.VISIBLE);
        refreshUi();
    }

    void hide() {
        if (panelView != null) panelView.setVisibility(View.GONE);
    }

    void destroy() {
        stopRecordingCancel();
        stopAudioPlayback();
        LocalWatchPartyManager.removeListener(this);
        LocalWatchPartyManager.setPlaybackStateSupplier(null);
    }

    void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_PICK_PARTY_IMAGE && res == Activity.RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            App.io.execute(() -> sendImageFromUri(uri));
        }
    }

    void onRequestPermissionsResult(int req, int[] grantResults) {
        if (req == REQ_PERM_PARTY_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startRecording();
            } else {
                toast("Permiso de micrófono denegado. Puedes enviar texto, emojis e imágenes.");
            }
        } else if (req == REQ_PERM_PARTY_BT) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openBluetoothPicker();
            } else {
                toast("Permiso de Bluetooth denegado. Usa Wi-Fi local.");
            }
        }
    }

    @Override public void onStatusChanged(boolean active, boolean isHost, int peerCount, String roomLabel) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        refreshUi();
    }

    @Override public void onSyncReceived(LocalWatchPartyManager.SyncState state) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        callbacks.onRemoteSync(state);
    }

    @Override public void onChatMessage(LocalWatchPartyManager.ChatMessage msg) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (msgList != null) {
            appendMessageView(msg);
            if (msgScroll != null) msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    @Override public void onError(String message) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        toast(message);
        refreshUi();
    }

    private void ensurePanel() {
        if (panelView != null) return;
        LinearLayout wrap = new LinearLayout(activity);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackground(roundRect(0xF00B1120, 0x5538BDF8, dp(16)));
        wrap.setPadding(dp(12), dp(10), dp(12), dp(10));
        wrap.setClickable(true);

        // Header
        LinearLayout head = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("Fiesta Local (Wi-Fi / BT)", 15f, Color.WHITE, true);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        leaveBtn = chipBtn("Salir", 0xFFEF4444, v -> {
            LocalWatchPartyManager.leave();
            refreshUi();
        });
        head.addView(leaveBtn);
        TextView closeBtn = chipBtn("✕", 0xFF475569, v -> hide());
        LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) closeBtn.getLayoutParams();
        clp.leftMargin = dp(6);
        head.addView(closeBtn);
        wrap.addView(head);

        statusTv = label("Sin sala activa · Sincronización local sin internet", 11.5f, 0xFF93C5FD, false);
        statusTv.setPadding(0, dp(2), 0, dp(8));
        wrap.addView(statusTv);

        // Setup box (when not connected)
        setupBox = new LinearLayout(activity);
        setupBox.setOrientation(LinearLayout.VERTICAL);
        setupBox.setPadding(0, dp(4), 0, dp(4));

        TextView hostBtn = wideBtn("Crear sala local (Wi-Fi + Bluetooth)", 0xFF0EA5E9, v -> {
            boolean hasBt = hasBtConnectPerm();
            LocalWatchPartyManager.startHost(activity, callbacks.currentTitle(), true, hasBt);
            if (!hasBt && Build.VERSION.SDK_INT >= 31) {
                ActivityCompat.requestPermissions(activity, new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_PERM_PARTY_BT);
            }
            refreshUi();
        });
        setupBox.addView(hostBtn);

        TextView scanWifiBtn = wideBtn("Buscar salas por Wi-Fi", 0xFF334155, v -> scanWifiRooms());
        setupBox.addView(scanWifiBtn);

        TextView manualIpBtn = wideBtn("Unirse por IP manual", 0xFF334155, v -> promptManualIp());
        setupBox.addView(manualIpBtn);

        TextView btJoinBtn = wideBtn("Unirse por Bluetooth", 0xFF334155, v -> {
            if (!hasBtConnectPerm() && Build.VERSION.SDK_INT >= 31) {
                ActivityCompat.requestPermissions(activity, new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_PERM_PARTY_BT);
                return;
            }
            openBluetoothPicker();
        });
        setupBox.addView(btJoinBtn);
        wrap.addView(setupBox);

        // Chat box (when connected/hosting)
        chatBox = new LinearLayout(activity);
        chatBox.setOrientation(LinearLayout.VERTICAL);

        msgScroll = new ScrollView(activity);
        msgList = new LinearLayout(activity);
        msgList.setOrientation(LinearLayout.VERTICAL);
        msgList.setPadding(0, dp(4), 0, dp(4));
        msgScroll.addView(msgList);
        chatBox.addView(msgScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Quick emojis row
        HorizontalScrollView emojiScroll = new HorizontalScrollView(activity);
        emojiScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout emojiRow = new LinearLayout(activity);
        emojiRow.setPadding(0, dp(4), 0, dp(4));
        for (String em : QUICK_EMOJIS) {
            TextView eb = new TextView(activity);
            eb.setText(em);
            eb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            eb.setGravity(Gravity.CENTER);
            eb.setMinimumWidth(dp(48));
            eb.setMinimumHeight(dp(48));
            eb.setBackground(roundRect(0x331E293B, 0x22FFFFFF, dp(10)));
            eb.setContentDescription("Enviar emoji " + em);
            eb.setOnClickListener(v -> LocalWatchPartyManager.sendTextMessage(em));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-2, dp(48));
            elp.rightMargin = dp(4);
            emojiRow.addView(eb, elp);
        }
        emojiScroll.addView(emojiRow);
        chatBox.addView(emojiScroll);

        // Composer row: Photo | Mic | Input | Send
        LinearLayout comp = new LinearLayout(activity);
        comp.setGravity(Gravity.CENTER_VERTICAL);
        comp.setPadding(0, dp(4), 0, 0);

        TextView imgBtn = iconChip("Img", 0xFF334155, "Enviar imagen", v -> pickImage());
        comp.addView(imgBtn);

        micBtn = iconChip("Voz", 0xFF334155, "Grabar nota de voz", v -> toggleVoiceRecord());
        comp.addView(micBtn);

        msgInput = new EditText(activity);
        msgInput.setHint("Mensaje…");
        msgInput.setHintTextColor(0xFF94A3B8);
        msgInput.setTextColor(Color.WHITE);
        msgInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        msgInput.setSingleLine(false);
        msgInput.setMaxLines(2);
        msgInput.setPadding(dp(10), dp(8), dp(10), dp(8));
        msgInput.setBackground(roundRect(0xFF1E293B, 0x4438BDF8, dp(12)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -2, 1f);
        ilp.leftMargin = dp(4);
        ilp.rightMargin = dp(4);
        comp.addView(msgInput, ilp);

        TextView sendBtn = iconChip("▶", 0xFF0EA5E9, "Enviar mensaje", v -> {
            String t = msgInput.getText().toString().trim();
            if (!t.isEmpty()) {
                LocalWatchPartyManager.sendTextMessage(t);
                msgInput.setText("");
            }
        });
        comp.addView(sendBtn);
        chatBox.addView(comp);
        wrap.addView(chatBox, new LinearLayout.LayoutParams(-1, 0, 1f));

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(dp(336), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
        plp.setMargins(dp(12), dp(48), dp(12), dp(48));
        rootContainer.addView(wrap, plp);
        panelView = wrap;
    }

    private void refreshUi() {
        if (panelView == null) return;
        boolean on = LocalWatchPartyManager.isActive();
        setupBox.setVisibility(on ? View.GONE : View.VISIBLE);
        chatBox.setVisibility(on ? View.VISIBLE : View.GONE);
        leaveBtn.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) {
            int n = LocalWatchPartyManager.peerCount();
            String role = LocalWatchPartyManager.isHost() ? "Anfitrión" : "Invitado";
            statusTv.setText(role + " · " + n + (n == 1 ? " conectado · " : " conectados · ") + LocalWatchPartyManager.roomLabel());
            msgList.removeAllViews();
            for (LocalWatchPartyManager.ChatMessage m : LocalWatchPartyManager.history()) {
                appendMessageView(m);
            }
            msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
        } else {
            String ip = LocalWatchPartyManager.getLocalIpv4();
            statusTv.setText("Sin sala activa" + (ip.isEmpty() ? "" : " · Tu IP: " + ip));
        }
    }

    private void appendMessageView(LocalWatchPartyManager.ChatMessage m) {
        if (m.getType() == LocalWatchPartyManager.MsgType.SYSTEM) {
            TextView sys = label(m.getText(), 11f, 0xFF94A3B8, false);
            sys.setGravity(Gravity.CENTER);
            sys.setPadding(dp(8), dp(4), dp(8), dp(4));
            msgList.addView(sys, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        LinearLayout bubble = new LinearLayout(activity);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setPadding(dp(10), dp(7), dp(10), dp(7));
        bubble.setBackground(roundRect(m.getFromSelf() ? 0xFF0369A1 : 0xFF1E293B, 0x22FFFFFF, dp(12)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.gravity = m.getFromSelf() ? Gravity.END : Gravity.START;
        blp.topMargin = dp(4);
        blp.bottomMargin = dp(2);

        String meta = m.getSender() + " · " + TIME_FMT.format(new Date(m.getTimestampMs()));
        bubble.addView(label(meta, 10.5f, 0xFFBAE6FD, true));

        if (m.getType() == LocalWatchPartyManager.MsgType.TEXT) {
            TextView tv = label(m.getText(), 13.5f, Color.WHITE, false);
            tv.setPadding(0, dp(2), 0, 0);
            bubble.addView(tv);
        } else if (m.getType() == LocalWatchPartyManager.MsgType.IMAGE) {
            ImageView iv = new ImageView(activity);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setContentDescription("Imagen enviada por " + m.getSender());
            Bitmap bm = decodeSampled(m.getLocalFilePath(), 420);
            if (bm != null) iv.setImageBitmap(bm);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(180), dp(140));
            ilp.topMargin = dp(4);
            bubble.addView(iv, ilp);
        } else if (m.getType() == LocalWatchPartyManager.MsgType.AUDIO) {
            long sec = Math.max(1L, m.getDurationMs() / 1000L);
            TextView playTv = label((playingMsgId.equals(m.getId()) ? "⏹ Detener nota (" : "▶ Nota de voz (") + sec + " s)", 12.5f, 0xFFFDE047, true);
            playTv.setMinimumHeight(dp(48));
            playTv.setGravity(Gravity.CENTER_VERTICAL);
            playTv.setOnClickListener(v -> togglePlayAudio(m, playTv, sec));
            bubble.addView(playTv);
        }
        msgList.addView(bubble, blp);
    }

    private void pickImage() {
        Intent pick = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        pick.setType("image/*");
        try {
            activity.startActivityForResult(pick, REQ_PICK_PARTY_IMAGE);
        } catch (Throwable t) {
            Intent doc = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
            try {
                activity.startActivityForResult(doc, REQ_PICK_PARTY_IMAGE);
            } catch (Throwable ignored) {
                toast("No hay selector de imágenes disponible.");
            }
        }
    }

    private void sendImageFromUri(Uri uri) {
        try {
            InputStream in = activity.getContentResolver().openInputStream(uri);
            if (in == null) return;
            Bitmap orig = BitmapFactory.decodeStream(in);
            in.close();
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
            activity.runOnUiThread(() -> toast("No se pudo enviar la imagen."));
        }
    }

    private void toggleVoiceRecord() {
        if (isRecording) {
            stopRecordingAndSend();
            return;
        }
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(activity, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_PARTY_AUDIO);
            return;
        }
        startRecording();
    }

    private void startRecording() {
        try {
            File f = LocalWatchPartyManager.safeMediaFile(LocalWatchPartyManager.mediaDir(activity), "rec", "m4a");
            MediaRecorder r = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(activity) : new MediaRecorder();
            r.setAudioSource(MediaRecorder.AudioSource.MIC);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioEncodingBitRate(64000);
            r.setAudioSamplingRate(22050);
            r.setOutputFile(f.getAbsolutePath());
            r.prepare();
            r.start();
            recorder = r;
            currentAudioFile = f;
            recordStartMs = System.currentTimeMillis();
            isRecording = true;
            if (micBtn != null) {
                micBtn.setText("⏹");
                micBtn.setBackground(roundRect(0xFFDC2626, 0x44FFFFFF, dp(10)));
            }
            App.main.postDelayed(autoStopRec, 30000L);
            toast("Grabando nota de voz… pulsa de nuevo para enviar");
        } catch (Throwable t) {
            stopRecordingCancel();
            toast("No se pudo grabar audio en este dispositivo.");
        }
    }

    private void stopRecordingAndSend() {
        App.main.removeCallbacks(autoStopRec);
        if (!isRecording) return;
        isRecording = false;
        long dur = Math.max(500L, System.currentTimeMillis() - recordStartMs);
        MediaRecorder r = recorder;
        File f = currentAudioFile;
        recorder = null;
        currentAudioFile = null;
        if (micBtn != null) {
            micBtn.setText("Voz");
            micBtn.setBackground(roundRect(0xFF334155, 0x33FFFFFF, dp(10)));
        }
        try {
            if (r != null) { r.stop(); r.release(); }
        } catch (Throwable ignored) {
            try { if (r != null) r.release(); } catch (Throwable ignored2) { }
        }
        if (f != null && f.exists() && f.length() > 100L) {
            App.io.execute(() -> {
                try {
                    byte[] bytes = readAllBytes(f);
                    LocalWatchPartyManager.sendMediaBytes(LocalWatchPartyManager.MsgType.AUDIO, bytes, "m4a", dur);
                } catch (Throwable t) {
                    activity.runOnUiThread(() -> toast("Error al enviar nota de voz."));
                }
            });
        }
    }

    private void stopRecordingCancel() {
        App.main.removeCallbacks(autoStopRec);
        isRecording = false;
        MediaRecorder r = recorder;
        recorder = null;
        if (r != null) {
            try { r.stop(); } catch (Throwable ignored) { }
            try { r.release(); } catch (Throwable ignored) { }
        }
        currentAudioFile = null;
    }

    private void togglePlayAudio(LocalWatchPartyManager.ChatMessage m, TextView tv, long sec) {
        if (playingMsgId.equals(m.getId())) {
            stopAudioPlayback();
            tv.setText("▶ Nota de voz (" + sec + " s)");
            return;
        }
        stopAudioPlayback();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(m.getLocalFilePath());
            mp.setOnCompletionListener(x -> {
                stopAudioPlayback();
                tv.setText("▶ Nota de voz (" + sec + " s)");
            });
            mp.prepare();
            mp.start();
            audioPlayer = mp;
            playingMsgId = m.getId();
            tv.setText("⏹ Detener (" + sec + " s)");
        } catch (Throwable t) {
            toast("No se pudo reproducir la nota de voz.");
        }
    }

    private void stopAudioPlayback() {
        playingMsgId = "";
        MediaPlayer mp = audioPlayer;
        audioPlayer = null;
        if (mp != null) {
            try { mp.stop(); } catch (Throwable ignored) { }
            try { mp.release(); } catch (Throwable ignored) { }
        }
    }

    private void scanWifiRooms() {
        toast("Buscando salas locales por Wi-Fi…");
        LocalWatchPartyManager.discoverRoomsWifi(2400L, rooms -> {
            if (activity.isFinishing() || activity.isDestroyed()) return null;
            if (rooms.isEmpty()) {
                toast("No se detectaron salas. Prueba unirse por IP manual.");
                return null;
            }
            String[] labels = new String[rooms.size()];
            for (int i = 0; i < rooms.size(); i++) {
                LocalWatchPartyManager.DiscoveredRoom r = rooms.get(i);
                labels[i] = r.getHostName() + " (" + r.getIp() + ")" + (r.getTitle().isEmpty() ? "" : "\n" + r.getTitle());
            }
            new AlertDialog.Builder(activity)
                .setTitle("Salas Wi-Fi encontradas")
                .setItems(labels, (d, idx) -> {
                    LocalWatchPartyManager.DiscoveredRoom pick = rooms.get(idx);
                    LocalWatchPartyManager.joinWifi(activity, pick.getIp(), pick.getPort());
                    refreshUi();
                })
                .setNegativeButton(R.string.home_close, null)
                .show();
            return null;
        });
    }

    private void promptManualIp() {
        EditText et = new EditText(activity);
        et.setHint("Ej. 192.168.1.45");
        et.setSingleLine(true);
        new AlertDialog.Builder(activity)
            .setTitle("Unirse por IP local")
            .setView(et)
            .setPositiveButton("Conectar", (d, w) -> {
                LocalWatchPartyManager.joinWifi(activity, et.getText().toString().trim(), LocalWatchPartyManager.TCP_PORT);
                refreshUi();
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    @SuppressLint("MissingPermission")
    private void openBluetoothPicker() {
        List<BluetoothDevice> devs = LocalWatchPartyManager.pairedBluetoothDevices(activity);
        if (devs.isEmpty()) {
            toast("No hay dispositivos Bluetooth vinculados o Bluetooth está apagado.");
            return;
        }
        String[] names = new String[devs.size()];
        for (int i = 0; i < devs.size(); i++) {
            String n = null;
            try { n = devs.get(i).getName(); } catch (SecurityException ignored) { }
            names[i] = (TextUtils.isEmpty(n) ? "Dispositivo" : n) + " · " + devs.get(i).getAddress();
        }
        new AlertDialog.Builder(activity)
            .setTitle("Unirse por Bluetooth")
            .setItems(names, (d, idx) -> {
                LocalWatchPartyManager.joinBluetooth(activity, devs.get(idx));
                refreshUi();
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }

    private boolean hasBtConnectPerm() {
        if (Build.VERSION.SDK_INT < 31) return true;
        return ContextCompat.checkSelfPermission(activity, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private static byte[] readAllBytes(File f) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > LocalWatchPartyManager.MAX_MEDIA_BYTES) break;
            }
        }
        return bos.toByteArray();
    }

    private static Bitmap decodeSampled(String path, int reqSize) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, opts);
            int sample = 1;
            while (opts.outWidth / sample > reqSize || opts.outHeight / sample > reqSize) sample *= 2;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private TextView label(String s, float sp, int color, boolean bold) {
        TextView tv = new TextView(activity);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private TextView chipBtn(String s, int bg, View.OnClickListener click) {
        TextView tv = label(s, 12f, Color.WHITE, true);
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(dp(48));
        tv.setMinWidth(dp(48));
        tv.setPadding(dp(10), dp(6), dp(10), dp(6));
        tv.setBackground(roundRect(bg, 0x33FFFFFF, dp(10)));
        tv.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(48)));
        tv.setOnClickListener(click);
        return tv;
    }

    private TextView iconChip(String s, int bg, String desc, View.OnClickListener click) {
        TextView tv = chipBtn(s, bg, click);
        tv.setContentDescription(desc);
        return tv;
    }

    private TextView wideBtn(String s, int bg, View.OnClickListener click) {
        TextView tv = label(s, 13f, Color.WHITE, true);
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(dp(48));
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setBackground(roundRect(bg, 0x33FFFFFF, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(click);
        return tv;
    }

    private GradientDrawable roundRect(int fill, int stroke, int radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        g.setStroke(dp(1), stroke);
        return g;
    }

    private int dp(int v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(activity, s, Toast.LENGTH_SHORT).show();
    }

    @Override public void onVideoOffer(@androidx.annotation.NonNull LocalWatchPartyManager.VideoOffer offer) {}
    @Override public void onVideoTransferProgress(@androidx.annotation.NonNull String fileId, long receivedBytes, long totalBytes, long speedBps) {}
    @Override public void onVideoReady(@androidx.annotation.NonNull java.io.File localFile, @androidx.annotation.NonNull LocalWatchPartyManager.VideoOffer offer) {}
    @Override public void onVideoTransferError(@androidx.annotation.NonNull String message) {}
    @Override public void onTelemetryUpdated(@androidx.annotation.NonNull LocalWatchPartyManager.Telemetry telemetry) {}
}
