package com.novaos.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * Focus lock: pins the phone to one app until a timer ends. State lives in prefs as a wall-clock
 * end time, so it survives app kills and reboots. Enforcement is best effort for an ordinary
 * app: NavService bounces any other window back, the NOVA home screen relaunches the app, and
 * the boot receiver re-enters it after a restart. Phone/emergency calls, the keyboard, system
 * permission prompts and alarms are never blocked.
 */
final class FocusLock {
    private static final String PREFS = "nova_focus_lock";
    private static final long ENTER_GAP_MS = 700L;
    private static long lastEnter;

    private FocusLock() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** True while a lock is running. An expired lock clears itself here. */
    static boolean active(Context c) {
        SharedPreferences p = prefs(c);
        String pkg = p.getString("pkg", null);
        long end = p.getLong("end", 0L);
        if (pkg == null || end <= 0L) return false;
        if (System.currentTimeMillis() >= end) {
            clear(c);
            return false;
        }
        return true;
    }

    static String pkg(Context c) { return prefs(c).getString("pkg", null); }

    static String label(Context c) {
        String label = prefs(c).getString("label", null);
        return label == null ? "" : label;
    }

    static long remainingMs(Context c) {
        return Math.max(0L, prefs(c).getLong("end", 0L) - System.currentTimeMillis());
    }

    static void start(Context c, String pkg, String label, long durationMs) {
        prefs(c).edit()
                .putString("pkg", pkg)
                .putString("label", label)
                .putLong("end", System.currentTimeMillis() + durationMs)
                .commit();
        NavGuardService.start(c);
        enter(c);
    }

    static void clear(Context c) {
        prefs(c).edit().remove("pkg").remove("label").remove("end").commit();
    }

    /** NOVA navigation (accessibility) must be on, otherwise nothing can enforce the lock. */
    static boolean navReady(Context c) {
        String enabled = Settings.Secure.getString(c.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(c.getPackageName() + "/")
                && enabled.contains("NavService");
    }

    /** Bring the locked app to the front. Throttled so a slow launch is not hammered. */
    static void enter(Context c) {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastEnter < ENTER_GAP_MS) return;
        String pkg = pkg(c);
        if (pkg == null) return;
        Intent launch = c.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            clear(c);
            return;
        }
        lastEnter = now;
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        try {
            c.startActivity(launch);
        } catch (RuntimeException ignored) { }
    }

    /** Whether a window from this package/class may be on screen during a lock. */
    static boolean allowed(Context c, String pkg, String className) {
        if (pkg == null) return true;
        if (pkg.equals(pkg(c))) return true;
        if (pkg.equals(c.getPackageName())) {
            // NOVA's own screens are blocked (home, tools, setup), except the alarm ringer.
            // Overlay windows (island, nav bar) are not activities and stay allowed.
            if (className == null) return true;
            boolean activity = className.startsWith("com.novaos.launcher.")
                    && className.endsWith("Activity");
            return !activity || className.endsWith("AlarmActivity");
        }
        if (pkg.equals("android") || pkg.equals("com.android.systemui")) return true;
        if (pkg.equals(imePackage(c))) return true;
        // Calls, emergency dialer and system permission prompts.
        if (pkg.equals("com.android.phone") || pkg.contains("incallui") || pkg.contains("dialer")
                || pkg.contains("telecom") || pkg.contains("emergency")
                || pkg.endsWith("permissioncontroller")) return true;
        return false;
    }

    private static String imePackage(Context c) {
        try {
            String id = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
            ComponentName cn = id == null ? null : ComponentName.unflattenFromString(id);
            return cn == null ? null : cn.getPackageName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Human duration for labels: 45 min, 2 h, 1 h 30 min. */
    static String duration(long minutes) {
        long h = minutes / 60;
        long m = minutes % 60;
        if (h == 0) return m + " min";
        return m == 0 ? h + " h" : h + " h " + m + " min";
    }

    static boolean canLaunch(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        return pm.getLaunchIntentForPackage(pkg) != null;
    }
}
