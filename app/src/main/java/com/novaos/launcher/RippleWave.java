package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

/** Liquid ripple that travels across the screen from a point. Springy radius, thinning stroke. */
final class RippleWave extends View {
    private static final int RINGS = 3;
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float cx, cy, maxR, thick;
    private final int color;
    private float t;
    private ValueAnimator anim;
    private Runnable done;

    private RippleWave(Context c, float cx, float cy, int color) {
        super(c);
        this.cx = cx; this.cy = cy; this.color = color;
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        float dx = Math.max(cx, m.widthPixels - cx), dy = Math.max(cy, m.heightPixels - cy);
        maxR = (float) Math.hypot(dx, dy) * 1.05f;
        thick = NovaTheme.dp(c, 26);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    private void run(Runnable onDone) {
        done = onDone;
        long dur = Motion.isPowerSaver() ? 520 : 1250;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(dur);
        anim.setInterpolator(new SpringInterpolator(0.78f, dur));
        anim.addUpdateListener(a -> { t = (float) a.getAnimatedValue(); invalidate(); });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { if (done != null) done.run(); }
        });
        anim.start();
    }

    @Override protected void onDraw(Canvas c) {
        float lin = anim == null ? t : anim.getAnimatedFraction();
        // soft bloom at the touch point that collapses as the wave leaves
        float bloomR = NovaTheme.dp(getContext(), 90) * (1f - lin * 0.6f);
        if (lin < 0.6f) {
            int a = (int) (0x55 * (1f - lin / 0.6f));
            glow.setShader(new RadialGradient(cx, cy, Math.max(1f, bloomR),
                    (a << 24) | (color & 0xFFFFFF), color & 0xFFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, bloomR, glow);
        }
        for (int i = 0; i < RINGS; i++) {
            float lag = i * 0.11f;
            float p = (t - lag) / (1f - lag * 1.2f);
            if (p <= 0f) continue;
            if (p > 1f) p = 1f;
            float r = maxR * p;
            float w = Math.max(NovaTheme.dp(getContext(), 1.5f), thick * (1f - p) * (1f - i * 0.28f));
            float fade = lin > 0.8f ? (1f - lin) / 0.2f : 1f;
            int a = (int) (0xCC * fade * (1f - i * 0.25f));
            ring.setStrokeWidth(w);
            ring.setColor((Math.max(0, a) << 24) | (color & 0xFFFFFF));
            c.drawCircle(cx, cy, r, ring);
        }
    }

    /** Plays inside a view group (home). */
    static void play(final ViewGroup host, float x, float y, int color) {
        if (host == null) return;
        final RippleWave w = new RippleWave(host.getContext(), x, y, color);
        w.setClickable(false);
        host.addView(w, new ViewGroup.LayoutParams(-1, -1));
        w.bringToFront();
        w.run(() -> host.removeView(w));
    }

    /** Plays in a non-touchable overlay window above everything (plug-in). */
    static void playOverlay(final Context ctx, float x, float y, int color) {
        if (ctx == null || !Settings.canDrawOverlays(ctx)) return;
        final WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        final RippleWave w = new RippleWave(ctx, x, y, color);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        try {
            wm.addView(w, lp);
            w.run(() -> { try { wm.removeView(w); } catch (Exception ignored) { } });
        } catch (Exception ignored) { }
    }
}
