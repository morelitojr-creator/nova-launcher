package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Game mode. Starts when one of the chosen game apps comes to the foreground and ends when the
 * player leaves it for home or another user app. While on it (all reversible):
 * - silences interruptions (priority-only Do Not Disturb, previous setting restored),
 * - force-stops every user-installed app except the game, the allowed apps, the keyboard,
 *   the home app, NOVA and Shizuku,
 * - hides the NOVA island overlay.
 * Needs Shizuku for the first two; the overlay is hidden without it.
 */
final class GameMode {
    private static final String PREFS = "nova-game";
    private static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";

    private GameMode() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false); }

    static boolean active(Context c) { return prefs(c).getBoolean("active", false); }

    static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean("enabled", on).apply();
        if (!on && active(c)) exit(c);
    }

    /** Performance options. Defaults: animations off, keep screen on, battery saver off. */
    static boolean option(Context c, String key) {
        return prefs(c).getBoolean("opt_" + key, !"res".equals(key));
    }

    static void setOption(Context c, String key, boolean on) {
        prefs(c).edit().putBoolean("opt_" + key, on).apply();
    }

    /** Render scale in percent while playing; 0 = leave the resolution alone. */
    static int resolutionPercent(Context c) { return prefs(c).getInt("res_pct", 0); }

    static void setResolutionPercent(Context c, int pct) {
        prefs(c).edit().putInt("res_pct", pct).apply();
    }

    static Set<String> games(Context c) { return read(c, "games"); }

    static Set<String> allowed(Context c) { return read(c, "allowed"); }

    static void setGames(Context c, Set<String> set) { write(c, "games", set); }

    static void setAllowed(Context c, Set<String> set) { write(c, "allowed", set); }

    private static Set<String> read(Context c, String key) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : prefs(c).getString(key, "").split("\n")) if (!s.isEmpty()) out.add(s);
        return out;
    }

    private static void write(Context c, String key, Set<String> set) {
        StringBuilder sb = new StringBuilder();
        for (String s : set) sb.append(s).append('\n');
        prefs(c).edit().putString(key, sb.toString()).apply();
    }

    /** Called by NavService on every window change. */
    static void onForeground(Context c, String pkg, String className) {
        flushPending(c);
        if (pkg == null || !enabled(c)) return;
        if (games(c).contains(pkg)) {
            if (!active(c)) enter(c, pkg);
            return;
        }
        if (!active(c)) return;
        if (allowed(c).contains(pkg)) return;
        if (pkg.equals(c.getPackageName())) {
            // Only NOVA's own screens count; the island and nav bar are overlay windows.
            boolean screen = className != null && className.startsWith("com.novaos.launcher.")
                    && className.endsWith("Activity");
            if (screen) exit(c);
            return;
        }
        if (pkg.equals(homePackage(c))) {
            exit(c);
            return;
        }
        if (isSystem(c, pkg)) return; // keyboard, system UI, calls, permission prompts
        exit(c);                      // another user app took over
    }

    /** NOVA home on screen means the game was left. */
    static void onHome(Context c) {
        if (active(c)) exit(c);
        flushPending(c);
    }

    private static void enter(final Context c, final String game) {
        final Context app = c.getApplicationContext();
        SharedPreferences p = prefs(app);
        SharedPreferences island = app.getSharedPreferences(IslandOverlayService.PREFS,
                Context.MODE_PRIVATE);
        p.edit().putBoolean("active", true).putString("game", game).apply();

        if (option(app, "island")) {
            // Hide the island. Clearing the wish also stops the keep-alive job reviving it.
            p.edit().putBoolean("island_was_on",
                    island.getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false)).apply();
            island.edit().putBoolean(IslandOverlayService.KEY_OVERLAY_ON, false).apply();
            IslandOverlayService.stop(app);
            IslandKeepAliveJobService.cancel(app);
        }
        if (option(app, "bgblock")) p.edit().putBoolean("bg_blocked", true).apply();

        if (!NovaShizuku.canUse()) return;
        NovaShizuku.exec(app, "settings get global zen_mode", (ok, out) -> {
            String first = out == null ? "" : out.split("\n")[0].trim();
            String prev = first.matches("[0-3]") ? first : "0";
            prefs(app).edit().putString("prev_zen", prev).apply();
            NovaShizuku.exec(app, "cmd notification set_dnd priority", null);
        });
        applyPerformance(app);
        NovaShizuku.exec(app, killScript(app, game), null);
    }

    private static final Pattern SIZE = Pattern.compile("Physical size: (\\d+)x(\\d+)");
    private static final Pattern DENSITY = Pattern.compile("Physical density: (\\d+)");

    private static int even(int v) { return v - (v % 2); }

    /** Reads the current values, saves them, then applies the chosen performance options. */
    private static void applyPerformance(final Context app) {
        final boolean anim = option(app, "anim");
        final boolean awake = option(app, "awake");
        final boolean lowPower = option(app, "lowpower");
        final int pct = resolutionPercent(app);
        if (!anim && !awake && !lowPower && pct <= 0) return;
        String read = "echo \"A $(settings get global window_animation_scale)"
                + " $(settings get global transition_animation_scale)"
                + " $(settings get global animator_duration_scale)\"; "
                + "echo \"T $(settings get system screen_off_timeout)\"; "
                + "echo \"B $(settings get global low_power)\"; "
                + "echo \"$(wm size)\"; echo \"$(wm density)\"";
        NovaShizuku.exec(app, read, (ok, out) -> {
            if (out == null || !active(app)) return;
            SharedPreferences.Editor ed = prefs(app).edit();
            StringBuilder cmd = new StringBuilder();
            // Resolution first: the game reconfigures once, as early as possible.
            Matcher size = SIZE.matcher(out);
            Matcher density = DENSITY.matcher(out);
            if (pct > 0 && size.find() && density.find() && !out.contains("Override")) {
                int w = even(Integer.parseInt(size.group(1)) * pct / 100);
                int h = even(Integer.parseInt(size.group(2)) * pct / 100);
                int d = Integer.parseInt(density.group(1)) * pct / 100;
                cmd.append("wm size ").append(w).append('x').append(h)
                        .append("; wm density ").append(d).append("; ");
                ed.putBoolean("res_lowered", true);
            }
            Matcher a = Pattern.compile("A (\\S+) (\\S+) (\\S+)").matcher(out);
            if (anim && a.find()) {
                ed.putString("prev_anim", a.group(1) + " " + a.group(2) + " " + a.group(3));
                cmd.append("settings put global window_animation_scale 0; ")
                        .append("settings put global transition_animation_scale 0; ")
                        .append("settings put global animator_duration_scale 0; ");
            }
            Matcher t = Pattern.compile("T (\\d+)").matcher(out);
            if (awake && t.find()) {
                ed.putString("prev_timeout", t.group(1));
                cmd.append("settings put system screen_off_timeout 1800000; ");
            }
            Matcher b = Pattern.compile("B (\\S+)").matcher(out);
            if (lowPower && b.find() && "1".equals(b.group(1))) {
                ed.putBoolean("lp_was_on", true);
                cmd.append("settings put global low_power 0; ");
            }
            ed.apply();
            if (cmd.length() > 0) NovaShizuku.exec(app, cmd.toString(), null);
        });
    }

    /** Commands that put every changed setting back, built from what enter() saved. */
    private static String restoreScript(SharedPreferences p) {
        StringBuilder cmd = new StringBuilder();
        if (p.getBoolean("res_lowered", false)) cmd.append("wm size reset; wm density reset; ");
        String anim = p.getString("prev_anim", null);
        if (anim != null) {
            String[] v = anim.split(" ");
            String[] keys = {"window_animation_scale", "transition_animation_scale",
                    "animator_duration_scale"};
            for (int i = 0; i < keys.length && i < v.length; i++) {
                if (!v[i].matches("[0-9.]+")) {
                    cmd.append("settings delete global ").append(keys[i]).append("; ");
                } else {
                    cmd.append("settings put global ").append(keys[i]).append(' ')
                            .append(v[i]).append("; ");
                }
            }
        }
        String timeout = p.getString("prev_timeout", null);
        if (timeout != null && timeout.matches("\\d+")) {
            cmd.append("settings put system screen_off_timeout ").append(timeout).append("; ");
        }
        if (p.getBoolean("lp_was_on", false)) cmd.append("settings put global low_power 1; ");
        if (p.getBoolean("bg_blocked", false)) {
            cmd.append("for p in $(pm list packages -3 | cut -d: -f2); do ")
                    .append("cmd appops set \"$p\" RUN_ANY_IN_BACKGROUND default; done; ");
        }
        return cmd.toString();
    }

    /** Runs a restore that could not run earlier (Shizuku was down), then forgets it. */
    private static void flushPending(final Context c) {
        final Context app = c.getApplicationContext();
        final SharedPreferences p = prefs(app);
        final String pending = p.getString("pending_restore", "");
        if (pending.isEmpty() || !NovaShizuku.canUse()) return;
        NovaShizuku.exec(app, pending, (ok, out) -> {
            if (ok) prefs(app).edit().remove("pending_restore").apply();
        });
    }

    private static void exit(final Context c) {
        final Context app = c.getApplicationContext();
        SharedPreferences p = prefs(app);
        boolean islandWasOn = p.getBoolean("island_was_on", false);
        String prevZen = p.getString("prev_zen", null);
        String restore = restoreScript(p);
        p.edit().putBoolean("active", false).remove("game").remove("prev_zen")
                .remove("island_was_on").remove("res_lowered").remove("prev_anim")
                .remove("prev_timeout").remove("lp_was_on").remove("bg_blocked")
                .putString("pending_restore", restore).apply();
        flushPending(app);

        if (prevZen != null && NovaShizuku.canUse()) {
            NovaShizuku.exec(app, "0".equals(prevZen) ? "cmd notification set_dnd off"
                    : "settings put global zen_mode " + prevZen, null);
        }
        if (islandWasOn) {
            app.getSharedPreferences(IslandOverlayService.PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(IslandOverlayService.KEY_OVERLAY_ON, true).apply();
            if (Settings.canDrawOverlays(app)) {
                IslandOverlayService.start(app);
                IslandKeepAliveJobService.schedule(app);
            }
        }
    }

    /** Force-stops every user-installed app that is not on the keep list, then trims caches. */
    private static String killScript(Context c, String game) {
        Set<String> keep = new LinkedHashSet<>();
        keep.add(c.getPackageName());
        keep.add(SHIZUKU_PKG);
        keep.add(game);
        keep.addAll(allowed(c));
        String ime = imePackage(c);
        if (ime != null) keep.add(ime);
        String home = homePackage(c);
        if (home != null) keep.add(home);
        StringBuilder pattern = new StringBuilder();
        for (String pkg : keep) {
            if (!pkg.matches("[A-Za-z0-9._]+")) continue; // never let odd text reach the shell
            if (pattern.length() > 0) pattern.append('|');
            pattern.append(pkg);
        }
        boolean block = option(c, "bgblock");
        StringBuilder script = new StringBuilder();
        // Background block first, so a stopped app is not started again by a broadcast.
        script.append("for p in $(pm list packages -3 | cut -d: -f2); do case \"$p\" in ")
                .append(pattern).append(") ;; *) ");
        if (block) script.append("cmd appops set \"$p\" RUN_ANY_IN_BACKGROUND ignore; ");
        script.append("am force-stop \"$p\" ;; esac; done; ");
        if (option(c, "sysapps")) {
            String sys = systemApps(c, keep);
            if (!sys.isEmpty()) script.append("for p in ").append(sys)
                    .append("; do am force-stop \"$p\"; done; ");
        }
        return script.append("am kill-all").toString();
    }

    private static final String[] SYSTEM_ESSENTIALS = {
        "dialer", "incallui", "telecom", "phone", "contact", "systemui", "gms", "gsf",
        "vending", "launcher", "inputmethod", "keyboard", "settings", "provider",
        "permissioncontroller", "bluetooth", "wifi", "nfc", "ime"
    };

    /** Launchable system apps that are safe to stop (stopping is a plain force-stop). */
    private static String systemApps(Context c, Set<String> keep) {
        StringBuilder out = new StringBuilder();
        try {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            Set<String> seen = new LinkedHashSet<>();
            for (ResolveInfo info : c.getPackageManager().queryIntentActivities(query, 0)) {
                if (info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg == null || keep.contains(pkg) || !seen.add(pkg)) continue;
                if (!pkg.matches("[A-Za-z0-9._]+") || !isSystem(c, pkg)) continue;
                boolean essential = false;
                for (String word : SYSTEM_ESSENTIALS) {
                    if (pkg.contains(word)) {
                        essential = true;
                        break;
                    }
                }
                if (essential) continue;
                if (out.length() > 0) out.append(' ');
                out.append(pkg);
            }
        } catch (RuntimeException ignored) { }
        return out.toString();
    }

    private static String imePackage(Context c) {
        try {
            String id = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
            android.content.ComponentName cn = id == null ? null
                    : android.content.ComponentName.unflattenFromString(id);
            return cn == null ? null : cn.getPackageName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String homePackage(Context c) {
        try {
            ResolveInfo ri = c.getPackageManager().resolveActivity(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY);
            return ri == null || ri.activityInfo == null ? null : ri.activityInfo.packageName;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** True for system apps, and for packages this app cannot see (treated as system). */
    static boolean isSystem(Context c, String pkg) {
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & (ApplicationInfo.FLAG_SYSTEM
                    | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return true;
        }
    }
}
