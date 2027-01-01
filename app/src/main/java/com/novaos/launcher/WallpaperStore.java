package com.novaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Private wallpaper and shortcut-icon storage. No shared-storage permission or system wallpaper call. */
final class WallpaperStore {
    interface ImportCallback { void onFinished(boolean success); }
    interface BitmapCallback { void onBitmap(Bitmap bitmap); }
    interface DrawableCallback { void onDrawable(Drawable drawable); }

    static final int[] SOLIDS = {
            0xFF0A0B0D, 0xFF15191F, 0xFF202329, 0xFF24201B,
            0xFF1B2024, 0xFF29232B, 0xFF18231F, 0xFF20202A
    };
    static final int[][] GRADIENTS = {
            {0xFF101317, 0xFF272B32},
            {0xFF19120A, 0xFF392A18},
            {0xFF101B21, 0xFF202C33},
            {0xFF17121E, 0xFF30243C},
            {0xFF0D1714, 0xFF20362C}
    };
    static final int[] STOCK = {
            R.drawable.wallpaper_stock_1, R.drawable.wallpaper_stock_2,
            R.drawable.wallpaper_stock_3, R.drawable.wallpaper_stock_4,
            R.drawable.wallpaper_stock_5, R.drawable.wallpaper_stock_6, R.drawable.wallpaper_stock_7
    };
    private static final String PREFS = "nova_home";
    private static final String MODE = "wall_mode";
    private static final String SOLID = "wall_solid";
    private static final String GRADIENT = "wall_gradient";
    private static final String DIM = "wall_dim";
    private static final String BLUR = "drawer_blur";
    private static final String PARALLAX = "wall_parallax";
    private static final String IMAGE = "launcher_wallpaper.jpg";
    private static final String STOCK_INDEX = "wall_stock";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Bitmap cachedWallpaper;
    private static volatile long cachedWallpaperModified;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NOVA-Wallpaper");
        t.setDaemon(true);
        return t;
    });

    private WallpaperStore() { }

    private static android.content.SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String mode(Context context) { return prefs(context).getString(MODE, "system"); }
    static int solidColor(Context context) { return prefs(context).getInt(SOLID, SOLIDS[0]); }
    static int gradientIndex(Context context) { return Math.max(0, Math.min(GRADIENTS.length - 1,
            prefs(context).getInt(GRADIENT, 0))); }
    static int dim(Context context) { return Math.max(0, Math.min(75, prefs(context).getInt(DIM, 12))); }
    static boolean blurDrawer(Context context) { return prefs(context).getBoolean(BLUR, true); }
    static int drawerOpacity(Context context) {
        return Math.max(20, Math.min(100, prefs(context).getInt("drawer_opacity", 100)));
    }
    static void setDrawerOpacity(Context context, int percent) {
        prefs(context).edit().putInt("drawer_opacity",
                Math.max(20, Math.min(100, percent))).apply();
    }
    static boolean parallax(Context context) { return prefs(context).getBoolean(PARALLAX, true); }

    static void setNova(Context context) { prefs(context).edit().putString(MODE, "nova").apply(); }
    static void setSystem(Context context) { prefs(context).edit().putString(MODE, "system").apply(); }

    /** The actual Android system wallpaper, decoded off the main thread.
     *  Needs READ_EXTERNAL_STORAGE (API <= 32); callback gets null without it. */
    static void loadSystemAsync(Context context, DrawableCallback callback) {
        final Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            Drawable d = null;
            try {
                d = android.app.WallpaperManager.getInstance(app).getDrawable();
            } catch (RuntimeException | OutOfMemoryError ignored) { }
            final Drawable result = d;
            if (callback != null) MAIN.post(() -> callback.onDrawable(result));
        });
    }

    static void setSolid(Context context, int color) {
        prefs(context).edit().putString(MODE, "solid").putInt(SOLID, color).apply();
    }
    static void setGradient(Context context, int index) {
        prefs(context).edit().putString(MODE, "gradient")
                .putInt(GRADIENT, Math.max(0, Math.min(GRADIENTS.length - 1, index))).apply();
    }
    static void setDim(Context context, int amount) {
        prefs(context).edit().putInt(DIM, Math.max(0, Math.min(75, amount))).apply();
    }
    static void setBlur(Context context, boolean enabled) { prefs(context).edit().putBoolean(BLUR, enabled).apply(); }
    static void setParallax(Context context, boolean enabled) { prefs(context).edit().putBoolean(PARALLAX, enabled).apply(); }

    static Drawable background(Context context) {
        String mode = mode(context);
        if ("solid".equals(mode)) {
            GradientDrawable solid = new GradientDrawable();
            solid.setColor(solidColor(context));
            return solid;
        }
        if ("nova".equals(mode) || "system".equals(mode)) return new NovaBackdrop();
        int[] colors = GRADIENTS[gradientIndex(context)];
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
    }

    /** NOVA's native wallpaper: graphite base with restrained amber and
     *  steel-blue light. Static, no bitmap allocation, no outline. */
    private static final class NovaBackdrop extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private int cachedW = -1, cachedH = -1;
        private android.graphics.Shader amber, blue, lower;

        @Override public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            int w = b.width(), h = b.height();
            if (w <= 0 || h <= 0) return;
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.drawColor(0xFF090D12);
            if (w != cachedW || h != cachedH) {
                float side = Math.max(w, h);
                amber = new android.graphics.RadialGradient(w * 0.18f, h * 0.88f, side * 0.78f,
                        new int[]{0x35FFB224, 0x18C97731, 0x00090D12},
                        new float[]{0f, 0.48f, 1f}, android.graphics.Shader.TileMode.CLAMP);
                blue = new android.graphics.RadialGradient(w * 0.92f, h * 0.16f, side * 0.72f,
                        new int[]{0x263A72A0, 0x123A72A0, 0x00090D12},
                        new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP);
                lower = new android.graphics.LinearGradient(0, h * 0.55f, w, h,
                        new int[]{0x00090D12, 0x17090D12, 0x66090D12}, null,
                        android.graphics.Shader.TileMode.CLAMP);
                cachedW = w;
                cachedH = h;
            }
            paint.setShader(amber);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(blue);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(lower);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            canvas.restore();
        }

        @Override protected void onBoundsChange(android.graphics.Rect b) {
            super.onBoundsChange(b);
            cachedW = cachedH = -1;
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }

    static boolean hasImage(Context context) {
        return "image".equals(mode(context)) && new File(context.getFilesDir(), IMAGE).isFile();
    }

    static void setImageMode(Context context) { prefs(context).edit().putString(MODE, "image").apply(); }

    static int stockIndex(Context context) {
        return prefs(context).getInt(STOCK_INDEX, -1);
    }

    /** Copies a bundled stock wallpaper into the image slot (same pipeline as a picked image). */
    static void setStock(final Context context, final int index) {
        if (index < 0 || index >= STOCK.length) return;
        final Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            boolean ok = false;
            Bitmap decoded = null;
            try {
                decoded = BitmapFactory.decodeResource(app.getResources(), STOCK[index]);
                if (decoded != null) {
                    File out = new File(app.getFilesDir(), IMAGE);
                    try (BufferedOutputStream stream = new BufferedOutputStream(new FileOutputStream(out))) {
                        ok = decoded.compress(Bitmap.CompressFormat.JPEG, 88, stream);
                    }
                }
            } catch (Exception | OutOfMemoryError ignored) { }
            finally { if (decoded != null && !decoded.isRecycled()) decoded.recycle(); }
            if (ok) {
                cachedWallpaper = null;
                cachedWallpaperModified = 0L;
                prefs(app).edit().putString(MODE, "image").putInt(STOCK_INDEX, index).apply();
            }
        });
    }

    static void loadImageAsync(Context context, BitmapCallback callback) {
        final File file = new File(context.getFilesDir(), IMAGE);
        WORKER.execute(() -> {
            Bitmap bitmap = null;
            try {
                long modified = file.isFile() ? file.lastModified() : 0L;
                Bitmap memory = cachedWallpaper;
                if (memory != null && !memory.isRecycled() && modified != 0L
                        && cachedWallpaperModified == modified) {
                    bitmap = memory;
                } else if (modified != 0L) {
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inPreferredConfig = Bitmap.Config.RGB_565;
                    bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                    cachedWallpaper = bitmap;
                    cachedWallpaperModified = modified;
                }
            } catch (RuntimeException ignored) { }
            final Bitmap result = bitmap;
            if (callback != null) MAIN.post(() -> callback.onBitmap(result));
        });
    }

    static void importImage(Context context, Uri uri, ImportCallback callback) {
        final Context app = context.getApplicationContext();
        final int targetW = Math.max(1, context.getResources().getDisplayMetrics().widthPixels);
        final int targetH = Math.max(1, context.getResources().getDisplayMetrics().heightPixels);
        WORKER.execute(() -> {
            boolean ok = false;
            Bitmap decoded = null;
            try {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                try (InputStream input = app.getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(input, null, bounds);
                }
                int sample = 1;
                int targetMax = Math.max(targetW, targetH);
                while (Math.max(bounds.outWidth / (sample * 2), bounds.outHeight / (sample * 2))
                        >= targetMax) sample *= 2;
                BitmapFactory.Options decode = new BitmapFactory.Options();
                decode.inSampleSize = sample;
                decode.inPreferredConfig = Bitmap.Config.RGB_565;
                try (InputStream input = app.getContentResolver().openInputStream(uri)) {
                    decoded = BitmapFactory.decodeStream(input, null, decode);
                }
                if (decoded != null) {
                    float targetAspect = (float) targetW / targetH;
                    float sourceAspect = (float) decoded.getWidth() / decoded.getHeight();
                    int cropLeft = 0;
                    int cropTop = 0;
                    int cropWidth = decoded.getWidth();
                    int cropHeight = decoded.getHeight();
                    if (sourceAspect > targetAspect) {
                        cropWidth = Math.max(1, Math.round(decoded.getHeight() * targetAspect));
                        cropLeft = (decoded.getWidth() - cropWidth) / 2;
                    } else if (sourceAspect < targetAspect) {
                        cropHeight = Math.max(1, Math.round(decoded.getWidth() / targetAspect));
                        cropTop = (decoded.getHeight() - cropHeight) / 2;
                    }
                    Bitmap cropped = Bitmap.createBitmap(decoded, cropLeft, cropTop, cropWidth, cropHeight);
                    if (cropped != decoded) decoded.recycle();
                    decoded = cropped;
                    Bitmap scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true);
                    if (scaled != decoded) decoded.recycle();
                    decoded = scaled;
                    File out = new File(app.getFilesDir(), IMAGE);
                    try (BufferedOutputStream stream = new BufferedOutputStream(new FileOutputStream(out))) {
                        ok = decoded.compress(Bitmap.CompressFormat.JPEG, 88, stream);
                    }
                }
            } catch (Exception | OutOfMemoryError ignored) { }
            finally { if (decoded != null && !decoded.isRecycled()) decoded.recycle(); }
            if (ok) {
                cachedWallpaper = null;
                cachedWallpaperModified = 0L;
                prefs(app).edit().putString(MODE, "image").remove(STOCK_INDEX).apply();
            }
            final boolean result = ok;
            if (callback != null) MAIN.post(() -> callback.onFinished(result));
        });
    }

    static String saveShortcutIcon(Context context, Bitmap icon) {
        if (icon == null) return "";
        File dir = new File(context.getFilesDir(), "shortcuts");
        if (!dir.exists() && !dir.mkdirs()) return "";
        String name = "shortcut_" + Long.toHexString(System.nanoTime()) + ".png";
        File file = new File(dir, name);
        try (FileOutputStream output = new FileOutputStream(file)) {
            if (icon.compress(Bitmap.CompressFormat.PNG, 100, output)) return name;
        } catch (Exception ignored) { }
        if (file.exists()) file.delete();
        return "";
    }


    static Bitmap shortcutResourceBitmap(Context context, android.content.Intent.ShortcutIconResource resource) {
        if (resource == null || TextUtils.isEmpty(resource.packageName)
                || TextUtils.isEmpty(resource.resourceName)) return null;
        try {
            Context owner = context.createPackageContext(resource.packageName, 0);
            int id = owner.getResources().getIdentifier(resource.resourceName, null, null);
            if (id == 0) return null;
            Drawable source = owner.getResources().getDrawable(id, owner.getTheme());
            Drawable drawable = source.getConstantState() == null ? source.mutate()
                    : source.getConstantState().newDrawable(owner.getResources()).mutate();
            Bitmap bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, 96, 96);
            drawable.draw(canvas);
            return bitmap;
        } catch (Exception ignored) { return null; }
    }

    static void loadShortcutIconAsync(Context context, String name, BitmapCallback callback) {
        final Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            Bitmap bitmap = null;
            if (!TextUtils.isEmpty(name) && !name.contains("/") && !name.contains("\\")) {
                File file = new File(new File(app.getFilesDir(), "shortcuts"), name);
                if (file.isFile()) {
                    try {
                        BitmapFactory.Options options = new BitmapFactory.Options();
                        options.inSampleSize = 2;
                        options.inPreferredConfig = Bitmap.Config.RGB_565;
                        bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                    } catch (RuntimeException ignored) { }
                }
            }
            final Bitmap result = bitmap;
            if (callback != null) MAIN.post(() -> callback.onBitmap(result));
        });
    }
}
