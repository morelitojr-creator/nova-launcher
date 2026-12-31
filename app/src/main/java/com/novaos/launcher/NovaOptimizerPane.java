package com.novaos.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Task-manager style optimizer. With Shizuku it reads every process's real RAM once a second,
 * and can stop an app, or disable it permanently or for a set time. Without Shizuku it only
 * shows what Android lets an ordinary app see.
 */
final class NovaOptimizerPane extends NovaToolPane {
    private static final String PREFS = "nova-optimizer";
    private static final String KEY_DISABLED = "dis_";
    private static final long TICK_MS = 1000L;
    private static final int TAB_APPS = 0;
    private static final int TAB_SYSTEM = 1;
    private static final int TAB_DISABLED = 2;
    private static final int TAB_SMART = 3;

    private static final Pattern PS_LINE = Pattern.compile("^\\s*(\\d+)\\s+(\\d+)\\s+(\\S+)");
    private static final Pattern MEM_LINE = Pattern.compile("^(\\w+):\\s+(\\d+)\\s+kB");

    private final Handler main = new Handler(Looper.getMainLooper());
    private final PackageManager pm;
    private final SharedPreferences prefs;
    private final TextView[] tabs = new TextView[4];
    private final TextView status;
    private final TextView memText;
    private final TextView deviceText;
    private final LinearLayout memFill;
    private final View memFillBar;
    private final View memFillRest;
    private final LinearLayout list;
    private final TextView timeoutButton;
    private final TextView shizukuButton;
    private final Map<String, RowHolder> rows = new LinkedHashMap<>();
    private final Runnable ticker = this::tick;

    private Set<String> installed;
    private Set<String> protectedPackages;
    private int tab = TAB_APPS;
    private boolean running;
    private boolean inFlight;
    private long lastReorder;
    private long maxRamKb = 1;
    private int tickCount;
    private String lastOrder = "";

    private static final class RowHolder {
        String key;
        String label;
        LinearLayout root;
        TextView detail;
        View barFill;
        View barRest;
        LinearLayout actions;
        boolean expanded;
        boolean canAct;
        boolean canDisable;
        long ramKb;
        int procs;
    }

    NovaOptimizerPane(Context context, Runnable closeOtherWindows) {
        super(context);
        pm = context.getPackageManager();
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        addView(page, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // Memory summary strip.
        LinearLayout summary = new LinearLayout(context);
        summary.setOrientation(LinearLayout.VERTICAL);
        summary.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout memRow = row();
        TextView memLabel = text("Memory", 11.5f, NovaTheme.DIM);
        memRow.addView(memLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        memText = text("", 12.5f, NovaTheme.TEXT);
        memText.setTypeface(NovaType.mono());
        memRow.addView(memText);
        summary.addView(memRow);
        memFill = new LinearLayout(context);
        memFill.setOrientation(LinearLayout.HORIZONTAL);
        memFill.setBackground(flat(0x22FFFFFF, 2));
        memFillBar = new View(context);
        memFillBar.setBackground(flat(NovaTheme.ACCENT, 2));
        memFillRest = new View(context);
        memFill.addView(memFillBar, new LinearLayout.LayoutParams(0, dp(4), 1f));
        memFill.addView(memFillRest, new LinearLayout.LayoutParams(0, dp(4), 1f));
        LinearLayout.LayoutParams fillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        fillLp.topMargin = dp(5);
        summary.addView(memFill, fillLp);
        deviceText = text("", 10.5f, NovaTheme.DIM);
        deviceText.setPadding(0, dp(5), 0, 0);
        summary.addView(deviceText);
        page.addView(summary);
        page.addView(divider());

        // Tabs + live status.
        LinearLayout bar = toolbar();
        String[] names = {"Apps", "System", "Disabled", "Smart"};
        for (int i = 0; i < 4; i++) {
            final int index = i;
            TextView tabView = deskButton(names[i], false);
            tabs[i] = tabView;
            tabView.setOnClickListener(v -> selectTab(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            lp.rightMargin = dp(4);
            bar.addView(tabView, lp);
        }
        View spacer = new View(context);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        status = text("", 10.5f, NovaTheme.DIM);
        bar.addView(status);
        page.addView(bar);
        page.addView(divider());

        // The process list.
        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(6), dp(8), dp(6));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Footer actions.
        page.addView(divider());
        LinearLayout footer = toolbar();
        shizukuButton = deskButton("Shizuku", false);
        shizukuButton.setOnClickListener(v -> handleShizuku());
        footer.addView(shizukuButton, footerLp());
        TextView free = deskButton("Free memory", true);
        free.setOnClickListener(v -> freeMemory());
        footer.addView(free, footerLp());
        timeoutButton = deskButton("Screen timeout", false);
        timeoutButton.setOnClickListener(v -> toggleTimeout());
        footer.addView(timeoutButton, footerLp());
        page.addView(footer);

        styleTabs();
        refreshDevice();
        reconcileTimers();
    }

    private LinearLayout.LayoutParams footerLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        lp.rightMargin = dp(4);
        return lp;
    }

    private Drawable flat(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        main.removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    /** One pass per second: device numbers every time, process list when Shizuku is ready. */
    private void tick() {
        if (!running) return;
        main.postDelayed(ticker, TICK_MS);
        if (!isShown()) return;
        refreshDevice();
        tickCount++;
        if (!NovaShizuku.canUse()) {
            if (NovaShizuku.granted()) NovaShizuku.bind();
            showShizukuState();
            return;
        }
        status.setText(tab == TAB_DISABLED || tab == TAB_SMART ? "" : "Live · 1 s");
        refreshShizukuButton();
        if (inFlight) return;
        if (tab == TAB_DISABLED) {
            if (tickCount % 3 == 0) loadDisabled();
            return;
        }
        if (tab == TAB_SMART) {
            if (tickCount == 0) showSmart();
            return;
        }
        inFlight = true;
        final int forTab = tab;
        NovaShizuku.exec(context,
                "grep -E '^(MemTotal|MemAvailable|MemFree|SwapTotal|SwapFree):' /proc/meminfo; "
                        + "echo ===; ps -A -o RSS,PID,NAME | sort -rn | head -120",
                (ok, output) -> {
                    inFlight = false;
                    if (!running || forTab != tab) return;
                    if (output == null || !output.contains("===")) {
                        status.setText("Unavailable");
                        return;
                    }
                    applySample(output);
                });
    }

    // ------------------------------------------------------------------ device strip

    private void refreshDevice() {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            showMemory(info.totalMem / 1024L, info.availMem / 1024L);
        }
        String battery = "";
        Intent sticky = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (sticky != null) {
            int level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            float tempC = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            int st = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            boolean charging = st == BatteryManager.BATTERY_STATUS_CHARGING
                    || st == BatteryManager.BATTERY_STATUS_FULL;
            if (level >= 0) {
                battery = String.format(Locale.US, "Battery %d%%%s · %.1f°C",
                        Math.round(level * 100f / Math.max(1, scale)),
                        charging ? " charging" : "", tempC);
            }
        }
        int timeout = 0;
        try {
            timeout = Settings.System.getInt(context.getContentResolver(),
                    Settings.System.SCREEN_OFF_TIMEOUT, 60000) / 1000;
        } catch (RuntimeException ignored) { }
        deviceText.setText(battery + (timeout > 0 ? " · Screen off " + timeout + " s" : ""));
        timeoutButton.setText(timeout > 0 && timeout <= 30 ? "Restore timeout" : "30 s timeout");
    }

    private void showMemory(long totalKb, long availKb) {
        long used = Math.max(0, totalKb - availKb);
        memText.setText(String.format(Locale.US, "%s / %s", mb(used), mb(totalKb)));
        float frac = totalKb <= 0 ? 0f : Math.min(1f, used / (float) totalKb);
        ((LinearLayout.LayoutParams) memFillBar.getLayoutParams()).weight = Math.max(0.001f, frac);
        ((LinearLayout.LayoutParams) memFillRest.getLayoutParams()).weight =
                Math.max(0.001f, 1f - frac);
        memFill.requestLayout();
    }

    private static String mb(long kb) {
        if (kb >= 1024L * 1024L) return String.format(Locale.US, "%.1f GB", kb / 1048576f);
        return String.format(Locale.US, "%d MB", kb / 1024L);
    }

    // ------------------------------------------------------------------ tabs

    private void selectTab(int index) {
        if (tab == index) return;
        tab = index;
        styleTabs();
        rows.clear();
        lastOrder = "";
        list.removeAllViews();
        if (index == TAB_DISABLED) loadDisabled();
        else if (index == TAB_SMART) { tickCount = 0; showSmart(); }
        else {
            tickCount = 0;
            main.removeCallbacks(ticker);
            main.post(ticker);
        }
    }

    private void styleTabs() {
        for (int i = 0; i < tabs.length; i++) {
            boolean on = i == tab;
            tabs[i].setBackground(on ? accentWash(6) : flat(0x00000000, 6));
            tabs[i].setTextColor(on ? NovaTheme.ACCENT : NovaTheme.DIM);
        }
    }

    // ------------------------------------------------------------------ sampling

    private void applySample(String output) {
        int split = output.indexOf("===");
        String memPart = output.substring(0, split);
        String psPart = output.substring(split + 3);

        long total = 0;
        long avail = 0;
        for (String line : memPart.split("\n")) {
            Matcher m = MEM_LINE.matcher(line.trim());
            if (!m.find()) continue;
            long v = Long.parseLong(m.group(2));
            if ("MemTotal".equals(m.group(1))) total = v;
            else if ("MemAvailable".equals(m.group(1))) avail = v;
        }
        if (total > 0) showMemory(total, avail);

        ensurePackages();
        final Map<String, long[]> usage = new HashMap<>();
        for (String line : psPart.split("\n")) {
            Matcher m = PS_LINE.matcher(line);
            if (!m.find()) continue;
            long rss;
            try {
                rss = Long.parseLong(m.group(1));
            } catch (NumberFormatException ex) {
                continue;
            }
            if (rss <= 0) continue;
            String pkg = resolvePackage(m.group(3));
            boolean app = pkg != null;
            String key = app ? pkg : m.group(3);
            if ((tab == TAB_APPS) != app) continue;
            long[] v = usage.get(key);
            if (v == null) {
                v = new long[]{0L, 0L};
                usage.put(key, v);
            }
            v[0] += rss;
            v[1]++;
        }

        List<String> keys = new ArrayList<>(usage.keySet());
        Collections.sort(keys, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                return Long.compare(usage.get(b)[0], usage.get(a)[0]);
            }
        });
        int limit = tab == TAB_APPS ? 40 : 30;
        if (keys.size() > limit) keys = new ArrayList<>(keys.subList(0, limit));
        maxRamKb = keys.isEmpty() ? 1 : Math.max(1, usage.get(keys.get(0))[0]);

        boolean anyExpanded = false;
        for (RowHolder r : rows.values()) anyExpanded |= r.expanded;

        for (String key : keys) {
            RowHolder holder = rows.get(key);
            if (holder == null) {
                holder = buildRow(key);
                if (holder == null) continue;
                rows.put(key, holder);
            }
            holder.ramKb = usage.get(key)[0];
            holder.procs = (int) usage.get(key)[1];
            updateRow(holder);
        }

        // Re-sort at most every 3 s, and never while a row is open under the user's finger.
        StringBuilder order = new StringBuilder();
        for (String key : keys) order.append(key).append('|');
        long now = System.currentTimeMillis();
        boolean first = list.getChildCount() == 0;
        if (first || (!anyExpanded && !order.toString().equals(lastOrder)
                && now - lastReorder >= 3000L)) {
            lastOrder = order.toString();
            lastReorder = now;
            list.removeAllViews();
            Set<String> keep = new HashSet<>(keys);
            rows.keySet().retainAll(keep);
            for (String key : keys) {
                RowHolder h = rows.get(key);
                if (h != null) list.addView(h.root);
            }
            if (first) stagger(list);
        }
    }

    private void updateRow(RowHolder h) {
        h.detail.setText(String.format(Locale.US, "%s · %d %s", mb(h.ramKb), h.procs,
                h.procs == 1 ? "process" : "processes"));
        float frac = Math.min(1f, h.ramKb / (float) maxRamKb);
        ((LinearLayout.LayoutParams) h.barFill.getLayoutParams()).weight = Math.max(0.001f, frac);
        ((LinearLayout.LayoutParams) h.barRest.getLayoutParams()).weight =
                Math.max(0.001f, 1f - frac);
        h.barFill.requestLayout();
    }

    private RowHolder buildRow(final String key) {
        final RowHolder h = new RowHolder();
        h.key = key;
        Drawable iconDrawable = null;
        String label = key;
        boolean isApp = tab == TAB_APPS;
        if (isApp) {
            try {
                ApplicationInfo info = pm.getApplicationInfo(key, 0);
                label = String.valueOf(pm.getApplicationLabel(info));
                iconDrawable = pm.getApplicationIcon(info);
                h.canAct = canAct(key, info);
                h.canDisable = h.canAct && canDisable(key);
            } catch (PackageManager.NameNotFoundException ex) {
                return null;
            }
        }
        h.label = label;

        h.root = new LinearLayout(context);
        h.root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = row();
        head.setPadding(dp(8), dp(6), dp(8), dp(6));
        head.setBackground(cell(6));
        if (iconDrawable != null) {
            ImageView iv = new ImageView(context);
            iv.setImageDrawable(iconDrawable);
            iv.setContentDescription(label);
            head.addView(iv, new LinearLayout.LayoutParams(dp(26), dp(26)));
        }
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(iconDrawable != null ? dp(10) : dp(2), 0, dp(8), 0);
        TextView name = text(label, 12.5f, NovaTheme.TEXT);
        name.setTypeface(NovaType.medium());
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(name);
        h.detail = text("", 10.5f, NovaTheme.DIM);
        h.detail.setTypeface(NovaType.mono());
        labels.addView(h.detail);
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(flat(0x18FFFFFF, 2));
        h.barFill = new View(context);
        h.barFill.setBackground(flat(NovaTheme.ACCENT, 2));
        h.barRest = new View(context);
        bar.addView(h.barFill, new LinearLayout.LayoutParams(0, dp(3), 1f));
        bar.addView(h.barRest, new LinearLayout.LayoutParams(0, dp(3), 1f));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        barLp.topMargin = dp(4);
        labels.addView(bar, barLp);
        head.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        h.root.addView(head, headLp);

        if (h.canAct) {
            h.actions = new LinearLayout(context);
            h.actions.setOrientation(LinearLayout.HORIZONTAL);
            h.actions.setPadding(dp(4), dp(4), dp(4), dp(2));
            h.actions.setVisibility(View.GONE);
            addAction(h, "Stop", false, () -> stopApp(h));
            if (h.canDisable) {
                addAction(h, "15 min", false, () -> disableApp(h, 15 * 60L));
                addAction(h, "1 hour", false, () -> disableApp(h, 60 * 60L));
                addAction(h, "4 hours", false, () -> disableApp(h, 4 * 60 * 60L));
                addAction(h, "Smart", false, () -> {
                    SmartFreeze.add(context, h.key, h.label);
                    rows.remove(h.key);
                    list.removeView(h.root);
                    lastOrder = "";
                });
                addAction(h, "Disable", true, () -> disableApp(h, 0L));
            }
            h.root.addView(h.actions);
            head.setOnClickListener(v -> {
                h.expanded = !h.expanded;
                h.actions.setVisibility(h.expanded ? View.VISIBLE : View.GONE);
            });
        }
        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rootLp.bottomMargin = dp(3);
        h.root.setLayoutParams(rootLp);
        return h;
    }

    private void addAction(RowHolder h, String label, boolean strong, Runnable run) {
        TextView button = deskButton(label, false);
        if (strong) {
            button.setTextColor(0xFFFF8F9E);
            button.setBackground(flat(0x22FF8F9E, 6));
        }
        button.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        lp.rightMargin = dp(4);
        h.actions.addView(button, lp);
    }

    // ------------------------------------------------------------------ app mapping

    private void ensurePackages() {
        if (installed != null) return;
        Set<String> names = new HashSet<>();
        for (ApplicationInfo info : pm.getInstalledApplications(0)) names.add(info.packageName);
        installed = names;

        Set<String> block = new HashSet<>();
        block.add(context.getPackageName());
        block.add("android");
        block.add("com.android.systemui");
        block.add("moe.shizuku.privileged.api");
        block.add("com.android.settings");
        block.add("com.android.phone");
        block.add("com.android.server.telecom");
        block.add("com.google.android.gms");
        block.add("com.google.android.gsf");
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo r : pm.queryIntentActivities(home, 0)) block.add(r.activityInfo.packageName);
        try {
            String ime = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null && ime.contains("/")) block.add(ime.substring(0, ime.indexOf('/')));
        } catch (RuntimeException ignored) { }
        protectedPackages = block;
    }

    /** Maps a process name to the longest installed package that owns it. */
    private String resolvePackage(String process) {
        if (process == null || process.isEmpty() || installed == null) return null;
        if (process.startsWith("android.process.") || "system".equals(process)) return null;
        String candidate = process;
        while (true) {
            if (installed.contains(candidate)) return candidate;
            int cut = Math.max(candidate.lastIndexOf('.'), candidate.lastIndexOf(':'));
            if (cut <= 0) return null;
            candidate = candidate.substring(0, cut);
        }
    }

    private boolean canAct(String pkg, ApplicationInfo info) {
        if (protectedPackages != null && protectedPackages.contains(pkg)) return false;
        boolean userApp = (info.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
        return userApp || pm.getLaunchIntentForPackage(pkg) != null;
    }

    private boolean canDisable(String pkg) {
        return !pkg.startsWith("com.android.providers.");
    }

    // ------------------------------------------------------------------ actions

    private void stopApp(RowHolder h) {
        NovaShizuku.exec(context, "am force-stop " + h.key, (ok, out) -> {
            if (!ok) toast("Could not stop " + h.label);
        });
    }

    /** seconds == 0 disables until the user enables it again. */
    private void disableApp(RowHolder h, long seconds) {
        String cmd = "pm disable-user --user 0 " + h.key + "; am force-stop " + h.key;
        if (seconds > 0) {
            // A detached shell re-enables it even if NOVA is closed; NOVA also re-checks on open.
            cmd += "; (sleep " + seconds + "; pm enable --user 0 " + h.key
                    + ") >/dev/null 2>&1 </dev/null &";
        }
        final long until = seconds > 0 ? System.currentTimeMillis() + seconds * 1000L : 0L;
        NovaShizuku.exec(context, cmd, (ok, out) -> {
            if (!ok) {
                toast("Could not disable " + h.label);
                return;
            }
            prefs.edit().putLong(KEY_DISABLED + h.key, until).apply();
            rows.remove(h.key);
            h.root.animate().alpha(0f).setDuration(160L).withEndAction(() -> {
                list.removeView(h.root);
                lastOrder = "";
            }).start();
        });
    }

    private void reconcileTimers() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (!e.getKey().startsWith(KEY_DISABLED) || !(e.getValue() instanceof Long)) continue;
            long until = (Long) e.getValue();
            if (until > 0 && until <= now) enablePackage(e.getKey().substring(KEY_DISABLED.length()),
                    null);
        }
    }

    private void enablePackage(final String pkg, final Runnable after) {
        if (!NovaShizuku.canUse()) return;
        NovaShizuku.exec(context, "pm enable --user 0 " + pkg, (ok, out) -> {
            if (ok) prefs.edit().remove(KEY_DISABLED + pkg).apply();
            else toast("Could not enable " + pkg);
            if (after != null) after.run();
        });
    }

    // ------------------------------------------------------------------ disabled tab

    private void loadDisabled() {
        if (inFlight) return;
        inFlight = true;
        NovaShizuku.exec(context, "pm list packages -d", (ok, output) -> {
            inFlight = false;
            if (!running || tab != TAB_DISABLED) return;
            List<String> packages = new ArrayList<>();
            if (output != null) {
                for (String line : output.split("\n")) {
                    line = line.trim();
                    if (line.startsWith("package:")) packages.add(line.substring(8));
                }
            }
            Collections.sort(packages);
            showDisabled(packages);
        });
    }

    private void showDisabled(List<String> packages) {
        StringBuilder sig = new StringBuilder();
        long now = System.currentTimeMillis();
        for (String p : packages) {
            sig.append(p).append(':').append(remaining(p, now)).append('|');
        }
        if (!packages.isEmpty() && sig.toString().equals(lastOrder)) return;
        lastOrder = sig.toString();
        list.removeAllViews();
        status.setText("");
        for (final String pkg : packages) {
            LinearLayout line = row();
            line.setPadding(dp(8), dp(6), dp(8), dp(6));
            line.setBackground(cell(6));
            String label = pkg;
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                label = String.valueOf(pm.getApplicationLabel(info));
                ImageView iv = new ImageView(context);
                iv.setImageDrawable(pm.getApplicationIcon(info));
                line.addView(iv, new LinearLayout.LayoutParams(dp(26), dp(26)));
            } catch (PackageManager.NameNotFoundException ignored) { }
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(10), 0, dp(8), 0);
            TextView name = text(label, 12.5f, NovaTheme.TEXT);
            name.setTypeface(NovaType.medium());
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            labels.addView(name);
            String left = remaining(pkg, now);
            if (!left.isEmpty()) labels.addView(text(left, 10.5f, NovaTheme.DIM));
            line.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView enable = deskButton("Enable", true);
            enable.setOnClickListener(v -> {
                enable.setEnabled(false);
                enablePackage(pkg, () -> {
                    lastOrder = "";
                    inFlight = false;
                    loadDisabled();
                });
            });
            line.addView(enable, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(3);
            list.addView(line, lp);
        }
        if (packages.isEmpty()) {
            TextView none = text("Nothing disabled", 12f, NovaTheme.DIM);
            none.setPadding(dp(4), dp(8), dp(4), dp(8));
            list.addView(none);
        }
    }

    private void showSmart() {
        list.removeAllViews();
        status.setText("");
        for (final String pkg : SmartFreeze.apps(context)) {
            LinearLayout line = row();
            line.setPadding(dp(8), dp(6), dp(8), dp(6));
            line.setBackground(cell(6));
            String label = SmartFreeze.label(context, pkg);
            ImageView iv = new ImageView(context);
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                label = String.valueOf(pm.getApplicationLabel(info));
                iv.setImageDrawable(pm.getApplicationIcon(info));
            } catch (PackageManager.NameNotFoundException ex) {
                iv.setImageDrawable(pm.getDefaultActivityIcon());
            }
            line.addView(iv, new LinearLayout.LayoutParams(dp(26), dp(26)));
            TextView name = text(label, 12.5f, NovaTheme.TEXT);
            name.setTypeface(NovaType.medium());
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setPadding(dp(10), 0, dp(8), 0);
            line.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView open = deskButton("Open", true);
            open.setOnClickListener(v -> SmartFreeze.launch(context, pkg));
            line.addView(open, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
            TextView drop = deskButton("Remove", false);
            drop.setOnClickListener(v -> {
                SmartFreeze.remove(context, pkg);
                showSmart();
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            dlp.leftMargin = dp(4);
            line.addView(drop, dlp);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(3);
            list.addView(line, lp);
        }
        if (SmartFreeze.apps(context).isEmpty()) {
            TextView none = text("No smart apps", 12f, NovaTheme.DIM);
            none.setPadding(dp(4), dp(8), dp(4), dp(8));
            list.addView(none);
        }
    }

    private String remaining(String pkg, long now) {
        long until = prefs.getLong(KEY_DISABLED + pkg, -1L);
        if (until < 0) return "";
        if (until == 0) return "Until enabled";
        long sec = Math.max(0L, (until - now) / 1000L);
        if (sec >= 3600) return String.format(Locale.US, "%d h %d min left", sec / 3600,
                (sec % 3600) / 60);
        if (sec >= 60) return String.format(Locale.US, "%d min left", (sec + 59) / 60);
        return sec + " s left";
    }

    // ------------------------------------------------------------------ shizuku + footer

    private void showShizukuState() {
        status.setText(NovaShizuku.status(context));
        refreshShizukuButton();
        if (list.getChildCount() == 0 || !rows.isEmpty()) {
            rows.clear();
            lastOrder = "";
            list.removeAllViews();
            String message;
            if (!NovaShizuku.installed(context)) message = "Shizuku is not installed";
            else if (!NovaShizuku.binderAlive()) message = "Shizuku is not running";
            else if (!NovaShizuku.granted()) message = "Shizuku access not granted";
            else message = "Connecting…";
            TextView note = text(message, 12f, NovaTheme.DIM);
            note.setPadding(dp(6), dp(10), dp(6), dp(10));
            list.addView(note);
        }
    }

    private void refreshShizukuButton() {
        if (!NovaShizuku.installed(context)) shizukuButton.setText("Get Shizuku");
        else if (!NovaShizuku.binderAlive()) shizukuButton.setText("Open Shizuku");
        else if (!NovaShizuku.granted()) shizukuButton.setText("Grant access");
        else shizukuButton.setText("Shizuku on");
    }

    private void handleShizuku() {
        if (!(context instanceof Activity)) return;
        Activity activity = (Activity) context;
        if (!NovaShizuku.installed(context) || !NovaShizuku.binderAlive()) {
            NovaShizuku.openManager(activity);
            return;
        }
        if (!NovaShizuku.granted()) {
            NovaShizuku.request(activity, () -> {
                main.removeCallbacks(ticker);
                main.post(ticker);
            });
            return;
        }
        NovaShizuku.bind();
    }

    private void freeMemory() {
        Runtime.getRuntime().gc();
        if (!NovaShizuku.granted()) {
            toast("Shizuku is needed to free memory");
            return;
        }
        NovaShizuku.boost(context, (ok, output) -> {
            if (!ok) toast("Could not free memory");
        });
    }

    private void toggleTimeout() {
        try {
            int current = Settings.System.getInt(context.getContentResolver(),
                    Settings.System.SCREEN_OFF_TIMEOUT, 60000);
            boolean restore = current <= 30000;
            int target = restore ? prefs.getInt("previous_timeout", 60000) : 30000;
            if (!restore) prefs.edit().putInt("previous_timeout", current).apply();
            if (NovaShizuku.granted()) {
                NovaShizuku.setScreenTimeout(context, target, (ok, output) -> {
                    if (!ok) toast("Could not change the screen timeout");
                    refreshDevice();
                });
            } else if (Settings.System.canWrite(context)) {
                Settings.System.putInt(context.getContentResolver(),
                        Settings.System.SCREEN_OFF_TIMEOUT, target);
                refreshDevice();
            } else {
                context.startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.fromParts("package", context.getPackageName(), null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        } catch (RuntimeException ex) {
            toast("Could not change the screen timeout");
        }
    }
}
