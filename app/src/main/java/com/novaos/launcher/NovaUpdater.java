package com.novaos.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Self-update. CI publishes nova-lite.apk + version.json to the rolling `lite-latest` release.
 * NOVA checks it, downloads a newer build and installs it: silently when Shizuku is available,
 * otherwise through a notification that opens the system installer.
 */
final class NovaUpdater {
    private static final String BASE =
            "https://github.com/morelitojr-creator/nova-launcher/releases/download/lite-latest/";
    private static final String PREFS = "nova_update";
    private static final long THROTTLE_MS = 3L * 60 * 60 * 1000;
    private static final String CHANNEL = "nova_update";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile String state = "";
    private static volatile boolean busy;
    private static Runnable listener;

    private NovaUpdater() { }

    static String state(Context c) {
        if (!state.isEmpty()) return state;
        if (readyCode(c) > 0) return "Version " + readyCode(c) + " ready";
        return "";
    }

    static void setListener(Runnable r) { listener = r; }

    private static void set(String s) {
        state = s;
        Runnable l = listener;
        if (l != null) MAIN.post(l);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int currentCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    static File apkFile(Context c) {
        File dir = c.getExternalFilesDir(null);
        if (dir == null) dir = c.getFilesDir();
        File d = new File(dir, "update");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return new File(d, "nova-lite.apk");
    }

    /** Version code of a downloaded, not yet installed build (0 if none / already installed). */
    static int readyCode(Context c) {
        int vc = prefs(c).getInt("ready", 0);
        if (vc > currentCode(c) && apkFile(c).exists()) return vc;
        return 0;
    }

    static void check(final Context ctx, final boolean force) {
        final Context c = ctx.getApplicationContext();
        if (busy) return;
        if (readyCode(c) > 0) {
            if (force) install(c);
            return;
        }
        long last = prefs(c).getLong("last", 0L);
        if (!force && System.currentTimeMillis() - last < THROTTLE_MS) return;
        busy = true;
        if (force) set("Checking\u2026");
        IO.execute(() -> {
            try {
                String json = readText(BASE + "version.json");
                int remote = new JSONObject(json).getInt("versionCode");
                prefs(c).edit().putLong("last", System.currentTimeMillis()).apply();
                if (remote <= currentCode(c)) {
                    set(force ? "Up to date" : "");
                    return;
                }
                download(c, remote);
            } catch (Throwable t) {
                set(force ? "Update failed" : "");
            } finally {
                busy = false;
            }
        });
    }

    private static String readText(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(20000);
        h.setUseCaches(false);
        try (InputStream in = h.getInputStream()) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }

    private static void download(Context c, int remote) throws Exception {
        File out = apkFile(c);
        File tmp = new File(out.getParentFile(), "nova-lite.part");
        HttpURLConnection h = (HttpURLConnection) new URL(BASE + "nova-lite.apk").openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        long total = h.getContentLengthLong();
        long got = 0;
        int lastPct = -1;
        try (InputStream in = h.getInputStream(); FileOutputStream fo = new FileOutputStream(tmp)) {
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) {
                fo.write(b, 0, n);
                got += n;
                if (total > 0) {
                    int pct = (int) (got * 100 / total);
                    if (pct != lastPct) { lastPct = pct; set("Downloading " + pct + "%"); }
                }
            }
        } finally {
            h.disconnect();
        }
        if (total > 0 && got != total) throw new java.io.IOException("short");
        // sanity: must be our package and newer than what is installed
        PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(tmp.getAbsolutePath(), 0);
        if (pi == null || !c.getPackageName().equals(pi.packageName) || pi.versionCode <= currentCode(c)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new java.io.IOException("bad apk");
        }
        //noinspection ResultOfMethodCallIgnored
        out.delete();
        if (!tmp.renameTo(out)) throw new java.io.IOException("rename");
        prefs(c).edit().putInt("ready", remote).apply();
        set("Version " + remote + " ready");
        MAIN.post(() -> autoInstall(c));
    }

    private static void autoInstall(Context c) {
        if (NovaShizuku.canUse()) {
            install(c);
        } else {
            notifyReady(c);
        }
    }

    /** Installs the downloaded build: silently through the shell if possible, else the system installer. */
    static void install(final Context c) {
        File f = apkFile(c);
        if (!f.exists()) return;
        if (NovaShizuku.canUse()) {
            set("Installing\u2026");
            NovaShizuku.exec(c, "pm install -r " + f.getAbsolutePath(), (ok, out) -> {
                if (ok && out != null && out.contains("Success")) return; // process is replaced
                set("Update failed");
                openInstaller(c, f);
            });
            return;
        }
        openInstaller(c, f);
    }

    private static void openInstaller(Context c, File f) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26 && !c.getPackageManager().canRequestPackageInstalls()) {
                c.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            }
            Uri uri = NovaFileProvider.uriFor(c, f);
            if (uri == null) return;
            Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            c.startActivity(i);
        } catch (RuntimeException ignored) { }
    }

    private static void notifyReady(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT));
            }
            Intent tap = new Intent(c, UpdateInstallActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, 7700, tap, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(c, CHANNEL)
                    .setSmallIcon(R.drawable.ic_download)
                    .setContentTitle("NOVA update ready")
                    .setContentText("Version " + readyCode(c))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(7700, n);
        } catch (RuntimeException ignored) { }
    }
}
