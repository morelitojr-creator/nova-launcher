package com.novaos.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.IntentFilter;
import android.net.Uri;
import android.net.VpnService;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

/**
 * NOVA Lite setup screen. Lite has no launcher and no keyboard: it only runs the navigation
 * bar, the Dynamic Island, Quick Controls and the Optimizer over whatever app is in front.
 * This page turns those on and holds their settings.
 */
public final class LiteActivity extends Activity {
    private static final String NAV = "nova-navigation";
    private static final int REQ_VPN = 4242;

    private LinearLayout list;
    private TextView tempValue;
    private TextView coolValue;
    private TextView wifiValue;
    private String lastWifiText = "\u2014";
    private boolean uiAnimated;
    private boolean animatingNow;
    private int rowAnimIndex;

    /** One fluid staggered entrance per page open (skipped on rebuilds and
     *  snapped instantly by Motion in potato mode). */
    private void animateRow(View row) {
        int i = rowAnimIndex++;
        if (!animatingNow) return;
        Motion.enter(row, 14f, 0.985f, Math.min(i, 14) * 26L, 260L);
    }
    private String lastTempText = "";
    private final Handler tempHandler = new Handler(Looper.getMainLooper());
    private final Runnable tempLoop = new Runnable() {
        @Override public void run() {
            refreshTemperature();
            tempHandler.postDelayed(this, 5000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NovaTheme.immersive(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(NovaTheme.BG);
        scroll.setFillViewport(true);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(12), dp(14), dp(24));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        BootSplash.show(this);
        ScreenSaver.attach(this);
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
        NovaUpdater.setListener(this::build);
        NovaUpdater.check(this, false);
        build();
        tempHandler.removeCallbacks(tempLoop);
        tempHandler.post(tempLoop);
        BootSplash.finish(this);
    }

    @Override
    protected void onPause() {
        tempHandler.removeCallbacks(tempLoop);
        // Leaving this page is a quiet moment: run the pending auto-optimize
        // (AOT compile after an update; restart only happens screen-off).
        PerfBoost.onScreenOff(this);
        super.onPause();
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        ScreenSaver.poke(this);
    }

    @Override
    protected void onDestroy() {
        ScreenSaver.detach(this);
        super.onDestroy();
    }


    // ------------------------------------------------------------------ temperature

    private String tempText() {
        if (lastTempText.isEmpty()) lastTempText = fallbackTemperature();
        return lastTempText;
    }

    private void refreshTemperature() {
        if (tempValue == null) return;
        if (NovaShizuku.canUse()) {
            NovaShizuku.exec(this, "dumpsys thermalservice", (ok, out) -> {
                String text = null;
                String cpu = null;
                if (ok && out != null) {
                    cpu = thermalValue(out, "Current temperatures from HAL", "CPU");
                    String skin = thermalValue(out, "Current temperatures from HAL", "SKIN");
                    if (cpu != null) {
                        text = "CPU " + cpu + "\u00B0" + (skin != null ? " \u00B7 Skin " + skin + "\u00B0" : "");
                    }
                }
                lastTempText = text != null ? text : fallbackTemperature();
                if (tempValue != null) tempValue.setText(lastTempText);
                if (cpu != null && cooling()) {
                    int cur = -1;
                    try { cur = Integer.parseInt(cpu); } catch (RuntimeException ignored) { }
                    android.content.SharedPreferences pr =
                            getSharedPreferences("nova_launcher", MODE_PRIVATE);
                    if (cur >= 0 && pr.getInt("cool_start_cpu", -1) < 0) {
                        pr.edit().putInt("cool_start_cpu", cur).apply();
                    }
                    if (coolValue != null) coolValue.setText(coolStateText(cur));
                    long started = pr.getLong("cool_start_ms", 0L);
                    // Auto-restore once the chip is cool (page must stay open;
                    // the restore also happens on manual tap whenever).
                    if (cur >= 0 && cur <= 42 && started > 0
                            && System.currentTimeMillis() - started > 30000L) {
                        stopCool();
                        build();
                    }
                }
            });
        } else {
            lastTempText = fallbackTemperature();
            tempValue.setText(lastTempText);
        }
    }

    private static String thermalValue(String out, String section, String name) {
        int s = out.indexOf(section);
        String zone = s >= 0 ? out.substring(s) : out;
        int i = zone.indexOf("mName=" + name + ",");
        if (i < 0) return null;
        int v = zone.lastIndexOf("mValue=", i);
        if (v < 0) return null;
        int from = v + 7, to = from;
        while (to < zone.length() && (Character.isDigit(zone.charAt(to))
                || zone.charAt(to) == '.' || zone.charAt(to) == '-')) to++;
        try {
            return String.valueOf(Math.round(Float.parseFloat(zone.substring(from, to))));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String fallbackTemperature() {
        String s = "";
        try {
            Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b != null) {
                int t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (t != Integer.MIN_VALUE) s = "Battery " + (t / 10f) + "\u00B0";
            }
        } catch (RuntimeException ignored) { }
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && Build.VERSION.SDK_INT >= 29) {
                int st = pm.getCurrentThermalStatus();
                if (st > 0) s += (s.isEmpty() ? "" : " \u00B7 ") + thermalLabel(st);
            }
        } catch (RuntimeException ignored) { }
        return s.isEmpty() ? "\u2014" : s;
    }

    // ------------------------------------------------------------------ cool phone

    private boolean cooling() {
        return getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("cool_on", false);
    }

    private void toggleCool() {
        if (cooling()) stopCool(); else startCool();
        build();
    }

    /** Sheds every heat source NOVA controls: minimum brightness, Potato on,
     *  Tracking paused, CPU governor to powersave (best effort via Shizuku).
     *  Previous states are saved and restored by stopCool(). */
    private void startCool() {
        android.content.SharedPreferences pr =
                getSharedPreferences("nova_launcher", MODE_PRIVATE);
        android.content.SharedPreferences.Editor e = pr.edit();
        e.putBoolean("cool_on", true);
        e.putBoolean("cool_prev_potato", pr.getBoolean("potato_mode", false));
        e.putBoolean("cool_prev_tracking_paused", StatsStore.trackingPaused(this));
        e.putBoolean("potato_mode", true);
        e.apply();
        Motion.sync(this);
        StatsStore.setTrackingPaused(this, true);
        TouchWatch.stopAll(this);
        if (Settings.System.canWrite(this)) {
            try {
                int prevB = Settings.System.getInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, -1);
                int prevM = Settings.System.getInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS_MODE, -1);
                pr.edit().putInt("cool_prev_brightness", prevB)
                        .putInt("cool_prev_brightness_mode", prevM).apply();
                Settings.System.putInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, 10);
            } catch (RuntimeException ignored) { }
        }
        if (NovaShizuku.canUse()) {
            NovaShizuku.exec(this,
                    "g=$(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor 2>/dev/null);"
                            + " [ -n \"$g\" ] && echo $g > /data/local/tmp/nova_gov 2>/dev/null;"
                            + " for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor;"
                            + " do echo powersave > $f 2>/dev/null; done; echo done",
                    null);
        }
        // Screen off fast, system battery saver, NOVA DND: all restored in stopCool.
        if (Settings.System.canWrite(this)) {
            try {
                int prevT = Settings.System.getInt(getContentResolver(),
                        Settings.System.SCREEN_OFF_TIMEOUT, -1);
                pr.edit().putInt("cool_prev_screen_timeout", prevT).apply();
                Settings.System.putInt(getContentResolver(),
                        Settings.System.SCREEN_OFF_TIMEOUT, 15000);
            } catch (RuntimeException ignored) { }
        }
        try {
            int prevLp = Settings.Global.getInt(getContentResolver(), "low_power", -1);
            pr.edit().putInt("cool_prev_low_power", prevLp).apply();
            Settings.Global.putInt(getContentResolver(), "low_power", 1);
        } catch (RuntimeException ignored) { }
        pr.edit().putBoolean("cool_prev_dnd", QuickControls.dnd(this)).apply();
        QuickControls.setDnd(this, true);
        // Stop the two biggest NOVA-internal hogs if they are running.
        if (ScreenRecordService.isRecording()) ScreenRecordService.stop(this);
        if (TabCastService.isRunning()) {
            try {
                startService(new Intent(this, TabCastService.class)
                        .setAction(TabCastService.ACTION_STOP));
            } catch (RuntimeException ignored) { }
        }
        // Freeze the SmartFreeze list + kill background processes (Shizuku).
        if (NovaShizuku.canUse()) {
            StringBuilder sb = new StringBuilder();
            for (String pkg : SmartFreeze.apps(this)) {
                if (pkg != null && pkg.matches("[A-Za-z0-9_.]+")) {
                    sb.append("pm disable-user --user 0 ").append(pkg)
                            .append("; am force-stop ").append(pkg).append("; ");
                }
            }
            sb.append("am kill-all; echo done");
            NovaShizuku.exec(this, sb.toString(), null);
            NovaShizuku.exec(this, "settings put global low_power 1; echo done", null);
        }
        // Baseline for the drop display + auto-off (refreshed by the temp loop).
        int startCpu = -1;
        int ci = lastTempText.indexOf("CPU ");
        if (ci >= 0) {
            int from = ci + 4, to = from;
            while (to < lastTempText.length() && Character.isDigit(lastTempText.charAt(to))) to++;
            try { startCpu = Integer.parseInt(lastTempText.substring(from, to)); }
            catch (RuntimeException ignored) { }
        }
        pr.edit().putInt("cool_start_cpu", startCpu)
                .putLong("cool_start_ms", System.currentTimeMillis()).apply();
    }

    private void stopCool() {
        android.content.SharedPreferences pr =
                getSharedPreferences("nova_launcher", MODE_PRIVATE);
        pr.edit().putBoolean("cool_on", false).apply();
        boolean prevPotato = pr.getBoolean("cool_prev_potato", false);
        boolean prevPaused = pr.getBoolean("cool_prev_tracking_paused", false);
        pr.edit().putBoolean("potato_mode", prevPotato).apply();
        Motion.sync(this);
        StatsStore.setTrackingPaused(this, prevPaused);
        if (Settings.System.canWrite(this)) {
            try {
                int prevB = pr.getInt("cool_prev_brightness", -1);
                int prevM = pr.getInt("cool_prev_brightness_mode", -1);
                if (prevB >= 0) {
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            prevM >= 0 ? prevM : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS, prevB);
                }
            } catch (RuntimeException ignored) { }
        }
        if (NovaShizuku.canUse()) {
            NovaShizuku.exec(this,
                    "g=$(cat /data/local/tmp/nova_gov 2>/dev/null);"
                            + " [ -n \"$g\" ] && for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor;"
                            + " do echo $g > $f 2>/dev/null; done; echo done",
                    null);
        }
        if (Settings.System.canWrite(this)) {
            try {
                int prevT = pr.getInt("cool_prev_screen_timeout", -1);
                if (prevT >= 0) {
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_OFF_TIMEOUT, prevT);
                }
            } catch (RuntimeException ignored) { }
        }
        try {
            int prevLp = pr.getInt("cool_prev_low_power", -1);
            if (prevLp >= 0) {
                Settings.Global.putInt(getContentResolver(), "low_power", prevLp);
                if (NovaShizuku.canUse()) {
                    NovaShizuku.exec(this,
                            "settings put global low_power " + prevLp + "; echo done", null);
                }
            }
        } catch (RuntimeException ignored) { }
        QuickControls.setDnd(this, pr.getBoolean("cool_prev_dnd", false));
        if (NovaShizuku.canUse()) {
            StringBuilder sb = new StringBuilder();
            for (String pkg : SmartFreeze.apps(this)) {
                if (pkg != null && pkg.matches("[A-Za-z0-9_.]+")) {
                    sb.append("pm enable --user 0 ").append(pkg).append("; ");
                }
            }
            if (sb.length() > 0) {
                sb.append("echo done");
                NovaShizuku.exec(this, sb.toString(), null);
            }
        }
        pr.edit().putInt("cool_start_cpu", -1).apply();
    }

    private String coolStateText(int curCpu) {
        if (!cooling()) return "Off";
        int start = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getInt("cool_start_cpu", -1);
        if (start >= 0 && curCpu >= 0) {
            return "Cooling \u00B7 " + start + "\u00B0\u2192" + curCpu + "\u00B0";
        }
        if (start >= 0) return "Cooling \u00B7 " + start + "\u00B0";
        return "Cooling";
    }

    // ------------------------------------------------------------------ wi-fi password

    /** Reads the currently connected network's password via Shizuku shell:
     *  current SSID from `cmd wifi status`, paired with the PSK stored in
     *  WifiConfigStore.xml (grep-filtered `dumpsys wifi` as fallback). The
     *  store is wifi-owned, so on some devices the shell read is denied and
     *  the row honestly reports that. A found password is also copied. */
    private void readWifiPassword() {
        if (!NovaShizuku.canUse()) { setWifiText("Needs Shizuku"); return; }
        setWifiText("Reading\u2026");
        NovaShizuku.exec(this,
                "echo ===STATUS===; cmd wifi status 2>/dev/null | head -20;"
                        + " echo ===STORE===; cat /data/misc/wifi/WifiConfigStore.xml 2>/dev/null;"
                        + " echo ===DUMP===; dumpsys wifi 2>/dev/null"
                        + " | grep -iE 'presharedkey|ssid[:=]' | head -60;"
                        + " echo ===END===",
                (ok, out) -> {
                    String pass = out != null ? parseWifiPassword(out) : null;
                    if (pass == null) {
                        // Android 11 walls the store off from shell; the system
                        // Settings page is the remaining path (password after
                        // lockscreen auth, under the network's Share row).
                        setWifiText("Not readable");
                        try {
                            startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
                        } catch (RuntimeException ignored) { }
                    } else if (pass.isEmpty()) {
                        setWifiText("Open network");
                    } else {
                        setWifiText(pass);
                        try {
                            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Wi-Fi password", pass));
                        } catch (RuntimeException ignored) { }
                    }
                });
    }

    private void setWifiText(String t) {
        lastWifiText = t;
        if (wifiValue != null) wifiValue.setText(t);
    }

    /** Returns the PSK for the current SSID, "" for an open network, or null
     *  when nothing readable was found. SSID/PSK pairs are matched in order
     *  within each section (XML store first, then the dumpsys fallback). */
    private static String parseWifiPassword(String out) {
        String status = section(out, "===STATUS===", "===STORE===");
        String currentSsid = null;
        if (status != null) {
            // cmd wifi status forms: connected to "X" / SSID: "X" / WifiInfo SSID: X,
            String[] pats = {
                    "connected to \"([^\"]*)\"",
                    "SSID\\s*[:=]\\s*\"([^\"]*)\"",
                    "SSID:\\s*([^,\\s]+)",
            };
            for (String pat : pats) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile(pat).matcher(status);
                while (m.find()) {
                    String v = m.group(1);
                    if (!v.isEmpty() && !"<unknown ssid>".equals(v)) { currentSsid = v; break; }
                }
                if (currentSsid != null) break;
            }
        }
        String[] sections = {
                section(out, "===STORE===", "===DUMP==="),
                section(out, "===DUMP===", "===END==="),
        };
        for (String sec : sections) {
            if (sec == null || sec.isEmpty()) continue;
            java.util.List<String[]> pairs = wifiPairs(sec, true);
            if (pairs.isEmpty()) pairs = wifiPairs(sec, false);
            if (pairs.isEmpty()) continue;
            if (currentSsid != null) {
                for (String[] pr : pairs) {
                    if (currentSsid.equals(pr[0])) return pr[1] == null ? "" : pr[1];
                }
            }
            // No SSID match available: a single saved credential is unambiguous.
            java.util.List<String[]> withPass = new java.util.ArrayList<>();
            for (String[] pr : pairs) if (pr[1] != null && !pr[1].isEmpty()) withPass.add(pr);
            if (withPass.size() == 1) return withPass.get(0)[1];
        }
        return null;
    }

    private static String section(String out, String from, String to) {
        int a = out.indexOf(from);
        if (a < 0) return null;
        a += from.length();
        int b = to == null ? -1 : out.indexOf(to, a);
        return b >= 0 ? out.substring(a, b) : out.substring(a);
    }

    /** [ssid, pskOrNull] pairs in document order. xml=true matches the
     *  WifiConfigStore forms (<SSID>"x"</SSID> / name="PreSharedKey">"y"),
     *  xml=false matches dumpsys forms (SSID: "x" / PreSharedKey: "y"). */
    private static java.util.List<String[]> wifiPairs(String sec, boolean xml) {
        java.util.List<String[]> pairs = new java.util.ArrayList<>();
        java.util.regex.Pattern ssidPat = xml
                ? java.util.regex.Pattern.compile("(?:<SSID>|name=\"SSID\">)\"([^\"]*)\"")
                : java.util.regex.Pattern.compile("SSID\\s*[:=]\\s*\"?([^\",\\s]+)\"?");
        java.util.regex.Pattern pskPat = xml
                ? java.util.regex.Pattern.compile("(?:<PreSharedKey>|name=\"PreSharedKey\">)\"([^\"]*)\"")
                : java.util.regex.Pattern.compile("[Pp]reSharedKey\\s*[:=]\\s*\"([^\"]*)\"");
        java.util.regex.Matcher sm = ssidPat.matcher(sec);
        java.util.regex.Matcher pm = pskPat.matcher(sec);
        String curSsid = null;
        int pskFrom = 0;
        while (true) {
            boolean hasSsid = sm.find();
            int ssidEnd = hasSsid ? sm.start() : sec.length();
            if (curSsid != null) {
                String psk = null;
                if (pm.find(pskFrom) && pm.start() < ssidEnd) psk = pm.group(1);
                if (psk != null && psk.matches("\\*+")) psk = null; // masked in dumpsys
                pairs.add(new String[]{curSsid, psk});
            }
            if (!hasSsid) break;
            curSsid = sm.group(1);
            pskFrom = sm.end();
            pm.reset(sec).region(pskFrom, sec.length());
        }
        return pairs;
    }

    private static String thermalLabel(int status) {
        switch (status) {
            case 1: return "Thermal light";
            case 2: return "Thermal moderate";
            case 3: return "Thermal severe";
            case 4: return "Thermal critical";
            case 5: return "Thermal emergency";
            case 6: return "Thermal shutdown";
            default: return "";
        }
    }

    // ------------------------------------------------------------------ ad blocker

    private void toggleAdBlock() {
        if (AdBlockVpnService.isRunning()) {
            AdBlockVpnService.stop(this);
            build();
            return;
        }
        Intent consent = null;
        try {
            consent = VpnService.prepare(this);
        } catch (RuntimeException ignored) { }
        if (consent != null) {
            try {
                startActivityForResult(consent, REQ_VPN);
            } catch (RuntimeException e) {
                toast("Can't start ad blocker");
            }
        } else {
            startAdBlock();
        }
    }

    private void startAdBlock() {
        AdBlockFilter.refreshAsync(this);
        AdBlockVpnService.start(this);
        build();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) startAdBlock();
            else build();
        }
    }

    // ------------------------------------------------------------------ page

    private void build() {
        list.removeAllViews();
        rowAnimIndex = 0;
        animatingNow = !uiAnimated;
        uiAnimated = true;
        TextView title = text("NOVA Lite", 24f, NovaTheme.TEXT, true);
        title.setPadding(dp(2), 0, 0, dp(2));
        list.addView(title);
        animateRow(title);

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
        row("Updates", NovaUpdater.state(this), false, () -> NovaUpdater.check(this, true));
        final boolean trackingPaused = StatsStore.trackingPaused(this);
        row("Tracking", trackingPaused ? "Paused" : "On", !trackingPaused, () -> {
            StatsStore.setTrackingPaused(this, !trackingPaused);
            if (!trackingPaused) TouchWatch.stopAll(this);
            build();
        });
        final boolean potato = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("potato_mode", false);
        row("Potato mode", potato ? "On" : "Off", potato, () -> {
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                    .putBoolean("potato_mode", !potato).apply();
            Motion.sync(this);
            build();
        });
        tempValue = null;
        {
            LinearLayout trow = new LinearLayout(this);
            trow.setGravity(Gravity.CENTER_VERTICAL);
            trow.setPadding(dp(14), dp(9), dp(14), dp(9));
            trow.setBackground(NovaTheme.pill(this, 16, 0xFF14161A, 0));
            trow.setClickable(true);
            trow.setContentDescription("Temperature");
            Motion.applyPress(trow);
            TextView tleft = text("Temperature", 15f, NovaTheme.TEXT, true);
            trow.addView(tleft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            tempValue = text(tempText(), 12f, NovaTheme.DIM, false);
            tempValue.setGravity(Gravity.END);
            trow.addView(tempValue);
            trow.setOnClickListener(v -> refreshTemperature());
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.bottomMargin = dp(5);
            list.addView(trow, tlp);
            animateRow(trow);
        }
        final boolean coolOn = cooling();
        coolValue = null;
        {
            LinearLayout crow = new LinearLayout(this);
            crow.setGravity(Gravity.CENTER_VERTICAL);
            crow.setPadding(dp(14), dp(9), dp(14), dp(9));
            crow.setBackground(NovaTheme.pill(this, 16, coolOn ? NovaTheme.ACTIVE_SURFACE : 0xFF14161A, 0));
            crow.setClickable(true);
            crow.setContentDescription("Cool phone");
            Motion.applyPress(crow);
            TextView cleft = text("Cool phone", 15f, NovaTheme.TEXT, true);
            crow.addView(cleft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            coolValue = text(coolStateText(-1), 12f, coolOn ? NovaTheme.ACCENT : NovaTheme.DIM, false);
            coolValue.setGravity(Gravity.END);
            crow.addView(coolValue);
            crow.setOnClickListener(v -> toggleCool());
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = dp(5);
            list.addView(crow, clp);
            animateRow(crow);
        }
        wifiValue = null;
        {
            LinearLayout wrow = new LinearLayout(this);
            wrow.setGravity(Gravity.CENTER_VERTICAL);
            wrow.setPadding(dp(14), dp(9), dp(14), dp(9));
            wrow.setBackground(NovaTheme.pill(this, 16, 0xFF14161A, 0));
            wrow.setClickable(true);
            wrow.setContentDescription("Wi-Fi password");
            Motion.applyPress(wrow);
            TextView wleft = text("Wi-Fi password", 15f, NovaTheme.TEXT, true);
            wrow.addView(wleft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            wifiValue = text(lastWifiText, 12f, NovaTheme.DIM, false);
            wifiValue.setGravity(Gravity.END);
            wrow.addView(wifiValue);
            wrow.setOnClickListener(v -> readWifiPassword());
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wlp.bottomMargin = dp(5);
            list.addView(wrow, wlp);
            animateRow(wrow);
        }
        row("Shizuku access", NovaShizuku.status(this), NovaShizuku.granted(), () ->
                NovaShizuku.request(this, this::build));
        row("App speed", PerfBoost.state(this), PerfBoost.state(this).equals(PerfBoost.DONE),
                () -> PerfBoost.tap(this, this::build));
        row("Frame stats", PerfBoost.frame(), false, () -> PerfBoost.frameStats(this, this::build));
        row("Ad blocker", AdBlockVpnService.statusText(this), AdBlockVpnService.isRunning(),
                this::toggleAdBlock);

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
        final boolean reduce = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean("reduce_motion", false);
        row("Reduce motion", reduce ? "On" : "Off", reduce, () -> {
            getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                    .putBoolean("reduce_motion", !reduce).apply();
            Motion.sync(this);
            build();
        });
        final boolean qcSolid = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean("qc_solid", false);
        row("Solid Quick Controls", qcSolid ? "On" : "Off", qcSolid, () -> {
            getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                    .putBoolean("qc_solid", !qcSolid).apply();
            build();
        });
        final boolean liquidFx = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean("liquid_fx", true);
        row("Liquid animation", liquidFx ? "On" : "Off", liquidFx, () -> {
            getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                    .putBoolean("liquid_fx", !liquidFx).apply();
            build();
        });
        tileVisibilityRow("Wi-Fi tile", "wifi");
        tileVisibilityRow("Bluetooth tile", "bluetooth");
        tileVisibilityRow("Mobile data tile", "data");
        final int autoFocusH = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getInt("auto_focus_hours", 0);
        row("Auto-focus limit", autoFocusH == 0 ? "Off" : autoFocusH + "h screen",
                autoFocusH > 0, () -> {
            int[] steps = {0, 3, 4, 6};
            int next = steps[0];
            for (int i = 0; i < steps.length - 1; i++) {
                if (autoFocusH == steps[i]) { next = steps[i + 1]; break; }
            }
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                    .putInt("auto_focus_hours", next).apply();
            build();
        });
        final boolean stepsOn = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("steps_on", false);
        row("Step tracking", stepsOn ? "On" : "Off", stepsOn, () -> {
            if (!stepsOn && android.os.Build.VERSION.SDK_INT >= 29
                    && checkSelfPermission(android.Manifest.permission.ACTIVITY_RECOGNITION)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.ACTIVITY_RECOGNITION}, 4711);
            }
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                    .putBoolean("steps_on", !stepsOn).apply();
            build();
        });
        final int chartPref = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getInt("stats_chart", 0);
        row("Stats graph", new String[]{"Pie", "Bar", "Line", "Flow", "Map"}[chartPref % 5],
                chartPref != 0, () -> {
            int next = (chartPref + 1) % 5;
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                    .putInt("stats_chart", next).apply();
            build();
        });
        final boolean homeMinimalPref = getSharedPreferences("nova_home", MODE_PRIVATE)
                .getBoolean("home_minimal", false);
        row("Clock and home apps", homeMinimalPref ? "Off" : "On", !homeMinimalPref, () -> {
            getSharedPreferences("nova_home", MODE_PRIVATE).edit()
                    .putBoolean("home_minimal", !homeMinimalPref).apply();
            build();
        });
        final boolean holdAny = getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("hold_anywhere", true);
        row("Hold menu", holdAny ? "On" : "Off", holdAny, () -> {
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit().putBoolean("hold_anywhere", !holdAny).apply();
            build();
        });
        final boolean collect = StatsStore.collecting(this);
        row("Data collection", collect ? "On" : "Off", collect, () -> {
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit().putBoolean("collect_data", !collect).putBoolean("tracking_paused", collect).apply();
            build();
        });
        row("Touch tracking", TouchWatch.status(), false, this::build);
        final boolean holdSkip = getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("hold_skip_games", true);
        row("Off in game apps", holdSkip ? "On" : "Off", holdSkip, () -> {
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit().putBoolean("hold_skip_games", !holdSkip).apply();
            build();
        });
        final boolean circle = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean("island_circle", false);
        row("Circle island", circle ? "On" : "Off", circle, () -> {
            getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                    .putBoolean("island_circle", !circle).apply();
            previewIsland();
            build();
        });
        final int islandX = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getInt("island_x", 0);
        row("Island position", islandX < 0 ? "Left" : islandX > 0 ? "Right" : "Center",
                islandX != 0, () -> {
            int next = islandX >= 1 ? -1 : islandX + 1;
            getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                    .putInt("island_x", next).apply();
            previewIsland();
            build();
        });
        final boolean expandUp = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean("island_expand_up", true);
        row("Expand upward", expandUp ? "On" : "Off", expandUp, () -> {
            getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                    .putBoolean("island_expand_up", !expandUp).apply();
            previewIsland();
            build();
        });
        row("Focus task", focusTaskArmed() ? "Armed" : "Off", focusTaskArmed(),
                this::armFocusTask);
        row("Focus schedules", focusSchedulesText(), false, () -> {
            Intent i = new Intent(this, NovaAppActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.putExtra(NovaAppActivity.EXTRA_TOOL, "timer");
            try { startActivity(i); } catch (RuntimeException e) { toast("Can't open schedules"); }
        });
        row("Touch lock", TouchLockService.isRunning() ? "On" : "Off",
                TouchLockService.isRunning(), () -> {
            if (TouchLockService.isRunning()) TouchLockService.stop(this);
            else TouchLockService.start(this);
            build();
        });
        row("Drawer open swipe", LauncherPrefs.swipeOpen(this) + "%", false,
                () -> cycleSwipe("swipe_open"));
        row("Drawer close swipe", LauncherPrefs.swipeClose(this) + "%", false,
                () -> cycleSwipe("swipe_close"));
        row("Accent color", "", false, () -> {
            int next = 0;
            for (int i = 0; i < NovaTheme.ACCENTS.length; i++) {
                if (NovaTheme.ACCENTS[i] == NovaTheme.ACCENT) next = (i + 1) % NovaTheme.ACCENTS.length;
            }
            NovaTheme.setAccent(this, NovaTheme.ACCENTS[next]);
            build();
        });
        row("Drawer layout", LauncherPrefs.drawerLayout(this) == 1 ? "B Horizontal" : "A Vertical",
                false, () -> {
            int next = LauncherPrefs.drawerLayout(this) == 1 ? 0 : 1;
            getSharedPreferences("nova_home", MODE_PRIVATE).edit()
                    .putInt("drawer_layout", next).apply();
            build();
            Intent preview = new Intent(this, LauncherActivity.class);
            preview.putExtra("preview_drawer", true);
            try { startActivity(preview); } catch (RuntimeException ignored) { }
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

        section("GAME MODE");
        boolean gameOn = GameMode.enabled(this);
        row("Game mode", gameOn && !NovaShizuku.canUse() ? "Needs Shizuku"
                : gameOn && !FocusLock.navReady(this) ? "Needs NOVA navigation"
                : gameOn ? "On" : "Off", gameOn, () -> {
            GameMode.setEnabled(this, !GameMode.enabled(this));
            build();
        });
        row("Game apps", appNames(GameMode.games(this)), false, () -> pickApps(
                "Game apps", GameMode.games(this), false, picked -> GameMode.setGames(this, picked)));
        row("Keep running", appNames(GameMode.allowed(this)), false, () -> pickApps(
                "Keep running", GameMode.allowed(this), true, picked -> GameMode.setAllowed(this, picked)));

        int resPct = GameMode.resolutionPercent(this);
        row("Lower resolution", resPct == 0 ? "Off" : resPct + "%", resPct != 0, () -> {
            int cur = GameMode.resolutionPercent(this);
            GameMode.setResolutionPercent(this, cur == 0 ? 80 : cur == 80 ? 70 : cur == 70 ? 60 : 0);
            build();
        });
        gameOption("Animations off", "anim");
        gameOption("Keep screen on", "awake");
        gameOption("Battery saver off", "lowpower");
        gameOption("Hide island", "island");
        gameOption("Stop system apps", "sysapps");
        gameOption("Block background apps", "bgblock");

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
    }


    private void gameOption(String title, final String key) {
        final boolean on = GameMode.option(this, key);
        row(title, on ? "On" : "Off", on, () -> {
            GameMode.setOption(this, key, !on);
            build();
        });
    }

    private interface PickDone { void done(java.util.Set<String> picked); }

    private String appNames(java.util.Set<String> pkgs) {
        if (pkgs.isEmpty()) return "None";
        android.content.pm.PackageManager pm = getPackageManager();
        StringBuilder sb = new StringBuilder();
        for (String pkg : pkgs) {
            String name = pkg;
            try {
                name = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
            } catch (android.content.pm.PackageManager.NameNotFoundException
                     | RuntimeException ignored) { }
            if (sb.length() > 0) sb.append(", ");
            sb.append(name);
        }
        String out = sb.toString();
        return out.length() > 44 ? out.substring(0, 43) + "\u2026" : out;
    }

    /** Multi-select list of launchable apps; thirdPartyOnly hides system apps. */
    private void pickApps(String title, java.util.Set<String> current, boolean thirdPartyOnly,
                          PickDone done) {
        android.content.pm.PackageManager pm = getPackageManager();
        java.util.List<String[]> apps = new java.util.ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        try {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (android.content.pm.ResolveInfo info : pm.queryIntentActivities(query, 0)) {
                if (info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg == null || pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
                if (thirdPartyOnly && GameMode.isSystem(this, pkg)) continue;
                CharSequence label = info.loadLabel(pm);
                apps.add(new String[]{label == null ? pkg : label.toString(), pkg});
            }
        } catch (RuntimeException ignored) { }
        java.util.Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        final String[] labels = new String[apps.size()];
        final boolean[] checked = new boolean[apps.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = apps.get(i)[0];
            checked[i] = current.contains(apps.get(i)[1]);
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setMultiChoiceItems(labels, checked, (d, which, on) -> checked[which] = on)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    java.util.Set<String> picked = new java.util.LinkedHashSet<>();
                    for (int i = 0; i < checked.length; i++) {
                        if (checked[i]) picked.add(apps.get(i)[1]);
                    }
                    done.done(picked);
                    build();
                })
                .show();
    }

    private void cycleSwipe(String key) {
        int[] steps = {15, 25, 30, 40, 55, 70};
        int current = getSharedPreferences("nova_home", MODE_PRIVATE).getInt(key, 30);
        int next = steps[0];
        for (int step : steps) {
            if (step > current) {
                next = step;
                break;
            }
        }
        getSharedPreferences("nova_home", MODE_PRIVATE).edit().putInt(key, next).apply();
        build();
    }

    private static final String FOCUS_TASK_PREFS = "nova_focus_task";

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                                     int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 4711) build();
    }

    private void tileVisibilityRow(String name, final String tileId) {
        android.content.SharedPreferences prefs =
                getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE);
        final java.util.Set<String> hidden = new java.util.LinkedHashSet<>();
        String csv = prefs.getString(QuickControls.KEY_HIDDEN, "");
        if (csv != null && !csv.isEmpty()) {
            for (String part : csv.split(",")) {
                if (!part.trim().isEmpty()) hidden.add(part.trim());
            }
        }
        final boolean on = !hidden.contains(tileId);
        row(name, on ? "On" : "Off", on, () -> {
            java.util.Set<String> next = new java.util.LinkedHashSet<>(hidden);
            if (on) next.add(tileId); else next.remove(tileId);
            prefs.edit().putString(QuickControls.KEY_HIDDEN,
                    android.text.TextUtils.join(",", next)).apply();
            Intent qc = new Intent(QuickControls.ACTION_STATE);
            qc.setPackage(getPackageName());
            sendBroadcast(qc);
            build();
        });
    }

    private String focusSchedulesText() {
        int on = 0;
        for (FocusSchedule.Item it : FocusSchedule.load(this)) if (it.enabled) on++;
        return on == 0 ? "None" : on + " active";
    }

    private boolean focusTaskArmed() {
        return getSharedPreferences(FOCUS_TASK_PREFS, MODE_PRIVATE).getBoolean("armed", false);
    }

    /** Step 1: arm a focus task. The full-screen "task not done"
     *  activity then locks the phone until the task is completed
     *  (later steps: app restriction, done handling). */
    private void armFocusTask() {
        if (focusTaskArmed()) { toast("Focus task already active"); return; }
        getSharedPreferences(FOCUS_TASK_PREFS, MODE_PRIVATE).edit()
                .putBoolean("armed", true)
                .apply();
        Intent i = new Intent(this, FocusTaskActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (RuntimeException e) { toast("Can't open focus task"); }
    }

    /** Re-render the island now so circle/position changes preview live over setup. */
    private void previewIsland() {
        try {
            sendBroadcast(new Intent(DynamicIslandService.ACTION_UPDATED));
        } catch (RuntimeException ignored) { }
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
        view.setPadding(dp(4), dp(14), dp(4), dp(5));
        list.addView(view);
        animateRow(view);
    }

    private void row(String name, String state, boolean on, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(9), dp(14), dp(9));
        row.setBackground(NovaTheme.pill(this, 16, on ? NovaTheme.ACTIVE_SURFACE : 0xFF14161A, 0));
        row.setClickable(true);
        row.setContentDescription(state.isEmpty() ? name : name + ", " + state);
        Motion.applyPress(row);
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
        lp.bottomMargin = dp(5);
        list.addView(row, lp);
        animateRow(row);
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
