package com.novaos.launcher;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal PeerJS-compatible signaling server on the LAN (port 8931).
 *
 * The PeerJS free cloud (0.peerjs.com) is unreachable or hangs from some
 * networks, which left both receiver and extension stuck at "connecting"
 * forever (no open, no error). This server speaks just enough of the PeerJS
 * wire protocol for the bundled peers: OPEN on connect (ID-TAKEN when the
 * id is busy), relay of OFFER/ANSWER/CANDIDATE/HExx messages to the `dst`
 * peer with `src` stamped in, LEAVE on disconnect. The receiver page gets
 * this endpoint injected as window.NOVA_LAN; the extension takes the same
 * host:port from its popup. Cloud signaling stays the fallback when no LAN
 * endpoint is configured.
 */
final class TabCastSignalServer {
    static final int PORT = 8931;
    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_HEADER = 16384;
    private static final int MAX_FRAME = 1 << 20;

    private final ConcurrentHashMap<String, Conn> byId = new ConcurrentHashMap<>();
    private volatile boolean running;
    private ServerSocket listener;

    synchronized boolean start() {
        if (running) return true;
        try {
            listener = new ServerSocket();
            listener.setReuseAddress(true);
            listener.bind(new java.net.InetSocketAddress(PORT));
        } catch (IOException e) {
            return false;
        }
        running = true;
        Thread t = new Thread(this::acceptLoop, "NovaTabCastSig");
        t.setDaemon(true);
        t.start();
        return true;
    }

    synchronized void stop() {
        running = false;
        if (listener != null) {
            try { listener.close(); } catch (IOException ignored) { }
            listener = null;
        }
        for (Conn c : byId.values()) c.close();
        byId.clear();
    }

    boolean isRunning() { return running; }

    String hostIp(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.getConnectionInfo() != null) {
                int ip = wm.getConnectionInfo().getIpAddress();
                if (ip != 0) {
                    return (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "."
                            + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF);
                }
            }
        } catch (RuntimeException ignored) { }
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && a.isSiteLocalAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (IOException ignored) { }
        return null;
    }

    String endpoint(Context c) {
        String ip = hostIp(c);
        return ip == null ? null : ip + ":" + PORT;
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = listener.accept();
                Thread t = new Thread(() -> handle(s), "NovaTabCastSig-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (!running) return;
            }
        }
    }

    private void handle(Socket socket) {
        Conn conn = null;
        try {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            String header = readHttpHeader(in);
            if (header == null) { socket.close(); return; }
            String id = queryParam(header, "id");
            String key = headerValue(header, "Sec-WebSocket-Key");
            if (id == null || id.isEmpty() || key == null) { socket.close(); return; }
            String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + WS_GUID).getBytes(StandardCharsets.US_ASCII)));
            String resp = "HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
            out.write(resp.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            conn = new Conn(socket, out, id);
            Conn prev = byId.putIfAbsent(id, conn);
            if (prev != null) {
                conn.sendText("{\"type\":\"ID-TAKEN\",\"payload\":{\"msg\":\"ID is taken\"}}");
                conn.close();
                return;
            }
            conn.sendText("{\"type\":\"OPEN\"}");
            readFrames(in, conn);
        } catch (IOException | RuntimeException | java.security.NoSuchAlgorithmException e) {
            // peer went away mid-handshake or mid-stream: normal churn
        } finally {
            if (conn != null) {
                byId.remove(conn.id, conn);
                for (String dst : conn.sentTo) {
                    Conn t = byId.get(dst);
                    if (t != null) {
                        t.sendText("{\"type\":\"LEAVE\",\"src\":\"" + conn.id
                                + "\",\"dst\":\"" + dst + "\"}");
                    }
                }
                conn.close();
            } else {
                try { socket.close(); } catch (IOException ignored) { }
            }
        }
    }

    private void readFrames(InputStream in, Conn conn) throws IOException {
        ByteArrayOutputStream frag = new ByteArrayOutputStream();
        byte[] head = new byte[2];
        while (running) {
            if (!readFully(in, head, 2)) break;
            boolean fin = (head[0] & 0x80) != 0;
            int opcode = head[0] & 0x0F;
            boolean masked = (head[1] & 0x80) != 0;
            long len = head[1] & 0x7F;
            if (len == 126) {
                byte[] b = new byte[2];
                if (!readFully(in, b, 2)) break;
                len = ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);
            } else if (len == 127) {
                byte[] b = new byte[8];
                if (!readFully(in, b, 8)) break;
                len = 0;
                for (byte x : b) len = (len << 8) | (x & 0xFFL);
            }
            if (len < 0 || len > MAX_FRAME) break;
            byte[] mask = null;
            if (masked) {
                mask = new byte[4];
                if (!readFully(in, mask, 4)) break;
            }
            byte[] payload = new byte[(int) len];
            if (len > 0 && !readFully(in, payload, (int) len)) break;
            if (mask != null) {
                for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
            }
            switch (opcode) {
                case 8:
                    return;
                case 9:
                    conn.sendFrame(0xA, payload);
                    break;
                case 0xA:
                    break;
                case 1:
                case 2:
                    frag.reset();
                    frag.write(payload);
                    if (fin) {
                        onMessage(conn, new String(frag.toByteArray(), StandardCharsets.UTF_8));
                    }
                    break;
                case 0:
                    frag.write(payload);
                    if (fin) {
                        onMessage(conn, new String(frag.toByteArray(), StandardCharsets.UTF_8));
                    }
                    break;
                default:
                    break;
            }
        }
    }

    private void onMessage(Conn from, String text) {
        if (text.contains("\"HEARTBEAT\"")) return;
        String dst = jsonStringField(text, "dst");
        if (dst == null || dst.isEmpty()) return;
        Conn target = byId.get(dst);
        if (target == null) return;
        from.sentTo.add(dst);
        String out = text;
        if (!text.contains("\"src\"")) {
            int open = text.indexOf('{');
            if (open >= 0) {
                out = text.substring(0, open + 1) + "\"src\":\"" + from.id + "\"," + text.substring(open + 1);
            }
        }
        target.sendText(out);
    }

    private static String jsonStringField(String text, String field) {
        String needle = "\"" + field + "\"";
        int i = text.indexOf(needle);
        if (i < 0) return null;
        int colon = text.indexOf(':', i + needle.length());
        if (colon < 0) return null;
        int q1 = text.indexOf('"', colon + 1);
        if (q1 < 0) return null;
        int q2 = text.indexOf('"', q1 + 1);
        if (q2 < 0) return null;
        return text.substring(q1 + 1, q2);
    }

    private static String readHttpHeader(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int matched = 0;
        int b;
        byte[] term = {'\r', '\n', '\r', '\n'};
        while ((b = in.read()) != -1) {
            buf.write(b);
            if (buf.size() > MAX_HEADER) return null;
            matched = (b == term[matched]) ? matched + 1 : (b == '\r' ? 1 : 0);
            if (matched == 4) break;
        }
        return new String(buf.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static boolean readFully(InputStream in, byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) return false;
            off += n;
        }
        return true;
    }

    private static String headerValue(String header, String name) {
        for (String line : header.split("\r\n")) {
            int c = line.indexOf(':');
            if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase(name)) {
                return line.substring(c + 1).trim();
            }
        }
        return null;
    }

    private static String queryParam(String header, String name) {
        String first = header.split("\r\n", 2)[0];
        String needle = name + "=";
        int i = first.indexOf(needle);
        if (i < 0) return null;
        int from = i + needle.length();
        int to = from;
        while (to < first.length() && first.charAt(to) != '&' && first.charAt(to) != ' ') to++;
        return first.substring(from, to);
    }

    private static final class Conn {
        final Socket socket;
        final OutputStream out;
        final String id;
        final Set<String> sentTo = Collections.newSetFromMap(new ConcurrentHashMap<>());
        volatile boolean closed;

        Conn(Socket socket, OutputStream out, String id) {
            this.socket = socket;
            this.out = out;
            this.id = id;
        }

        void sendText(String text) {
            sendFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
        }

        void sendFrame(int opcode, byte[] payload) {
            if (closed) return;
            try {
                synchronized (out) {
                    ByteArrayOutputStream h = new ByteArrayOutputStream();
                    h.write(0x80 | opcode);
                    if (payload.length < 126) {
                        h.write(payload.length);
                    } else if (payload.length < 65536) {
                        h.write(126);
                        h.write((payload.length >> 8) & 0xFF);
                        h.write(payload.length & 0xFF);
                    } else {
                        h.write(127);
                        for (int i = 7; i >= 0; i--) h.write((int) ((payload.length >> (8 * i)) & 0xFF));
                    }
                    out.write(h.toByteArray());
                    out.write(payload);
                    out.flush();
                }
            } catch (IOException e) {
                close();
            }
        }

        void close() {
            if (closed) return;
            closed = true;
            try { socket.close(); } catch (IOException ignored) { }
        }
    }
}
