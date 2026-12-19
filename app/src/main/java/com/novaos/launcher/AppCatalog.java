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

    AppCatalog(Context context) {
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
                if (pkg == null || cls == null) continue;
                CharSequence label;
                try { label = info.loadLabel(packageManager); }
                catch (RuntimeException e) { label = pkg; }
                found.add(new AppEntry(pkg, cls,
                        label == null ? pkg : label.toString()));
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
            if (result == null) {
                try {
                    Drawable drawable = packageManager.getActivityIcon(
                            new ComponentName(entry.packageName, entry.className));
                    result = drawableToBitmap(drawable, 96, 96);
                    if (result != null) icons.put(entry.key(), result);
                } catch (PackageManager.NameNotFoundException | RuntimeException ignored) { }
            }
            final Bitmap ready = result;
            if (ready != null && callback != null && !closed) main.post(() -> {
                if (!closed) callback.onIcon(ready);
            });
        });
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
