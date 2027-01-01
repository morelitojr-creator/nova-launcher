package com.novaos.launcher;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * On-device statistics store: one JSON file in filesDir, per-day rollups
 * retained for 400 days (just over a year). All mutators are synchronized
 * on this class; writes are debounced onto a single IO thread.
 *
 * Collected per day: screen-on seconds + sessions (pickups), unlocks,
 * notifications posted, charging plug-ins, longest screen session,
 * first/last activity minute, night (23:00-05:00) screen seconds,
 * distraction seconds (focus active while another app is foreground),
 * focus planned/completed sessions + minutes, exercise minutes, and
 * per-app foreground seconds + launches.
 */
final class StatsStore {
    private static final String FILE = "stats_store.json";
    private static final long RETAIN_MS = 400L * 86400000L;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "NOVA-StatsIO");
        t.setDaemon(true);
        return t;
    });
    private static JSONObject root;
    private static long lastSaveMs;

    private StatsStore() { }

    // ------------------------------------------------------------------ master tracking pause

    /** Master switch (Nova Controls "Tracking"): while paused, no collector
     *  below records anything and no save is written. Existing data is kept;
     *  readers (the Statistics pane) are unaffected. Default: collecting. */
    static boolean trackingPaused(Context c) {
        try {
            return c.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE)
                    .getBoolean("tracking_paused", false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void setTrackingPaused(Context c, boolean paused) {
        c.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE).edit()
                .putBoolean("tracking_paused", paused)
                .putBoolean("collect_data", !paused).apply();
    }

    private static boolean paused(Context c) {
        return trackingPaused(c) || !collecting(c);
    }

    /** Lite-branch master switch (Settings > Data collection): same gate. */
    static boolean collecting(Context c) {
        return c.getApplicationContext().getSharedPreferences("nova_launcher", Context.MODE_PRIVATE)
                .getBoolean("collect_data", true);
    }

    // ------------------------------------------------------------------ base

    static synchronized JSONObject data(Context c) {
        return rootLocked(c);
    }

    private static JSONObject rootLocked(Context c) {
        if (root == null) {
            root = new JSONObject();
            try {
                File f = new File(c.getFilesDir(), FILE);
                if (f.exists()) {
                    byte[] buf = new byte[(int) f.length()];
                    try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                        int off = 0;
                        while (off < buf.length) {
                            int n = in.read(buf, off, buf.length - off);
                            if (n <= 0) break;
                            off += n;
                        }
                    }
                    root = new JSONObject(new String(buf, "UTF-8"));
                }
            } catch (Exception ignored) { }
            pruneLocked(System.currentTimeMillis());
        }
        return root;
    }

    private static void pruneLocked(long now) {
        try {
            JSONObject days = root.optJSONObject("days");
            if (days == null) return;
            List<String> dead = new ArrayList<>();
            Iterator<String> keys = days.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Long t = parseDay(key);
                if (t != null && now - t > RETAIN_MS) dead.add(key);
            }
            for (String key : dead) days.remove(key);
        } catch (RuntimeException ignored) { }
    }

    private static long version;
    private static long lastPruneMs;
    private static volatile boolean trailingSave;
    private static final android.os.Handler MAIN_H = new android.os.Handler(android.os.Looper.getMainLooper());

    /** Throttled save. Serialising a year of data happens on the IO thread, never on the caller. */
    static void saveAsync(final Context c) {
        if (paused(c)) return;
        final Context app = c.getApplicationContext();
        IO.execute(() -> saveNow(app, false));
    }

    private static void saveNow(final Context app, boolean force) {
        final String snapshot;
        synchronized (StatsStore.class) {
            long now = System.currentTimeMillis();
            long wait = 30000L - (now - lastSaveMs);
            if (!force && wait > 0) {
                if (!trailingSave) {
                    trailingSave = true;
                    MAIN_H.postDelayed(() -> {
                        trailingSave = false;
                        IO.execute(() -> saveNow(app, true));
                    }, wait + 50L);
                }
                return;
            }
            lastSaveMs = now;
            if (now - lastPruneMs > 3600000L) {
                lastPruneMs = now;
                pruneLocked(now);
            }
            snapshot = rootLocked(app).toString();
        }
        try {
            File f = new File(app.getFilesDir(), FILE);
            File tmp = new File(app.getFilesDir(), FILE + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(snapshot.getBytes("UTF-8"));
            }
            if (!tmp.renameTo(f)) {
                try (FileOutputStream out = new FileOutputStream(f)) {
                    out.write(snapshot.getBytes("UTF-8"));
                }
            }
        } catch (Exception ignored) { }
    }

    static void flush(Context c) {
        if (paused(c)) return;
        final Context app = c.getApplicationContext();
        IO.execute(() -> saveNow(app, true));
    }

    // ------------------------------------------------------------------ days

    private static final ThreadLocal<SimpleDateFormat> DAY_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        }
    };

    private static String dayKey(long ms) {
        return DAY_FMT.get().format(new Date(ms));
    }

    private static Long parseDay(String key) {
        try {
            return DAY_FMT.get().parse(key).getTime();
        } catch (Exception e) {
            return null;
        }
    }

    private static long startOfDay(long ms) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(ms);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private static JSONObject dayLocked(Context c, long ms) {
        JSONObject days = data(c).optJSONObject("days");
        if (days == null) {
            days = new JSONObject();
            try { data(c).put("days", days); } catch (Exception ignored) { }
        }
        String key = dayKey(ms);
        JSONObject day = days.optJSONObject(key);
        if (day == null) {
            day = new JSONObject();
            try {
                days.put(key, day);
            } catch (Exception ignored) { }
        }
        return day;
    }

    private static void addLong(Context c, long atMs, String field, long delta) {
        if (delta == 0) return;
        JSONObject day = dayLocked(c, atMs);
        try {
            day.put(field, day.optLong(field, 0L) + delta);
        } catch (Exception ignored) { }
    }

    /** Calls {@code body} per [from,to) chunk split at local midnights. */
    private interface Chunk { void apply(long start, long end); }

    private static void chunkByDay(long from, long to, Chunk body) {
        long cur = from;
        while (cur < to) {
            long chunkEnd = Math.min(to, startOfDay(cur) + 86400000L);
            if (chunkEnd <= cur) break;
            body.apply(cur, chunkEnd);
            cur = chunkEnd;
        }
    }

    // ------------------------------------------------------------------ events

    static void recordForeground(Context c, String pkg, long fromMs, long toMs) {
        if (paused(c)) return; IO.execute(() -> recordForegroundImpl(c, pkg, fromMs, toMs));
    }

    private static synchronized void recordForegroundImpl(Context c, String pkg, long fromMs, long toMs) {
        version++;
        if (pkg == null || pkg.isEmpty() || toMs <= fromMs) return;
        long durSec = (toMs - fromMs) / 1000L;
        if (durSec > 2700L) {
            JSONObject bday = dayLocked(c, fromMs);
            try {
                bday.put("binges", bday.optLong("binges", 0L) + 1L);
                bday.put("bingeSec", bday.optLong("bingeSec", 0L) + durSec);
            } catch (Exception ignored) { }
        }
        chunkByDay(fromMs, toMs, (start, end) -> {
            long secs = (end - start) / 1000L;
            if (secs <= 0) return;
            JSONObject apps = dayLocked(c, start).optJSONObject("apps");
            if (apps == null) {
                apps = new JSONObject();
                try { dayLocked(c, start).put("apps", apps); } catch (Exception ignored) { }
            }
            JSONObject app = apps.optJSONObject(pkg);
            if (app == null) {
                app = new JSONObject();
                try { apps.put(pkg, app); } catch (Exception ignored) { }
            }
            try {
                app.put("sec", app.optLong("sec", 0L) + secs);
            } catch (Exception ignored) { }
        });
        saveAsync(c);
    }

    static void recordTransition(Context c, String fromPkg, String toPkg, long atMs) {
        if (paused(c)) return; IO.execute(() -> recordTransitionImpl(c, fromPkg, toPkg, atMs));
    }

    private static synchronized void recordTransitionImpl(Context c, String fromPkg, String toPkg, long atMs) {
        version++;
        if (fromPkg == null || toPkg == null || fromPkg.equals(toPkg)) return;
        JSONObject day = dayLocked(c, atMs);
        JSONObject trans = day.optJSONObject("transitions");
        if (trans == null) {
            trans = new JSONObject();
            try { day.put("transitions", trans); } catch (Exception ignored) { }
        }
        String key = fromPkg + ">" + toPkg;
        try {
            trans.put(key, trans.optLong(key, 0L) + 1L);
        } catch (Exception ignored) { }
        saveAsync(c);
    }

    static synchronized long todayScreenSec(Context c, long now) {
        return dayLocked(c, now).optLong("screenSec", 0L);
    }

    /** Most likely next package after {@code fromPkg}: {pkg, percent} or null. */
    static synchronized String[] predictNext(Context c, String fromPkg) {
        if (fromPkg == null || fromPkg.isEmpty()) return null;
        JSONObject days = data(c).optJSONObject("days");
        if (days == null) return null;
        Map<String, Long> counts = new HashMap<>();
        long total = 0;
        Iterator<String> dk = days.keys();
        while (dk.hasNext()) {
            JSONObject day = days.optJSONObject(dk.next());
            JSONObject trans = day == null ? null : day.optJSONObject("transitions");
            if (trans == null) continue;
            Iterator<String> tk = trans.keys();
            while (tk.hasNext()) {
                String key = tk.next();
                int sep = key.indexOf('>');
                if (sep <= 0 || !key.substring(0, sep).equals(fromPkg)) continue;
                long n = trans.optLong(key, 0L);
                String to = key.substring(sep + 1);
                counts.put(to, counts.getOrDefault(to, 0L) + n);
                total += n;
            }
        }
        if (total <= 0) return null;
        String best = null;
        long bestN = -1;
        for (Map.Entry<String, Long> e : counts.entrySet()) {
            if (e.getValue() > bestN) { bestN = e.getValue(); best = e.getKey(); }
        }
        if (best == null) return null;
        return new String[]{best, String.valueOf(Math.round(100.0 * bestN / total))};
    }

    static void recordLaunch(Context c, String pkg, long atMs) {
        if (paused(c)) return; IO.execute(() -> recordLaunchImpl(c, pkg, atMs));
    }

    private static synchronized void recordLaunchImpl(Context c, String pkg, long atMs) {
        version++;
        if (pkg == null || pkg.isEmpty()) return;
        JSONObject apps = dayLocked(c, atMs).optJSONObject("apps");
        if (apps == null) {
            apps = new JSONObject();
            try { dayLocked(c, atMs).put("apps", apps); } catch (Exception ignored) { }
        }
        JSONObject app = apps.optJSONObject(pkg);
        if (app == null) {
            app = new JSONObject();
            try { apps.put(pkg, app); } catch (Exception ignored) { }
        }
        try {
            app.put("launches", app.optLong("launches", 0L) + 1L);
        } catch (Exception ignored) { }
        try {
            JSONObject hourApps = data(c).optJSONObject("hourApps");
            if (hourApps == null) {
                hourApps = new JSONObject();
                data(c).put("hourApps", hourApps);
            }
            int hour = minuteOfDay(atMs) / 60;
            JSONObject bucket = hourApps.optJSONObject(String.valueOf(hour));
            if (bucket == null) {
                bucket = new JSONObject();
                hourApps.put(String.valueOf(hour), bucket);
            }
            bucket.put(pkg, bucket.optLong(pkg, 0L) + 1L);
        } catch (Exception ignored) { }
        saveAsync(c);
    }

    private static long screenOnSince = -1L;

    static void screenOn(Context c, long atMs) {
        if (paused(c)) return; IO.execute(() -> screenOnImpl(c, atMs));
    }

    private static synchronized void screenOnImpl(Context c, long atMs) {
        version++;
        screenOnSince = atMs;
        JSONObject day = dayLocked(c, atMs);
        try {
            day.put("pickups", day.optLong("pickups", 0L) + 1L);
            int minute = minuteOfDay(atMs);
            long first = day.optLong("firstMin", -1L);
            if (first < 0 || minute < first) day.put("firstMin", minute);
            long last = day.optLong("lastMin", -1L);
            if (minute > last) day.put("lastMin", minute);
        } catch (Exception ignored) { }
        saveAsync(c);
    }

    static void screenOff(Context c, long atMs) {
        if (paused(c)) return; IO.execute(() -> screenOffImpl(c, atMs));
    }

    private static synchronized void screenOffImpl(Context c, long atMs) {
        version++;
        long since = screenOnSince;
        screenOnSince = -1L;
        if (since < 0 || atMs <= since) return;
        long sessionSec = (atMs - since) / 1000L;
        chunkByDay(since, atMs, (start, end) -> {
            long secs = (end - start) / 1000L;
            if (secs <= 0) return;
            JSONObject day = dayLocked(c, start);
            try {
                day.put("screenSec", day.optLong("screenSec", 0L) + secs);
                day.put("nightSec", day.optLong("nightSec", 0L) + nightOverlapSec(start, end));
            } catch (Exception ignored) { }
        });
        JSONObject day = dayLocked(c, since);
        try {
            if (sessionSec > day.optLong("longestSec", 0L)) {
                day.put("longestSec", sessionSec);
            }
        } catch (Exception ignored) { }
        saveAsync(c);
    }

    private static int minuteOfDay(long ms) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(ms);
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
    }

    private static long nightOverlapSec(long from, long to) {
        long total = 0;
        long dayStart = startOfDay(from);
        for (long d = dayStart - 86400000L; d <= dayStart + 86400000L; d += 86400000L) {
            long nightStart = d + 23L * 3600000L;
            long nightEnd = d + 86400000L + 5L * 3600000L;
            long s = Math.max(from, nightStart);
            long e = Math.min(to, nightEnd);
            if (e > s) total += (e - s) / 1000L;
        }
        return total;
    }

    static void recordUnlock(Context c, long atMs) {
        if (paused(c)) return; IO.execute(() -> recordUnlockImpl(c, atMs));
    }

    private static synchronized void recordUnlockImpl(Context c, long atMs) {
        version++;
        addLong(c, atMs, "unlocks", 1L);
        saveAsync(c);
    }

    static void recordPlug(Context c, long atMs) {
        if (paused(c)) return; IO.execute(() -> recordPlugImpl(c, atMs));
    }

    private static synchronized void recordPlugImpl(Context c, long atMs) {
        version++;
        addLong(c, atMs, "plugs", 1L);
        saveAsync(c);
    }

    static void addDistractionSec(Context c, long atMs, long secs) {
        if (paused(c)) return; IO.execute(() -> addDistractionSecImpl(c, atMs, secs));
    }

    private static synchronized void addDistractionSecImpl(Context c, long atMs, long secs) {
        version++;
        addLong(c, atMs, "distractSec", secs);
        saveAsync(c);
    }

    static void addNotifications(Context c, long atMs, long count) {
        if (paused(c)) return; IO.execute(() -> addNotificationsImpl(c, atMs, count));
    }

    private static synchronized void addNotificationsImpl(Context c, long atMs, long count) {
        version++;
        addLong(c, atMs, "notifs", count);
        saveAsync(c);
    }

    static boolean looksLikeExercise(String label, String pkg) {
        String s = ((label == null ? "" : label) + " " + (pkg == null ? "" : pkg)).toLowerCase(Locale.US);
        return s.contains("workout") || s.contains("exercise") || s.contains("sixpack")
                || s.contains("six pack") || s.contains("abs") || s.contains("gym")
                || s.contains("fitness") || s.contains("yoga") || s.contains("stretch")
                || s.contains("train") || s.contains("run");
    }

    static void recordFocusPlanned(Context c, long atMs) {
        if (paused(c)) return; IO.execute(() -> recordFocusPlannedImpl(c, atMs));
    }

    private static synchronized void recordFocusPlannedImpl(Context c, long atMs) {
        version++;
        addLong(c, atMs, "focusPlanned", 1L);
        saveAsync(c);
    }

    static void recordFocusCompleted(Context c, long atMs, long minutes, boolean exercise) {
        if (paused(c)) return; IO.execute(() -> recordFocusCompletedImpl(c, atMs, minutes, exercise));
    }

    private static synchronized void recordFocusCompletedImpl(Context c, long atMs, long minutes, boolean exercise) {
        version++;
        JSONObject day = dayLocked(c, atMs);
        try {
            day.put("focusCompleted", day.optLong("focusCompleted", 0L) + 1L);
            day.put("focusMinutes", day.optLong("focusMinutes", 0L) + minutes);
            if (exercise) {
                day.put("exerciseMinutes", day.optLong("exerciseMinutes", 0L) + minutes);
            }
        } catch (Exception ignored) { }
        saveAsync(c);
    }

    // ------------------------------------------------------------------ access

    static boolean hasUsageAccess(Context c) {
        try {
            android.app.AppOpsManager ops =
                    (android.app.AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode = ops.checkOpNoThrow(
                    android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), c.getPackageName());
            return mode == android.app.AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Seeds per-app foreground/launches from UsageStats for the last {@code days}. */
    static void backfillUsageStats(final Context c, final int days, final Runnable done) {
        if (paused(c)) { if (done != null) done.run(); return; }
        IO.execute(() -> {
            try {
                if (hasUsageAccess(c)) {
                    UsageStatsManager usm =
                            (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
                    if (usm != null) {
                        long now = System.currentTimeMillis();
                        long from = now - days * 86400000L;
                        List<UsageStats> stats = usm.queryUsageStats(
                                UsageStatsManager.INTERVAL_DAILY, from, now);
                        if (stats != null) {
                            synchronized (StatsStore.class) {
                                for (UsageStats st : stats) {
                                    if (st == null || st.getPackageName() == null) continue;
                                    long fgSec = st.getTotalTimeInForeground() / 1000L;
                                    if (fgSec <= 0) continue;
                                    long dayMs = startOfDay(st.getLastTimeUsed() > 0
                                            ? st.getLastTimeUsed() : st.getFirstTimeStamp());
                                    seedAppDay(c, st.getPackageName(), dayMs, fgSec,
                                            safeLaunchCount(st));
                                }
                                saveAsync(c);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) { }
            if (done != null) done.run();
        });
    }

    private static int safeLaunchCount(UsageStats st) {
        try {
            Object v = st.getClass().getMethod("getLaunchCount").invoke(st);
            return v instanceof Number ? ((Number) v).intValue() : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static void seedAppDay(Context c, String pkg, long dayMs, long fgSec, int launches) {
        JSONObject apps = dayLocked(c, dayMs).optJSONObject("apps");
        if (apps == null) {
            apps = new JSONObject();
            try { dayLocked(c, dayMs).put("apps", apps); } catch (Exception ignored) { }
        }
        JSONObject app = apps.optJSONObject(pkg);
        if (app == null) {
            app = new JSONObject();
            try { apps.put(pkg, app); } catch (Exception ignored) { }
        }
        try {
            // Only seed untouched slots (never double-count our own tracking).
            if (app.optLong("sec", 0L) == 0L) app.put("sec", fgSec);
            if (app.optLong("launches", 0L) == 0L && launches > 0) app.put("launches", launches);
        } catch (Exception ignored) { }
    }
    // ------------------------------------------------------------------ more trackers

    static void addNotificationsFor(Context c, String pkg, long atMs) {
        if (paused(c)) return; IO.execute(() -> addNotificationsForImpl(c, pkg, atMs));
    }

    private static synchronized void addNotificationsForImpl(Context c, String pkg, long atMs) {
        version++;
        addLong(c, atMs, "notifs", 1L);
        if (pkg == null || pkg.isEmpty()) return;
        JSONObject day = dayLocked(c, atMs);
        JSONObject perApp = day.optJSONObject("notifApps");
        if (perApp == null) {
            perApp = new JSONObject();
            try { day.put("notifApps", perApp); } catch (Exception ignored) { }
        }
        try {
            perApp.put(pkg, perApp.optLong(pkg, 0L) + 1L);
        } catch (Exception ignored) { }
        saveAsync(c);
    }

    static void recordInstall(Context c, String pkg, boolean added, long atMs) {
        if (paused(c)) return; IO.execute(() -> recordInstallImpl(c, pkg, added, atMs));
    }

    private static synchronized void recordInstallImpl(Context c, String pkg, boolean added, long atMs) {
        version++;
        addLong(c, atMs, added ? "installs" : "uninstalls", 1L);
        try {
            JSONArray changes = data(c).optJSONArray("pkgChanges");
            if (changes == null) changes = new JSONArray();
            JSONObject entry = new JSONObject();
            entry.put("pkg", pkg);
            entry.put("at", atMs);
            entry.put("added", added);
            JSONArray next = new JSONArray();
            next.put(entry);
            for (int i = 0; i < changes.length() && i < 19; i++) next.put(changes.optJSONObject(i));
            data(c).put("pkgChanges", next);
        } catch (Exception ignored) { }
        saveAsync(c);
    }

    static synchronized JSONArray recentChanges(Context c) {
        JSONArray changes = data(c).optJSONArray("pkgChanges");
        if (changes == null) return new JSONArray();
        try {
            return new JSONArray(changes.toString());
        } catch (Exception ignored) {
            return new JSONArray();
        }
    }

    private static long lastBattSampleMs;
    private static int lastBattLevel = -1;
    private static boolean lastBattPlugged;

    static void recordBattery(Context c, long atMs, int level, boolean plugged) {
        if (paused(c)) return; IO.execute(() -> recordBatteryImpl(c, atMs, level, plugged));
    }

    private static synchronized void recordBatteryImpl(Context c, long atMs, int level, boolean plugged) {
        version++;
        boolean stateChanged = lastBattLevel >= 0 && plugged != lastBattPlugged;
        if (!stateChanged && atMs - lastBattSampleMs < 15 * 60000L) return;
        boolean lowCross = !plugged && lastBattLevel > 15 && level <= 15;
        lastBattSampleMs = atMs;
        lastBattLevel = level;
        lastBattPlugged = plugged;
        JSONObject day = dayLocked(c, atMs);
        try {
            JSONArray samples = day.optJSONArray("battSamples");
            if (samples == null) {
                samples = new JSONArray();
                day.put("battSamples", samples);
            }
            JSONArray row = new JSONArray();
            row.put(minuteOfDay(atMs));
            row.put(level);
            row.put(plugged ? 1 : 0);
            samples.put(row);
            if (lowCross) day.put("lowEpisodes", day.optLong("lowEpisodes", 0L) + 1L);
            if (!plugged) {
                long min = day.optLong("minLevel", 101L);
                if (level < min) day.put("minLevel", level);
            }
        } catch (Exception ignored) { }
        saveAsync(c);
    }

    static void addMusicSec(Context c, long atMs, long secs) {
        if (paused(c)) return; IO.execute(() -> addMusicSecImpl(c, atMs, secs));
    }

    private static synchronized void addMusicSecImpl(Context c, long atMs, long secs) {
        version++;
        addLong(c, atMs, "musicSec", secs);
        saveAsync(c);
    }

    static void addHeadphoneSec(Context c, long atMs, long secs) {
        if (paused(c)) return; IO.execute(() -> addHeadphoneSecImpl(c, atMs, secs));
    }

    private static synchronized void addHeadphoneSecImpl(Context c, long atMs, long secs) {
        version++;
        addLong(c, atMs, "headphoneSec", secs);
        saveAsync(c);
    }

    static void addKeys(Context c, long atMs, long count) {
        if (paused(c)) return; IO.execute(() -> addKeysImpl(c, atMs, count));
    }

    private static synchronized void addKeysImpl(Context c, long atMs, long count) {
        version++;
        addLong(c, atMs, "keys", count);
        saveAsync(c);
    }

    static void addSteps(Context c, long atMs, long delta) {
        if (paused(c) || Motion.potatoOn(c)) return; IO.execute(() -> addStepsImpl(c, atMs, delta));
    }

    private static synchronized void addStepsImpl(Context c, long atMs, long delta) {
        version++;
        addLong(c, atMs, "steps", delta);
        saveAsync(c);
    }

    /** Most-opened package around this hour of day: {pkg, percent} or null. */
    static synchronized String[] predictByHour(Context c, int hour) {
        JSONObject hourApps = data(c).optJSONObject("hourApps");
        if (hourApps == null) return null;
        JSONObject bucket = hourApps.optJSONObject(String.valueOf(hour));
        if (bucket == null || bucket.length() == 0) return null;
        String best = null;
        long bestN = -1;
        long total = 0;
        Iterator<String> keys = bucket.keys();
        while (keys.hasNext()) {
            String pkg = keys.next();
            long n = bucket.optLong(pkg, 0L);
            total += n;
            if (n > bestN) { bestN = n; best = pkg; }
        }
        if (best == null || total <= 0) return null;
        return new String[]{best, String.valueOf(Math.round(100.0 * bestN / total))};
    }

}
