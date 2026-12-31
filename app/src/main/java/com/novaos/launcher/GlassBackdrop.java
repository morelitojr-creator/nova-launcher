package com.novaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.RenderScript;
import android.renderscript.ScriptIntrinsicBlur;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A heavily blurred, window-sized copy of the wallpaper. Glass surfaces draw the part of it that
 * sits behind them, which gives real frosted glass without any per-frame blur cost.
 */
final class GlassBackdrop {
    static final int SCALE = 6;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NOVA-GlassBackdrop");
        t.setDaemon(true);
        return t;
    });
    private static final List<WeakReference<GlassSurface>> LISTENERS = new ArrayList<>();
    private static volatile Bitmap small;
    private static String key = "";

    private GlassBackdrop() { }

    static Bitmap bitmap() { return small; }

    static void register(GlassSurface s) {
        synchronized (LISTENERS) { LISTENERS.add(new WeakReference<>(s)); }
    }

    /** Rebuilds the backdrop when the wallpaper or window size changed. */
    static void update(final Context context, final String newKey, final Bitmap wall,
                       final Drawable fallback, final int winW, final int winH) {
        if (winW <= 0 || winH <= 0 || newKey.equals(key)) return;
        key = newKey;
        final Context app = context.getApplicationContext();
        WORK.execute(() -> {
            int sw = Math.max(8, winW / SCALE), sh = Math.max(8, winH / SCALE);
            Bitmap out = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(out);
            if (wall != null && !wall.isRecycled()) {
                float s = Math.max((float) sw / wall.getWidth(), (float) sh / wall.getHeight());
                Matrix m = new Matrix();
                m.postScale(s, s);
                m.postTranslate((sw - wall.getWidth() * s) / 2f, (sh - wall.getHeight() * s) / 2f);
                cv.drawBitmap(wall, m, new Paint(Paint.FILTER_BITMAP_FLAG));
            } else if (fallback != null) {
                fallback.setBounds(0, 0, sw, sh);
                fallback.draw(cv);
            }
            try {
                RenderScript rs = RenderScript.create(app);
                ScriptIntrinsicBlur blur = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs));
                for (int pass = 0; pass < 2; pass++) {
                    Allocation in = Allocation.createFromBitmap(rs, out);
                    Allocation outA = Allocation.createTyped(rs, in.getType());
                    blur.setRadius(14f);
                    blur.setInput(in);
                    blur.forEach(outA);
                    outA.copyTo(out);
                    in.destroy();
                    outA.destroy();
                }
                blur.destroy();
                rs.destroy();
            } catch (Throwable ignored) { /* unblurred but still downscaled */ }
            small = out;
            MAIN.post(() -> {
                synchronized (LISTENERS) {
                    for (int i = LISTENERS.size() - 1; i >= 0; i--) {
                        GlassSurface g = LISTENERS.get(i).get();
                        if (g == null) LISTENERS.remove(i); else g.invalidateSelf();
                    }
                }
            });
        });
    }
}
