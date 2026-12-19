package com.novaos.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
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
import java.util.concurrent.Executors;

/**
 * NOVA Lite setup screen. Lite is the full launcher + keyboard build installed
 * side-by-side as com.novaos.lite; this page turns on navigation, the Dynamic
 * Island, Quick Controls and the keyboard, holds their settings, and carries the
 * TEST version switcher (download/install any listed test build; test-only,
 * not part of shipped updates).
 */
public final class LiteActivity extends Activity {
    private static final String NAV = "nova-navigation";
    // Test version switcher: served by the dev machine over adb reverse
    // (adb reverse tcp:8765 tcp:8765 + http.server on ~/nova-versions).
    private static final String VERSIONS_URL = "http://127.0.0.1:8765/versions.json";
    private static final String VERSIONS_BASE = "http://127.0.0.1:8765/";
    private static final ExecutorService VERSION_IO = Executors.newSingleThreadExecutor();

    private LinearLayout list;
    private final ArrayList<String[]> versions = new ArrayList<>();
    private String versionStatus = "Not loaded";
    private boolean versionBusy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(NovaTheme.BG);
        scroll.setFillViewport(true);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(18), dp(16), dp(28));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        NovaShizuku.init(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Bring the overlays back if the system dropped them while this page was closed.
        if (getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false)
                && Settings.canDrawOverlays(this)) {
            IslandOverlayService.start(this);
            IslandKeepAliveJobService.schedule(this);
        }
        if (notificationAccess() && !DynamicIslandService.isConnected()) {
            DynamicIslandService.ensureConnected(this);
        }
        NavGuardService.start(this);
        build();
    }

    // ------------------------------------------------------------------ page

    private void build() {
        list.removeAllViews();
        TextView title = text("NOVA Lite", 24f, NovaTheme.TEXT, true);
        title.setPadding(dp(4), 0, 0, dp(6));
        list.addView(title);

        section("TOOLS");
        row("Quick Controls", "Open", false, () -> {
            Intent i = new Intent(this, QuickControlsActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { startActivity(i); } catch (RuntimeException e) { toast("Can't open Quick Controls"); }
        });
        boolean overlay = Settings.canDrawOverlays(this);
        row("Optimizer", overlay ? "Open" : "Needs overlay permission", false, () -> {
            if (!Settings.canDrawOverlays(this)) { openOverlayPermission(); return; }
            FloatToolsService.openTool(this, "optimizer");
        });
        row("Shizuku access", NovaShizuku.status(this), NovaShizuku.granted(), () ->
                NovaShizuku.request(this, this::build));

        section("SETUP");
        final boolean imeOn = imeEnabled();
        final boolean imeDefault = imeDefault();
        row("NOVA Keys", imeDefault ? "Active" : imeOn ? "Enabled" : "Off", imeDefault, () -> {
            if (!imeEnabled()) {
                openSettings(Settings.ACTION_INPUT_METHOD_SETTINGS);
            } else {
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showInputMethodPicker();
            }
        });
        boolean nav = navEnabled();
        row("Navigation bar", nav ? "On" : "Off", nav, () -> openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        boolean wish = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false);
        row("Dynamic Island", !overlay ? "Needs overlay permission" : wish ? "On" : "Off",
                wish && overlay, this::toggleIsland);
        final boolean solid = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean("island_solid", true);
        row("Solid island", solid ? "On" : "Off", solid, () -> {
            getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                    .putBoolean("island_solid", !solid).apply();
            build();
        });
        row("Accent color", "", false, () -> {
            int next = 0;
            for (int i = 0; i < NovaTheme.ACCENTS.length; i++) {
                if (NovaTheme.ACCENTS[i] == NovaTheme.ACCENT) next = (i + 1) % NovaTheme.ACCENTS.length;
            }
            NovaTheme.setAccent(this, NovaTheme.ACCENTS[next]);
            build();
        });
        row("Display over other apps", overlay ? "Allowed" : "Not allowed", overlay,
                this::openOverlayPermission);
        boolean access = notificationAccess();
        row("Notification and music access", access ? "Allowed" : "Off", access,
                () -> openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        row("Auto-start and keep alive", ignoringBattery() ? "Allowed" : "Off", ignoringBattery(),
                this::openAutoStart);
        boolean keep = NavGuardService.enabled(this);
        row("Keep NOVA alive", keep ? "On" : "Off", keep, () -> {
            boolean next = !NavGuardService.enabled(this);
            getSharedPreferences(NavGuardService.PREFS, MODE_PRIVATE).edit()
                    .putBoolean(NavGuardService.KEY_KEEP_ALIVE, next).apply();
            if (next) NavGuardService.start(this); else NavGuardService.stop(this);
            build();
        });

        section("NAVIGATION");
        String style = getSharedPreferences(NAV, MODE_PRIVATE).getString("style", "buttons3");
        row("Three-button bar", "", !"buttons".equals(style) && !"gestures".equals(style),
                () -> setStyle("buttons3"));
        row("Four-button bar", "", "buttons".equals(style), () -> setStyle("buttons"));
        row("Gesture navigation", "", "gestures".equals(style), () -> setStyle("gestures"));
        long auto = getSharedPreferences(NAV, MODE_PRIVATE).getLong("autohide_ms", 8000L);
        row("Auto-hide", auto <= 0 ? "Off" : (auto / 1000) + " seconds", false, () -> {
            long next = auto <= 0 ? 5000L : auto >= 10000L ? 0L : auto + 3000L;
            if (next > 10000L) next = 0L;
            getSharedPreferences(NAV, MODE_PRIVATE).edit().putLong("autohide_ms", next).apply();
            build();
        });
        String side = getSharedPreferences(NAV, MODE_PRIVATE).getString("nav_side", "right");
        row("Landscape side", "right".equals(side) ? "Right" : "Left", false, () -> {
            getSharedPreferences(NAV, MODE_PRIVATE).edit()
                    .putString("nav_side", "right".equals(side) ? "left" : "right").apply();
            build();
        });

        section("VERSIONS");
        row("Refresh versions", versionStatus, !versions.isEmpty(), this::refreshVersions);
        for (final String[] version : versions) {
            row(version[0], version[2], false, () -> downloadVersion(version[0], version[1]));
        }
    }

    // ------------------------------------------------- test version switcher

    private void refreshVersions() {
        if (versionBusy) return;
        versionBusy = true;
        versionStatus = "Loading...";
        build();
        VERSION_IO.execute(() -> {
            ArrayList<String[]> parsed = null;
            String error = null;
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
                android.util.Log.e("LiteVersions", "fetch failed", e);
                error = "Not connected";
            }
            final ArrayList<String[]> fetched = parsed;
            final String fetchError = error;
            runOnUiThread(() -> {
                versionBusy = false;
                if (fetched != null) {
                    versions.clear();
                    versions.addAll(fetched);
                    versionStatus = versions.size() + " versions";
                } else {
                    versionStatus = fetchError;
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
        VERSION_IO.execute(() -> {
            File outFile = null;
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
            } catch (Exception e) {
                final File failed = outFile;
                runOnUiThread(() -> {
                    versionBusy = false;
                    versionStatus = "Download failed";
                    if (failed != null) failed.delete();
                    build();
                    toast("Can't download " + label);
                });
                return;
            }
            final File downloaded = outFile;
            runOnUiThread(() -> {
                versionBusy = false;
                versionStatus = "Downloaded";
                build();
                openVersionInstaller(downloaded);
            });
        });
    }

    private void openVersionInstaller(File apk) {
        Uri uri = NovaFileProvider.uriFor(this, apk);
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

    private void setStyle(String style) {
        getSharedPreferences(NAV, MODE_PRIVATE).edit().putString("style", style).apply();
        build();
    }

    private void toggleIsland() {
        boolean wish = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false);
        if (!Settings.canDrawOverlays(this)) {
            // Remember the wish; onResume starts the island once the permission is granted.
            getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                    .putBoolean(IslandOverlayService.KEY_OVERLAY_ON, true).apply();
            openOverlayPermission();
            return;
        }
        getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                .putBoolean(IslandOverlayService.KEY_OVERLAY_ON, !wish).apply();
        if (wish) {
            IslandOverlayService.stop(this);
            IslandKeepAliveJobService.cancel(this);
        } else {
            IslandOverlayService.start(this);
            IslandKeepAliveJobService.schedule(this);
        }
        build();
    }

    // ------------------------------------------------------------- views

    private void section(String label) {
        TextView view = text(label, 11f, NovaTheme.DIM, true);
        view.setLetterSpacing(0.08f);
        view.setPadding(dp(4), dp(18), dp(4), dp(6));
        list.addView(view);
    }

    private void row(String name, String state, boolean on, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        row.setBackground(NovaTheme.pill(this, 16, on ? NovaTheme.ACTIVE_SURFACE : 0x1CFFFFFF, 0));
        row.setClickable(true);
        row.setContentDescription(state.isEmpty() ? name : name + ", " + state);
        Motion.applyPressSoft(row);
        TextView left = text(name, 15f, NovaTheme.TEXT, true);
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!state.isEmpty()) {
            TextView right = text(state, 12f, on ? NovaTheme.ACCENT : NovaTheme.DIM, false);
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
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        if (strong) view.setTypeface(NovaType.strong());
        return view;
    }

    private int dp(float v) {
        return NovaTheme.dp(this, v);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------- system state

    private boolean navEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(getPackageName() + "/")
                && enabled.contains("NavService");
    }

    private boolean notificationAccess() {
        String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(enabled)) return false;
        ComponentName expected = new ComponentName(this, DynamicIslandService.class);
        for (String value : enabled.split(":")) {
            if (expected.equals(ComponentName.unflattenFromString(value))) return true;
        }
        return false;
    }

    private boolean ignoringBattery() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void openOverlayPermission() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException | SecurityException ex) {
            openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
        }
    }

    /** Vivo/Funtouch kills background apps unless Auto-start is allowed; fall back to battery pages. */
    private void openAutoStart() {
        String[][] vivo = {
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity"},
        };
        for (String[] c : vivo) {
            try {
                startActivity(new Intent().setComponent(new ComponentName(c[0], c[1])));
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        if (ignoringBattery()) {
            openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException | SecurityException ex) {
            openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        }
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action));
        } catch (ActivityNotFoundException | SecurityException ex) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            catch (ActivityNotFoundException ex2) { toast("Can't open settings"); }
        }
    }

    private boolean imeEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_INPUT_METHODS);
        return enabled != null && enabled.contains(getPackageName() + "/");
    }

    private boolean imeDefault() {
        String cur = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.DEFAULT_INPUT_METHOD);
        return cur != null && cur.startsWith(getPackageName() + "/");
    }
}
