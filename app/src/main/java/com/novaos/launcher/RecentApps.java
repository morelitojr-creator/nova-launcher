package com.novaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;

/** Small, private history of apps opened from NOVA. This is not Android's task list. */
final class RecentApps {
    private static final String PREFS = "nova_launcher";
    private static final String KEY = "recent_packages";
    private static final int LIMIT = 12;

    private RecentApps() { }

    static List<String> get(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY, "");
        ArrayList<String> packages = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return packages;
        for (String pkg : raw.split("\n")) {
            if (!pkg.isEmpty() && !packages.contains(pkg) && packages.size() < LIMIT) packages.add(pkg);
        }
        // Pinned apps stay at the front.
        List<String> pinned = pinned(context);
        ArrayList<String> ordered = new ArrayList<>();
        for (String p : pinned) if (packages.contains(p)) ordered.add(p);
        for (String p : packages) if (!ordered.contains(p)) ordered.add(p);
        return ordered;
    }

    static List<String> pinned(Context context) {
        String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("pinned", "");
        ArrayList<String> out = new ArrayList<>();
        if (raw != null) for (String p : raw.split("\n")) if (!p.isEmpty() && !out.contains(p)) out.add(p);
        return out;
    }

    static boolean isPinned(Context context, String packageName) {
        return pinned(context).contains(packageName);
    }

    /** Returns the new pinned state. */
    static boolean togglePin(Context context, String packageName) {
        List<String> pins = pinned(context);
        boolean now = !pins.remove(packageName);
        if (now) pins.add(packageName);
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("pinned", TextUtils.join("\n", pins)).apply();
        return now;
    }

    static void record(Context context, String packageName) {
        if (packageName == null || packageName.isEmpty() || !StatsStore.collecting(context)) return;
        List<String> packages = get(context);
        packages.remove(packageName);
        packages.add(0, packageName);
        save(context, packages);
    }

    static void remove(Context context, String packageName) {
        List<String> packages = get(context);
        packages.remove(packageName);
        List<String> pins = pinned(context);
        if (pins.remove(packageName)) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("pinned", TextUtils.join("\n", pins)).apply();
        }
        save(context, packages);
    }

    /** Clear all keeps pinned apps. */
    static void clear(Context context) {
        List<String> keep = pinned(context);
        SharedPreferences.Editor e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (keep.isEmpty()) e.remove(KEY); else e.putString(KEY, TextUtils.join("\n", keep));
        e.apply();
    }

    private static void save(Context context, List<String> packages) {
        if (packages.size() > LIMIT) packages = new ArrayList<>(packages.subList(0, LIMIT));
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, TextUtils.join("\n", packages))
                .apply();
    }
}
