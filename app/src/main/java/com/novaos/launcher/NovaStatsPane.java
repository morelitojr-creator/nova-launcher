package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Statistics: screen time, app usage with Addicted/Normal/Unused
 * categories, and focus follow-through (exercise minutes, completed vs
 * planned sessions, distraction minutes while focus was active).
 * All data is collected on-device by NavService into StatsStore
 * (400-day retention); UsageStats backfills the last 30 days of
 * per-app foreground time when usage access is granted.
 */
final class NovaStatsPane extends NovaToolPane {
    private static final int[] RANGES = {1, 7, 30, 365};
    private static final String[] RANGE_LABELS = {"Today", "Week", "Month", "Year"};

    private final LinearLayout body;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int rangeDays = 7;
    private final ArrayList<TextView> rangeChips = new ArrayList<>();
    private final ArrayList<TextView> chartChips = new ArrayList<>();
    private StatsChartView chartView;
    private LinearLayout legendBox;
    private int chartMode;

    NovaStatsPane(Context context) {
        super(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(16));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout head = row();
        TextView title = title("Statistics");
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView refresh = deskButton("Refresh", false);
        refresh.setOnClickListener(v -> {
            StatsStore.backfillUsageStats(context, 30, () -> main.post(() -> rebuild(true)));
            rebuild(true);
        });
        head.addView(refresh);
        root.addView(head, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout chips = row();
        chips.setPadding(0, dp(8), 0, 0);
        for (int i = 0; i < RANGES.length; i++) {
            final int days = RANGES[i];
            TextView chip = text(RANGE_LABELS[i], 12f, NovaTheme.TEXT);
            chip.setTypeface(NovaType.strong());
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setBackground(cell(14));
            Motion.applyPressSoft(chip);
            chip.setTag("chip" + days);
            rangeChips.add(chip);
            chip.setOnClickListener(v -> {
                rangeDays = days;
                rebuild(true);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            chips.addView(chip, lp);
        }
        root.addView(chips, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        chartMode = context.getSharedPreferences("nova_launcher", android.content.Context.MODE_PRIVATE)
                .getInt("stats_chart", StatsChartView.MODE_PIE);
        LinearLayout chartChipsRow = row();
        chartChipsRow.setPadding(0, dp(8), 0, 0);
        String[] chartNames = {"Pie", "Bar", "Line", "Flow", "Map"};
        for (int i = 0; i < chartNames.length; i++) {
            final int m = i;
            TextView chip = text(chartNames[i], 12f, NovaTheme.TEXT);
            chip.setTypeface(NovaType.strong());
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(10), dp(7), dp(10), dp(7));
            chip.setBackground(cell(14));
            Motion.applyPressSoft(chip);
            chip.setOnClickListener(v -> {
                chartMode = m;
                context.getSharedPreferences("nova_launcher", android.content.Context.MODE_PRIVATE)
                        .edit().putInt("stats_chart", m).apply();
                rebuild(true);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            chartChipsRow.addView(chip, lp);
            chartChips.add(chip);
        }
        root.addView(chartChipsRow, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout chartCard = card(16);
        chartView = new StatsChartView(context);
        chartCard.addView(chartView, new LayoutParams(-1, dp(230)));
        legendBox = new LinearLayout(context);
        legendBox.setOrientation(LinearLayout.VERTICAL);
        legendBox.setPadding(0, dp(8), 0, 0);
        chartCard.addView(legendBox);
        LinearLayout.LayoutParams chartLp = new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        chartLp.topMargin = dp(10);
        root.addView(chartCard, chartLp);

        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        root.addView(scroll(body));

        rebuild(false);
        StatsStore.backfillUsageStats(context, 30, () -> main.post(() -> rebuild(true)));
    }

    // ------------------------------------------------------------------ data

    private static final class Totals {
        long screenSec, unlocks, pickups, notifs, plugs, distractSec;
        long focusPlanned, focusCompleted, focusMinutes, exerciseMinutes, longestSec;
        final Map<String, long[]> apps = new HashMap<>(); // pkg -> [sec, launches]
        final Map<String, Long> trans = new HashMap<>();
    }

    private Totals totalsFor(long fromMs, long toMs) {
        Totals t = new Totals();
        synchronized (StatsStore.class) {
            JSONObject days = StatsStore.data(context).optJSONObject("days");
            if (days == null) return t;
            Iterator<String> keys = days.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Long dayMs = parseDay(key);
                if (dayMs == null || dayMs < fromMs || dayMs >= toMs) continue;
                JSONObject d = days.optJSONObject(key);
                if (d == null) continue;
                t.screenSec += d.optLong("screenSec", 0);
                t.unlocks += d.optLong("unlocks", 0);
                t.pickups += d.optLong("pickups", 0);
                t.notifs += d.optLong("notifs", 0);
                t.plugs += d.optLong("plugs", 0);
                t.distractSec += d.optLong("distractSec", 0);
                t.focusPlanned += d.optLong("focusPlanned", 0);
                t.focusCompleted += d.optLong("focusCompleted", 0);
                t.focusMinutes += d.optLong("focusMinutes", 0);
                t.exerciseMinutes += d.optLong("exerciseMinutes", 0);
                t.longestSec = Math.max(t.longestSec, d.optLong("longestSec", 0));
                JSONObject transObj = d.optJSONObject("transitions");
                if (transObj != null) {
                    Iterator<String> tk = transObj.keys();
                    while (tk.hasNext()) {
                        String k = tk.next();
                        t.trans.put(k, t.trans.getOrDefault(k, 0L) + transObj.optLong(k, 0L));
                    }
                }
                JSONObject apps = d.optJSONObject("apps");
                if (apps != null) {
                    Iterator<String> pkgs = apps.keys();
                    while (pkgs.hasNext()) {
                        String pkg = pkgs.next();
                        JSONObject app = apps.optJSONObject(pkg);
                        if (app == null) continue;
                        long[] cur = t.apps.get(pkg);
                        if (cur == null) {
                            cur = new long[2];
                            t.apps.put(pkg, cur);
                        }
                        cur[0] += app.optLong("sec", 0);
                        cur[1] += app.optLong("launches", 0);
                    }
                }
            }
        }
        return t;
    }

    private static Long parseDay(String key) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(key).getTime();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ UI

    private void styleChips() {
        for (int i = 0; i < rangeChips.size(); i++) {
            boolean selected = RANGES[i] == rangeDays;
            rangeChips.get(i).setBackground(selected ? accentWash(14) : cell(14));
            rangeChips.get(i).setTextColor(selected ? NovaTheme.ACCENT : NovaTheme.TEXT);
        }
    }

    private void rebuild(boolean animate) {
        styleChips();
        body.removeAllViews();
        long now = System.currentTimeMillis();
        long from = startOfDay(now) - (rangeDays - 1L) * 86400000L;
        Totals t = totalsFor(from, now + 86400000L);
        double days = Math.max(1, rangeDays);

        if (!StatsStore.hasUsageAccess(context)) {
            LinearLayout card = card(16);
            TextView label = text("Usage access off", 14f, NovaTheme.TEXT);
            label.setTypeface(NovaType.strong());
            card.addView(label);
            TextView allow = quietAction("Allow usage access");
            allow.setOnClickListener(v -> {
                try {
                    context.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (RuntimeException e) {
                    toast("Can't open usage access settings");
                }
            });
            LinearLayout.LayoutParams allowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            allowLp.topMargin = dp(8);
            card.addView(allow, allowLp);
            body.addView(card, matchWrap());
        }

        updateChart(t, from);

        body.addView(section("Screen"));
        LinearLayout row1 = pairRow();
        row1.addView(statCard("Screen time", fmtDur(t.screenSec / (long) days) + "/day",
                fmtDur(t.screenSec) + " total"), weightLp());
        row1.addView(statCard("Unlocks", String.valueOf(Math.round(t.unlocks / days)) + "/day",
                t.pickups + " pickups"), weightLp2());
        body.addView(row1, matchWrap());

        LinearLayout row2 = pairRow();
        long follow = t.focusPlanned > 0
                ? Math.round(100.0 * t.focusCompleted / t.focusPlanned) : -1;
        row2.addView(statCard("Follow-through", follow < 0 ? "—" : follow + "%",
                t.focusCompleted + " of " + t.focusPlanned + " sessions"), weightLp());
        row2.addView(statCard("Exercise", fmtMinutes(t.exerciseMinutes),
                t.focusCompleted + " focus sessions done"), weightLp2());
        body.addView(row2, matchWrap());

        LinearLayout row3 = pairRow();
        row3.addView(statCard("Focus time", fmtMinutes(t.focusMinutes),
                "completed blocks"), weightLp());
        row3.addView(statCard("Distraction", fmtDur(t.distractSec),
                "other apps during focus"), weightLp2());
        body.addView(row3, matchWrap());

        LinearLayout row4 = pairRow();
        row4.addView(statCard("Notifications", String.valueOf(Math.round(t.notifs / days)) + "/day",
                t.notifs + " total"), weightLp());
        row4.addView(statCard("Longest session", fmtDur(t.longestSec),
                t.plugs + " charges plugged"), weightLp2());
        body.addView(row4, matchWrap());

        String cur = NavService.foregroundPkg();
        String[] pred = cur == null ? null : StatsStore.predictNext(context, cur);
        body.addView(section("Next"));
        body.addView(statCard("Next likely",
                pred == null ? "\u2014" : labelOf(pred[0]),
                pred == null ? "open apps to learn" : "after " + labelOf(cur) + " \u00B7 " + pred[1] + "%"),
                matchWrap());

        body.addView(section("Apps"));
        List<Map.Entry<String, long[]>> ranked = new ArrayList<>(t.apps.entrySet());
        ranked.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        int shown = 0;
        for (Map.Entry<String, long[]> e : ranked) {
            if (shown++ >= 20) break;
            body.addView(appRow(e.getKey(), e.getValue(), days), matchWrap());
        }
        if (ranked.isEmpty()) {
            body.addView(text("No app usage yet", 13f, NovaTheme.DIM), matchWrap());
        }

        Set<String> unused = unusedPackages(t.apps.keySet());
        if (!unused.isEmpty()) {
            body.addView(section("Unused"));
            int n = 0;
            for (String pkg : unused) {
                if (n++ >= 10) break;
                body.addView(appRow(pkg, new long[]{0, 0}, days), matchWrap());
            }
            if (unused.size() > 10) {
                body.addView(text("+" + (unused.size() - 10) + " more", 12f, NovaTheme.DIM),
                        matchWrap());
            }
        }

        body.addView(section("Last 7 days"));
        for (int i = 6; i >= 0; i--) {
            long dayMs = startOfDay(now) - i * 86400000L;
            Totals dt = totalsFor(dayMs, dayMs + 86400000L);
            String date = new SimpleDateFormat("EEE MMM d", Locale.US).format(new Date(dayMs));
            LinearLayout row = row();
            row.setPadding(dp(4), dp(6), dp(4), dp(6));
            TextView d = text(date, 13f, NovaTheme.TEXT);
            row.addView(d, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView v = text(fmtDur(dt.screenSec) + " · focus " + dt.focusCompleted + "/" + dt.focusPlanned,
                    12f, NovaTheme.DIM);
            row.addView(v);
            body.addView(row, matchWrap());
        }

        TextView note = text("Saved on this device · up to 400 days", 11.5f, NovaTheme.DIM);
        note.setPadding(dp(4), dp(16), dp(4), 0);
        body.addView(note, matchWrap());

        if (animate) stagger(body);
    }

    private View appRow(String pkg, long[] secLaunches, double days) {
        LinearLayout row = card(14);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        try {
            Drawable icon = context.getPackageManager().getApplicationIcon(pkg);
            if (icon != null) {
                ImageView iv = new ImageView(context);
                iv.setImageDrawable(icon);
                iv.setContentDescription(labelOf(pkg));
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(30), dp(30));
                ilp.rightMargin = dp(10);
                row.addView(iv, ilp);
            }
        } catch (Exception ignored) { }
        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = text(labelOf(pkg), 14f, NovaTheme.TEXT);
        name.setTypeface(NovaType.strong());
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);
        long perDaySec = days > 0 ? Math.round(secLaunches[0] / days) : 0;
        String sub = secLaunches[0] <= 0
                ? "Unused"
                : fmtDur(secLaunches[0]) + " · " + fmtDur(perDaySec) + "/day · "
                        + secLaunches[1] + " launches";
        TextView subView = text(sub, 12f, NovaTheme.DIM);
        texts.addView(subView);
        row.addView(texts);

        String category = categoryOf(secLaunches[0], days);
        TextView pill = text(category, 10.5f,
                "Addicted".equals(category) ? 0xFFFF8F9E : NovaTheme.DIM);
        pill.setTypeface(NovaType.strong());
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(10), dp(4), dp(10), dp(4));
        pill.setBackground(cell(12));
        row.addView(pill);
        return row;
    }

    private String categoryOf(long totalSec, double days) {
        if (totalSec <= 0) return "Unused";
        long perDay = days > 0 ? Math.round(totalSec / days) : totalSec;
        return perDay >= 7200 ? "Addicted" : "Normal";
    }

    private Set<String> unusedPackages(Set<String> used) {
        Set<String> out = new HashSet<>();
        try {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (android.content.pm.ResolveInfo info :
                    context.getPackageManager().queryIntentActivities(q, 0)) {
                if (info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg != null && !pkg.equals(context.getPackageName()) && !used.contains(pkg)) {
                    out.add(pkg);
                }
            }
        } catch (RuntimeException ignored) { }
        ArrayList<String> sorted = new ArrayList<>(out);
        Collections.sort(sorted);
        return new java.util.LinkedHashSet<>(sorted);
    }

    private String labelOf(String pkg) {
        try {
            CharSequence label = context.getPackageManager().getApplicationLabel(
                    context.getPackageManager().getApplicationInfo(pkg, 0));
            return label == null ? pkg : label.toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    private LinearLayout pairRow() {
        LinearLayout r = row();
        r.setPadding(0, 0, 0, dp(8));
        return r;
    }

    private LinearLayout.LayoutParams weightLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(4);
        return lp;
    }

    private LinearLayout.LayoutParams weightLp2() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(4);
        return lp;
    }

    private LinearLayout.LayoutParams matchWrap() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(4);
        return lp;
    }

    private void styleChartChips() {
        for (int i = 0; i < chartChips.size(); i++) {
            boolean selected = i == chartMode;
            chartChips.get(i).setBackground(selected ? accentWash(14) : cell(14));
            chartChips.get(i).setTextColor(selected ? NovaTheme.ACCENT : NovaTheme.TEXT);
        }
    }

    private String categoryLabel(String pkg) {
        try {
            int cat = context.getPackageManager().getApplicationInfo(pkg, 0)
                    .category;
            switch (cat) {
                case android.content.pm.ApplicationInfo.CATEGORY_GAME: return "Games";
                case android.content.pm.ApplicationInfo.CATEGORY_VIDEO: return "Video";
                case android.content.pm.ApplicationInfo.CATEGORY_AUDIO: return "Music";
                case android.content.pm.ApplicationInfo.CATEGORY_SOCIAL: return "Social";
                case android.content.pm.ApplicationInfo.CATEGORY_NEWS: return "News";
                case android.content.pm.ApplicationInfo.CATEGORY_MAPS: return "Maps";
                case android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY: return "Work";
                case android.content.pm.ApplicationInfo.CATEGORY_IMAGE: return "Images";
                case android.content.pm.ApplicationInfo.CATEGORY_ACCESSIBILITY: return "Tools";
                default: return "Other";
            }
        } catch (Exception e) {
            return "Other";
        }
    }

    private void legendRow(int color, String text) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(2), 0, dp(2));
        View dot = new View(context);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        dot.setBackground(bg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dlp.rightMargin = dp(8);
        dot.setLayoutParams(dlp);
        r.addView(dot);
        r.addView(text(text, 12f, NovaTheme.DIM));
        legendBox.addView(r);
    }

    private void updateChart(Totals t, long fromMs) {
        styleChartChips();
        legendBox.removeAllViews();
        chartView.setMode(chartMode);
        long now = System.currentTimeMillis();
        switch (chartMode) {
            case StatsChartView.MODE_PIE: {
                Map<String, Long> byCat = new HashMap<>();
                for (Map.Entry<String, long[]> e : t.apps.entrySet()) {
                    String cat = categoryLabel(e.getKey());
                    byCat.put(cat, byCat.getOrDefault(cat, 0L) + e.getValue()[0]);
                }
                List<Map.Entry<String, Long>> sorted = new ArrayList<>(byCat.entrySet());
                sorted.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
                List<String> labels = new ArrayList<>();
                List<Long> vals = new ArrayList<>();
                long other = 0;
                for (int i = 0; i < sorted.size(); i++) {
                    if (i < 5) {
                        labels.add(sorted.get(i).getKey());
                        vals.add(sorted.get(i).getValue());
                    } else {
                        other += sorted.get(i).getValue();
                    }
                }
                if (other > 0) { labels.add("Other"); vals.add(other); }
                chartView.setPie(labels, vals, fmtDur(t.screenSec));
                for (int i = 0; i < labels.size(); i++) {
                    legendRow(StatsChartView.COLORS[i % StatsChartView.COLORS.length],
                            labels.get(i) + " \u00B7 " + fmtDur(vals.get(i)));
                }
                break;
            }
            case StatsChartView.MODE_BAR: {
                List<Map.Entry<String, long[]>> ranked = new ArrayList<>(t.apps.entrySet());
                ranked.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
                List<String> labels = new ArrayList<>();
                List<Long> vals = new ArrayList<>();
                for (int i = 0; i < ranked.size() && i < 8; i++) {
                    labels.add(labelOf(ranked.get(i).getKey()));
                    vals.add(ranked.get(i).getValue()[0]);
                }
                chartView.setBars(labels, vals);
                for (int i = 0; i < labels.size(); i++) {
                    legendRow(StatsChartView.COLORS[i % StatsChartView.COLORS.length],
                            labels.get(i) + " \u00B7 " + fmtDur(vals.get(i)));
                }
                break;
            }
            case StatsChartView.MODE_LINE: {
                float[] mins = new float[rangeDays];
                synchronized (StatsStore.class) {
                    org.json.JSONObject days = StatsStore.data(context).optJSONObject("days");
                    if (days != null) {
                        Iterator<String> keys = days.keys();
                        while (keys.hasNext()) {
                            String key = keys.next();
                            Long dayMs = parseDay(key);
                            if (dayMs == null) continue;
                            int idx = (int) ((dayMs - fromMs) / 86400000L);
                            if (idx >= 0 && idx < rangeDays) {
                                mins[idx] = days.optJSONObject(key).optLong("screenSec", 0) / 60f;
                            }
                        }
                    }
                }
                chartView.setLine(mins);
                float peak = 0;
                for (float v : mins) peak = Math.max(peak, v);
                legendBox.addView(text("Daily screen time \u00B7 peak " + Math.round(peak) + "m",
                        12f, NovaTheme.DIM));
                break;
            }
            case StatsChartView.MODE_FLOW: {
                List<Map.Entry<String, Long>> sorted = new ArrayList<>(t.trans.entrySet());
                sorted.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
                List<StatsChartView.Flow> flows = new ArrayList<>();
                for (int i = 0; i < sorted.size() && i < 8; i++) {
                    String key = sorted.get(i).getKey();
                    int sep = key.indexOf('>');
                    if (sep <= 0) continue;
                    flows.add(new StatsChartView.Flow(
                            labelOf(key.substring(0, sep)),
                            labelOf(key.substring(sep + 1)),
                            sorted.get(i).getValue()));
                }
                chartView.setFlows(flows);
                if (!flows.isEmpty()) {
                    StatsChartView.Flow top = flows.get(0);
                    legendRow(StatsChartView.COLORS[0],
                            top.from + " \u2192 " + top.to + " \u00B7 " + top.count + " times");
                }
                break;
            }
            default: { // MAP heatmap, last 182 days
                int days = 182;
                long firstDay = startOfDay(now) - (days - 1L) * 86400000L;
                long[] secs = new long[days];
                synchronized (StatsStore.class) {
                    org.json.JSONObject daysObj = StatsStore.data(context).optJSONObject("days");
                    if (daysObj != null) {
                        for (int i = 0; i < days; i++) {
                            String key = new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                                    .format(new Date(firstDay + i * 86400000L));
                            org.json.JSONObject d = daysObj.optJSONObject(key);
                            secs[i] = d == null ? 0 : d.optLong("screenSec", 0);
                        }
                    }
                }
                chartView.setHeatmap(firstDay, secs);
                legendBox.addView(text("Last 26 weeks \u00B7 brighter = more screen time",
                        12f, NovaTheme.DIM));
                break;
            }
        }
    }

    private View statCard(String label, String value, String sub) {
        LinearLayout card = card(16);
        TextView l = text(label, 11f, NovaTheme.DIM);
        l.setAllCaps(true);
        l.setLetterSpacing(0.08f);
        l.setTypeface(NovaType.strong());
        card.addView(l);
        TextView v = text(value, 19f, NovaTheme.TEXT);
        v.setTypeface(NovaType.strong());
        v.setPadding(0, dp(3), 0, dp(1));
        card.addView(v);
        if (sub != null && !sub.isEmpty()) {
            card.addView(text(sub, 11.5f, NovaTheme.DIM));
        }
        return card;
    }

    private static String fmtDur(long sec) {
        if (sec < 60) return sec + "s";
        long m = sec / 60;
        if (m < 60) return m + "m";
        long h = m / 60;
        long rm = m % 60;
        return rm == 0 ? h + "h" : h + "h " + rm + "m";
    }

    private static String fmtMinutes(long minutes) {
        if (minutes < 60) return minutes + "m";
        long h = minutes / 60;
        long rm = minutes % 60;
        return rm == 0 ? h + "h" : h + "h " + rm + "m";
    }

    private static long startOfDay(long ms) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(ms);
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }
}
