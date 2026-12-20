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
    }

    private static void enter(final Context c, final String game) {
        final Context app = c.getApplicationContext();
        SharedPreferences p = prefs(app);
        SharedPreferences island = app.getSharedPreferences(IslandOverlayService.PREFS,
                Context.MODE_PRIVATE);
        p.edit().putBoolean("active", true).putString("game", game)
                .putBoolean("island_was_on",
                        island.getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false))
                .apply();

        // Hide the island. Clearing the wish also stops the keep-alive job from reviving it.
        island.edit().putBoolean(IslandOverlayService.KEY_OVERLAY_ON, false).apply();
        IslandOverlayService.stop(app);
        IslandKeepAliveJobService.cancel(app);

        if (!NovaShizuku.canUse()) return;
        NovaShizuku.exec(app, "settings get global zen_mode", (ok, out) -> {
            String first = out == null ? "" : out.split("\n")[0].trim();
            String prev = first.matches("[0-3]") ? first : "0";
            prefs(app).edit().putString("prev_zen", prev).apply();
            NovaShizuku.exec(app, "cmd notification set_dnd priority", null);
        });
        NovaShizuku.exec(app, killScript(app, game), null);
    }

    private static void exit(final Context c) {
        final Context app = c.getApplicationContext();
        SharedPreferences p = prefs(app);
        boolean islandWasOn = p.getBoolean("island_was_on", false);
        String prevZen = p.getString("prev_zen", null);
        p.edit().putBoolean("active", false).remove("game").remove("prev_zen")
                .remove("island_was_on").apply();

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
        return "for p in $(pm list packages -3 | cut -d: -f2); do case \"$p\" in "
                + pattern + ") ;; *) am force-stop \"$p\" ;; esac; done; am kill-all";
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
