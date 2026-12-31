package com.novaos.switcher;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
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
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Executors;

/**
 * TEST version switcher, standalone on purpose: it stays installed no matter
 * which NOVA build (main, Lite, old) is active, so versions can be switched
 * freely from here. Lists builds served by the dev machine
 * (http://127.0.0.1:8765 over the adb reverse tunnel, ~/nova-versions),
 * numbered oldest -> newest (#1 is the first build; Lite/Main/Switcher
 * builds carry their own sub-rank too). Tapping one downloads it and
 * opens the system installer. The last good list is cached on-device,
 * so a dropped tunnel shows the saved list instead of an empty screen.
 * Not part of shipped updates.
 */
public final class MainActivity extends Activity {
    private static final String VERSIONS_URL = "http://127.0.0.1:8765/versions.json";
    private static final String VERSIONS_BASE = "http://127.0.0.1:8765/";
    private static final String CACHE_PREFS = "nova_versions_cache";
    private static final String CACHE_KEY = "json";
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
    private static final int DESC = 0xFFC9CED6;
    private static final int ACCENT = 0xFFFFB224;
    private static final int RED = 0xFFFF8F9E;
    private static final int ACTIVE_SURFACE = 0x2EFFB224;

    private static final int ST_IDLE = 0;
    private static final int ST_CONNECTING = 1;
    private static final int ST_OK = 2;
    private static final int ST_OFFLINE = 3;

    private static final class Issue {
        String text = "";
        String kind = "";
        int fixedIn;
    }

    private static final String[] AI_KEYS = {"claude", "muse", "flint", "deepseek", "other", "unattributed"};
    private static final String[] AI_TITLES = {"Claude", "Muse", "Flint", "DeepSeek", "Other AI", "Unattributed"};

    private static final class Entry {
        String file = "";
        String label = "";
        String pkg = "";
        String versionName = "";
        long versionCode = -1;
        String channel = "";
        String sha = "";
        String description = "";
        final ArrayList<String> features = new ArrayList<>();
        final ArrayList<Issue> issues = new ArrayList<>();
        final int[] aiSplit = new int[AI_KEYS.length];
        String aiSummary = "";
        String prompt = "";
        long builtAt;
        long commitAt;
        long size;
        int seq;
    }

    private LinearLayout rowsBox;
    private ScrollView scrollView;
    private final ArrayList<Entry> displayEntries = new ArrayList<>();
    private final Map<String, Integer> numberByFile = new HashMap<>();
    private final Map<String, Integer> rankByFile = new HashMap<>();
    private int renderedCount;
    private String lastRaw;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable autoRefresh = new Runnable() {
        @Override public void run() {
            if (!refreshing && !downloading) refreshVersions();
            handler.postDelayed(this, 8000L);
        }
    };
    private TextView subtitleView;
    private TextView statusText;
    private GradientDrawable statusDotBg;
    private ProgressBar statusProgress;
    private TextView retryPill;
    private final ArrayList<Entry> versions = new ArrayList<>();
    private final Map<String, TextView> rowMetaByFile = new HashMap<>();
    private boolean refreshing;
    private boolean downloading;
    private boolean listBuilt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadCache();
        buildShell();
        if (!versions.isEmpty()) {
            updateStatus("Saved list", ST_OK);
            buildList(false);
        } else {
            updateStatus("Not loaded yet", ST_IDLE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (rowsBox != null && rowsBox.getChildCount() == 0 && !versions.isEmpty()) {
            buildList(false);
        }
        if (!refreshing && !downloading) refreshVersions();
        handler.removeCallbacks(autoRefresh);
        handler.postDelayed(autoRefresh, 8000L);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(autoRefresh);
        super.onPause();
    }

    // ------------------------------------------------------------------ shell

    private void buildShell() {
        ScrollView scroll = new ScrollView(this);
        scrollView = scroll;
        scroll.setBackgroundColor(BG);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            if (renderedCount < displayEntries.size() && scrollView.getChildAt(0) != null
                    && y + scrollView.getHeight()
                            >= scrollView.getChildAt(0).getHeight() - dp(240)) {
                renderChunk(25, true);
            }
        });
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(22), dp(16), dp(32));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = text("NOVA Versions", 26f, TEXT, true);
        title.setPadding(dp(4), 0, 0, dp(2));
        root.addView(title);
        subtitleView = text("Newest first \u00B7 #1 is the first build", 12.5f, DIM, false);
        subtitleView.setPadding(dp(4), 0, 0, dp(2));
        root.addView(subtitleView);
        TextView legend = text("AI % from commit credits \u00B7 prompt shown when recorded",
                11f, DIM, false);
        legend.setPadding(dp(4), 0, 0, dp(14));
        root.addView(legend);

        // Status card: connection state at a glance, updates in place.
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setGravity(Gravity.CENTER_VERTICAL);
        statusCard.setPadding(dp(16), dp(13), dp(12), dp(13));
        statusCard.setBackground(glass(22, 0x1CFFFFFF));
        shadow(statusCard, 22, 10);
        statusCard.setClickable(true);
        statusCard.setOnClickListener(v -> {
            if (!refreshing && !downloading) refreshVersions();
        });
        applyPress(statusCard);

        View dot = new View(this);
        statusDotBg = new GradientDrawable();
        statusDotBg.setShape(GradientDrawable.OVAL);
        statusDotBg.setColor(DIM);
        dot.setBackground(statusDotBg);
        statusCard.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));

        statusText = text("", 13f, TEXT, false);
        statusText.setPadding(dp(10), 0, dp(8), 0);
        statusCard.addView(statusText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusProgress = new ProgressBar(this);
        statusProgress.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        statusProgress.setVisibility(View.GONE);
        statusCard.addView(statusProgress, new LinearLayout.LayoutParams(dp(18), dp(18)));

        retryPill = text("Refresh", 11f, ACCENT, true);
        retryPill.setGravity(Gravity.CENTER);
        retryPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        retryPill.setBackground(glass(14, ACTIVE_SURFACE));
        retryPill.setClickable(true);
        retryPill.setOnClickListener(v -> {
            if (!refreshing && !downloading) refreshVersions();
        });
        statusCard.addView(retryPill);

        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.bottomMargin = dp(12);
        root.addView(statusCard, statusLp);

        rowsBox = new LinearLayout(this);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(rowsBox);
        setContentView(scroll);
    }

    private void updateStatus(String message, int mode) {
        if (statusText == null) return;
        statusText.setText(message);
        int dotColor = mode == ST_OFFLINE ? RED : mode == ST_IDLE ? DIM : ACCENT;
        statusDotBg.setColor(dotColor);
        statusProgress.setVisibility(mode == ST_CONNECTING ? View.VISIBLE : View.GONE);
        retryPill.setText(mode == ST_OFFLINE ? "Retry" : "Refresh");
        retryPill.setVisibility(mode == ST_CONNECTING ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------------ data

    private void loadCache() {
        try {
            String cached = getSharedPreferences(CACHE_PREFS, MODE_PRIVATE)
                    .getString(CACHE_KEY, null);
            if (cached != null && !cached.isEmpty()) {
                versions.addAll(parseEntries(cached));
                lastRaw = cached;
            }
        } catch (JSONException ignored) {
        }
    }

    private static ArrayList<Entry> parseEntries(String raw) throws JSONException {
        JSONArray array = new JSONArray(raw);
        ArrayList<Entry> out = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            Entry e = new Entry();
            e.file = item.optString("file", "").trim();
            if (e.file.isEmpty()) continue;
            e.label = item.optString("label", e.file).trim();
            e.pkg = item.optString("package", "");
            e.versionName = item.optString("versionName", "");
            e.versionCode = item.optLong("versionCode", -1);
            e.channel = item.optString("channel", "");
            e.sha = item.optString("sha", "");
            e.description = item.optString("description", "").trim();
            e.builtAt = item.optLong("builtAt", 0);
            e.commitAt = item.optLong("commitAt", 0);
            e.size = item.optLong("size", 0);
            e.seq = item.optInt("seq", 0);
            JSONArray feats = item.optJSONArray("features");
            if (feats != null) {
                for (int j = 0; j < feats.length(); j++) {
                    String f = feats.optString(j, "").trim();
                    if (!f.isEmpty()) e.features.add(f);
                }
            }
            JSONArray iss = item.optJSONArray("issues");
            if (iss != null) {
                for (int j = 0; j < iss.length(); j++) {
                    JSONObject io = iss.optJSONObject(j);
                    if (io == null) continue;
                    Issue issue = new Issue();
                    issue.text = io.optString("text", "").trim();
                    issue.kind = io.optString("kind", "");
                    issue.fixedIn = io.optInt("fixedIn", 0);
                    if (!issue.text.isEmpty()) e.issues.add(issue);
                }
            }
            JSONObject split = item.optJSONObject("aiSplit");
            if (split != null) {
                for (int j = 0; j < AI_KEYS.length; j++) {
                    e.aiSplit[j] = split.optInt(AI_KEYS[j], 0);
                }
            }
            e.aiSummary = item.optString("aiSummary", "").trim();
            e.prompt = item.optString("prompt", "").trim();
            if (e.channel.isEmpty()) e.channel = channelOfPackage(e.pkg);
            out.add(e);
        }
        return out;
    }

    private static String channelOfPackage(String pkg) {
        if ("com.novaos.launcher".equals(pkg)) return "main";
        if ("com.novaos.lite".equals(pkg)) return "lite";
        if ("com.novaos.switcher".equals(pkg)) return "switcher";
        return "other";
    }

    private static String channelTitle(String channel) {
        switch (channel) {
            case "lite": return "Lite";
            case "main": return "Main";
            case "switcher": return "Switcher";
            default: return "Build";
        }
    }

    private void refreshVersions() {
        if (refreshing || downloading) return;
        refreshing = true;
        updateStatus(versions.isEmpty() ? "Connecting\u2026" : "Connecting\u2026 (saved list shown)", ST_CONNECTING);
        postIo(() -> {
            String raw = null;
            // Short attempts: the status card already says what is happening,
            // so a dead tunnel fails fast into the clear offline state.
            for (int attempt = 0; attempt < 2 && raw == null; attempt++) {
                try {
                    HttpURLConnection connection =
                            (HttpURLConnection) new URL(VERSIONS_URL).openConnection();
                    connection.setConnectTimeout(2500);
                    connection.setReadTimeout(6000);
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
                    raw = text.toString();
                } catch (Exception e) {
                    android.util.Log.e("NovaVersions", "fetch failed (attempt " + attempt + ")", e);
                    try { Thread.sleep(700L); } catch (InterruptedException ignored) { }
                }
            }
            final String fetchedRaw = raw;
            runOnUiThread(() -> {
                refreshing = false;
                ArrayList<Entry> fetched = null;
                if (fetchedRaw != null) {
                    try {
                        fetched = parseEntries(fetchedRaw);
                    } catch (JSONException ignored) {
                    }
                }
                if (fetched != null && fetchedRaw != null && fetchedRaw.equals(lastRaw) && listBuilt) {
                    updateStatus("Connected \u00B7 " + versions.size() + " builds", ST_OK);
                } else if (fetched != null) {
                    boolean changed = fetched.size() != versions.size();
                    lastRaw = fetchedRaw;
                    versions.clear();
                    versions.addAll(fetched);
                    getSharedPreferences(CACHE_PREFS, MODE_PRIVATE).edit()
                            .putString(CACHE_KEY, fetchedRaw).apply();
                    updateStatus("Connected \u00B7 " + versions.size() + " builds", ST_OK);
                    buildList(!listBuilt || changed);
                } else if (!versions.isEmpty()) {
                    updateStatus("Not connected \u00B7 showing saved list", ST_OFFLINE);
                } else {
                    updateStatus("Not connected \u00B7 server/tunnel down", ST_OFFLINE);
                }
            });
        });
    }

    // ------------------------------------------------------------------ list

    private void buildList(boolean animate) {
        if (rowsBox == null) return;
        rowsBox.removeAllViews();
        rowMetaByFile.clear();
        displayEntries.clear();
        numberByFile.clear();
        rankByFile.clear();
        renderedCount = 0;
        listBuilt = true;

        ArrayList<Entry> sorted = new ArrayList<>(versions);
        Collections.sort(sorted, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                long ta = a.commitAt > 0 ? a.commitAt : a.builtAt;
                long tb = b.commitAt > 0 ? b.commitAt : b.builtAt;
                if (ta != tb) return ta < tb ? -1 : 1;
                if (a.seq != b.seq) return a.seq < b.seq ? -1 : 1;
                return a.file.compareTo(b.file);
            }
        });

        Map<String, Integer> channelCounts = new HashMap<>();
        Map<String, Integer> channelRanks = new HashMap<>();
        for (Entry e : sorted) channelCounts.put(e.channel, channelCounts.getOrDefault(e.channel, 0) + 1);
        if (subtitleView != null) {
            StringBuilder sub = new StringBuilder();
            sub.append(sorted.size()).append(sorted.size() == 1 ? " build" : " builds");
            sub.append(" \u00B7 newest first");
            for (String ch : new String[]{"main", "lite", "switcher"}) {
                Integer c = channelCounts.get(ch);
                if (c != null && c > 0) {
                    sub.append(" \u00B7 ").append(channelTitle(ch)).append(' ').append(c);
                }
            }
            subtitleView.setText(sub.toString());
        }

        if (sorted.isEmpty()) {
            TextView empty = text("No versions loaded", 13f, DIM, false);
            empty.setPadding(dp(6), dp(10), dp(6), 0);
            rowsBox.addView(empty);
            return;
        }

        // Numbers/ranks are chronological (oldest = #1); the list itself
        // renders newest-first so the latest builds are on top. Rows are
        // materialized in chunks (30 first, then 25 as you scroll) so
        // hundreds of shadowed cards never build on one frame.
        int chrono = 0;
        for (Entry e : sorted) {
            chrono++;
            numberByFile.put(e.file, chrono);
            int rankInChannel = channelRanks.getOrDefault(e.channel, 0) + 1;
            channelRanks.put(e.channel, rankInChannel);
            rankByFile.put(e.file, rankInChannel);
        }
        Collections.reverse(sorted);
        displayEntries.addAll(sorted);
        renderChunk(30, animate);
    }

    private void renderChunk(int count, boolean animate) {
        if (rowsBox == null) return;
        int end = Math.min(displayEntries.size(), renderedCount + count);
        for (int i = renderedCount; i < end; i++) {
            Entry e = displayEntries.get(i);
            View row = buildRow(e,
                    numberByFile.getOrDefault(e.file, i + 1),
                    rankByFile.getOrDefault(e.file, 1));
            rowsBox.addView(row);
            if (animate) {
                animateRowIn(row, Math.min((i - renderedCount) * 16, 320));
            }
        }
        renderedCount = end;
    }

    private View buildRow(final Entry e, int number, int rankInChannel) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(11), dp(14), dp(11));
        row.setBackground(glass(22, 0x1CFFFFFF));
        shadow(row, 22, 3);
        row.setClickable(true);
        applyPress(row);

        boolean first = number == 1;
        TextView badge = text("#" + number, 12f, first ? BG : TEXT, true);
        badge.setGravity(Gravity.CENTER);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.OVAL);
        badgeBg.setColor(first ? ACCENT : 0x26FFFFFF);
        badge.setBackground(badgeBg);
        row.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsLp.leftMargin = dp(12);
        textsLp.rightMargin = dp(8);
        texts.setLayoutParams(textsLp);

        String titleText = channelTitle(e.channel) + " \u00B7 "
                + (e.sha.isEmpty() ? e.label : e.sha);
        TextView title = text(titleText, 15f, TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(title);

        if (!e.description.isEmpty()) {
            TextView desc = text(e.description, 12.5f, DESC, false);
            desc.setMaxLines(2);
            desc.setEllipsize(android.text.TextUtils.TruncateAt.END);
            desc.setPadding(0, dp(2), 0, 0);
            texts.addView(desc);
        }

        int shownFeatures = Math.min(2, e.features.size());
        for (int i = 0; i < shownFeatures; i++) {
            TextView feat = text("\u2022 " + e.features.get(i), 11.5f, DESC, false);
            feat.setSingleLine(true);
            feat.setEllipsize(android.text.TextUtils.TruncateAt.END);
            feat.setPadding(0, dp(2), 0, 0);
            texts.addView(feat);
        }
        if (e.features.size() > shownFeatures) {
            TextView more = text("+" + (e.features.size() - shownFeatures) + " more features",
                    11f, DIM, false);
            more.setPadding(0, dp(2), 0, 0);
            texts.addView(more);
        }

        int shownIssues = Math.min(2, e.issues.size());
        for (int i = 0; i < shownIssues; i++) {
            Issue issue = e.issues.get(i);
            String prefix = "fixed".equals(issue.kind) ? "Fixed glitch: " : "Known issue: ";
            String suffix = "";
            if (!"fixed".equals(issue.kind) && issue.fixedIn > 0) {
                suffix = " \u00B7 fixed in #" + issue.fixedIn;
            }
            TextView iss = text(prefix + issue.text + suffix, 11.5f, RED, false);
            iss.setMaxLines(2);
            iss.setEllipsize(android.text.TextUtils.TruncateAt.END);
            iss.setPadding(0, dp(2), 0, 0);
            texts.addView(iss);
        }
        if (e.issues.size() > shownIssues) {
            TextView more = text("+" + (e.issues.size() - shownIssues) + " more issues",
                    11f, RED, false);
            more.setPadding(0, dp(2), 0, 0);
            texts.addView(more);
        }

        TextView aiLine = text("AI \u2014 " + aiLineText(e), 11.5f, ACCENT, false);
        aiLine.setSingleLine(true);
        aiLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        aiLine.setPadding(0, dp(3), 0, 0);
        texts.addView(aiLine);

        if (!e.prompt.isEmpty()) {
            TextView promptView = text("Prompt: " + e.prompt, 11.5f, DIM, false);
            promptView.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.ITALIC));
            promptView.setMaxLines(3);
            promptView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            promptView.setPadding(0, dp(2), 0, 0);
            texts.addView(promptView);
        }

        String meta = metaLine(e, rankInChannel);
        TextView metaView = text(meta, 11.5f, DIM, false);
        metaView.setSingleLine(true);
        metaView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        metaView.setPadding(0, dp(2), 0, 0);
        metaView.setTag(meta);
        texts.addView(metaView);
        rowMetaByFile.put(e.file, metaView);
        row.addView(texts);

        TextView pill = text(channelTitle(e.channel), 10f, TEXT, true);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(10), dp(4), dp(10), dp(4));
        pill.setBackground(glass(12, 0x26FFFFFF));
        row.addView(pill);

        String state = meta + (e.description.isEmpty() ? "" : ", " + e.description);
        row.setContentDescription(titleText + ", " + state);
        row.setOnClickListener(v -> downloadVersion(e));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    private String aiLineText(Entry e) {
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        for (int i = 0; i < AI_KEYS.length - 1; i++) {
            if (e.aiSplit[i] > 0) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(AI_TITLES[i]).append(' ').append(e.aiSplit[i]).append('%');
                any = true;
            }
        }
        String who = e.aiSummary.isEmpty() ? "No AI credit in commit" : e.aiSummary;
        if (!any) return who;
        return who + " \u00B7 " + sb.toString();
    }

    private String metaLine(Entry e, int rankInChannel) {
        ArrayList<String> parts = new ArrayList<>();
        parts.add(channelTitle(e.channel) + " #" + rankInChannel);
        if (e.versionCode > 0) parts.add("vc" + e.versionCode);
        if (!e.versionName.isEmpty()) parts.add(e.versionName);
        long when = e.commitAt > 0 ? e.commitAt : e.builtAt;
        if (when > 0) {
            parts.add(new SimpleDateFormat("MMM d", Locale.US).format(new Date(when * 1000L)));
        }
        if (e.size > 0) {
            parts.add((e.size / (1024 * 1024)) + "." + ((e.size / 102400) % 10) + " MB");
        }
        if (e.pkg.equals(getPackageName()) && e.versionCode == BuildConfig.VERSION_CODE) {
            parts.add("This version");
        }
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append(part);
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ download

    private void downloadVersion(final Entry e) {
        if (refreshing || downloading) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException | SecurityException ignored) { }
            return;
        }
        final String fileName = e.file;
        downloading = true;
        updateStatus("Downloading " + e.label, ST_CONNECTING);
        setRowMeta(fileName, "Downloading\u2026");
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
                                if (percent >= lastPercent + 5) {
                                    lastPercent = percent;
                                    final String status = "Downloading " + percent + "%";
                                    runOnUiThread(() -> {
                                        if (statusText != null) statusText.setText(status);
                                        TextView meta = rowMetaByFile.get(fileName);
                                        if (meta != null && meta.getTag() instanceof String) {
                                            meta.setText(meta.getTag() + " \u00B7 " + percent + "%");
                                        }
                                    });
                                }
                            }
                        }
                    }
                    ok = true;
                } catch (Exception ex) {
                    android.util.Log.e("NovaVersions", "download failed (attempt " + attempt + ")", ex);
                    if (outFile != null) outFile.delete();
                    try { Thread.sleep(800L << attempt); } catch (InterruptedException ignored) { }
                }
            }
            final File downloaded = ok ? outFile : null;
            runOnUiThread(() -> {
                downloading = false;
                TextView meta = rowMetaByFile.get(fileName);
                if (meta != null && meta.getTag() instanceof String) {
                    meta.setText((String) meta.getTag());
                }
                if (downloaded != null) {
                    updateStatus("Downloaded " + e.label, ST_OK);
                    openInstaller(downloaded);
                } else {
                    updateStatus("Download failed \u00B7 " + e.label, ST_OFFLINE);
                    toast("Can't download " + e.label);
                }
            });
        });
    }

    private void setRowMeta(String fileName, String text) {
        TextView meta = rowMetaByFile.get(fileName);
        if (meta != null) meta.setText(text);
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

    // ------------------------------------------------------------------ style/motion

    private GradientDrawable glass(int radiusDp, int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(radiusDp));
        bg.setColor(color);
        bg.setStroke(dp(1), 0x14FFFFFF);
        return bg;
    }

    /** Island-style shadow: elevation follows the rounded card outline. */
    private void shadow(View view, int radiusDp, int elevDp) {
        final int r = dp(radiusDp);
        view.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
            }
        });
        view.setClipToOutline(true);
        view.setElevation(dp(elevDp));
    }

    /** Liquid press: squash in fast, spring back with a slight overshoot. */
    private void applyPress(View v) {
        AnimatorSet pressed = new AnimatorSet();
        pressed.playTogether(
                ObjectAnimator.ofFloat(v, "scaleX", 0.96f),
                ObjectAnimator.ofFloat(v, "scaleY", 0.96f));
        pressed.setDuration(90);
        AnimatorSet released = new AnimatorSet();
        released.playTogether(
                ObjectAnimator.ofFloat(v, "scaleX", 1f),
                ObjectAnimator.ofFloat(v, "scaleY", 1f));
        released.setInterpolator(new OvershootInterpolator(0.8f));
        released.setDuration(300);
        android.animation.StateListAnimator animator = new android.animation.StateListAnimator();
        animator.addState(new int[]{android.R.attr.state_pressed}, pressed);
        animator.addState(new int[]{}, released);
        v.setStateListAnimator(animator);
    }

    /** Liquid entrance: rows spring up into place with a soft overshoot. */
    private void animateRowIn(View row, long delayMs) {
        row.setAlpha(0f);
        row.setScaleX(0.94f);
        row.setScaleY(0.94f);
        row.setTranslationY(dp(20));
        row.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setInterpolator(new SpringInterpolator(0.72f, 420L))
                .setDuration(420L)
                .setStartDelay(delayMs)
                .start();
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
