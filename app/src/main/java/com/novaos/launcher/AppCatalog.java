package com.novaos.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Package-visible app model with background icon decoding and a small bitmap LRU. */
final class AppCatalog {
    interface AppsCallback { void onApps(List<AppEntry> apps); }
    interface IconCallback { void onIcon(Bitmap bitmap); }

    static final class AppEntry {
        final String packageName;
        final String className;
        final String label;
        final String normalizedLabel;
        private final String key;
        private final LauncherItem homeItem;
        AppEntry(String packageName, String className, String label) {
            this.packageName = packageName;
            this.className = className;
            this.label = label;
            normalizedLabel = label.toLowerCase(Locale.ROOT);
            key = packageName + "/" + className;
            homeItem = LauncherItem.app(packageName, className, label);
        }
        String key() { return key; }
        Intent intent() {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            intent.setComponent(new ComponentName(packageName, className));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return intent;
        }
        LauncherItem toLauncherItem() { return homeItem; }
    }

    static final String TOOL_PKG = "nova.tool";
    static final String TOOL_RECENT = "nova.tool:";

    static String toolLabel(String id) {
        for (Object[] t : TOOLS) if (t[1].equals(id)) return (String) t[0];
        return id;
    }

    static Object[][] toolList() { return TOOLS; }

    static int toolIconRes(String id) {
        for (Object[] t : TOOLS) if (t[1].equals(id)) return (Integer) t[2];
        return R.drawable.ic_tools;
    }

    private static final Object[][] TOOLS = {
        {"Notes", "notes", R.drawable.ic_app_notes},
        {"Reminders", "reminders", R.drawable.ic_reminder},
        {"Calculator", "calculator", R.drawable.ic_app_calc},
        {"Archive", "archive", R.drawable.ic_app_archive},
        {"Albums", "albums", R.drawable.ic_app_albums},
        {"Optimizer", "optimizer", R.drawable.ic_app_optimizer},
        {"Statistics", "stats", R.drawable.ic_stats},
        {"Clock", "timer", R.drawable.ic_timer},
        {"Search", "search", R.drawable.ic_search},
        {"Music", "music", R.drawable.ic_note},
        {"TabCast", "tabcast", R.drawable.ic_radio},
        {"Games", "games", R.drawable.ic_sparkle},
        {"Diff", "diff", R.drawable.ic_tools},
        {"NOVA Help", "help", R.drawable.ic_app_help},
        {"NOVA Setup", "setup", R.drawable.ic_tools},
    };

    private final Context appContext;
    private final PackageManager packageManager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NOVA-AppCatalog");
        t.setDaemon(true);
        return t;
    });
    private final LruCache<String, Bitmap> icons = new LruCache<String, Bitmap>(5 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private volatile List<AppEntry> apps = Collections.emptyList();
    private volatile boolean closed;
    private volatile long refreshGeneration;

    private static volatile AppCatalog active;

    static void trimActiveIcons(int maxBytes) {
        AppCatalog a = active;
        if (a != null) a.icons.trimToSize(Math.max(0, maxBytes));
    }

    AppCatalog(Context context) {
        active = this;
        appContext = context.getApplicationContext();
        packageManager = appContext.getPackageManager();
    }

    List<AppEntry> cachedApps() { return apps; }

    static AppEntry findEntry(List<AppEntry> entries, LauncherItem item) {
        if (entries == null || item == null || !LauncherItem.APP.equals(item.type)) return null;
        for (AppEntry entry : entries) {
            if (entry.packageName.equals(item.packageName) && entry.className.equals(item.className)) {
                return entry;
            }
        }
        for (AppEntry entry : entries) {
            if (entry.packageName.equals(item.packageName)
                    && (item.className == null || item.className.isEmpty() || entry.className.isEmpty())) {
                return entry;
            }
        }
        return null;
    }

    void refresh(AppsCallback callback) {
        final long request = ++refreshGeneration;
        worker.execute(() -> {
            ArrayList<AppEntry> found = new ArrayList<>();
            Intent query = new Intent(Intent.ACTION_MAIN);
            query.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved;
            try { resolved = packageManager.queryIntentActivities(query, 0); }
            catch (RuntimeException e) { resolved = Collections.emptyList(); }
            for (ResolveInfo info : resolved) {
                if (info == null || info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                String cls = info.activityInfo.name;
                if (pkg == null || cls == null || pkg.equals(appContext.getPackageName())) continue;
                CharSequence label;
                try { label = info.loadLabel(packageManager); }
                catch (RuntimeException e) { label = pkg; }
                found.add(new AppEntry(pkg, cls,
                        label == null ? pkg : label.toString()));
            }
            // Smart apps are disabled while idle, so the system no longer lists them. Keep them here.
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (AppEntry e : found) seen.add(e.packageName);
            for (String pkg : SmartFreeze.apps(appContext)) {
                if (seen.contains(pkg)) continue;
                found.add(new AppEntry(pkg, SmartFreeze.className(appContext, pkg),
                        SmartFreeze.label(appContext, pkg)));
            }
            for (Object[] tool : TOOLS) {
                found.add(new AppEntry(TOOL_PKG, (String) tool[1], (String) tool[0]));
            }
            Collator collator = Collator.getInstance(Locale.getDefault());
            found.sort((a, b) -> {
                int byName = collator.compare(a.label, b.label);
                return byName != 0 ? byName : a.packageName.compareTo(b.packageName);
            });
            List<AppEntry> result = Collections.unmodifiableList(found);
            if (closed || request != refreshGeneration) return;
            apps = result;
            main.post(() -> {
                if (!closed && request == refreshGeneration && callback != null) callback.onApps(result);
            });
        });
    }

    Bitmap cachedIcon(String key) { return icons.get(key); }

    void loadIcon(AppEntry entry, IconCallback callback) {
        if (entry == null || closed) return;
        Bitmap existing = icons.get(entry.key());
        if (existing != null) {
            if (callback != null) callback.onIcon(existing);
            return;
        }
        worker.execute(() -> {
            if (closed) return;
            Bitmap result = icons.get(entry.key());
            if (result == null && TOOL_PKG.equals(entry.packageName)) {
                result = toolIcon(entry.className);
                if (result != null) {
                    Bitmap themed = IconPacks.apply(appContext, entry.packageName, entry.className, result);
                    if (themed != null) result = themed;
                    icons.put(entry.key(), result);
                }
            } else if (result == null) {
                java.io.File saved = new java.io.File(appContext.getFilesDir(),
                        "smart_icon_" + entry.packageName + ".png");
                boolean smart = SmartFreeze.has(appContext, entry.packageName);
                // Disk cache for every app (cold starts skip the drawable
                // rasterize), keyed by apk mtime so updates refresh it.
                // The memory LRU above still sits in front of this.
                String stem = null;
                java.io.File diskFile = null;
                try {
                    android.content.pm.ApplicationInfo ai =
                            packageManager.getApplicationInfo(entry.packageName, 0);
                    long mtime = ai.sourceDir == null ? 0L
                            : new java.io.File(ai.sourceDir).lastModified();
                    stem = Integer.toHexString(
                            (entry.packageName + "/" + entry.className).hashCode());
                    diskFile = new java.io.File(appContext.getFilesDir(),
                            "icon_" + stem + "_" + mtime + ".png");
                    if (diskFile.isFile()) {
                        result = android.graphics.BitmapFactory.decodeFile(diskFile.getAbsolutePath());
                    }
                } catch (PackageManager.NameNotFoundException | RuntimeException ignored) { }
                if (result == null) {
                    try {
                        Drawable drawable = entry.className.isEmpty()
                                ? packageManager.getApplicationIcon(entry.packageName)
                                : packageManager.getActivityIcon(
                                        new ComponentName(entry.packageName, entry.className));
                        result = drawableToBitmap(drawable, 96, 96);
                    } catch (PackageManager.NameNotFoundException | RuntimeException ignored) { }
                }
                if (result == null && smart && saved.exists()) {
                    result = android.graphics.BitmapFactory.decodeFile(saved.getAbsolutePath());
                }
                if (result != null) {
                    if (diskFile != null && stem != null && !diskFile.isFile()) {
                        final String prefix = "icon_" + stem + "_";
                        java.io.File[] stale = appContext.getFilesDir().listFiles(
                                (d, n) -> n.startsWith(prefix));
                        if (stale != null) {
                            for (java.io.File f : stale) f.delete();
                        }
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(diskFile)) {
                            result.compress(Bitmap.CompressFormat.PNG, 100, out);
                        } catch (java.io.IOException ignored) { }
                    }
                    if (smart && !saved.exists()) {
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(saved)) {
                            result.compress(Bitmap.CompressFormat.PNG, 100, out);
                        } catch (java.io.IOException ignored) { }
                    }
                }
                Bitmap themed = IconPacks.apply(appContext, entry.packageName, entry.className, result);
                if (themed != null) result = themed;
                if (result != null) icons.put(entry.key(), result);
            }
            final Bitmap ready = result;
            if (ready != null && callback != null && !closed) main.post(() -> {
                if (!closed) callback.onIcon(ready);
            });
        });
    }

    private Bitmap toolIcon(String id) {
        for (Object[] tool : TOOLS) {
            if (!tool[1].equals(id)) continue;
            Drawable vector = appContext.getResources().getDrawable((Integer) tool[2], null).mutate();
            Bitmap bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            paint.setColor(NovaTheme.SURFACE);
            canvas.drawRoundRect(new android.graphics.RectF(4, 4, 92, 92), 24, 24, paint);
            vector.setBounds(22, 22, 74, 74);
            vector.draw(canvas);
            return bitmap;
        }
        return null;
    }

    private Bitmap drawableToBitmap(Drawable source, int width, int height) {
        if (source == null) return null;
        Drawable drawable = source.getConstantState() == null ? source.mutate()
                : source.getConstantState().newDrawable(appContext.getResources()).mutate();
        int intrinsicW = drawable.getIntrinsicWidth();
        int intrinsicH = drawable.getIntrinsicHeight();
        if (intrinsicW > 0 && intrinsicH > 0) {
            float scale = Math.min((float) width / intrinsicW, (float) height / intrinsicH);
            int w = Math.max(1, Math.round(intrinsicW * scale));
            int h = Math.max(1, Math.round(intrinsicH * scale));
            drawable.setBounds((width - w) / 2, (height - h) / 2,
                    (width + w) / 2, (height + h) / 2);
        } else drawable.setBounds(0, 0, width, height);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawable.draw(canvas);
        return bitmap;
    }

    void invalidatePackage(String packageName) {
        if (packageName == null) { icons.evictAll(); return; }
        List<AppEntry> current = apps;
        for (AppEntry entry : current) {
            if (packageName.equals(entry.packageName)) icons.remove(entry.key());
        }
    }

    void close() {
        closed = true;
        refreshGeneration++;
        worker.shutdownNow();
        icons.evictAll();
    }
}
