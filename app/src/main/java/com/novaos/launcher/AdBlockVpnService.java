package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * System-wide ad blocker as a local VPN that carries DNS traffic only.
 * Routes to the DNS servers (system ones plus well-known public resolvers)
 * are sent into the TUN; everything else goes direct. Queries for blocked
 * domains get an NXDOMAIN answer, the rest are forwarded upstream through
 * protected sockets. Encrypted DNS (DoH/Private DNS) bypasses this, as it
 * does for every DNS-filter VPN.
 */
public final class AdBlockVpnService extends VpnService {
    private static final String PREFS = "nova_launcher";
    private static final String KEY_BLOCKED_TOTAL = "adblock_blocked_total";

    private static AdBlockVpnService instance;
    private static volatile boolean starting;

    private final AtomicLong sessionBlocked = new AtomicLong();
    private final Object writeLock = new Object();
    private volatile boolean running;
    private ParcelFileDescriptor tun;
    private FileOutputStream tunOut;
    private Thread worker;

    static boolean isRunning() {
        return instance != null || starting;
    }

    static long blockedSession() {
        AdBlockVpnService s = instance;
        return s == null ? 0 : s.sessionBlocked.get();
    }

    static String statusText(Context context) {
        if (!isRunning()) return "Off";
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long total = p.getLong(KEY_BLOCKED_TOTAL, 0) + blockedSession();
        return total > 0 ? "On — " + total + " blocked" : "On";
    }

    static void start(Context context) {
        if (isRunning()) return;
        starting = true;
        try {
            context.startService(new Intent(context, AdBlockVpnService.class));
        } catch (RuntimeException e) {
            starting = false;
        }
    }

    static void stop(Context context) {
        starting = false;
        try {
            context.stopService(new Intent(context, AdBlockVpnService.class));
        } catch (RuntimeException ignored) { }
        AdBlockVpnService s = instance;
        if (s != null) s.shutdown();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        starting = false;
        AdBlockFilter.ensureLoaded(this);
        worker = new Thread(this::runVpn, "adblock-vpn");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onRevoke() {
        shutdown();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        shutdown();
        if (instance == this) instance = null;
        long n = sessionBlocked.get();
        if (n > 0) {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            p.edit().putLong(KEY_BLOCKED_TOTAL, p.getLong(KEY_BLOCKED_TOTAL, 0) + n).apply();
        }
        super.onDestroy();
    }

    private synchronized void shutdown() {
        if (!running && tun == null) return;
        running = false;
        try { if (tunOut != null) tunOut.close(); } catch (IOException ignored) { }
        try { if (tun != null) tun.close(); } catch (IOException ignored) { }
        tunOut = null;
        tun = null;
        if (worker != null) worker.interrupt();
    }

    private void runVpn() {
        running = true;
        List<String> upstreams = upstreamDns();
        Builder builder = new Builder();
        builder.setSession("NOVA AdBlock");
        builder.setMtu(1500);
        try {
            builder.addAddress("10.8.0.2", 32);
            for (String ip : upstreams) {
                try { builder.addRoute(ip, 32); } catch (RuntimeException ignored) { }
            }
            builder.addDnsServer(upstreams.get(0));
        } catch (RuntimeException e) {
            stopSelf();
            return;
        }
        ParcelFileDescriptor fd;
        try {
            fd = builder.establish();
        } catch (RuntimeException e) {
            stopSelf();
            return;
        }
        if (fd == null) {
            stopSelf();
            return;
        }
        synchronized (this) {
            if (!running) {
                try { fd.close(); } catch (IOException ignored) { }
                return;
            }
            tun = fd;
        }
        FileInputStream in;
        FileOutputStream out;
        try {
            in = new FileInputStream(fd.getFileDescriptor());
            out = new FileOutputStream(fd.getFileDescriptor());
        } catch (RuntimeException e) {
            shutdown();
            stopSelf();
            return;
        }
        tunOut = out;
        byte[] buffer = new byte[32767];
        try {
            while (running) {
                int n = in.read(buffer);
                if (n <= 0) break;
                ParsedPacket p = parse(buffer, n);
                if (p == null) continue;
                byte[] packet = new byte[n];
                System.arraycopy(buffer, 0, packet, 0, n);
                if (AdBlockFilter.isBlocked(p.domain)) {
                    sessionBlocked.incrementAndGet();
                    byte[] payload = nxdomainPayload(packet, p);
                    writePacket(buildUdp(packet, p, payload, 0, payload.length));
                } else {
                    Thread t = new Thread(() -> forward(packet, p), "adblock-dns");
                    t.setDaemon(true);
                    t.start();
                }
            }
        } catch (IOException ignored) {
            // TUN closed during shutdown.
        } finally {
            try { in.close(); } catch (IOException ignored) { }
            shutdown();
        }
    }

    private List<String> upstreamDns() {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network network = cm.getActiveNetwork();
                LinkProperties lp = network == null ? null : cm.getLinkProperties(network);
                if (lp != null) {
                    for (InetAddress a : lp.getDnsServers()) {
                        if (a instanceof Inet4Address) out.add(a.getHostAddress());
                    }
                }
            }
        } catch (RuntimeException ignored) { }
        out.add("1.1.1.1");
        out.add("8.8.8.8");
        out.add("9.9.9.9");
        out.add("1.0.0.1");
        out.add("8.8.4.4");
        return new ArrayList<>(out);
    }

    private void forward(byte[] packet, ParsedPacket p) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setSoTimeout(4000);
            if (!protect(socket)) return;
            InetAddress dst = InetAddress.getByAddress(p.dstIp);
            socket.connect(dst, 53);
            int payloadOff = p.ipHeaderLen + 8;
            socket.send(new DatagramPacket(packet, payloadOff, packet.length - payloadOff));
            byte[] resp = new byte[8192];
            DatagramPacket reply = new DatagramPacket(resp, resp.length);
            socket.receive(reply);
            writePacket(buildUdp(packet, p, resp, 0, reply.getLength()));
        } catch (Exception ignored) {
            // Timeout/refused: the app retries its own query.
        } finally {
            if (socket != null) socket.close();
        }
    }

    private void writePacket(byte[] packet) {
        FileOutputStream out = tunOut;
        if (out == null || packet == null) return;
        synchronized (writeLock) {
            try {
                out.write(packet);
                out.flush();
            } catch (IOException ignored) { }
        }
    }

    // ------------------------------------------------------------- packet io

    private static final class ParsedPacket {
        String domain;
        int ipHeaderLen;
        byte[] srcIp = new byte[4];
        byte[] dstIp = new byte[4];
        int srcPort;
    }

    private static int u16(byte[] b, int off) {
        return ((b[off] & 0xff) << 8) | (b[off + 1] & 0xff);
    }

    private static void put16(byte[] b, int off, int v) {
        b[off] = (byte) (v >> 8);
        b[off + 1] = (byte) v;
    }

    /** Returns parsed info for IPv4/UDP packets addressed to port 53, else null. */
    private static ParsedPacket parse(byte[] b, int len) {
        if (len < 20 + 8 + 12) return null;
        if ((b[0] >> 4) != 4) return null;
        int ihl = (b[0] & 0x0f) * 4;
        if (ihl < 20 || len < ihl + 8) return null;
        if (b[9] != 17) return null;
        int frag = u16(b, 6);
        if ((frag & 0x2000) != 0 || (frag & 0x1fff) != 0) return null; // fragmented: drop
        int udpOff = ihl;
        if (u16(b, udpOff + 2) != 53) return null;
        int dnsOff = udpOff + 8;
        if (len < dnsOff + 12) return null;
        StringBuilder name = new StringBuilder();
        int pos = dnsOff + 12;
        while (pos < len) {
            int label = b[pos] & 0xff;
            if (label == 0) break;
            if ((label & 0xc0) != 0 || pos + 1 + label > len) return null;
            if (name.length() > 0) name.append('.');
            name.append(new String(b, pos + 1, label, StandardCharsets.US_ASCII));
            pos += 1 + label;
        }
        if (name.length() == 0) return null;
        ParsedPacket p = new ParsedPacket();
        p.domain = name.toString().toLowerCase(Locale.ROOT);
        p.ipHeaderLen = ihl;
        System.arraycopy(b, 12, p.srcIp, 0, 4);
        System.arraycopy(b, 16, p.dstIp, 0, 4);
        p.srcPort = u16(b, udpOff);
        return p;
    }

    private static byte[] nxdomainPayload(byte[] packet, ParsedPacket p) {
        int off = p.ipHeaderLen + 8;
        int len = packet.length - off;
        byte[] payload = new byte[len];
        System.arraycopy(packet, off, payload, 0, len);
        payload[2] |= (byte) 0x80;                    // QR = response
        payload[3] = (byte) ((payload[3] & 0xf0) | 0x03); // RCODE = NXDOMAIN
        payload[6] = 0;                               // ANCOUNT = 0
        payload[7] = 0;
        return payload;
    }

    /** Builds an IPv4/UDP packet from dst back to src carrying the payload. */
    private static byte[] buildUdp(byte[] orig, ParsedPacket p,
                                   byte[] payload, int off, int len) {
        byte[] out = new byte[20 + 8 + len];
        out[0] = 0x45;
        put16(out, 2, out.length);
        put16(out, 4, (int) (Math.random() * 65535));
        out[8] = 64;
        out[9] = 17;
        System.arraycopy(p.dstIp, 0, out, 12, 4);
        System.arraycopy(p.srcIp, 0, out, 16, 4);
        put16(out, 10, checksum(out, 0, 20));
        put16(out, 20, 53);
        put16(out, 22, p.srcPort);
        put16(out, 24, 8 + len);
        put16(out, 26, 0); // UDP checksum optional on IPv4
        System.arraycopy(payload, off, out, 28, len);
        return out;
    }

    private static int checksum(byte[] b, int off, int len) {
        long sum = 0;
        for (int i = off; i + 1 < off + len; i += 2) {
            sum += ((b[i] & 0xff) << 8) | (b[i + 1] & 0xff);
        }
        if ((len & 1) != 0) sum += (b[off + len - 1] & 0xff) << 8;
        while ((sum >> 16) != 0) sum = (sum & 0xffff) + (sum >> 16);
        return (int) (~sum & 0xffff);
    }
}
