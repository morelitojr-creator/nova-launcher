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
        for (String pkg : raw.split("\\n")) {
            if (!pkg.isEmpty() && !packages.contains(pkg) && packages.size() < LIMIT) packages.add(pkg);
        }
        return packages;
    }

    static void record(Context context, String packageName) {
        if (packageName == null || packageName.isEmpty()) return;
        List<String> packages = get(context);
        packages.remove(packageName);
        packages.add(0, packageName);
        save(context, packages);
    }

    static void remove(Context context, String packageName) {
        List<String> packages = get(context);
        packages.remove(packageName);
        save(context, packages);
    }

    static void clear(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply();
    }

    private static void save(Context context, List<String> packages) {
        if (packages.size() > LIMIT) packages = new ArrayList<>(packages.subList(0, LIMIT));
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, TextUtils.join("\\n", packages))
                .apply();
    }
}
