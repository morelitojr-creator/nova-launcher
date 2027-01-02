package com.novaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Speed helpers that need a shell (Shizuku):
 * - every install resets Android's compiled code, so a fresh build runs interpreted/JIT until the
 *   system re-optimises it overnight. This compiles NOVA ahead of time right after an update (while
 *   the screen is off) and restarts NOVA's process, still with the screen off, so the compiled code is used.
 * - frame stats: reads Android's own jank counters for NOVA.
 */
final class PerfBoost {
    static final String NOT = "Not optimized";
    static final String BUSY = "Optimizing\u2026";
    static final String RESTART = "Restart to apply";
    static final String DONE = "Optimized";
    static final String NEEDS_SHELL = "Needs Shizuku";

    private static final String PREFS = "nova_perf";
    private static volatile boolean running;
    private static volatile String frame = "";

    private PerfBoost() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean shell(Context c) {
        return NovaShizuku.canUse();
    }

    private static boolean interactive(Context c) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return pm == null || pm.isInteractive();
    }

    static boolean auto(Context c) { return prefs(c).getBoolean("auto", true); }

    /** Wall-clock time this process started. */
    private static long processStartMs() {
        return System.currentTimeMillis()
                - (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime());
    }

    static String state(Context c) {
        if (running) return BUSY;
        SharedPreferences p = prefs(c);
        if (p.getInt("vc", 0) != BuildConfig.VERSION_CODE) return shell(c) ? NOT : NEEDS_SHELL;
        if (processStartMs() < p.getLong("at", 0L)) return RESTART;
        return DONE;
    }

    static String frame() { return frame; }

    /** Row tap: compile if needed, otherwise restart so the compiled code is used. */
    static void tap(Context c, Runnable refresh) {
        String st = state(c);
        if (st.equals(RESTART)) {
            restart(c);
        } else if (st.equals(NOT)) {
            compile(c, refresh);
            if (refresh != null) refresh.run();
        }
    }

    private static void compile(Context c, Runnable done) {
        if (running || !shell(c)) return;
        running = true;
        final Context app = c.getApplicationContext();
        NovaShizuku.exec(app, "cmd package compile -f -m speed " + app.getPackageName(), (ok, out) -> {
            running = false;
            if (ok && out != null && out.toLowerCase(java.util.Locale.ROOT).contains("success")) {
                prefs(app).edit().putInt("vc", BuildConfig.VERSION_CODE)
                        .putLong("at", System.currentTimeMillis()).apply();
                app.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE).edit()
                        .putInt("compiled_vc", BuildConfig.VERSION_CODE).apply();
            }
            if (done != null) done.run();
        });
    }

    /**
     * Force-stop NOVA and switch NOVA navigation back on so Android starts a fresh process that
     * loads the compiled code. Runs as a detached shell script because this process dies mid-way.
     */
    static void restart(Context c) {
        final Context app = c.getApplicationContext();
        if (!shell(app)) {
            // Never fail silently on a tap: the row must say why nothing happened.
            try {
                android.widget.Toast.makeText(app, NEEDS_SHELL,
                        android.widget.Toast.LENGTH_SHORT).show();
            } catch (RuntimeException ignored) { }
            return;
        }
        String enabled = Settings.Secure.getString(app.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        // Relaunch first so the island/nav guard are revived (LauncherActivity.onCreate calls
        // revive) before accessibility is toggled; nothing stays dead afterwards.
        StringBuilder script = new StringBuilder("sleep 1; am force-stop ").append(app.getPackageName());
        script.append("; sleep 1; am start -n ").append(app.getPackageName())
                .append("/com.novaos.launcher.LauncherActivity");
        if (enabled != null && !enabled.isEmpty()) {
            if (enabled.contains("\"") || enabled.contains("'") || enabled.contains("$")
                    || enabled.contains("`") || enabled.contains("\\")) return;
            script.append("; sleep 3; settings delete secure enabled_accessibility_services")
                    .append("; settings put secure accessibility_enabled 0")
                    .append("; sleep 2; settings put secure enabled_accessibility_services \"")
                    .append(enabled).append("\"; settings put secure accessibility_enabled 1");
        }
        NovaShizuku.exec(app, "setsid sh -c '" + script + "' >/dev/null 2>&1 &", null);
    }

    /** Brings back what a process restart takes down: the over-apps island and its keep-alive. */
    static void revive(Context c) {
        final Context app = c.getApplicationContext();
        try {
            boolean on = app.getSharedPreferences(IslandOverlayService.PREFS, Context.MODE_PRIVATE)
                    .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false);
            if (on && Settings.canDrawOverlays(app)) {
                IslandOverlayService.start(app);
                IslandKeepAliveJobService.schedule(app);
                NavGuardService.start(app);
            }
        } catch (RuntimeException ignored) { }
    }

    /** Shizuku is up and this build is not compiled yet: compile now (no restart, nothing dies). */
    static void autoCompile(Context c) {
        final Context app = c.getApplicationContext();
        if (!auto(app) || running || !shell(app)) return;
        if (state(app).equals(NOT)) compile(app, null);
    }

    /** Screen went off: the quiet moment to compile and restart without anyone noticing. */
    static void onScreenOff(Context c) {
        final Context app = c.getApplicationContext();
        if (!auto(app) || running || !shell(app)) return;
        if (FocusLock.active(app) || GameMode.active(app)) return;
        String st = state(app);
        if (st.equals(NOT)) {
            compile(app, () -> {
                if (!interactive(app) && state(app).equals(RESTART)
                        && !FocusLock.active(app)) restart(app);
            });
        } else if (st.equals(RESTART)) {
            restart(app);
        }
    }

    // ---- frame stats ----

    private static String first(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    static void frameStats(Context c, Runnable done) {
        final Context app = c.getApplicationContext();
        String pkg = app.getPackageName();
        NovaShizuku.exec(app, "dumpsys gfxinfo " + pkg + "; dumpsys gfxinfo " + pkg
                + " reset >/dev/null 2>&1", (ok, out) -> {
            String text = out == null ? "" : out;
            String total = first(Pattern.compile("Total frames rendered:\\s*(\\d+)"), text);
            String pct = first(Pattern.compile("Janky frames:\\s*\\d+\\s*\\(([\\d.]+)%\\)"), text);
            String p90 = first(Pattern.compile("90th percentile:\\s*(\\d+)ms"), text);
            if (total == null || pct == null) frame = ok ? "No frames yet" : "Needs shell access";
            else frame = "Janky " + pct + "% \u00B7 p90 " + (p90 == null ? "?" : p90) + " ms \u00B7 " + total + " frames";
            if (done != null) done.run();
        });
    }
}
