package com.novaos.launcher;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Useful, honest optimization. Shizuku adds real shell-level actions when the user has it;
 * without Shizuku the tool only does things NOVA can genuinely do itself.
 */
final class NovaOptimizerPane extends NovaToolPane {
    private final Runnable closeOtherWindows;
    private final TextView ram;
    private final TextView battery;
    private final TextView health;
    private final TextView timeout;
    private final TextView shizukuState;
    private final TextView shizukuButton;
    private final TextView timeoutButton;
    private final TextView memoryState;
    private final LinearLayout memoryList;
    private Set<String> installedPackages;
    private final Handler liveHandler = new Handler(Looper.getMainLooper());
    private final Runnable liveTick = this::liveTick;
    private boolean liveRunning;
    private boolean memoryInFlight;
    private String lastOutput;
    private TextView memoryHint;
    private final Map<String, Long> timedDisables = new HashMap<>();
    private final Set<String> permDisables = new HashSet<>();
    private final Map<String, LiveRow> liveRows = new HashMap<>();

    private static final class LiveRow {
        View root;
        TextView detail;
        LinearLayout actions;
        String label;
        ApplicationInfo info;
        String stateKey = "";
    }

    private static final int TIMER_MINUTES = 15;
    private static final String PREFS = "nova-mini-apps";
    private static final String KEY_PERM = "tool_disabled_perm";
    private static final String KEY_UNTIL = "disable_until_";

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!liveRunning) {
            liveRunning = true;
            liveHandler.removeCallbacks(liveTick);
            liveHandler.postDelayed(liveTick, 900L);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        liveRunning = false;
        liveHandler.removeCallbacks(liveTick);
        super.onDetachedFromWindow();
    }

    /** 1 Hz live refresh while the pane is on screen. */
    private void liveTick() {
        if (!liveRunning) return;
        refreshStats();
        flushExpiredDisables();
        if (NovaShizuku.granted()) fetchMemory();
        liveHandler.postDelayed(liveTick, 1000L);
    }

    private android.content.SharedPreferences toolPrefs() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void loadDisables() {
        android.content.SharedPreferences prefs = toolPrefs();
        permDisables.clear();
        permDisables.addAll(prefs.getStringSet(KEY_PERM, new HashSet<String>()));
        timedDisables.clear();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (e.getKey().startsWith(KEY_UNTIL) && e.getValue() instanceof Number) {
                timedDisables.put(e.getKey().substring(KEY_UNTIL.length()),
                        ((Number) e.getValue()).longValue());
            }
        }
    }

    private void savePermDisables() {
        toolPrefs().edit().putStringSet(KEY_PERM, new HashSet<>(permDisables)).apply();
    }

    private PendingIntent enableIntent(String pkg) {
        Intent i = new Intent(context, ToolDisableReceiver.class);
        i.setAction(ToolDisableReceiver.ACTION_ENABLE);
        i.putExtra(ToolDisableReceiver.EXTRA_PKG, pkg);
        return PendingIntent.getBroadcast(context, pkg.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void scheduleEnable(String pkg, long expiry) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, expiry, enableIntent(pkg));
        } catch (RuntimeException ignored) { }
    }

    private void cancelEnable(String pkg) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = enableIntent(pkg);
            if (am != null) am.cancel(pi);
            pi.cancel();
        } catch (RuntimeException ignored) { }
    }

    private void flushExpiredDisables() {
        long now = System.currentTimeMillis();
        List<String> expired = new ArrayList<>();
        for (Map.Entry<String, Long> e : timedDisables.entrySet()) {
            if (e.getValue() <= now) expired.add(e.getKey());
        }
        for (String pkg : expired) {
            if (!validPkg(pkg)) {
                timedDisables.remove(pkg);
                toolPrefs().edit().remove(KEY_UNTIL + pkg).apply();
                continue;
            }
            NovaShizuku.exec(context, "pm enable --user 0 " + pkg, (ok, output) -> {
                if (ok) {
                    timedDisables.remove(pkg);
                    toolPrefs().edit().remove(KEY_UNTIL + pkg).apply();
                    cancelEnable(pkg);
                    if (lastOutput != null) showMemoryRows(lastOutput);
                }
            });
        }
    }

    private static boolean validPkg(String pkg) {
        return pkg != null && pkg.matches("[A-Za-z0-9_.]+");
    }

    NovaOptimizerPane(Context context, Runnable closeOtherWindows) {
        super(context);
        this.closeOtherWindows = closeOtherWindows;

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(10), dp(14), dp(18));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout headRow = row();
        TextView title = text("Optimizer", 15f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        headRow.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(headRow);
        TextView intro = text("Live device status. Android owns app memory; "
                + "NOVA will not invent a \"boosted\" number.", 11.5f, NovaTheme.DIM);
        intro.setPadding(dp(2), dp(3), dp(2), dp(8));
        page.addView(intro);

        LinearLayout stats = card(20);
        TextView statsTitle = text("Device", 13f, NovaTheme.ACCENT);
        statsTitle.setTypeface(NovaType.strong());
        stats.addView(statsTitle);
        ram = statLine(stats, "Memory");
        battery = statLine(stats, "Battery");
        health = statLine(stats, "Health");
        timeout = statLine(stats, "Screen timeout");
        TextView refresh = quietAction("Refresh status");
        LinearLayout.LayoutParams refreshLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        refreshLp.topMargin = dp(10);
        stats.addView(refresh, refreshLp);
        refresh.setOnClickListener(v -> refreshStats());
        page.addView(stats, cardLp());

        LinearLayout shizuku = card(20);
        LinearLayout shizukuHead = row();
        TextView shizukuTitle = text("Shizuku", 13f, NovaTheme.ACCENT);
        shizukuTitle.setTypeface(NovaType.strong());
        shizukuHead.addView(shizukuTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        shizukuState = text("", 10.5f, NovaTheme.DIM);
        shizukuState.setGravity(Gravity.END);
        shizukuHead.addView(shizukuState);
        shizuku.addView(shizukuHead);
        TextView shizukuNote = text("Optional privileged helper for true freeform windows, "
                + "cache trimming and screen-timeout changes. Shizuku is a separate app; NOVA "
                + "cannot bundle it. Start Shizuku with ADB or root, then grant access here.",
                11.5f, NovaTheme.DIM);
        shizukuNote.setPadding(0, dp(6), 0, dp(8));
        shizuku.addView(shizukuNote);
        shizukuButton = action("Grant Shizuku access", false);
        shizuku.addView(shizukuButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        shizukuButton.setOnClickListener(v -> handleShizuku());
        TextView freeform = quietAction("Enable freeform window support");
        LinearLayout.LayoutParams ffLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        ffLp.topMargin = dp(8);
        shizuku.addView(freeform, ffLp);
        freeform.setOnClickListener(v -> enableFreeform());
        page.addView(shizuku, cardLp());

        LinearLayout memory = card(20);
        LinearLayout memoryHead = row();
        TextView memoryTitle = text("Memory by app", 13f, NovaTheme.ACCENT);
        memoryTitle.setTypeface(NovaType.strong());
        memoryHead.addView(memoryTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        memoryState = text("", 10.5f, NovaTheme.DIM);
        memoryState.setGravity(Gravity.END);
        memoryHead.addView(memoryState);
        ImageView memoryRefresh = iconButton(R.drawable.ic_rotate, "Refresh app memory");
        LinearLayout.LayoutParams refreshIconLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        refreshIconLp.leftMargin = dp(6);
        memoryHead.addView(memoryRefresh, refreshIconLp);
        memoryRefresh.setOnClickListener(v -> refreshMemory());
        memory.addView(memoryHead);
        memoryList = new LinearLayout(context);
        memoryList.setOrientation(LinearLayout.VERTICAL);
        memoryList.setPadding(0, dp(6), 0, 0);
        memory.addView(memoryList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(memory, cardLp());

        LinearLayout actions = card(20);
        TextView actionsTitle = text("Actions", 13f, NovaTheme.ACCENT);
        actionsTitle.setTypeface(NovaType.strong());
        actions.addView(actionsTitle);
        TextView boost = action("Boost now", true);
        LinearLayout.LayoutParams boostLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        boostLp.topMargin = dp(10);
        actions.addView(boost, boostLp);
        boost.setOnClickListener(v -> boost());
        timeoutButton = action("Use 30-second screen timeout", false);
        LinearLayout.LayoutParams timeoutLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        timeoutLp.topMargin = dp(8);
        actions.addView(timeoutButton, timeoutLp);
        timeoutButton.setOnClickListener(v -> toggleTimeout());
        TextView saver = quietAction("Open battery saver settings");
        LinearLayout.LayoutParams saverLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        saverLp.topMargin = dp(8);
        actions.addView(saver, saverLp);
        saver.setOnClickListener(v -> openBatterySaver());
        page.addView(actions, cardLp());

        TextView note = text("Boost with Shizuku asks Android to stop background processes and "
                + "trim caches. Without Shizuku it closes your other NOVA windows and leaves "
                + "Android's memory manager alone. NOVA never kills foreground apps or reports "
                + "fake freed RAM.", 11f, NovaTheme.DIM);
        note.setPadding(dp(4), dp(4), dp(4), 0);
        page.addView(note);

        loadDisables();
        refreshStats();
        refreshShizuku();
        refreshMemory();
        stagger(page);
    }

    private TextView statLine(LinearLayout parent, String label) {
        TextView view = text("", 12.5f, NovaTheme.TEXT);
        view.setPadding(0, dp(3), 0, 0);
        view.setTag(label);
        parent.addView(view);
        return view;
    }

    private void refreshStats() {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            ram.setText(String.format(Locale.US, "Memory · %,d MB free of %,d MB",
                    info.availMem / (1024 * 1024), info.totalMem / (1024 * 1024)));
        } else {
            ram.setText("Memory · unavailable");
        }
        Intent sticky = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (sticky != null) {
            int level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
            battery.setText(level >= 0
                    ? "Battery · " + Math.round(level * 100f / Math.max(1, scale)) + "%"
                    + (charging ? " · charging" : " · unplugged")
                    : "Battery · unavailable");
            int state = sticky.getIntExtra(BatteryManager.EXTRA_HEALTH,
                    BatteryManager.BATTERY_HEALTH_UNKNOWN);
            String healthText;
            switch (state) {
                case BatteryManager.BATTERY_HEALTH_GOOD: healthText = "Good"; break;
                case BatteryManager.BATTERY_HEALTH_OVERHEAT: healthText = "Overheating"; break;
                case BatteryManager.BATTERY_HEALTH_DEAD: healthText = "Dead"; break;
                case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: healthText = "Over voltage"; break;
                case BatteryManager.BATTERY_HEALTH_COLD: healthText = "Too cold"; break;
                case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE: healthText = "Fault"; break;
                default: healthText = "Unknown"; break;
            }
            float tempC = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            float volts = sticky.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000f;
            health.setText(String.format(Locale.US, "Health · %s · %.1f°C · %.2f V",
                    healthText, tempC, volts));
        } else {
            battery.setText("Battery · unavailable");
            health.setText("Health · unavailable");
        }
        try {
            int value = Settings.System.getInt(context.getContentResolver(),
                    Settings.System.SCREEN_OFF_TIMEOUT, 60000);
            timeout.setText("Screen timeout · " + Math.max(1, value / 1000) + " seconds");
            timeoutButton.setText(value <= 30000
                    ? "Restore previous screen timeout" : "Use 30-second screen timeout");
        } catch (RuntimeException ex) {
            timeout.setText("Screen timeout · unavailable");
        }
    }

    private void refreshShizuku() {
        String state = NovaShizuku.status(context);
        shizukuState.setText(state);
        if (!NovaShizuku.installed(context)) {
            shizukuButton.setText("Install or open Shizuku");
        } else if (!NovaShizuku.binderAlive()) {
            shizukuButton.setText("Open Shizuku to start it");
        } else if (!NovaShizuku.granted()) {
            shizukuButton.setText("Grant Shizuku access");
        } else {
            shizukuButton.setText(NovaShizuku.canUse()
                    ? "Shizuku connected · check again" : "Connecting to Shizuku…");
        }
    }

    private void handleShizuku() {
        if (!(context instanceof Activity)) return;
        Activity activity = (Activity) context;
        if (!NovaShizuku.installed(context)) {
            NovaShizuku.openManager(activity);
            return;
        }
        if (!NovaShizuku.binderAlive()) {
            NovaShizuku.openManager(activity);
            return;
        }
        if (!NovaShizuku.granted()) {
            NovaShizuku.request(activity, () -> {
                refreshShizuku();
                refreshMemory();
                toast("Shizuku access granted");
            });
            return;
        }
        NovaShizuku.bind();
        shizukuState.setText(NovaShizuku.status(context));
        shizukuButton.setText("Shizuku connected · check again");
        refreshMemory();
        toast("Shizuku connection refreshed");
    }

    private void enableFreeform() {
        if (!NovaShizuku.granted()) {
            if (context instanceof Activity) {
                NovaShizuku.request((Activity) context, this::enableFreeform);
            }
            return;
        }
        NovaShizuku.enableFreeform(context, (ok, output) -> {
            refreshShizuku();
            toast(ok ? "Freeform window support enabled"
                    : "Shizuku could not enable freeform windows");
        });
    }

    private void boost() {
        closeOtherWindows.run();
        Runtime.getRuntime().gc();
        if (NovaShizuku.granted()) {
            toast("Trimming caches with Shizuku…");
            NovaShizuku.boost(context, (ok, output) -> {
                refreshStats();
                toast(ok ? "Background processes stopped and caches trimmed"
                        : "Shizuku boost failed: " + firstLine(output));
            });
        } else {
            refreshStats();
            toast("Closed other NOVA windows. Enable Shizuku for system cache trimming.");
        }
    }

    private void toggleTimeout() {
        SharedPreferences prefs = context.getSharedPreferences(
                "nova-mini-apps", Context.MODE_PRIVATE);
        try {
            int current = Settings.System.getInt(context.getContentResolver(),
                    Settings.System.SCREEN_OFF_TIMEOUT, 60000);
            if (NovaShizuku.granted()) {
                if (current <= 30000) {
                    int previous = prefs.getInt("optimizer_timeout", 60000);
                    NovaShizuku.setScreenTimeout(context, previous, (ok, output) ->
                            timeoutResult(ok, "Screen timeout restored"));
                } else {
                    prefs.edit().putInt("optimizer_timeout", current).apply();
                    NovaShizuku.setScreenTimeout(context, 30000, (ok, output) ->
                            timeoutResult(ok, "Screen timeout set to 30 seconds"));
                }
                return;
            }
            if (!Settings.System.canWrite(context)) {
                toast("Allow NOVA to modify system settings, or enable Shizuku");
                try {
                    context.startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            Uri.fromParts("package", context.getPackageName(), null)));
                } catch (RuntimeException ignored) { }
                return;
            }
            if (current <= 30000) {
                int previous = prefs.getInt("optimizer_timeout", 60000);
                Settings.System.putInt(context.getContentResolver(),
                        Settings.System.SCREEN_OFF_TIMEOUT, previous);
                toast("Screen timeout restored");
            } else {
                prefs.edit().putInt("optimizer_timeout", current).apply();
                Settings.System.putInt(context.getContentResolver(),
                        Settings.System.SCREEN_OFF_TIMEOUT, 30000);
                toast("Screen timeout set to 30 seconds");
            }
            refreshStats();
        } catch (RuntimeException ex) {
            toast("Couldn't change the screen timeout");
        }
    }

    private void timeoutResult(boolean ok, String success) {
        refreshStats();
        toast(ok ? success : "Shizuku could not change the screen timeout");
    }

    private void openBatterySaver() {
        try {
            context.startActivity(new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS));
        } catch (RuntimeException ex) {
            try {
                context.startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (RuntimeException ignored) { }
        }
    }

    private static String firstLine(String output) {
        if (output == null) return "no output";
        String[] lines = output.split("\\n");
        return lines.length == 0 ? "no output" : lines[0];
    }

    /** Lists every app holding memory and lets the user stop it with a switch. */
    private void refreshMemory() {
        if (memoryList == null) return;
        memoryList.removeAllViews();
        if (!NovaShizuku.installed(context)) {
            memoryState.setText("Shizuku needed");
            memoryList.addView(hint("Install and start Shizuku to see and stop apps using memory.",
                    false));
            return;
        }
        if (!NovaShizuku.binderAlive()) {
            memoryState.setText("Shizuku off");
            memoryList.addView(hint("Open Shizuku, start it, then refresh.", false));
            return;
        }
        if (!NovaShizuku.granted()) {
            memoryState.setText("No access");
            memoryList.addView(hint("Grant Shizuku access above to manage app memory.", false));
            return;
        }
        memoryState.setText("Reading…");
        fetchMemory();
    }

    private void fetchMemory() {
        if (memoryInFlight || !NovaShizuku.granted()) return;
        memoryInFlight = true;
        NovaShizuku.exec(context,
                "dumpsys meminfo | sed -n '/Total PSS by process/,/Total PSS by OOM/p;"
                        + "/^Total RAM:/p;/^Free RAM:/p;/^Used RAM:/p;/^Lost RAM:/p;/^ZRAM:/p'",
                (ok, output) -> {
                    memoryInFlight = false;
                    if (memoryState == null || !liveRunning && output == null) return;
                    if (output == null || !output.contains("K:")) {
                        if (liveRows.isEmpty()) {
                            memoryState.setText("Unavailable");
                            if (memoryHint == null) {
                                memoryHint = hint("Could not read memory: " + firstLine(output), false);
                                memoryList.addView(memoryHint);
                            }
                        }
                        return;
                    }
                    lastOutput = output;
                    showMemoryRows(output);
                });
    }

    private void showMemoryRows(String output) {
        if (memoryList == null) return;
        PackageManager pm = context.getPackageManager();
        if (installedPackages == null) {
            Set<String> names = new HashSet<>();
            for (ApplicationInfo info : pm.getInstalledApplications(0)) names.add(info.packageName);
            installedPackages = names;
        }

        final Map<String, long[]> usage = new HashMap<>();   // package -> {pssKb, processes}
        Pattern pattern = Pattern.compile("^\\s*([\\d,]+)K:\\s+(\\S+)\\s+\\(pid (\\d+)");
        for (String line : output.split("\n")) {
            Matcher matcher = pattern.matcher(line);
            if (!matcher.find()) continue;
            long pss;
            try {
                pss = Long.parseLong(matcher.group(1).replace(",", ""));
            } catch (NumberFormatException ignored) {
                continue;
            }
            String packageName = resolvePackage(matcher.group(2));
            if (packageName == null) continue;
            long[] value = usage.get(packageName);
            if (value == null) {
                value = new long[]{0L, 0L};
                usage.put(packageName, value);
            }
            value[0] += pss;
            value[1]++;
        }
        Long usedKb = parseMemTotal(output, "Used RAM:");
        Long totalKb = parseMemTotal(output, "Total RAM:");
        Long freeKb = parseMemTotal(output, "Free RAM:");

        List<String> packages = new ArrayList<>(usage.keySet());
        Collections.sort(packages, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                return Long.compare(usage.get(b)[0], usage.get(a)[0]);
            }
        });
        java.util.LinkedHashSet<String> wanted = new java.util.LinkedHashSet<>(packages);
        long now = System.currentTimeMillis();
        for (String pkg : permDisables) wanted.add(pkg);
        for (Map.Entry<String, Long> e : timedDisables.entrySet()) {
            if (e.getValue() > now) wanted.add(e.getKey());
        }

        for (String pkg : wanted) {
            ApplicationInfo info;
            String label;
            LiveRow holder = liveRows.get(pkg);
            try {
                info = pm.getApplicationInfo(pkg, 0);
                label = holder != null ? holder.label
                        : String.valueOf(pm.getApplicationLabel(info));
            } catch (PackageManager.NameNotFoundException ignored) {
                continue;
            }
            if (holder == null) {
                holder = createLiveRow(pkg, info, label);
                liveRows.put(pkg, holder);
            }
            boolean perm = permDisables.contains(pkg);
            Long expiry = timedDisables.get(pkg);
            boolean timed = expiry != null && expiry > now;
            long[] value = usage.get(pkg);
            String detail;
            if (value != null) {
                detail = String.format(Locale.US, "%.1f MB · %d %s",
                        value[0] / 1024f, value[1], value[1] == 1 ? "process" : "processes");
                if (perm || timed) detail += " · off";
            } else if (perm) {
                detail = "Disabled";
            } else if (timed) {
                detail = "Off · " + remainingText(expiry - now);
            } else {
                detail = "Not running";
            }
            holder.detail.setText(detail);
            syncRowActions(holder, pkg);
        }
        for (String pkg : new ArrayList<>(liveRows.keySet())) {
            if (!wanted.contains(pkg)) {
                LiveRow holder = liveRows.remove(pkg);
                if (holder != null && holder.root != null) memoryList.removeView(holder.root);
            }
        }
        if (wanted.isEmpty()) {
            if (memoryHint == null) {
                memoryHint = hint("No app memory was reported.", false);
                memoryList.addView(memoryHint);
            }
            memoryState.setText("No apps");
        } else {
            if (memoryHint != null) {
                memoryList.removeView(memoryHint);
                memoryHint = null;
            }
            String state = "Live · " + usage.size() + (usage.size() == 1 ? " app" : " apps")
                    + " · 1s refresh";
            if (usedKb != null && totalKb != null) {
                state += String.format(Locale.US, " · %,d MB used of %,d MB",
                        usedKb / 1024, totalKb / 1024);
                if (freeKb != null) {
                    state += String.format(Locale.US, " · %,d MB free", freeKb / 1024);
                }
            }
            memoryState.setText(state);
        }
    }

    private static Long parseMemTotal(String output, String label) {
        for (String line : output.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith(label)) {
                String num = trimmed.substring(label.length()).trim().replace(",", "");
                int cut = num.indexOf('K');
                if (cut >= 0) num = num.substring(0, cut);
                try {
                    return Long.parseLong(num.trim());
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private static String remainingText(long ms) {
        long mins = (ms + 59999L) / 60000L;
        if (mins < 60) return mins + "m left";
        return (mins / 60) + "h " + (mins % 60) + "m left";
    }

    private LiveRow createLiveRow(String pkg, ApplicationInfo info, String label) {
        LiveRow holder = new LiveRow();
        holder.label = label;
        holder.info = info;
        LinearLayout row = row();
        row.setPadding(dp(10), dp(8), dp(8), dp(8));
        row.setBackground(cell(12));
        ImageView icon = new ImageView(context);
        try {
            icon.setImageDrawable(context.getPackageManager().getApplicationIcon(info));
        } catch (RuntimeException ignored) { }
        icon.setContentDescription(label);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
        row.addView(icon);
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(10), 0, 0, 0);
        TextView name = text(label, 13f, NovaTheme.TEXT);
        name.setTypeface(NovaType.strong());
        name.setSingleLine(true);
        name.setMaxLines(1);
        labels.addView(name);
        holder.detail = text("", 10.5f, NovaTheme.DIM);
        labels.addView(holder.detail);
        row.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        holder.actions = new LinearLayout(context);
        holder.actions.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(holder.actions);
        holder.root = row;
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(6);
        memoryList.addView(row, rowLp);
        return holder;
    }

    private TextView smallButton(String label, View.OnClickListener listener) {
        TextView button = quietAction(label);
        button.setTextSize(11f);
        button.setMinHeight(dp(30));
        button.setPadding(dp(9), dp(5), dp(9), dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        button.setLayoutParams(lp);
        button.setOnClickListener(listener);
        return button;
    }

    private void syncRowActions(LiveRow holder, String pkg) {
        Long expiry = timedDisables.get(pkg);
        boolean perm = permDisables.contains(pkg);
        boolean timed = expiry != null && expiry > System.currentTimeMillis();
        boolean can = canStop(pkg, holder.info);
        String key = perm ? "perm" : timed ? "timed:" + (expiry / 60000L) : can ? "on" : "locked";
        if (key.equals(holder.stateKey)) return;
        holder.stateKey = key;
        holder.actions.removeAllViews();
        if ("on".equals(key)) {
            holder.actions.addView(smallButton(TIMER_MINUTES + "m",
                    v -> disableApp(pkg, holder.label, TIMER_MINUTES)));
            holder.actions.addView(smallButton("Disable",
                    v -> disableApp(pkg, holder.label, 0)));
        } else if (!"locked".equals(key)) {
            holder.actions.addView(smallButton("Enable",
                    v -> enableApp(pkg, holder.label)));
        }
    }

    /** Maps a process name to the longest installed package that owns it. */
    private String resolvePackage(String process) {
        if (process == null || process.isEmpty()) return null;
        if (process.startsWith("android.process.")) return null;
        if ("system".equals(process)) return "android";
        if (installedPackages == null) return null;
        String candidate = process;
        while (true) {
            if (installedPackages.contains(candidate)) return candidate;
            int cut = Math.max(candidate.lastIndexOf('.'), candidate.lastIndexOf(':'));
            if (cut <= 0) return null;
            candidate = candidate.substring(0, cut);
        }
    }

    private boolean canStop(String packageName, ApplicationInfo info) {
        if (packageName.equals(context.getPackageName())) return false;
        if ("android".equals(packageName)) return false;
        if ("com.android.systemui".equals(packageName)) return false;
        if ("moe.shizuku.privileged.api".equals(packageName)) return false;
        boolean userApp = (info.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
        boolean hasLauncher = context.getPackageManager()
                .getLaunchIntentForPackage(packageName) != null;
        return userApp || hasLauncher;
    }

    /** Shizuku disable: minutes <= 0 = permanent, otherwise auto re-enable. */
    private void disableApp(String pkg, String label, int minutes) {
        if (!validPkg(pkg)) return;
        memoryState.setText("Disabling…");
        NovaShizuku.exec(context, "pm disable --user 0 " + pkg
                + " && pm list packages -d " + pkg, (ok, output) -> {
            if (memoryState == null) return;
            if (output != null && output.contains(pkg)) {
                if (minutes > 0) {
                    long expiry = System.currentTimeMillis() + minutes * 60000L;
                    timedDisables.put(pkg, expiry);
                    toolPrefs().edit().putLong(KEY_UNTIL + pkg, expiry).apply();
                    scheduleEnable(pkg, expiry);
                    toast(label + " disabled for " + minutes + " minutes");
                } else {
                    permDisables.add(pkg);
                    savePermDisables();
                    toast(label + " disabled");
                }
                if (lastOutput != null) showMemoryRows(lastOutput);
            } else {
                toast("Could not disable " + label);
            }
            memoryState.setText("Live · 1s refresh");
        });
    }

    private void enableApp(String pkg, String label) {
        if (!validPkg(pkg)) return;
        memoryState.setText("Enabling…");
        NovaShizuku.exec(context, "pm enable --user 0 " + pkg, (ok, output) -> {
            if (memoryState == null) return;
            if (ok) {
                permDisables.remove(pkg);
                savePermDisables();
                timedDisables.remove(pkg);
                toolPrefs().edit().remove(KEY_UNTIL + pkg).apply();
                cancelEnable(pkg);
                toast(label + " enabled");
                if (lastOutput != null) showMemoryRows(lastOutput);
            } else {
                toast("Could not enable " + label);
            }
            memoryState.setText("Live · 1s refresh");
        });
    }

    private TextView hint(String message, boolean bold) {
        TextView view = text(message, 11.5f, NovaTheme.DIM);
        view.setPadding(dp(2), dp(4), dp(2), dp(4));
        if (bold) view.setTypeface(NovaType.strong());
        return view;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(9);
        return lp;
    }
}
