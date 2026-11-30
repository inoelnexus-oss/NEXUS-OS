package me.champdev.weblock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lightweight DNS-only Local VpnService Shield for NEXUS OS.
 * Routes ONLY virtual DNS 10.88.0.1/32 through TUN so streaming/downloads keep 100% native speed.
 * Intercepts UDP/53 DNS queries, blocks ad/tracker domains in <0.1ms via AdBlock, and forwards
 * clean queries over a protected socket to the user's selected DNS (AdGuard, Cloudflare, Google, Quad9, etc.).
 */
public class NexusDnsVpnService extends VpnService {
    static final String ACTION_START = "me.champdev.weblock.DNS_VPN_START";
    static final String ACTION_STOP = "me.champdev.weblock.DNS_VPN_STOP";
    private static final String CHANNEL_ID = "nexus_dns_shield";
    private static final int NOTIF_ID = 4401;

    static final AtomicBoolean running = new AtomicBoolean(false);
    static final AtomicLong queriesTotal = new AtomicLong(0L);
    static final AtomicLong blockedTotal = new AtomicLong(0L);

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
        try {
            ensureChannel();
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, n);
            }

            Builder b = new Builder();
            b.setSession("NEXUS DNS Shield (" + DnsShieldManager.activePreset().title + ")");
            b.setMtu(1500);
            b.addAddress("10.88.0.2", 32);
            b.addDnsServer("10.88.0.1");
            // Route ONLY the virtual DNS endpoint through TUN so video/downloads keep 100% raw link speed
            b.addRoute("10.88.0.1", 32);
            try { b.addDisallowedApplication(getPackageName()); } catch (Throwable ignored) { }

            tunFd = b.establish();
            if (tunFd == null) {
                running.set(false);
                stopSelf();
                return;
            }
            running.set(true);
            dnsWorkers = Executors.newFixedThreadPool(4);
            loopThread = new Thread(this::runTunLoop, "nexus-dns-tun");
            loopThread.start();
            DnsShieldManager.notifyListeners();
        } catch (Throwable t) {
            running.set(false);
            DnsShieldManager.notifyListeners();
            stopSelf();
        }
    }

    private void runTunLoop() {
        if (tunFd == null) return;
        FileInputStream in = new FileInputStream(tunFd.getFileDescriptor());
        final FileOutputStream out = new FileOutputStream(tunFd.getFileDescriptor());
        final Object writeLock = new Object();
        byte[] packet = new byte[4096];

        while (running.get() && tunFd != null) {
            try {
                int len = in.read(packet);
                if (len <= 0) continue;
                if (len < 28) continue;
                int ver = (packet[0] >> 4) & 0xF;
                if (ver != 4) continue;
                int ihl = (packet[0] & 0xF) * 4;
                int proto = packet[9] & 0xFF;
                if (proto != 17 || len < ihl + 8) continue; // UDP only

                int dstPort = ((packet[ihl + 2] & 0xFF) << 8) | (packet[ihl + 3] & 0xFF);
                if (dstPort != 53) continue;

                final byte[] reqCopy = new byte[len];
                System.arraycopy(packet, 0, reqCopy, 0, len);

                dnsWorkers.execute(() -> handleDnsPacket(reqCopy, out, writeLock));
            } catch (Throwable t) {
                if (!running.get()) break;
            }
        }
    }

    private void handleDnsPacket(byte[] reqPacket, FileOutputStream tunOut, Object writeLock) {
        try {
            int ihl = (reqPacket[0] & 0xF) * 4;
            int udpLen = ((reqPacket[ihl + 4] & 0xFF) << 8) | (reqPacket[ihl + 5] & 0xFF);
            int dnsOffset = ihl + 8;
            int dnsLen = Math.min(reqPacket.length - dnsOffset, Math.max(0, udpLen - 8));
            if (dnsLen < 12) return;

            byte[] dnsReq = new byte[dnsLen];
            System.arraycopy(reqPacket, dnsOffset, dnsReq, 0, dnsLen);
            queriesTotal.incrementAndGet();

            String qname = extractQName(dnsReq);
            DnsShieldManager.DnsPreset preset = DnsShieldManager.activePreset();
            boolean shouldBlock = (preset.adBlocking || AdBlock.enabled()) && !qname.isEmpty() && AdBlock.blocked(qname);

            byte[] dnsResp;
            if (shouldBlock) {
                blockedTotal.incrementAndGet();
                DnsShieldManager.incrementBlockedToday();
                dnsResp = buildBlockedDnsResponse(dnsReq);
            } else {
                dnsResp = forwardDnsUdp(dnsReq, preset.primaryIp, preset.secondaryIp);
            }
            if (dnsResp == null || dnsResp.length < 12) return;

            byte[] ipReply = wrapIpv4UdpReply(reqPacket, ihl, dnsResp);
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
                sock.setSoTimeout(3500);
                InetAddress addr = InetAddress.getByName(ip);
                sock.send(new DatagramPacket(dnsReq, dnsReq.length, addr, 53));
                byte[] buf = new byte[1500];
                DatagramPacket resp = new DatagramPacket(buf, buf.length);
                sock.receive(resp);
                byte[] out = new byte[resp.getLength()];
                System.arraycopy(buf, 0, out, 0, out.length);
                return out;
            } catch (Throwable ignored) { }
        }
        return null;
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

    /** Builds a zero-IP / NXDOMAIN-style fast DNS response for blocked ad domains. */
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

        // Return RCODE=3 (NXDOMAIN) immediately — cleanest universal ad block in <0.1ms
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
        // IPv4 Header (20 bytes)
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
        bb.putShort(26, (short) 0); // UDP checksum optional for IPv4, 0 = disabled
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

    @Override public void onDestroy() {
        stopTunnelOnly();
        DnsShieldManager.notifyListeners();
        super.onDestroy();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Escudo DNS / Anti-Anuncios", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Mantiene activo el filtro DNS automático de NEXUS OS");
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
            .setContentTitle("Escudo VPN · " + p.title)
            .setContentText(p.adBlocking ? "Bloqueo de anuncios activo (" + DnsShieldManager.blockedToday() + " bloqueados)" : "DNS activo: " + p.primaryIp)
            .setContentIntent(pi)
            .addAction(new Notification.Action.Builder(null, "Desactivar", stopPi).build())
            .setOngoing(true)
            .build();
    }
}
