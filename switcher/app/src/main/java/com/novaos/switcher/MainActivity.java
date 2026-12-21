package com.novaos.switcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Executors;

/**
 * TEST version switcher, standalone on purpose: it stays installed no matter
 * which NOVA build (main, Lite, old) is active, so versions can be switched
 * freely from here. Lists test builds served by the dev machine
 * (http://127.0.0.1:8765 over the adb reverse tunnel, ~/nova-versions);
 * tapping one downloads it and opens the system installer.
 * Not part of shipped updates.
 */
public final class MainActivity extends Activity {
    private static final String VERSIONS_URL = "http://127.0.0.1:8765/versions.json";
    private static final String VERSIONS_BASE = "http://127.0.0.1:8765/";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    /** Submits on the IO thread, ignoring the executor once it is shut down. */
    private void postIo(Runnable r) {
        if (IO.isShutdown()) return;
        try {
            IO.execute(r);
        } catch (RejectedExecutionException ignored) {
        }
    }

    private static final int BG = 0xFF0A0B0D;
    private static final int TEXT = 0xFFF2F3F5;
    private static final int DIM = 0xFF9A9FA8;
    private static final int ACCENT = 0xFFFFB224;
    private static final int ACTIVE_SURFACE = 0x2EFFB224;
    private static final int ROW_SURFACE = 0x1CFFFFFF;

    private LinearLayout list;
    private final ArrayList<String[]> versions = new ArrayList<>();
    private String versionStatus = "Not loaded";
    private boolean versionBusy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(18), dp(16), dp(28));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
        if (versions.isEmpty() && !versionBusy) refreshVersions();
    }

    private void build() {
        list.removeAllViews();
        TextView title = text("NOVA Versions", 24f, TEXT, true);
        title.setPadding(dp(4), 0, 0, dp(6));
        list.addView(title);

        row("Refresh versions", versionStatus, !versions.isEmpty(), this::refreshVersions);
        for (final String[] version : versions) {
            row(version[0], version[2], false, () -> downloadVersion(version[0], version[1]));
        }
    }

    private void refreshVersions() {
        if (versionBusy) return;
        versionBusy = true;
        versionStatus = "Loading...";
        build();
        postIo(() -> {
            ArrayList<String[]> parsed = null;
            // The tunnel/server can be briefly down (USB replug, server
            // restart); retry a few times before declaring "Not connected".
            for (int attempt = 0; attempt < 3 && parsed == null; attempt++) {
                try {
                    HttpURLConnection connection =
                            (HttpURLConnection) new URL(VERSIONS_URL).openConnection();
                    connection.setConnectTimeout(5000);
                    connection.setReadTimeout(10000);
                    if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                        throw new IllegalStateException("HTTP " + connection.getResponseCode());
                    }
                    StringBuilder text = new StringBuilder();
                    try (InputStream in = connection.getInputStream()) {
                        byte[] buffer = new byte[8192];
                        int read;
                        while ((read = in.read(buffer)) >= 0) {
                            if (read > 0) text.append(new String(buffer, 0, read, "UTF-8"));
                        }
                    }
                    JSONArray array = new JSONArray(text.toString());
                    parsed = new ArrayList<>();
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject item = array.getJSONObject(i);
                        String label = item.optString("label", item.optString("file", "version"));
                        String file = item.optString("file", "");
                        if (file.isEmpty()) continue;
                        long size = item.optLong("size", 0L);
                        String state = item.optString("package", "") + " " + item.optString("versionName", "");
                        if (size > 0) state += " " + (size / (1024 * 1024)) + "." + ((size / 102400) % 10) + " MB";
                        parsed.add(new String[]{label.trim(), file.trim(), state.trim()});
                    }
                } catch (Exception e) {
                    android.util.Log.e("NovaVersions", "fetch failed (attempt " + attempt + ")", e);
                    try { Thread.sleep(800L << attempt); } catch (InterruptedException ignored) { }
                }
            }
            final ArrayList<String[]> fetched = parsed;
            runOnUiThread(() -> {
                versionBusy = false;
                if (fetched != null) {
                    versions.clear();
                    versions.addAll(fetched);
                    versionStatus = versions.size() + " versions";
                } else {
                    versionStatus = "Not connected";
                }
                build();
            });
        });
    }

    private void downloadVersion(final String label, final String fileName) {
        if (versionBusy) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException | SecurityException ignored) { }
            return;
        }
        versionBusy = true;
        versionStatus = "Downloading " + label;
        build();
        postIo(() -> {
            File outFile = null;
            boolean ok = false;
            // Retry the whole download: tunnel drops mid-transfer are common
            // on flaky USB; a fresh attempt usually completes.
            for (int attempt = 0; attempt < 3 && !ok; attempt++) {
                try {
                    File dir = new File(getFilesDir(), "versions");
                    dir.mkdirs();
                    outFile = new File(dir, fileName);
                    HttpURLConnection connection =
                            (HttpURLConnection) new URL(VERSIONS_BASE + fileName).openConnection();
                    connection.setConnectTimeout(5000);
                    connection.setReadTimeout(30000);
                    if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                        throw new IllegalStateException("HTTP " + connection.getResponseCode());
                    }
                    long total = connection.getContentLengthLong();
                    long done = 0;
                    int lastPercent = -1;
                    try (InputStream in = connection.getInputStream();
                         FileOutputStream out = new FileOutputStream(outFile)) {
                        byte[] buffer = new byte[16384];
                        int read;
                        while ((read = in.read(buffer)) >= 0) {
                            if (read <= 0) continue;
                            out.write(buffer, 0, read);
                            done += read;
                            if (total > 0) {
                                int percent = (int) (done * 100 / total);
                                if (percent >= lastPercent + 10) {
                                    lastPercent = percent;
                                    final String status = "Downloading " + percent + "%";
                                    runOnUiThread(() -> { versionStatus = status; build(); });
                                }
                            }
                        }
                    }
                    ok = true;
                } catch (Exception e) {
                    android.util.Log.e("NovaVersions", "download failed (attempt " + attempt + ")", e);
                    if (outFile != null) outFile.delete();
                    try { Thread.sleep(800L << attempt); } catch (InterruptedException ignored) { }
                }
            }
            final File downloaded = ok ? outFile : null;
            runOnUiThread(() -> {
                versionBusy = false;
                if (downloaded != null) {
                    versionStatus = "Downloaded";
                    build();
                    openInstaller(downloaded);
                } else {
                    versionStatus = "Download failed";
                    build();
                    toast("Can't download " + label);
                }
            });
        });
    }

    private void openInstaller(File apk) {
        Uri uri = FilesProvider.uriFor(this, apk);
        if (uri == null) {
            toast("Can't install this version");
            return;
        }
        Intent install = new Intent(Intent.ACTION_VIEW);
        install.setDataAndType(uri, "application/vnd.android.package-archive");
        install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(install);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast("Can't open installer");
        }
    }

    private void row(String name, String state, boolean on, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        GradientDrawable background = new GradientDrawable();
        background.setColor(on ? ACTIVE_SURFACE : ROW_SURFACE);
        background.setCornerRadius(dp(16));
        row.setBackground(background);
        row.setClickable(true);
        row.setContentDescription(state.isEmpty() ? name : name + ", " + state);
        TextView left = text(name, 15f, TEXT, true);
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!state.isEmpty()) {
            TextView right = text(state, 12f, on ? ACCENT : DIM, false);
            right.setGravity(Gravity.END);
            row.addView(right);
        }
        row.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        list.addView(row, lp);
    }

    private TextView text(String value, float sp, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (strong) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        IO.shutdownNow();
        super.onDestroy();
    }
}
