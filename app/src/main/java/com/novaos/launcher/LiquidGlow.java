package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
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

    private static final int[] PALETTE = {0xFF2FBE6B, 0xFF3DE0A8, 0xFF7CF29A, 0xFF35C9E8, 0xFF9BE86A};
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final int N = 9;
    private final float[] ph = new float[N], sp = new float[N], ph2 = new float[N], sp2 = new float[N], rad = new float[N], pos = new float[N];
    private final int[] edgeOf = new int[N];
    private final android.graphics.RadialGradient[] shader = new android.graphics.RadialGradient[N];
    private float time, alpha;
    private ValueAnimator loop, fade;
    private boolean dying;

    private LiquidGlow(Context c, int color) {
        super(c);
        Random r = new Random();
        float dp = NovaTheme.dp(c, 1);
        for (int i = 0; i < N; i++) {
            ph[i] = r.nextFloat() * 6.28f;
            ph2[i] = r.nextFloat() * 6.28f;
            sp[i] = (0.25f + r.nextFloat() * 0.5f) * (r.nextBoolean() ? 1 : -1);
            sp2[i] = 0.6f + r.nextFloat() * 0.9f;
            edgeOf[i] = i < 5 ? 0 : (i < 7 ? 1 : 2);   // bottom, left, right
            rad[i] = dp * (edgeOf[i] == 0 ? 120 + r.nextInt(70) : 80 + r.nextInt(50));
            pos[i] = r.nextFloat();
            int col = PALETTE[r.nextInt(PALETTE.length)];
            int rgb = col & 0xFFFFFF;
            shader[i] = new android.graphics.RadialGradient(0, 0, rad[i],
                    new int[]{(0xC0 << 24) | rgb, (0x70 << 24) | rgb, (0x22 << 24) | rgb, rgb},
                    new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP);
        }
        p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN));
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (alpha <= 0.004f || w == 0) return;
        float dp = NovaTheme.dp(getContext(), 1);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < N; i++) {
            float drift = 0.5f + 0.5f * (float) Math.sin(time * sp[i] + ph[i]);
            float pulse = 1f + 0.2f * (float) Math.sin(time * sp2[i] + ph2[i]);
            float x, y;
            if (edgeOf[i] == 0) { x = w * (0.05f + 0.9f * ((drift + pos[i]) % 1f)); y = h + dp * 14; }
            else { x = edgeOf[i] == 1 ? -dp * 12 : w + dp * 12; y = h * (0.5f + 0.5f * drift) + dp * 10; }
            float br = 0.75f + 0.25f * (float) Math.sin(time * sp2[i] * 0.7f + ph[i]);
            p.setShader(shader[i]);
            p.setAlpha((int) (255 * Math.min(1f, alpha) * br));
            c.save();
            c.translate(x, y);
            c.scale(pulse, pulse * (edgeOf[i] == 0 ? 0.85f : 1f));
            c.drawCircle(0, 0, rad[i], p);
            c.restore();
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
