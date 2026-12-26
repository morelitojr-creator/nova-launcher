package com.novaos.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;

/**
 * Built-in wireless-debugging ADB client. Pairs once with the pairing code, then
 * connects to the phone's own adbd over TLS and runs shell commands, so NOVA
 * gets shell access without a separate Shizuku app.
 */
final class NovaAdb {
    interface Done { void done(boolean ok, String message); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static Manager manager;
    private static volatile boolean connected;
    private static volatile String lastError = "";

    private NovaAdb() { }

    static boolean connected() {
        try { return connected && manager != null && manager.isConnected(); }
        catch (Throwable t) { return false; }
    }

    static String lastError() { return lastError; }

    private static volatile long armedUntil;

    static void arm() { armedUntil = System.currentTimeMillis() + 120000L; }
    static void disarm() { armedUntil = 0L; }
    static boolean armed() { return System.currentTimeMillis() < armedUntil; }

    private static volatile int pairingPort = -1;
    private static NsdManager.DiscoveryListener discovery;
    static final String ACTION_PAIR = "com.novaos.lite.ADB_PAIR_CODE";
    private static final String CHANNEL = "nova_adb";

    interface PortListener { void onPort(int port); }

    static int pairingPort() { return pairingPort; }

    /** Finds the pairing port by itself (mDNS) so only the 6 digit code is typed. */
    static void startDiscovery(final Context c, final PortListener l) {
        final Context app = c.getApplicationContext();
        if (discovery != null) return;
        final NsdManager nsd = (NsdManager) app.getSystemService(Context.NSD_SERVICE);
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int e) { discovery = null; }
            @Override public void onStopDiscoveryFailed(String t, int e) { }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onServiceLost(NsdServiceInfo i) { pairingPort = -1; }
            @Override public void onServiceFound(NsdServiceInfo info) {
                nsd.resolveService(info, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo i, int e) { }
                    @Override public void onServiceResolved(NsdServiceInfo i) {
                        pairingPort = i.getPort();
                        MAIN.post(() -> {
                            postCodeNotification(app);
                            if (l != null) l.onPort(pairingPort);
                        });
                    }
                });
            }
        };
        try {
            nsd.discoverServices("_adb-tls-pairing._tcp", NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (RuntimeException e) {
            discovery = null;
        }
    }

    static void stopDiscovery(Context c) {
        if (discovery == null) return;
        try {
            ((NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE))
                    .stopServiceDiscovery(discovery);
        } catch (RuntimeException ignored) { }
        discovery = null;
    }

    /** Notification with a text box so the code can be typed while the pairing dialog is open. */
    static void postCodeNotification(Context c) {
        if (paired(c) && connected()) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Debugging",
                    NotificationManager.IMPORTANCE_HIGH));
        }
        RemoteInput ri = new RemoteInput.Builder("code").setLabel("Pairing code").build();
        PendingIntent pi = PendingIntent.getBroadcast(c, 91,
                new Intent(ACTION_PAIR).setPackage(c.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        Notification.Action act = new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_tools),
                "Enter code", pi).addRemoteInput(ri).build();
        nm.notify(9100, new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_tools).setContentTitle("Pairing")
                .addAction(act).setOngoing(true).build());
    }

    static void clearNotification(Context c) {
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(9100);
    }

    private static long lastAuto;

    /** Quietly re-connects after the app/process restarts, when already paired. */
    private static volatile boolean ensuring;

    private static boolean canWriteSecure(Context c) {
        return c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private static void setWifiAdb(Context c, boolean on) {
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            if (on) android.provider.Settings.Global.putInt(cr, "adb_enabled", 1);
            android.provider.Settings.Global.putInt(cr, "adb_wifi_enabled", on ? 1 : 0);
        } catch (RuntimeException ignored) { }
    }

    /**
     * Makes sure the built-in connection is up without any user action: switches wireless debugging
     * on itself (WRITE_SECURE_SETTINGS, granted once during pairing), finds the port and connects.
     * A fresh toggle gives adbd a fresh port, so a failed attempt retries after toggling.
     */
    static void ensure(Context c, Done cb) {
        final Context app = c.getApplicationContext();
        if (connected()) { if (cb != null) MAIN.post(() -> cb.done(true, "Connected")); return; }
        if (!paired(app)) { if (cb != null) MAIN.post(() -> cb.done(false, "Not paired")); return; }
        if (ensuring) { if (cb != null) MAIN.postDelayed(() -> cb.done(connected(), connected() ? "Connected" : "Busy"), 8000L); return; }
        ensuring = true;
        IO.execute(() -> {
            boolean ok = false;
            try {
                Manager m = mgr(app);
                m.setTimeout(8, TimeUnit.SECONDS);
                boolean secure = canWriteSecure(app);
                for (int attempt = 0; attempt < 3 && !ok; attempt++) {
                    if (secure) {
                        if (attempt > 0) { setWifiAdb(app, false); Thread.sleep(700); }
                        setWifiAdb(app, true);
                        Thread.sleep(attempt == 0 ? 1200 : 1800);
                    }
                    try { ok = m.autoConnect(app, 8000L); } catch (Throwable t) { lastError = String.valueOf(t); }
                    if (!secure) break;
                }
                connected = ok;
                if (ok) {
                    clearNotification(app);
                    try { shellBlocking("pm grant " + app.getPackageName()
                            + " android.permission.WRITE_SECURE_SETTINGS"); } catch (Throwable ignored) { }
                }
            } catch (Throwable t) {
                lastError = String.valueOf(t);
                connected = false;
            } finally {
                ensuring = false;
            }
            final boolean fOk = ok;
            if (cb != null) MAIN.post(() -> cb.done(fOk, fOk ? "Connected" : "Couldn't connect"));
        });
    }

    static void autoReconnect(Context c) {
        if (connected() || !paired(c)) return;
        long now = System.currentTimeMillis();
        if (now - lastAuto < 20000L) return;
        lastAuto = now;
        ensure(c, null);
    }

    static boolean paired(Context c) {
        return c.getSharedPreferences("nova_adb", Context.MODE_PRIVATE).getBoolean("paired", false);
    }

    private static synchronized Manager mgr(Context c) throws Exception {
        if (manager == null) manager = new Manager(c.getApplicationContext());
        return manager;
    }

    /** Pair with the pairing port + 6 digit code shown in Wireless debugging. */
    static void pair(Context c, int port, String code, Done cb) {
        final Context app = c.getApplicationContext();
        IO.execute(() -> {
            boolean ok = false; String msg;
            try {
                ok = mgr(app).pair("127.0.0.1", port, code);
                if (ok) {
                    app.getSharedPreferences("nova_adb", Context.MODE_PRIVATE)
                            .edit().putBoolean("paired", true).apply();
                    stopDiscovery(app);
                }
                msg = ok ? "Paired" : "Pairing failed";
            } catch (Throwable t) {
                msg = "Pairing failed";
                lastError = String.valueOf(t);
            }
            final boolean fOk = ok; final String fMsg = msg;
            if (cb != null) MAIN.post(() -> cb.done(fOk, fMsg));
        });
    }

    /** Connect to this phone's adbd (finds the wireless-debugging port itself). */
    static void connect(Context c, int manualPort, Done cb) {
        final Context app = c.getApplicationContext();
        IO.execute(() -> {
            boolean ok = false; String msg;
            try {
                Manager m = mgr(app);
                m.setTimeout(10, TimeUnit.SECONDS);
                ok = manualPort > 0 ? m.connect("127.0.0.1", manualPort)
                        : m.autoConnect(app, 10000L);
                connected = ok;
                msg = ok ? "Connected" : "Couldn't connect";
                if (ok) {
                    clearNotification(app);
                    // One-time self-grant so wireless debugging can be switched on automatically later.
                    try { shellBlocking("pm grant " + app.getPackageName()
                            + " android.permission.WRITE_SECURE_SETTINGS"); } catch (Throwable ignored) { }
                    startShizukuIfPresent(app);
                }
            } catch (Throwable t) {
                msg = "Couldn't connect";
                lastError = String.valueOf(t);
                connected = false;
            }
            final boolean fOk = ok; final String fMsg = msg;
            if (cb != null) MAIN.post(() -> cb.done(fOk, fMsg));
        });
    }

    /** Runs a shell command. Output ends with exit=N like the Shizuku path. */
    static void exec(String command, NovaShizuku.Callback cb) {
        IO.execute(() -> {
            String out; boolean ok = false;
            try {
                out = shellBlocking(command);
                ok = true;
            } catch (Throwable t) {
                out = "error: " + t.getClass().getSimpleName();
                connected = false;
            }
            final String fOut = out; final boolean fOk = ok;
            if (cb != null) MAIN.post(() -> cb.done(fOk, fOut));
        });
    }

    private static String shellBlocking(String command) throws Exception {
        AdbStream stream = manager.openStream("shell:" + command + "; echo exit=$?");
        InputStream in = stream.openInputStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[4096];
        int n;
        while ((n = in.read(b)) > 0) {
            if (buf.size() < 64 * 1024) buf.write(b, 0, n);
        }
        try { stream.close(); } catch (Throwable ignored) { }
        return buf.toString("UTF-8").trim();
    }

    private static void startShizukuIfPresent(Context c) {
        try {
            c.getPackageManager().getPackageInfo("moe.shizuku.privileged.api", 0);
            shellBlocking("sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh");
        } catch (Throwable ignored) { }
    }

    /** Keys and certificate persist, so pairing survives restarts of the app. */
    private static final class Manager extends AbsAdbConnectionManager {
        private final PrivateKey privateKey;
        private final Certificate certificate;

        Manager(Context c) throws Exception {
            SharedPreferences sp = c.getSharedPreferences("nova_adb", Context.MODE_PRIVATE);
            String k = sp.getString("key", null), cert = sp.getString("cert", null);
            PrivateKey pk = null; Certificate ce = null;
            if (k != null && cert != null) {
                try {
                    pk = KeyFactory.getInstance("RSA").generatePrivate(
                            new PKCS8EncodedKeySpec(Base64.decode(k, Base64.NO_WRAP)));
                    ce = CertificateFactory.getInstance("X.509").generateCertificate(
                            new ByteArrayInputStream(Base64.decode(cert, Base64.NO_WRAP)));
                } catch (Throwable ignored) { pk = null; ce = null; }
            }
            if (pk == null || ce == null) {
                KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
                gen.initialize(2048, new SecureRandom());
                KeyPair kp = gen.generateKeyPair();
                pk = kp.getPrivate();
                ce = selfSigned(kp);
                sp.edit().putString("key", Base64.encodeToString(pk.getEncoded(), Base64.NO_WRAP))
                        .putString("cert", Base64.encodeToString(ce.getEncoded(), Base64.NO_WRAP))
                        .apply();
            }
            privateKey = pk;
            certificate = ce;
            setApi(android.os.Build.VERSION.SDK_INT);
        }

        @Override public PrivateKey getPrivateKey() { return privateKey; }
        @Override public Certificate getCertificate() { return certificate; }
        @Override public String getDeviceName() { return "NOVA"; }

        private static Certificate selfSigned(KeyPair kp) throws Exception {
            byte[] sigAlg = der(0x30, cat(der(0x06, new byte[]{0x2A, (byte) 0x86, 0x48, (byte) 0x86,
                    (byte) 0xF7, 0x0D, 0x01, 0x01, 0x0B}), new byte[]{0x05, 0x00}));
            byte[] cn = der(0x30, der(0x31, der(0x30, cat(
                    der(0x06, new byte[]{0x55, 0x04, 0x03}),
                    der(0x0C, "NOVA".getBytes("UTF-8"))))));
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyMMddHHmmss'Z'",
                    java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            long now = System.currentTimeMillis();
            byte[] validity = der(0x30, cat(
                    der(0x17, f.format(new Date(now - 86400000L)).getBytes("US-ASCII")),
                    der(0x17, f.format(new Date(now + 3000L * 24 * 3600 * 1000)).getBytes("US-ASCII"))));
            byte[] serial = der(0x02, new BigInteger(63, new SecureRandom()).add(BigInteger.ONE).toByteArray());
            byte[] tbs = der(0x30, cat(new byte[]{(byte) 0xA0, 0x03, 0x02, 0x01, 0x02},
                    serial, sigAlg, cn, validity, cn, kp.getPublic().getEncoded()));
            java.security.Signature sg = java.security.Signature.getInstance("SHA256withRSA");
            sg.initSign(kp.getPrivate());
            sg.update(tbs);
            byte[] sig = sg.sign();
            byte[] bits = new byte[sig.length + 1];
            System.arraycopy(sig, 0, bits, 1, sig.length);
            byte[] cert = der(0x30, cat(tbs, sigAlg, der(0x03, bits)));
            return CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(cert));
        }

        private static byte[] cat(byte[]... parts) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            for (byte[] p : parts) o.write(p, 0, p.length);
            return o.toByteArray();
        }

        private static byte[] der(int tag, byte[] body) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(tag);
            int n = body.length;
            if (n < 128) o.write(n);
            else if (n < 256) { o.write(0x81); o.write(n); }
            else { o.write(0x82); o.write(n >> 8); o.write(n & 0xFF); }
            o.write(body, 0, n);
            return o.toByteArray();
        }
    }
}
