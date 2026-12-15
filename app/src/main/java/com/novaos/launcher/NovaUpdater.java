package com.novaos.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Self-update from the rolling GitHub release (public repo, no USB needed):
 *  checks version.json on launch (throttled), auto-downloads a newer APK in
 *  the background, then offers it in Settings > Updates. Android still
 *  requires the user's tap in the system installer (and the one-time
 *  "install unknown apps" grant); everything up to that tap is automatic.
 *  State texts are real states only. */
public final class NovaUpdater {
    private static final String VERSION_JSON_URL =
            "https://github.com/morelitojr-creator/nova-launcher"
                    + "/releases/download/latest/version.json";
    private static final String APK_URL =
            "https://github.com/morelitojr-creator/nova-launcher"
                    + "/releases/download/latest/nova-launcher.apk";
    private static final long CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L;
    private static final String KEY_LAST_CHECK = "update_last_check";
    private static final String KEY_READY_VERSION = "update_ready_version";
    private static final String KEY_STATE = "update_state";
    private static final String CHANNEL_ID = "nova_updates";

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static volatile boolean checking;
    private static volatile boolean downloading;
    private static volatile int downloadPercent;
    private static volatile Runnable stateListener;

    private NovaUpdater() { }

    public static void setStateListener(Runnable listener) {
        stateListener = listener;
    }

    private static void notifyStateChanged() {
        Runnable listener = stateListener;
        if (listener != null) listener.run();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE);
    }

    /** Automatic check on launcher start (throttled; silent on failure). */
    public static void checkIfNeeded(Context context) {
        Context app = context.getApplicationContext();
        long last = prefs(app).getLong(KEY_LAST_CHECK, 0L);
        if (last > 0 && System.currentTimeMillis() - last < CHECK_INTERVAL_MS) return;
        check(app, false);
    }

    /** Manual or automatic check. Finds a newer build -> downloads it now. */
    public static void check(Context context, boolean manual) {
        final Context app = context.getApplicationContext();
        if (checking || downloading) return;
        checking = true;
        setState(app, "checking");
        IO.execute(() -> {
            int remote = -1;
            try {
                // Cache-buster: release assets are replaced in place and the
                // CDN can serve a stale version.json for minutes otherwise.
                String json = fetchText(VERSION_JSON_URL
                        + "?t=" + System.currentTimeMillis());
                if (json != null) {
                    remote = new JSONObject(json).optInt("versionCode", -1);
                }
            } catch (Exception ignored) { }
            checking = false;
            if (remote < 0) {
                // No throttle stamp on failure: next launch retries.
                if (manual) setState(app, "error");
                else setState(app, "idle");
                return;
            }
            prefs(app).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply();
            if (remote > BuildConfig.VERSION_CODE) {
                startDownload(app, remote);
            } else {
                // Clear a stale ready marker for this same build.
                prefs(app).edit().putInt(KEY_READY_VERSION, 0).apply();
                setState(app, "up-to-date");
            }
        });
    }

    private static void startDownload(Context app, int remoteVersion) {
        if (downloading) return;
        downloading = true;
        downloadPercent = 0;
        setState(app, "downloading");
        IO.execute(() -> {
            File outFile = apkFile(app, remoteVersion);
            File part = new File(outFile.getParentFile(), outFile.getName() + ".part");
            boolean ok = false;
            HttpURLConnection conn = null;
            try {
                if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();
                conn = (HttpURLConnection) new URL(APK_URL
                        + "?t=" + System.currentTimeMillis()).openConnection();
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "NovaLauncher/" + BuildConfig.VERSION_NAME);
                int code = conn.getResponseCode();
                if (code == 200) {
                    long total = conn.getContentLengthLong();
                    try (InputStream in = conn.getInputStream();
                         OutputStream out = new FileOutputStream(part)) {
                        byte[] buf = new byte[65536];
                        long done = 0;
                        int r;
                        while ((r = in.read(buf)) >= 0) {
                            out.write(buf, 0, r);
                            done += r;
                            if (total > 0) {
                                int pct = (int) (done * 100 / total);
                                if (pct != downloadPercent) {
                                    downloadPercent = pct;
                                    notifyStateChanged();
                                }
                            }
                        }
                    }
                    ok = part.length() > 0;
                }
            } catch (Exception ignored) {
                ok = false;
            } finally {
                if (conn != null) conn.disconnect();
            }
            if (ok && !part.renameTo(outFile)) {
                ok = outFile.exists() && outFile.length() == part.length();
                if (!ok && outFile.exists()) outFile.delete();
            }
            if (ok) ok = verifyApk(app, outFile, remoteVersion);
            downloading = false;
            if (ok) {
                prefs(app).edit().putInt(KEY_READY_VERSION, remoteVersion).apply();
                setState(app, "ready");
                notifyUpdateReady(app, remoteVersion);
            } else {
                part.delete();
                outFile.delete();
                setState(app, "error");
            }
        });
    }

    private static boolean verifyApk(Context app, File apk, int expectedVersion) {
        try {
            PackageManager pm = app.getPackageManager();
            android.content.pm.PackageInfo info = pm.getPackageArchiveInfo(
                    apk.getAbsolutePath(), 0);
            // >= tolerates CDN skew where the json still shows the previous
            // build while the APK asset already carries the newer one. A
            // lagging APK (older than advertised) still fails verification.
            return info != null
                    && app.getPackageName().equals(info.packageName)
                    && info.versionCode >= expectedVersion;
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static File apkFile(Context context, int version) {
        return new File(new File(context.getCacheDir(), "updates"),
                "nova-launcher-" + version + ".apk");
    }

    public static File readyApkFile(Context context) {
        int version = prefs(context).getInt(KEY_READY_VERSION, 0);
        if (version <= 0) return null;
        File f = apkFile(context, version);
        return f.exists() ? f : null;
    }

    /** Subtitle for the Settings > Updates row: real state only. */
    public static String stateSubtitle(Context context) {
        if (readyApkFile(context) != null) {
            return "Version " + prefs(context).getInt(KEY_READY_VERSION, 0)
                    + " ready to install";
        }
        if (downloading) return "Downloading " + downloadPercent + "%";
        String state = prefs(context).getString(KEY_STATE, "idle");
        if ("checking".equals(state)) return "Checking…";
        if ("downloading".equals(state)) return "Downloading " + downloadPercent + "%";
        if ("error".equals(state)) return "Update failed";
        if ("up-to-date".equals(state)) return "Up to date";
        return "";
    }

    public static boolean isReady(Context context) {
        return readyApkFile(context) != null;
    }

    public static boolean isBusy() {
        return checking || downloading;
    }

    private static void setState(Context app, String state) {
        prefs(app).edit().putString(KEY_STATE, state).apply();
        notifyStateChanged();
    }

    /** Opens the system installer for the downloaded APK (asks for the
     *  one-time unknown-apps grant first when Android requires it). */
    public static void openInstaller(Context context) {
        File apk = readyApkFile(context);
        if (apk == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !context.getPackageManager().canRequestPackageInstalls()) {
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.getPackageName()));
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(settings);
            return;
        }
        Uri uri = Uri.parse("content://" + UpdateApkProvider.AUTHORITY + "/" + apk.getName());
        Intent install = new Intent(Intent.ACTION_VIEW);
        install.setDataAndType(uri, "application/vnd.android.package-archive");
        install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(install);
    }

    private static void notifyUpdateReady(Context app, int version) {
        try {
            NotificationManager nm =
                    (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID, "Updates", NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(channel);
            }
            Intent open = new Intent(app, HomeActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            open.putExtra(HomeActivity.EXTRA_OPEN_UPDATE_INSTALLER, true);
            PendingIntent pi = PendingIntent.getActivity(
                    app, 0, open, PendingIntent.FLAG_UPDATE_CURRENT);
            Notification note = new Notification.Builder(app, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("NOVA update ready")
                    .setContentText("Version " + version + " downloaded. Tap to install.")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(9101, note);
        } catch (RuntimeException ignored) { }
    }

    private static String fetchText(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("User-Agent", "NovaLauncher/" + BuildConfig.VERSION_NAME);
        try {
            if (conn.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buf = new char[4096];
                int r;
                while ((r = reader.read(buf)) >= 0) {
                    sb.append(buf, 0, r);
                    if (sb.length() > 65536) break;
                }
            }
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }
}
