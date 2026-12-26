package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.Random;

/** Randomised liquid glow along the bottom and parts of the sides. Fades away on the next touch. */
final class LiquidGlow extends View {
    private static LiquidGlow current;
    private static View watcher;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int rgb;
    private final float[] ph = new float[12], fr = new float[12], sp = new float[12], am = new float[12];
    private final float sideLen, sideBase;
    private float time, alpha;
    private ValueAnimator loop, fade;
    private boolean dying;

    private LiquidGlow(Context c, int color) {
        super(c);
        rgb = color & 0xFFFFFF;
        Random r = new Random();
        for (int i = 0; i < ph.length; i++) {
            ph[i] = r.nextFloat() * 6.28f;
            fr[i] = 0.004f + r.nextFloat() * 0.012f;
            sp[i] = (0.5f + r.nextFloat() * 1.3f) * (r.nextBoolean() ? 1 : -1);
            am[i] = 0.5f + r.nextFloat();
        }
        sideLen = 0.25f + r.nextFloat() * 0.25f;
        sideBase = NovaTheme.dp(c, 22 + r.nextInt(16));
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    private float wave(float x, int o) {
        float v = 0;
        for (int k = 0; k < 3; k++) v += am[o + k] * (float) Math.sin(x * fr[o + k] * 6f + ph[o + k] + time * sp[o + k]);
        return v / 3f;
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (alpha <= 0.004f || w == 0) return;
        float dp = NovaTheme.dp(getContext(), 1);
        float base = dp * 70f, swing = dp * 34f;
        int a = (int) (255 * Math.min(1f, alpha));
        p.setStyle(Paint.Style.FILL);
        p.setAlpha(a);
        // bottom
        path.reset();
        path.moveTo(0, h + 8);
        float step = dp * 10;
        for (float x = 0; x <= w + step; x += step) {
            float y = h - base - swing * wave(x, 0) - dp * 12 * wave(x * 2.3f, 3);
            if (x == 0) path.lineTo(0, y); else path.lineTo(x, y);
        }
        path.lineTo(w + step, h + 8);
        path.close();
        p.setShader(new LinearGradient(0, h, 0, h - base - swing, new int[]{(0xB8 << 24) | rgb, (0x40 << 24) | rgb, (0x10 << 24) | rgb},
                new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        p.setAlpha(a);
        c.drawPath(path, p);
        // sides (partial, rising from the bottom)
        float top = h * (1f - sideLen);
        for (int side = 0; side < 2; side++) {
            path.reset();
            float sx = side == 0 ? -8 : w + 8, dir = side == 0 ? 1 : -1;
            path.moveTo(sx, h);
            for (float y = h; y >= top; y -= step) {
                float f = (y - top) / (h - top);                 // 1 at bottom, 0 at the tip
                float e = side == 0 ? wave(y, 6) : wave(y, 9);
                float x = (side == 0 ? 0 : w) + dir * Math.max(0f, (sideBase + dp * 16 * e)) * (float) Math.pow(f, 0.7);
                path.lineTo(x, y);
            }
            path.lineTo(sx, top);
            path.close();
            float x0 = side == 0 ? 0 : w, x1 = x0 + dir * (sideBase + dp * 18);
            p.setShader(new LinearGradient(x0, 0, x1, 0, (0x90 << 24) | rgb, (0x10 << 24) | rgb, Shader.TileMode.CLAMP));
            p.setAlpha((int) (a * 0.85f));
            c.drawPath(path, p);
        }
    }

    private void start() {
        loop = ValueAnimator.ofFloat(0f, 1f);
        loop.setDuration(1000);
        loop.setRepeatCount(ValueAnimator.INFINITE);
        loop.setInterpolator(new android.view.animation.LinearInterpolator());
        final long t0 = System.nanoTime();
        loop.addUpdateListener(a -> { time = (System.nanoTime() - t0) / 1e9f; invalidate(); });
        loop.start();
        fadeTo(1f, 800, null);
        postDelayed(() -> die(900), 25000);
    }

    private void fadeTo(float to, long ms, Runnable end) {
        if (fade != null) fade.cancel();
        fade = ValueAnimator.ofFloat(alpha, to);
        fade.setDuration(ms);
        fade.addUpdateListener(a -> { alpha = (float) a.getAnimatedValue(); invalidate(); });
        if (end != null) fade.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { end.run(); }
        });
        fade.start();
    }

    private void die(long ms) {
        if (dying) return;
        dying = true;
        fadeTo(0f, ms, () -> { if (loop != null) loop.cancel(); remove(getContext()); });
    }

    private static void remove(Context c) {
        WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        try { if (current != null) wm.removeView(current); } catch (Exception ignored) { }
        try { if (watcher != null) wm.removeView(watcher); } catch (Exception ignored) { }
        current = null; watcher = null;
    }

    static void show(Context ctx, int color) {
        if (ctx == null || !Settings.canDrawOverlays(ctx) || Motion.isPowerSaver()) return;
        final Context app = ctx.getApplicationContext();
        final WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        remove(app);
        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        final LiquidGlow g = new LiquidGlow(app, color);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        // 1px window that is told about every touch elsewhere on screen
        View w = new View(app) {
            @Override public boolean onTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) g.post(() -> g.die(450));
                return false;
            }
        };
        WindowManager.LayoutParams wp = new WindowManager.LayoutParams(1, 1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        wp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
        try {
            wm.addView(g, lp);
            wm.addView(w, wp);
            current = g; watcher = w;
            g.start();
        } catch (Exception e) {
            try { wm.removeView(g); } catch (Exception ignored) { }
        }
    }
}
