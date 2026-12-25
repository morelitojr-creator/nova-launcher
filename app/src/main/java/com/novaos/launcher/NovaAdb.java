package com.novaos.launcher;

import android.content.Context;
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
import sun.security.x509.AlgorithmId;
import sun.security.x509.CertificateAlgorithmId;
import sun.security.x509.CertificateExtensions;
import sun.security.x509.CertificateIssuerName;
import sun.security.x509.CertificateSerialNumber;
import sun.security.x509.CertificateSubjectName;
import sun.security.x509.CertificateValidity;
import sun.security.x509.CertificateVersion;
import sun.security.x509.CertificateX509Key;
import sun.security.x509.KeyIdentifier;
import sun.security.x509.SubjectKeyIdentifierExtension;
import sun.security.x509.X500Name;
import sun.security.x509.X509CertImpl;
import sun.security.x509.X509CertInfo;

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

    private static long lastAuto;

    /** Quietly re-connects after the app/process restarts, when already paired. */
    static void autoReconnect(Context c) {
        if (connected() || !paired(c)) return;
        long now = System.currentTimeMillis();
        if (now - lastAuto < 30000L) return;
        lastAuto = now;
        connect(c, 0, null);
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
                if (ok) app.getSharedPreferences("nova_adb", Context.MODE_PRIVATE)
                        .edit().putBoolean("paired", true).apply();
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
                ok = manualPort > 0 ? m.connectTls("127.0.0.1", manualPort)
                        : m.autoConnect(app, 10000L);
                connected = ok;
                msg = ok ? "Connected" : "Couldn't connect";
                if (ok) startShizukuIfPresent(app);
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
            String subject = "CN=NOVA";
            long now = System.currentTimeMillis();
            Date from = new Date(now), to = new Date(now + 3650L * 24 * 3600 * 1000);
            CertificateExtensions ext = new CertificateExtensions();
            ext.set("SubjectKeyIdentifier", new SubjectKeyIdentifierExtension(
                    new KeyIdentifier(kp.getPublic()).getIdentifier()));
            X500Name name = new X500Name(subject);
            X509CertInfo info = new X509CertInfo();
            info.set("version", new CertificateVersion(2));
            info.set("serialNumber", new CertificateSerialNumber(new BigInteger(64, new SecureRandom())));
            info.set("algorithmID", new CertificateAlgorithmId(AlgorithmId.get("SHA512withRSA")));
            info.set("subject", new CertificateSubjectName(name));
            info.set("key", new CertificateX509Key(kp.getPublic()));
            info.set("validity", new CertificateValidity(from, to));
            info.set("issuer", new CertificateIssuerName(name));
            info.set("extensions", ext);
            X509CertImpl cert = new X509CertImpl(info);
            cert.sign(kp.getPrivate(), "SHA512withRSA");
            return cert;
        }
    }
}
