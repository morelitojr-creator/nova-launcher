package com.novaos.launcher;

import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Reminders that fly across the screen on the clock (every hour by default) inside the active
 * hours. One exact alarm is armed for the next moment any reminder is due; nothing polls.
 */
final class ReminderStore {
    static final class Reminder {
        long id;
        String text = "";
        int every = 60;          // minutes, aligned to the clock (60 = on the hour)
        boolean enabled = true;
    }

    static final int[] EVERY = {15, 30, 60, 120, 240};

    private static final String PREFS = "nova_rem2";
    private static final Object LOCK = new Object();

    private ReminderStore() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** One-time wipe of the first (broken) reminders implementation. */
    private static void migrate(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean("reset_done", false)) return;
        SharedPreferences old = c.getApplicationContext().getSharedPreferences("nova_reminders", Context.MODE_PRIVATE);
        old.edit().remove("items").commit();
        for (String k : new ArrayList<>(old.getAll().keySet())) {
            if (k.startsWith("last_")) old.edit().remove(k).commit();
        }
        p.edit().putBoolean("reset_done", true).commit();
    }

    // ---- settings ----

    static boolean enabled(Context c) { migrate(c); return prefs(c).getBoolean("on", true); }

    static int fromHour(Context c) { return prefs(c).getInt("from", 8); }

    static int toHour(Context c) { return prefs(c).getInt("to", 22); }

    static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean("on", on).apply();
        reschedule(c);
    }

    static void setWindow(Context c, int from, int to) {
        from = Math.max(0, Math.min(22, from));
        to = Math.max(from + 1, Math.min(23, to));
        prefs(c).edit().putInt("from", from).putInt("to", to).apply();
        reschedule(c);
    }

    // ---- data ----

    static List<Reminder> load(Context c) {
        migrate(c);
        List<Reminder> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("items", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Reminder r = new Reminder();
                r.id = o.optLong("id");
                r.text = o.optString("t", "");
                r.every = Math.max(5, o.optInt("e", 60));
                r.enabled = o.optBoolean("on", true);
                if (!r.text.isEmpty()) out.add(r);
            }
        } catch (JSONException ignored) { }
        return out;
    }

    static void save(Context c, List<Reminder> list) {
        JSONArray a = new JSONArray();
        for (Reminder r : list) {
            try {
                a.put(new JSONObject().put("id", r.id).put("t", r.text).put("e", r.every).put("on", r.enabled));
            } catch (JSONException ignored) { }
        }
        prefs(c).edit().putString("items", a.toString()).apply();
        reschedule(c);
    }

    static Reminder create(String text) {
        Reminder r = new Reminder();
        r.id = System.currentTimeMillis();
        r.text = text;
        return r;
    }

    // ---- scheduling ----

    private static PendingIntent pending(Context c) {
        return PendingIntent.getBroadcast(c.getApplicationContext(), 6100,
                new Intent(c.getApplicationContext(), ReminderReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** First clock-aligned moment after {@code now} that sits inside the active hours. */
    static long nextBoundary(long now, int every, int fromHour, int toHour) {
        ZoneId z = ZoneId.systemDefault();
        LocalDateTime n = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), z).withSecond(0).withNano(0);
        int iv = Math.max(5, every);
        int first = ((fromHour * 60 + iv - 1) / iv) * iv;
        int last = toHour * 60;
        LocalDateTime day = n.withHour(0).withMinute(0);
        int next = (( n.getHour() * 60 + n.getMinute()) / iv + 1) * iv;
        for (int guard = 0; guard < 4; guard++) {
            if (next >= 24 * 60) { day = day.plusDays(1); next = 0; }
            if (next < first) next = first;
            if (next > last) { day = day.plusDays(1); next = first; }
            if (next >= first && next <= last && next < 24 * 60) break;
        }
        return day.plusMinutes(next).atZone(z).toInstant().toEpochMilli();
    }

    /** Arms (or cancels) the single alarm for the soonest due reminder. */
    static void reschedule(Context c) {
        Context app = c.getApplicationContext();
        AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent p = pending(app);
        am.cancel(p);
        if (!enabled(app)) return;
        long now = System.currentTimeMillis();
        long best = Long.MAX_VALUE;
        for (Reminder r : load(app)) {
            if (!r.enabled) continue;
            best = Math.min(best, nextBoundary(now, r.every, fromHour(app), toHour(app)));
        }
        if (best == Long.MAX_VALUE) return;
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, best, p);
        } catch (RuntimeException e) {
            am.set(AlarmManager.RTC_WAKEUP, best, p);
        }
    }

    // ---- firing ----

    private static boolean interactive(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            return pm != null && pm.isInteractive() && km != null && !km.isKeyguardLocked();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The alarm went off: fly whatever is due now. */
    static void onAlarm(Context c) {
        Context app = c.getApplicationContext();
        try {
            if (!enabled(app)) return;
            long t = System.currentTimeMillis() + 30_000L;
            LocalDateTime n = LocalDateTime.ofInstant(Instant.ofEpochMilli(t), ZoneId.systemDefault());
            int minute = n.getHour() * 60 + n.getMinute();
            if (minute < fromHour(app) * 60 || minute > toHour(app) * 60) return;
            List<String> due = new ArrayList<>();
            for (Reminder r : load(app)) {
                if (r.enabled && minute % r.every == 0) due.add(r.text);
            }
            if (due.isEmpty()) return;
            if (FocusLock.active(app) || GameMode.active(app)) return;
            if (!interactive(app)) {
                stash(app, due);
                return;
            }
            ReminderFly.show(app, due);
        } finally {
            reschedule(app);
        }
    }

    private static void stash(Context c, List<String> texts) {
        JSONArray a = new JSONArray();
        for (String s : texts) a.put(s);
        prefs(c).edit().putString("held", a.toString()).putLong("held_at", System.currentTimeMillis()).apply();
    }

    /** A fly-by that hit a dark screen is played when the phone is unlocked within 30 minutes. */
    static void onUnlocked(Context c) {
        Context app = c.getApplicationContext();
        SharedPreferences p = prefs(app);
        long at = p.getLong("held_at", 0L);
        if (at <= 0L) return;
        String raw = p.getString("held", "[]");
        p.edit().remove("held").remove("held_at").apply();
        if (System.currentTimeMillis() - at > 30L * 60_000L) return;
        if (FocusLock.active(app) || GameMode.active(app)) return;
        List<String> texts = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) texts.add(a.optString(i));
        } catch (JSONException ignored) { }
        if (!texts.isEmpty()) ReminderFly.show(app, texts);
    }

    /** Preview: fly every reminder now. Returns false when there is nothing to show. */
    static boolean flyNow(Context c) {
        List<String> texts = new ArrayList<>();
        for (Reminder r : load(c)) if (r.enabled) texts.add(r.text);
        if (texts.isEmpty()) return false;
        ReminderFly.show(c, texts);
        return true;
    }

    static String everyLabel(int minutes) {
        if (minutes == 60) return "Every hour";
        if (minutes < 60) return "Every " + minutes + " min";
        return "Every " + (minutes / 60) + " h";
    }
}
