package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Watch Party / SyncPlay (Salas Sincronizadas):
 * - Zero-key internet rooms via free ntfy.sh JSON pub/sub (https://ntfy.sh/nexus_wp_{CODE})
 * - Direct local Wi-Fi LAN Host/Client ServerSocket mode on port 8766 (works even offline/hotspot)
 * - Syncs play, pause, seek, media load & live chat reactions across connected viewers
 */
final class WatchPartyManager {
    static final int LAN_PORT = 8766;
    static String NTFY_BASE = "https://ntfy.sh";

    static final class PartyEvent {
        String senderId = "";
        String senderName = "";
        String action = ""; // "play", "pause", "seek", "load", "chat", "ping"
        long posMs;
        boolean playing;
        String title = "";
        String streamUrl = "";
        String chat = "";
        long ts;

        String toJsonString() {
            try {
                return new JSONObject()
                    .put("sid", senderId)
                    .put("sn", senderName)
                    .put("act", action)
                    .put("pos", posMs)
                    .put("play", playing)
                    .put("ttl", title)
                    .put("url", streamUrl)
                    .put("msg", chat)
                    .put("ts", ts)
                    .toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        static PartyEvent fromJson(String raw) {
            try {
                JSONObject o = new JSONObject(raw);
                // ntfy envelope wraps the message inside "message"
                if (o.has("event") && o.has("message") && !o.has("act")) {
                    String inner = o.optString("message");
                    if (inner.trim().startsWith("{")) o = new JSONObject(inner);
                }
                PartyEvent ev = new PartyEvent();
                ev.senderId = o.optString("sid");
                ev.senderName = o.optString("sn", "Invitado");
                ev.action = o.optString("act");
                ev.posMs = o.optLong("pos", 0L);
                ev.playing = o.optBoolean("play", true);
                ev.title = o.optString("ttl");
                ev.streamUrl = o.optString("url");
                ev.chat = o.optString("msg");
                ev.ts = o.optLong("ts", System.currentTimeMillis());
                return ev;
            } catch (Exception e) {
                return null;
            }
        }
    }

    interface Listener {
        void onPartyEvent(PartyEvent event);
        void onPartyStateChanged();
    }

    static final String selfId = Long.toString(new SecureRandom().nextLong() & 0x7fffffffffffffffL, 36);
    static volatile boolean active;
    static volatile boolean isHost;
    static volatile String roomCode = "";
    static volatile String lanHostIp = "";
    static volatile int lanPort = LAN_PORT;
    static volatile String sharedTitle = "";
    static volatile String sharedUrl = "";
    static final List<String> chatLog = Collections.synchronizedList(new ArrayList<>());
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private static ServerSocket lanServer;
    private static volatile Thread workerThread;
    private static volatile boolean running;
    private static volatile String lastProcessedKey = "";
    private static final List<PartyEvent> lanHistory = Collections.synchronizedList(new ArrayList<>());

    static boolean isActive() { return active; }
    static String roomCode() { return roomCode; }

    static void addListener(Listener l) { if (l != null) listeners.addIfAbsent(l); }
    static void removeListener(Listener l) { listeners.remove(l); }

    static String generateCode() {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder(6);
        for (int i = 0; i < 6; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    static String selfName() {
        try { return Profiles.current().name; } catch (Throwable t) { return "Jugador"; }
    }

    static String createRoom(String mediaTitle, String mediaUrl, long posMs, boolean startLanServer) {
        leaveRoom();
        roomCode = generateCode();
        isHost = true;
        active = true;
        running = true;
        sharedTitle = mediaTitle == null ? "" : mediaTitle;
        sharedUrl = mediaUrl == null ? "" : mediaUrl;
        lanHostIp = localWifiIp();
        chatLog.clear();
        lanHistory.clear();
        if (startLanServer) startLanHost();
        startSubscriber();
        try { LevelsRewards.recordStat("watch_party_created", 1); } catch (Throwable ignored) { }
        broadcast("load", posMs, true, "");
        notifyState();
        return roomCode;
    }

    static void joinRoom(String codeOrIpPort) {
        leaveRoom();
        String clean = codeOrIpPort == null ? "" : codeOrIpPort.trim();
        if (clean.isEmpty()) return;
        isHost = false;
        active = true;
        running = true;
        chatLog.clear();
        if (clean.contains(".") && clean.contains(":")) {
            int colon = clean.lastIndexOf(':');
            lanHostIp = clean.substring(0, colon);
            try { lanPort = Integer.parseInt(clean.substring(colon + 1)); } catch (Exception ignored) { lanPort = LAN_PORT; }
            roomCode = "LAN";
        } else if (clean.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
            lanHostIp = clean;
            lanPort = LAN_PORT;
            roomCode = "LAN";
        } else {
            lanHostIp = "";
            roomCode = clean.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        }
        startSubscriber();
        notifyState();
    }

    static void leaveRoom() {
        running = false;
        active = false;
        isHost = false;
        roomCode = "";
        lanHostIp = "";
        lastProcessedKey = "";
        if (lanServer != null) {
            try { lanServer.close(); } catch (IOException ignored) { }
            lanServer = null;
        }
        if (workerThread != null) {
            workerThread.interrupt();
            workerThread = null;
        }
        notifyState();
    }

    static void broadcast(String action, long posMs, boolean playing, String chatText) {
        if (!active) return;
        PartyEvent ev = new PartyEvent();
        ev.senderId = selfId;
        ev.senderName = selfName();
        ev.action = action;
        ev.posMs = Math.max(0L, posMs);
        ev.playing = playing;
        ev.title = sharedTitle;
        ev.streamUrl = sharedUrl;
        ev.chat = chatText == null ? "" : chatText;
        ev.ts = System.currentTimeMillis();
        if ("chat".equals(action) && !ev.chat.isEmpty()) {
            addChatLine(ev.senderName + ": " + ev.chat);
        }
        String payload = ev.toJsonString();
        App.io.execute(() -> {
            if ("LAN".equals(roomCode) && !lanHostIp.isEmpty()) {
                postLanEvent(lanHostIp, lanPort, payload);
            } else {
                if (isHost && lanServer != null) addLanEvent(ev);
                if (!roomCode.isEmpty() && !"LAN".equals(roomCode)) {
                    postNtfy(roomCode, payload);
                }
            }
        });
    }

    private static void addChatLine(String line) {
        synchronized (chatLog) {
            chatLog.add(line);
            while (chatLog.size() > 40) chatLog.remove(0);
        }
    }

    private static void addLanEvent(PartyEvent ev) {
        synchronized (lanHistory) {
            lanHistory.add(ev);
            while (lanHistory.size() > 50) lanHistory.remove(0);
        }
    }

    private static void startLanHost() {
        try {
            lanServer = new ServerSocket(LAN_PORT);
            lanPort = lanServer.getLocalPort();
            new Thread(() -> {
                while (running && lanServer != null && !lanServer.isClosed()) {
                    try {
                        Socket s = lanServer.accept();
                        new Thread(() -> handleLanClient(s), "wp-lan-req").start();
                    } catch (IOException e) {
                        break;
                    }
                }
            }, "wp-lan-host").start();
        } catch (IOException ignored) { }
    }

    private static void handleLanClient(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(5000);
            InputStream in = sock.getInputStream();
            String first = readLine(in);
            int len = 0;
            for (String h; !(h = readLine(in)).isEmpty(); ) {
                if (h.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                    len = Integer.parseInt(h.substring(15).trim());
                }
            }
            byte[] body = new byte[Math.min(len, 65536)];
            int read = 0;
            while (read < body.length) {
                int r = in.read(body, read, body.length - read);
                if (r < 0) break;
                read += r;
            }
            String resp;
            if (first.startsWith("POST ")) {
                PartyEvent ev = PartyEvent.fromJson(new String(body, StandardCharsets.UTF_8));
                if (ev != null) {
                    addLanEvent(ev);
                    dispatchIncoming(ev);
                }
                resp = "{\"ok\":true}";
            } else {
                StringBuilder arr = new StringBuilder("[");
                synchronized (lanHistory) {
                    for (int i = 0; i < lanHistory.size(); i++) {
                        if (i > 0) arr.append(',');
                        arr.append(lanHistory.get(i).toJsonString());
                    }
                }
                arr.append(']');
                resp = arr.toString();
            }
            byte[] b = resp.getBytes(StandardCharsets.UTF_8);
            OutputStream o = sock.getOutputStream();
            o.write(("HTTP/1.0 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            o.write(b);
        } catch (Exception ignored) { }
    }

    private static void startSubscriber() {
        workerThread = new Thread(() -> {
            long sinceSec = (System.currentTimeMillis() / 1000L) - 5;
            while (running && active) {
                try {
                    if ("LAN".equals(roomCode) && !lanHostIp.isEmpty()) {
                        String raw = httpGet("http://" + lanHostIp + ":" + lanPort + "/events");
                        if (raw.startsWith("[")) {
                            org.json.JSONArray arr = new org.json.JSONArray(raw);
                            for (int i = 0; i < arr.length(); i++) {
                                PartyEvent ev = PartyEvent.fromJson(arr.getJSONObject(i).toString());
                                dispatchIncoming(ev);
                            }
                        }
                        Thread.sleep(1500);
                    } else if (!roomCode.isEmpty() && !"LAN".equals(roomCode)) {
                        String raw = httpGet(NTFY_BASE + "/nexus_wp_" + roomCode + "/json?poll=1&since=" + sinceSec);
                        sinceSec = (System.currentTimeMillis() / 1000L);
                        for (String line : raw.split("\r?\n")) {
                            String tr = line.trim();
                            if (tr.isEmpty()) continue;
                            PartyEvent ev = PartyEvent.fromJson(tr);
                            dispatchIncoming(ev);
                        }
                        Thread.sleep(1800);
                    } else {
                        Thread.sleep(1500);
                    }
                } catch (InterruptedException ie) {
                    break;
                } catch (Exception ignored) {
                    try { Thread.sleep(2500); } catch (InterruptedException ie) { break; }
                }
            }
        }, "wp-sub");
        workerThread.start();
    }

    private static void dispatchIncoming(PartyEvent ev) {
        if (ev == null || selfId.equals(ev.senderId)) return;
        String key = ev.senderId + ":" + ev.ts + ":" + ev.action + ":" + ev.posMs;
        if (key.equals(lastProcessedKey)) return;
        lastProcessedKey = key;
        if ("chat".equals(ev.action) && !ev.chat.isEmpty()) {
            addChatLine(ev.senderName + ": " + ev.chat);
        }
        if ("load".equals(ev.action) && !ev.streamUrl.isEmpty()) {
            sharedTitle = ev.title;
            sharedUrl = ev.streamUrl;
        }
        App.main.post(() -> {
            for (Listener l : listeners) l.onPartyEvent(ev);
        });
    }

    private static void notifyState() {
        App.main.post(() -> {
            for (Listener l : listeners) l.onPartyStateChanged();
        });
    }

    private static void postNtfy(String code, String json) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(NTFY_BASE + "/nexus_wp_" + code).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            try (OutputStream os = c.getOutputStream()) { os.write(json.getBytes(StandardCharsets.UTF_8)); }
            c.getResponseCode();
            c.disconnect();
        } catch (Exception ignored) { }
    }

    private static void postLanEvent(String ip, int port, String json) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("http://" + ip + ":" + port + "/event").openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(3000);
            c.setReadTimeout(4000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = c.getOutputStream()) { os.write(json.getBytes(StandardCharsets.UTF_8)); }
            c.getResponseCode();
            c.disconnect();
        } catch (Exception ignored) { }
    }

    private static String httpGet(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(8000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != -1 && c != '\n'; ) if (c != '\r' && b.size() < 8192) b.write(c);
        return b.toString("UTF-8");
    }

    static String localWifiIp() {
        try {
            for (Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces(); en.hasMoreElements(); ) {
                NetworkInterface ni = en.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (Enumeration<InetAddress> ia = ni.getInetAddresses(); ia.hasMoreElements(); ) {
                    InetAddress addr = ia.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) return addr.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return "";
    }

    // ---- Watch Party UI Dialog ----

    static void showLobbyDialog(Activity a, String currentTitle, String currentUrl, long currentPosMs) {
        if (a == null || a.isFinishing()) return;
        ScrollView sv = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Home.BG);
        box.setPadding(Home.dp(a, 18), Home.dp(a, 14), Home.dp(a, 18), Home.dp(a, 14));
        sv.addView(box);

        if (active) {
            TextView badge = new TextView(a);
            badge.setText("🟢 Sala activa: " + roomCode + (lanHostIp.isEmpty() ? "" : "\nLAN local: " + lanHostIp + ":" + lanPort));
            badge.setTextColor(Home.GREEN);
            badge.setTextSize(14);
            badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            badge.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
            badge.setBackground(Home.roundedCard(Home.CARD_HI, Home.GREEN, Home.dp(a, 12)));
            box.addView(badge);

            TextView copyCode = btn(a, "📋 Copiar Código (" + roomCode + ")", Home.ACCENT);
            copyCode.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                String shareTxt = !"LAN".equals(roomCode) ? roomCode : (lanHostIp + ":" + lanPort);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("WatchParty", shareTxt));
                Toast.makeText(a, "Código copiado: " + shareTxt, Toast.LENGTH_SHORT).show();
            });
            box.addView(copyCode, marginLp(a, 10));

            EditText chatIn = new EditText(a);
            chatIn.setHint("Escribe mensaje al chat de la sala...");
            chatIn.setTextColor(Home.TEXT);
            chatIn.setHintTextColor(Home.MUTED);
            chatIn.setBackground(Home.roundedCard(Home.CARD, Home.BORDER, Home.dp(a, 10)));
            chatIn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
            box.addView(chatIn, marginLp(a, 10));

            TextView sendChat = btn(a, "💬 Enviar al chat", Home.CARD_HI);
            sendChat.setOnClickListener(v -> {
                String msg = chatIn.getText().toString().trim();
                if (!msg.isEmpty()) {
                    broadcast("chat", currentPosMs, true, msg);
                    chatIn.setText("");
                    Toast.makeText(a, "Mensaje enviado", Toast.LENGTH_SHORT).show();
                }
            });
            box.addView(sendChat, marginLp(a, 6));

            if (!chatLog.isEmpty()) {
                TextView logTv = new TextView(a);
                StringBuilder sb = new StringBuilder();
                synchronized (chatLog) {
                    for (String l : chatLog) sb.append(l).append('\n');
                }
                logTv.setText(sb.toString().trim());
                logTv.setTextColor(Home.MUTED);
                logTv.setTextSize(12);
                logTv.setPadding(Home.dp(a, 10), Home.dp(a, 8), Home.dp(a, 10), Home.dp(a, 8));
                logTv.setBackground(Home.rounded(Home.CARD, Home.dp(a, 10)));
                box.addView(logTv, marginLp(a, 8));
            }
        } else {
            TextView desc = new TextView(a);
            desc.setText("Crea una sala para ver películas, animes o canales sincronizados en tiempo real con amigos (vía Internet o Wi-Fi LAN).");
            desc.setTextColor(Home.MUTED);
            desc.setTextSize(12.5f);
            box.addView(desc);

            TextView createBtn = btn(a, "🎬 Crear Sala Sincronizada", Home.ACCENT);
            box.addView(createBtn, marginLp(a, 12));

            EditText codeIn = new EditText(a);
            codeIn.setHint("Código de sala (ej: X7K9P2) o IP:8766");
            codeIn.setTextColor(Home.TEXT);
            codeIn.setHintTextColor(Home.MUTED);
            codeIn.setSingleLine(true);
            codeIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
            codeIn.setBackground(Home.roundedCard(Home.CARD, Home.BORDER, Home.dp(a, 10)));
            codeIn.setPadding(Home.dp(a, 12), Home.dp(a, 10), Home.dp(a, 12), Home.dp(a, 10));
            box.addView(codeIn, marginLp(a, 14));

            TextView joinBtn = btn(a, "🔗 Unirse a Sala", Home.CARD_HI);
            box.addView(joinBtn, marginLp(a, 8));

            AlertDialog dlg = new AlertDialog.Builder(a)
                .setTitle("🍿 Watch Party (Salas Sync)")
                .setView(sv)
                .setNegativeButton(R.string.home_close, null)
                .create();

            createBtn.setOnClickListener(v -> {
                String code = createRoom(currentTitle, currentUrl, currentPosMs, true);
                dlg.dismiss();
                Toast.makeText(a, "Sala creada: " + code + " (comparte este código)", Toast.LENGTH_LONG).show();
            });
            joinBtn.setOnClickListener(v -> {
                String c = codeIn.getText().toString().trim();
                if (c.isEmpty()) {
                    Toast.makeText(a, "Ingresa un código de sala o IP LAN", Toast.LENGTH_SHORT).show();
                    return;
                }
                joinRoom(c);
                dlg.dismiss();
                Toast.makeText(a, "Conectado a sala " + roomCode, Toast.LENGTH_SHORT).show();
                // Wait briefly for host stream event if opened from Home
                if ((currentUrl == null || currentUrl.isEmpty())) {
                    App.main.postDelayed(() -> {
                        if (!sharedUrl.isEmpty() && !a.isFinishing()) {
                            a.startActivity(PlayerActivity.open(a, sharedUrl, false, new java.util.HashMap<>(), new ArrayList<>(),
                                sharedTitle.isEmpty() ? "Watch Party" : sharedTitle));
                        }
                    }, 2200);
                }
            });
            dlg.show();
            return;
        }

        AlertDialog.Builder b = new AlertDialog.Builder(a)
            .setTitle("🍿 Watch Party · " + roomCode)
            .setView(sv)
            .setNegativeButton(R.string.home_close, null);
        if (active) {
            b.setNeutralButton("Salir de la sala", (d, w) -> {
                leaveRoom();
                Toast.makeText(a, "Saliste de la sala Watch Party", Toast.LENGTH_SHORT).show();
            });
        }
        b.show();
    }

    private static TextView btn(Activity a, String label, int color) {
        TextView t = new TextView(a);
        t.setText(label);
        t.setTextColor(Color.WHITE);
        t.setTextSize(13.5f);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Home.dp(a, 48));
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setPadding(Home.dp(a, 14), Home.dp(a, 11), Home.dp(a, 14), Home.dp(a, 11));
        t.setBackground(Home.rounded(color, Home.dp(a, 12)));
        t.setContentDescription(label);
        t.setFocusable(true);
        t.setClickable(true);
        return t;
    }

    private static LinearLayout.LayoutParams marginLp(Activity a, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Home.dp(a, topDp);
        return lp;
    }
}
