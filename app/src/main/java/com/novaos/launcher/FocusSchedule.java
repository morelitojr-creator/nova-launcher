package com.novaos.launcher;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Recurring Focus lock-ins: any number per day, each with its own app, start time, length and weekdays. */
final class FocusSchedule {
    static final class Item {
        int id;
        String pkg = "";
        String label = "";
        int hour, minute;
        int durMin = 60;
        int mask;            // bit0 = Mon .. bit6 = Sun; 0 = once
        boolean enabled = true;
        int mode;            // 0 = app lock (used-time), 1 = text lock (wall-clock dark screen)
    }

    private static final String PREFS = "nova_focus_sched";

    private FocusSchedule() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); } catch (Exception e) { return ""; }
    }

    private static String dec(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    static List<Item> load(Context c) {
        List<Item> out = new ArrayList<>();
        String raw = prefs(c).getString("items", "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            String[] p = line.split("\t");
            if (p.length < 8) continue;
            try {
                Item it = new Item();
                it.id = Integer.parseInt(p[0]);
                it.pkg = dec(p[1]);
                it.label = dec(p[2]);
                it.hour = Integer.parseInt(p[3]);
                it.minute = Integer.parseInt(p[4]);
                it.durMin = Integer.parseInt(p[5]);
                it.mask = Integer.parseInt(p[6]);
                it.enabled = "1".equals(p[7]);
                it.mode = 0;
                if (p.length > 8) {
                    try { it.mode = Integer.parseInt(p[8]); } catch (RuntimeException ignored) { }
                }
                out.add(it);
            } catch (RuntimeException ignored) { }
        }
        return out;
    }

    static void save(Context c, List<Item> items) {
        List<String> lines = new ArrayList<>();
        for (Item it : items) {
            lines.add(it.id + "\t" + enc(it.pkg) + "\t" + enc(it.label) + "\t" + it.hour + "\t" + it.minute
                    + "\t" + it.durMin + "\t" + it.mask + "\t" + (it.enabled ? "1" : "0") + "\t" + it.mode);
        }
        prefs(c).edit().putString("items", String.join("\n", lines)).apply();
    }

    static int nextId(List<Item> items) {
        int m = 0;
        for (Item it : items) m = Math.max(m, it.id);
        return m + 1;
    }

    private static long startOn(int dayOffset, int hour, int minute, long now) {
        ZoneId z = ZoneId.systemDefault();
        LocalDateTime n = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), z);
        return n.plusDays(dayOffset).withHour(hour).withMinute(minute).withSecond(0).withNano(0)
                .atZone(z).toInstant().toEpochMilli();
    }

    private static boolean dayOn(Item it, long startMs) {
        if (it.mask == 0) return true;
        int dow = LocalDateTime.ofInstant(Instant.ofEpochMilli(startMs), ZoneId.systemDefault()).getDayOfWeek().getValue();
        return (it.mask & (1 << (dow - 1))) != 0;
    }

    /** Milliseconds left of a window that is running right now (today's or last night's), else 0. */
    static long insideRemaining(Item it, long now) {
        long dur = it.durMin * 60000L;
        for (int off = -1; off <= 0; off++) {
            long s = startOn(off, it.hour, it.minute, now);
            if (s <= now && now < s + dur && dayOn(it, s)) return s + dur - now;
        }
        return 0L;
    }

    /** Next start strictly after {@code after}. */
    static long nextStart(Item it, long after) {
        for (int off = 0; off < 9; off++) {
            long s = startOn(off, it.hour, it.minute, after);
            if (s > after && dayOn(it, s)) return s;
        }
        return after + 86400000L;
    }

    private static PendingIntent pi(Context c, int id) {
        Intent i = new Intent(c, FocusScheduleReceiver.class)
                .putExtra("sched_id", id).putExtra("boundary", "start");
        return PendingIntent.getBroadcast(c, 4000 + id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent piEnd(Context c, int id) {
        Intent i = new Intent(c, FocusScheduleReceiver.class)
                .putExtra("sched_id", id).putExtra("boundary", "end");
        return PendingIntent.getBroadcast(c, 5000 + id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void setExact(AlarmManager am, long at, PendingIntent p) {
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        } catch (RuntimeException e) {
            am.set(AlarmManager.RTC_WAKEUP, at, p);
        }
    }

    // ---- text-lock state (wall-clock; inactivity never pauses it) ----

    static long textEnd(Context c) { return prefs(c).getLong("text_end", 0L); }

    static String textLabel(Context c) { return prefs(c).getString("text_label", ""); }

    private static void beginTextLock(Context c, Item it) {
        long end = System.currentTimeMillis() + it.durMin * 60000L;
        prefs(c).edit()
                .putLong("text_end", end)
                .putInt("text_id", it.id)
                .putInt("text_dur", it.durMin)
                .putString("text_label", it.label)
                .apply();
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) setExact(am, end, piEnd(c, it.id));
        } catch (RuntimeException ignored) { }
        try {
            Intent i = new Intent(c, TextLockActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            c.startActivity(i);
        } catch (RuntimeException ignored) { }
    }

    static void startTextLockNow(Context c, String label, int minutes) {
        Item it = new Item();
        it.id = 9998;
        it.mode = 1;
        it.durMin = minutes;
        it.label = label;
        it.enabled = true;
        beginTextLock(c, it);
    }

    static void completeText(Context c) {
        String label = textLabel(c);
        int mins = prefs(c).getInt("text_dur", 0);
        StatsStore.recordFocusCompleted(c, System.currentTimeMillis(), mins,
                StatsStore.looksLikeExercise(label, ""));
        prefs(c).edit().remove("text_end").remove("text_id").remove("text_label").remove("text_dur").apply();
        try {
            Intent i = new Intent(c, AlarmRingService.class);
            i.putExtra("title", "Focus complete");
            i.putExtra("subtitle", label);
            i.putExtra("maxVolume", true);
            c.startService(i);
        } catch (RuntimeException ignored) { }
        try {
            Intent done = new Intent(TextLockActivity.ACTION_END).setPackage(c.getPackageName());
            c.sendBroadcast(done);
        } catch (RuntimeException ignored) { }
    }

    /** (Re)arms every enabled item and starts any window that is already running. */
    static void rescheduleAll(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long now = System.currentTimeMillis();
        // A text lock that ended while the phone was off still blasts.
        long tEnd = textEnd(c);
        if (tEnd > 0 && tEnd <= now) completeText(c);
        for (Item it : load(c)) {
            PendingIntent p = pi(c, it.id);
            am.cancel(p);
            am.cancel(piEnd(c, it.id));
            if (!it.enabled) continue;
            if (it.mode == 1) {
                if (prefs(c).getInt("text_id", -1) == it.id && textEnd(c) > now) {
                    setExact(am, textEnd(c), piEnd(c, it.id));
                    try {
                        Intent i = new Intent(c, TextLockActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        c.startActivity(i);
                    } catch (RuntimeException ignored) { }
                }
            } else {
                long left = insideRemaining(it, now);
                if (left > 0 && !FocusLock.active(c) && FocusLock.navReady(c)) {
                    FocusLock.start(c, it.pkg, it.label, left);
                }
            }
            setExact(am, nextStart(it, now), p);
        }
    }

    static void cancel(Context c, int id) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(pi(c, id));
            am.cancel(piEnd(c, id));
        }
        if (prefs(c).getInt("text_id", -1) == id) {
            prefs(c).edit().remove("text_end").remove("text_id").remove("text_label").remove("text_dur").apply();
        }
    }

    static void fire(Context c, int id) {
        fire(c, id, "start");
    }

    static void fire(Context c, int id, String boundary) {
        if ("end".equals(boundary)) {
            completeText(c);
            return;
        }
        List<Item> items = load(c);
        for (Item it : items) {
            if (it.id != id || !it.enabled) continue;
            StatsStore.recordFocusPlanned(c, System.currentTimeMillis());
            if (it.mode == 1) {
                beginTextLock(c, it);
            } else if (!FocusLock.active(c) && FocusLock.navReady(c) && !it.pkg.isEmpty()) {
                FocusLock.start(c, it.pkg, it.label, it.durMin * 60000L);
            }
            if (it.mask == 0) {
                it.enabled = false;
                save(c, items);
            }
            break;
        }
        rescheduleNext(c, id);
    }

    private static void rescheduleNext(Context c, int id) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (Item it : load(c)) {
            if (it.id != id || !it.enabled) continue;
            setExact(am, nextStart(it, System.currentTimeMillis() + 1000L), pi(c, id));
        }
    }
}
