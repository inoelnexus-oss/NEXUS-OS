package me.champdev.weblock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.SocketFactory;
import javax.net.ssl.HttpsURLConnection;

/**
 * Lightweight DNS-only Local VpnService Shield for NEXUS OS.
 * Intercepts UDP/53 queries sent to 10.88.0.1, blocks ad/tracker domains in <0.1ms via AdBlock,
 * and forwards clean queries over protected UDP/53 with DoH (DNS-over-HTTPS) fallback and
 * a small TTL-bounded cache so browsing keeps full native speed even on ISPs that block port 53.
 */
public class NexusDnsVpnService extends VpnService {
    private static final String TAG = "NexusDnsVpn";
    static final String ACTION_START = "me.champdev.weblock.DNS_VPN_START";
    static final String ACTION_STOP = "me.champdev.weblock.DNS_VPN_STOP";
    private static final String CHANNEL_ID = "nexus_dns_shield";
    private static final int NOTIF_ID = 4401;
    private static final int TUN_MTU = 1500;
    private static final int MAX_CACHE_ENTRIES = 512;

    static final AtomicBoolean running = new AtomicBoolean(false);
    static final AtomicLong queriesTotal = new AtomicLong(0L);
    static final AtomicLong blockedTotal = new AtomicLong(0L);
    static final AtomicLong cacheHits = new AtomicLong(0L);
    static final AtomicLong dohFallbacks = new AtomicLong(0L);
    static final AtomicReference<String> lastError = new AtomicReference<>("");

    private static final Map<String, CacheEntry> dnsCache = Collections.synchronizedMap(
        new LinkedHashMap<String, CacheEntry>(128, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                return size() > MAX_CACHE_ENTRIES;
            }
        }
    );

    static final class CacheEntry {
        final byte[] response;
        final long expiresAtMs;

        CacheEntry(byte[] response, long expiresAtMs) {
            this.response = response;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private ParcelFileDescriptor tunFd;
    private Thread loopThread;
    private ExecutorService dnsWorkers;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(act)) {
            stopShield();
            stopSelf();
            return START_NOT_STICKY;
        }
        startShield();
        return START_STICKY;
    }

    private synchronized void startShield() {
        stopTunnelOnly();
        lastError.set("");
        dnsCache.clear();
        try {
            ensureChannel();
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, n);
            }

            if (AdBlock.hosts.isEmpty()) {
                App.io.execute(AdBlock::load);
            }

            DnsShieldManager.DnsPreset preset = DnsShieldManager.activePreset();
            Builder b = new Builder();
            b.setSession("NEXUS DNS · " + preset.shortTitle);
            b.setMtu(TUN_MTU);
            // /30 keeps 10.88.0.1 and 10.88.0.2 in the same virtual subnet across all Android kernels
            b.addAddress("10.88.0.2", 30);
            b.addDnsServer("10.88.0.1");
            // Route ONLY the virtual DNS endpoint so streaming/downloads keep native link speed
            b.addRoute("10.88.0.1", 32);
            if (Build.VERSION.SDK_INT >= 29) {
                try { b.setMetered(false); } catch (Throwable ignored) { }
            }
            // Note: do NOT disallow our own package — protect(socket) prevents loops while
            // ensuring Nexus OS WebViews and players actually pass DNS through the shield.

            tunFd = b.establish();
            if (tunFd == null) {
                running.set(false);
                lastError.set("Permiso VPN no concedido o revocado por el sistema");
                DnsShieldManager.notifyListeners();
                stopSelf();
                return;
            }
            running.set(true);
            lastError.set("");
            dnsWorkers = Executors.newFixedThreadPool(6);
            loopThread = new Thread(this::runTunLoop, "nexus-dns-tun");
            loopThread.start();
            DnsShieldManager.notifyListeners();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to start DNS VPN shield", t);
            running.set(false);
            lastError.set(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            DnsShieldManager.notifyListeners();
            stopSelf();
        }
    }

    private void runTunLoop() {
        final ParcelFileDescriptor fd = tunFd;
        if (fd == null) return;
        FileInputStream in = new FileInputStream(fd.getFileDescriptor());
        final FileOutputStream out = new FileOutputStream(fd.getFileDescriptor());
        final Object writeLock = new Object();
        byte[] packet = new byte[4096];

        while (running.get() && tunFd != null) {
            try {
                int len = in.read(packet);
                if (len <= 0) continue;
                if (!isIpv4UdpDnsPacket(packet, len)) continue;

                final byte[] reqCopy = new byte[len];
                System.arraycopy(packet, 0, reqCopy, 0, len);

                ExecutorService pool = dnsWorkers;
                if (pool != null && !pool.isShutdown()) {
                    pool.execute(() -> handleDnsPacket(reqCopy, out, writeLock));
                }
            } catch (Throwable t) {
                if (!running.get()) break;
            }
        }
    }

    private void handleDnsPacket(byte[] reqPacket, FileOutputStream tunOut, Object writeLock) {
        try {
            int ihl = (reqPacket[0] & 0xF) * 4;
            byte[] dnsReq = extractUdpDnsPayload(reqPacket, reqPacket.length);
            if (dnsReq == null || dnsReq.length < 12) return;
            queriesTotal.incrementAndGet();

            String qname = extractQName(dnsReq);
            int qtype = extractQType(dnsReq);
            DnsShieldManager.DnsPreset preset = DnsShieldManager.activePreset();
            boolean shouldBlock = (preset.adBlocking || AdBlock.enabled())
                && !qname.isEmpty()
                && AdBlock.blocked(qname);

            byte[] dnsResp;
            if (shouldBlock) {
                blockedTotal.incrementAndGet();
                DnsShieldManager.incrementBlockedToday();
                dnsResp = buildBlockedDnsResponse(dnsReq);
            } else {
                String cacheKey = preset.id + "|" + qtype + "|" + qname;
                dnsResp = qname.isEmpty() ? null : getCachedResponse(cacheKey, dnsReq);
                if (dnsResp != null) {
                    cacheHits.incrementAndGet();
                } else {
                    dnsResp = forwardDnsUdp(dnsReq, preset.primaryIp, preset.secondaryIp);
                    if (!isValidDnsResponse(dnsResp, dnsReq) && preset.dohUrl != null && !preset.dohUrl.isEmpty()) {
                        byte[] doh = forwardDnsDoh(dnsReq, preset.dohUrl);
                        if (isValidDnsResponse(doh, dnsReq)) {
                            dohFallbacks.incrementAndGet();
                            dnsResp = doh;
                        }
                    }
                    if (isValidDnsResponse(dnsResp, dnsReq) && !qname.isEmpty()) {
                        putCachedResponse(cacheKey, dnsResp);
                    }
                }
            }
            if (!isValidDnsResponse(dnsResp, dnsReq)) return;

            byte[] ipReply = wrapIpv4UdpReply(reqPacket, ihl, dnsResp);
            if (ipReply.length > TUN_MTU) return;
            synchronized (writeLock) {
                if (running.get() && tunFd != null) {
                    tunOut.write(ipReply);
                    tunOut.flush();
                }
            }
        } catch (Throwable ignored) { }
    }

    private byte[] forwardDnsUdp(byte[] dnsReq, String primaryIp, String secondaryIp) {
        String[] servers = {primaryIp, secondaryIp};
        for (String ip : servers) {
            if (ip == null || ip.isEmpty()) continue;
            try (DatagramSocket sock = new DatagramSocket()) {
                protect(sock);
                sock.setSoTimeout(2200);
                InetAddress addr = InetAddress.getByName(ip);
                sock.send(new DatagramPacket(dnsReq, dnsReq.length, addr, 53));
                byte[] buf = new byte[1472];
                DatagramPacket resp = new DatagramPacket(buf, buf.length);
                sock.receive(resp);
                if (resp.getLength() < 12) continue;
                byte[] out = new byte[resp.getLength()];
                System.arraycopy(buf, 0, out, 0, out.length);
                return out;
            } catch (Throwable ignored) { }
        }
        return null;
    }

    /** Protected DNS-over-HTTPS fallback when UDP/53 is blocked or dropped by carrier/router. */
    private byte[] forwardDnsDoh(byte[] dnsReq, String dohUrl) {
        HttpsURLConnection conn = null;
        try {
            URL url = new URL(dohUrl);
            conn = (HttpsURLConnection) url.openConnection();
            conn.setSSLSocketFactory(new ProtectedSslSocketFactory(this));
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(3500);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/dns-message");
            conn.setRequestProperty("Accept", "application/dns-message");
            conn.setFixedLengthStreamingMode(dnsReq.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(dnsReq);
            }
            if (conn.getResponseCode() != 200) return null;
            try (InputStream is = conn.getInputStream();
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[1024];
                int n;
                int total = 0;
                while ((n = is.read(buf)) > 0) {
                    total += n;
                    if (total > 1472) return null;
                    bos.write(buf, 0, n);
                }
                return bos.toByteArray();
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** SocketFactory wrapper that calls VpnService.protect() on every created socket. */
    private static final class ProtectedSslSocketFactory extends javax.net.ssl.SSLSocketFactory {
        private final VpnService vpn;
        private final javax.net.ssl.SSLSocketFactory delegate;

        ProtectedSslSocketFactory(VpnService vpn) {
            this.vpn = vpn;
            this.delegate = (javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault();
        }

        private Socket wrapAndProtect(Socket s) {
            try { vpn.protect(s); } catch (Throwable ignored) { }
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return wrapAndProtect(delegate.createSocket(s, host, port, autoClose));
        }
        @Override public Socket createSocket(String host, int port) throws IOException {
            return wrapAndProtect(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return wrapAndProtect(delegate.createSocket(host, port, localHost, localPort));
        }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return wrapAndProtect(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return wrapAndProtect(delegate.createSocket(address, port, localAddress, localPort));
        }
        @Override public Socket createSocket() throws IOException {
            Socket plain = SocketFactory.getDefault().createSocket();
            try { vpn.protect(plain); } catch (Throwable ignored) { }
            return plain;
        }
    }

    static boolean isIpv4UdpDnsPacket(byte[] packet, int len) {
        if (packet == null || len < 28) return false;
        int ver = (packet[0] >> 4) & 0xF;
        if (ver != 4) return false;
        int ihl = (packet[0] & 0xF) * 4;
        if (ihl < 20 || len < ihl + 8) return false;
        int proto = packet[9] & 0xFF;
        if (proto != 17) return false;
        int dstPort = ((packet[ihl + 2] & 0xFF) << 8) | (packet[ihl + 3] & 0xFF);
        return dstPort == 53;
    }

    static byte[] extractUdpDnsPayload(byte[] reqPacket, int len) {
        if (!isIpv4UdpDnsPacket(reqPacket, len)) return null;
        int ihl = (reqPacket[0] & 0xF) * 4;
        int udpLen = ((reqPacket[ihl + 4] & 0xFF) << 8) | (reqPacket[ihl + 5] & 0xFF);
        int dnsOffset = ihl + 8;
        int dnsLen = Math.min(len - dnsOffset, Math.max(0, udpLen - 8));
        if (dnsLen < 12) return null;
        byte[] dnsReq = new byte[dnsLen];
        System.arraycopy(reqPacket, dnsOffset, dnsReq, 0, dnsLen);
        return dnsReq;
    }

    static boolean isValidDnsResponse(byte[] resp, byte[] req) {
        if (resp == null || req == null || resp.length < 12 || req.length < 12) return false;
        // Must match transaction ID and have QR=1 (response)
        if (resp[0] != req[0] || resp[1] != req[1]) return false;
        return (resp[2] & 0x80) != 0;
    }

    static byte[] cloneWithTxId(byte[] cachedResp, byte[] req) {
        byte[] copy = new byte[cachedResp.length];
        System.arraycopy(cachedResp, 0, copy, 0, cachedResp.length);
        copy[0] = req[0];
        copy[1] = req[1];
        return copy;
    }

    private static byte[] getCachedResponse(String key, byte[] req) {
        CacheEntry ce = dnsCache.get(key);
        if (ce == null) return null;
        if (System.currentTimeMillis() > ce.expiresAtMs) {
            dnsCache.remove(key);
            return null;
        }
        return cloneWithTxId(ce.response, req);
    }

    private static void putCachedResponse(String key, byte[] resp) {
        int rcode = resp[3] & 0x0F;
        if (rcode != 0 && rcode != 3) return;
        long ttlMs = rcode == 3 ? 30_000L : 90_000L;
        byte[] copy = new byte[resp.length];
        System.arraycopy(resp, 0, copy, 0, resp.length);
        dnsCache.put(key, new CacheEntry(copy, System.currentTimeMillis() + ttlMs));
    }

    static void clearCacheForTest() {
        dnsCache.clear();
    }

    /** Extracts queried domain name from a raw DNS wire query packet. */
    static String extractQName(byte[] dns) {
        if (dns == null || dns.length < 13) return "";
        StringBuilder sb = new StringBuilder();
        int idx = 12;
        int guard = 0;
        while (idx < dns.length && guard++ < 64) {
            int labelLen = dns[idx++] & 0xFF;
            if (labelLen == 0) break;
            if ((labelLen & 0xC0) != 0 || idx + labelLen > dns.length) return "";
            if (sb.length() > 0) sb.append('.');
            for (int i = 0; i < labelLen; i++) {
                sb.append((char) (dns[idx++] & 0xFF));
            }
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    /** Extracts QTYPE (e.g. 1=A, 28=AAAA, 65=HTTPS) from a raw DNS wire query packet. */
    static int extractQType(byte[] dns) {
        if (dns == null || dns.length < 16) return 1;
        int idx = 12;
        int guard = 0;
        while (idx < dns.length && guard++ < 64) {
            int labelLen = dns[idx++] & 0xFF;
            if (labelLen == 0) break;
            if ((labelLen & 0xC0) != 0) { idx++; break; }
            idx += labelLen;
        }
        if (idx + 2 > dns.length) return 1;
        return ((dns[idx] & 0xFF) << 8) | (dns[idx + 1] & 0xFF);
    }

    /** Builds a zero-IP / NXDOMAIN fast DNS response for blocked ad domains. */
    static byte[] buildBlockedDnsResponse(byte[] req) {
        if (req == null || req.length < 12) return null;
        int qEnd = 12;
        while (qEnd < req.length) {
            int len = req[qEnd++] & 0xFF;
            if (len == 0) break;
            if ((len & 0xC0) != 0) { qEnd++; break; }
            qEnd += len;
        }
        qEnd += 4; // QTYPE (2) + QCLASS (2)
        if (qEnd > req.length) qEnd = req.length;

        byte[] resp = new byte[qEnd];
        System.arraycopy(req, 0, resp, 0, qEnd);
        resp[2] = (byte) ((req[2] & 0x01) | 0x81); // QR=1, RD preserved
        resp[3] = (byte) 0x83; // RA=1, RCODE=3 (NXDOMAIN)
        resp[6] = 0; resp[7] = 0; // ANCOUNT=0
        resp[8] = 0; resp[9] = 0; // NSCOUNT=0
        resp[10] = 0; resp[11] = 0; // ARCOUNT=0
        return resp;
    }

    /** Wraps DNS response payload into a valid IPv4 + UDP reply packet swapping src/dst IP & ports. */
    static byte[] wrapIpv4UdpReply(byte[] reqPacket, int reqIhl, byte[] dnsResp) {
        int totalLen = 20 + 8 + dnsResp.length;
        byte[] out = new byte[totalLen];
        ByteBuffer bb = ByteBuffer.wrap(out);
        out[0] = 0x45; // IPv4, IHL=5
        out[1] = 0x00;
        bb.putShort(2, (short) totalLen);
        bb.putShort(4, (short) (System.nanoTime() & 0xFFFF));
        out[6] = 0x40; out[7] = 0x00; // Don't fragment
        out[8] = 64; // TTL
        out[9] = 17; // UDP
        // Swap src and dst IP
        System.arraycopy(reqPacket, 16, out, 12, 4);
        System.arraycopy(reqPacket, 12, out, 16, 4);
        int ipSum = ipv4Checksum(out, 0, 20);
        bb.putShort(10, (short) ipSum);

        // UDP Header (8 bytes): swap src & dst ports
        out[20] = reqPacket[reqIhl + 2];
        out[21] = reqPacket[reqIhl + 3];
        out[22] = reqPacket[reqIhl];
        out[23] = reqPacket[reqIhl + 1];
        int udpLen = 8 + dnsResp.length;
        bb.putShort(24, (short) udpLen);
        bb.putShort(26, (short) 0); // UDP checksum optional for IPv4
        System.arraycopy(dnsResp, 0, out, 28, dnsResp.length);
        return out;
    }

    private static int ipv4Checksum(byte[] buf, int offset, int len) {
        int sum = 0;
        for (int i = offset; i < offset + len; i += 2) {
            if (i == offset + 10) continue;
            int word = ((buf[i] & 0xFF) << 8) | (buf[i + 1] & 0xFF);
            sum += word;
        }
        while ((sum >> 16) != 0) sum = (sum & 0xFFFF) + (sum >> 16);
        return (~sum) & 0xFFFF;
    }

    private synchronized void stopTunnelOnly() {
        running.set(false);
        if (tunFd != null) {
            try { tunFd.close(); } catch (Throwable ignored) { }
            tunFd = null;
        }
        if (dnsWorkers != null) {
            try { dnsWorkers.shutdownNow(); } catch (Throwable ignored) { }
            dnsWorkers = null;
        }
        if (loopThread != null) {
            try { loopThread.interrupt(); } catch (Throwable ignored) { }
            loopThread = null;
        }
    }

    private synchronized void stopShield() {
        stopTunnelOnly();
        try { stopForeground(true); } catch (Throwable ignored) { }
        DnsShieldManager.notifyListeners();
    }

    @Override public void onRevoke() {
        lastError.set("VPN desactivada por otra app o por el sistema");
        stopShield();
        stopSelf();
    }

    @Override public void onDestroy() {
        stopTunnelOnly();
        DnsShieldManager.notifyListeners();
        super.onDestroy();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Escudo DNS", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Filtro DNS local y bloqueo de anuncios");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification() {
        DnsShieldManager.DnsPreset p = DnsShieldManager.activePreset();
        Intent open = new Intent(this, Home.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Intent stopIn = new Intent(this, NexusDnsVpnService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stopIn, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        return nb.setSmallIcon(R.drawable.ic_shield_check)
            .setContentTitle("Escudo DNS · " + p.shortTitle)
            .setContentText(p.adBlocking ? (DnsShieldManager.blockedToday() + " bloqueados hoy") : p.primaryIp)
            .setContentIntent(pi)
            .addAction(new Notification.Action.Builder(null, "Desactivar", stopPi).build())
            .setOngoing(true)
            .build();
    }
}
