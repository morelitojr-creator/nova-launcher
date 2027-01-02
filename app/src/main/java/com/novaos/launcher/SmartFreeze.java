package com.novaos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Smart apps stay disabled (no processes, no wakeups). They are enabled only when opened from
 * NOVA and frozen again once they have been out of the foreground for a grace period. The list
 * is stored by NOVA, so frozen apps never vanish from it.
 */
final class SmartFreeze {
    private static final String PREFS = "nova-smart";
    private static final String KEY_APPS = "apps";
    private static final long GRACE_MS = 30_000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Runnable> pending = new HashMap<>();
    private static final Set<String> awake = new LinkedHashSet<>();
    private static String foreground = "";
    private static volatile boolean screenOff;
    private static boolean receiverOn;

    private SmartFreeze() { }

    static synchronized Set<String> apps(Context c) {
        Set<String> out = new LinkedHashSet<>();
        String raw = prefs(c).getString(KEY_APPS, "");
        for (String s : raw.split("\n")) if (!s.isEmpty()) out.add(s);
        return out;
    }

    static boolean has(Context c, String pkg) { return apps(c).contains(pkg); }

    static synchronized void add(Context c, String pkg, String label) {
        Set<String> set = apps(c);
        set.add(pkg);
        SharedPreferences.Editor ed = prefs(c).edit();
        ed.putString(KEY_APPS, join(set)).putString("label_" + pkg, label);
        try {
            Intent li = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (li != null && li.getComponent() != null) {
                ed.putString("cls_" + pkg, li.getComponent().getClassName());
            }
        } catch (RuntimeException ignored) { }
        ed.apply();
        freezeNow(c, pkg);
    }

    static synchronized void remove(Context c, String pkg) {
        Set<String> set = apps(c);
        set.remove(pkg);
        prefs(c).edit().putString(KEY_APPS, join(set)).remove("label_" + pkg).apply();
        cancel(pkg);
        awake.remove(pkg);
        NovaShizuku.exec(c, "pm enable --user 0 " + pkg, null);
    }

    static String className(Context c, String pkg) {
        return prefs(c).getString("cls_" + pkg, "");
    }

    static String label(Context c, String pkg) {
        return prefs(c).getString("label_" + pkg, pkg);
    }

    /** Enables the app, then opens it. Freezing is handled by foreground tracking. */
    static void launch(final Context c, final String pkg) {
        final Context app = c.getApplicationContext();
        cancel(pkg);
        awake.add(pkg);
        ensureReceiver(app);
        NovaShizuku.exec(app, "pm enable --user 0 " + pkg, (ok, out) -> {
            Intent i = app.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) {
                schedule(app, pkg, GRACE_MS);
                return;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                app.startActivity(i);
            } catch (RuntimeException ex) {
                schedule(app, pkg, GRACE_MS);
                return;
            }
            // If it never reaches the foreground, still freeze it.
            schedule(app, pkg, GRACE_MS * 2);
        });
    }

    /** Called from NavService on every window change. */
    static void onForeground(Context c, String pkg) {
        if (pkg == null || pkg.equals(c.getPackageName()) || pkg.equals("android")
                || pkg.equals("com.android.systemui")) return;
        foreground = pkg;
        screenOff = false;
        if (awake.isEmpty()) return;
        if (awake.contains(pkg)) cancel(pkg);
        for (String p : new LinkedHashSet<>(awake)) {
            if (!p.equals(pkg) && !pending.containsKey(p)) schedule(c, p, GRACE_MS);
        }
    }

    /** Freezes every smart app that is not in use (service start, screen off). */
    static void sweep(Context c) {
        Context app = c.getApplicationContext();
        ensureReceiver(app);
        for (String p : apps(app)) {
            if (p.equals(foreground)) {
                awake.add(p);
                continue;
            }
            awake.add(p);
            if (!pending.containsKey(p)) schedule(app, p, GRACE_MS);
        }
    }

    private static void schedule(final Context c, final String pkg, long delay) {
        cancel(pkg);
        Runnable r = () -> {
            pending.remove(pkg);
            if (!has(c, pkg)) return;
            DynamicIslandService.Snapshot s = DynamicIslandService.snapshot();
            boolean playing = s != null && s.musicPlaying && pkg.equals(s.musicPackage);
            if (pkg.equals(foreground) || playing) {
                schedule(c, pkg, GRACE_MS);
                return;
            }
            if (screenOff) { freezeNow(c, pkg); return; }
            // The tracked foreground is only updated on window events and is empty after a
            // service/process restart, so ask the system who is really on screen before freezing.
            NovaShizuku.exec(c, "dumpsys activity activities | grep -E 'ResumedActivity'", (ok, out) -> {
                if (ok && out != null && out.contains(" " + pkg + "/")) {
                    MAIN.post(() -> schedule(c, pkg, GRACE_MS));
                } else {
                    freezeNow(c, pkg);
                }
            });
        };
        pending.put(pkg, r);
        MAIN.postDelayed(r, delay);
    }

    private static void cancel(String pkg) {
        Runnable r = pending.remove(pkg);
        if (r != null) MAIN.removeCallbacks(r);
    }

    private static void freezeNow(Context c, String pkg) {
        awake.remove(pkg);
        NovaShizuku.exec(c, "pm disable-user --user 0 " + pkg + "; am force-stop " + pkg, null);
    }

    private static void ensureReceiver(Context app) {
        if (receiverOn) return;
        receiverOn = true;
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                screenOff = true;
                foreground = "";
                sweep(context);
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String join(Set<String> set) {
        StringBuilder sb = new StringBuilder();
        for (String s : set) sb.append(s).append('\n');
        return sb.toString();
    }
}
