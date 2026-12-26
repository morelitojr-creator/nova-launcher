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
                out.add(it);
            } catch (RuntimeException ignored) { }
        }
        return out;
    }

    static void save(Context c, List<Item> items) {
        List<String> lines = new ArrayList<>();
        for (Item it : items) {
            lines.add(it.id + "\t" + enc(it.pkg) + "\t" + enc(it.label) + "\t" + it.hour + "\t" + it.minute
                    + "\t" + it.durMin + "\t" + it.mask + "\t" + (it.enabled ? "1" : "0"));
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
        Intent i = new Intent(c, FocusScheduleReceiver.class).putExtra("sched_id", id);
        return PendingIntent.getBroadcast(c, 4000 + id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** (Re)arms every enabled item and starts any window that is already running. */
    static void rescheduleAll(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long now = System.currentTimeMillis();
        for (Item it : load(c)) {
            PendingIntent p = pi(c, it.id);
            am.cancel(p);
            if (!it.enabled) continue;
            long left = insideRemaining(it, now);
            if (left > 0 && !FocusLock.active(c) && FocusLock.navReady(c)) {
                FocusLock.start(c, it.pkg, it.label, left);
            }
            long at = nextStart(it, now);
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
            } catch (RuntimeException e) {
                am.set(AlarmManager.RTC_WAKEUP, at, p);
            }
        }
    }

    static void cancel(Context c, int id) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(pi(c, id));
    }

    static void fire(Context c, int id) {
        List<Item> items = load(c);
        for (Item it : items) {
            if (it.id != id || !it.enabled) continue;
            if (!FocusLock.active(c) && FocusLock.navReady(c) && !it.pkg.isEmpty()) {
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
            long at = nextStart(it, System.currentTimeMillis() + 1000L);
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, id));
            } catch (RuntimeException e) {
                am.set(AlarmManager.RTC_WAKEUP, at, pi(c, id));
            }
        }
    }
}
