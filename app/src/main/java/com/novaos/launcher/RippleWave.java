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
        anim.setInterpolator(new SpringInterpolator(0.7f, dur));
        anim.addUpdateListener(a -> { t = (float) a.getAnimatedValue(); invalidate(); });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { if (done != null) done.run(); }
        });
        anim.start();
    }

    private final android.graphics.Path path = new android.graphics.Path();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint drop = new Paint(Paint.ANTI_ALIAS_FLAG);

    private void wobble(float r, float amp, float phase, int k) {
        path.reset();
        int n = 96;
        for (int i = 0; i <= n; i++) {
            double th = i * Math.PI * 2 / n;
            float rr = r * (1f + amp * (float) (Math.sin(th * k + phase) * 0.6 + Math.sin(th * (k + 3) - phase * 1.7) * 0.4));
            float x = cx + (float) Math.cos(th) * rr, y = cy + (float) Math.sin(th) * rr;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.close();
    }

    @Override protected void onDraw(Canvas c) {
        float lin = anim == null ? t : anim.getAnimatedFraction();
        int rgb = color & 0xFFFFFF;
        float fade = lin > 0.78f ? (1f - lin) / 0.22f : 1f;
        float dp1 = NovaTheme.dp(getContext(), 1);
        // 1) liquid blob at the touch point: squashes in, then drains into the wave
        float bl = Math.min(1f, lin / 0.35f);
        if (bl < 1f) {
            float br = NovaTheme.dp(getContext(), 46) * (0.4f + 0.6f * (float) Math.sin(bl * Math.PI)) * (1f - bl * 0.5f);
            wobble(br, 0.16f * (1f - bl), lin * 26f, 5);
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(new RadialGradient(cx, cy, Math.max(1f, br * 1.2f),
                    new int[]{0xCCFFFFFF, (0x88 << 24) | rgb, rgb}, new float[]{0f, 0.7f, 1f}, Shader.TileMode.CLAMP));
            c.drawPath(path, fill);
        }
        // 2) fluid wavefronts: wobbling bands, water-lens fill behind the leading edge
        for (int i = 0; i < RINGS; i++) {
            float lag = i * 0.12f;
            float p = (t - lag) / (1f - lag * 1.2f);
            if (p <= 0f) continue;
            p = Math.min(p, 1.04f);
            float r = maxR * p;
            float w = Math.max(dp1 * 1.5f, thick * (1f - Math.min(1f, p)) * (1f - i * 0.25f));
            float amp = 0.035f * (1f - Math.min(1f, p)) + 0.004f;
            wobble(r, amp, lin * 18f + i * 2.1f, 4 + i);
            if (i == 0) {
                fill.setStyle(Paint.Style.FILL);
                fill.setShader(new RadialGradient(cx, cy, Math.max(1f, r),
                        new int[]{rgb, rgb, (int) (0x2A * fade) << 24 | rgb}, new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
                c.drawPath(path, fill);
            }
            int a = (int) (0xD0 * fade * (1f - i * 0.28f));
            ring.setStrokeWidth(w);
            ring.setStrokeJoin(Paint.Join.ROUND);
            ring.setColor((Math.max(0, a) << 24) | rgb);
            c.drawPath(path, ring);
            // inner highlight line gives the band a glassy edge
            ring.setStrokeWidth(Math.max(dp1, w * 0.22f));
            ring.setColor((Math.max(0, (int) (a * 0.9f)) << 24) | 0xFFFFFF);
            wobble(r - w * 0.28f, amp, lin * 18f + i * 2.1f, 4 + i);
            c.drawPath(path, ring);
        }
        // 3) droplets thrown ahead of the wave, decelerating and shrinking
        if (lin < 0.85f) {
            drop.setStyle(Paint.Style.FILL);
            float dl = lin / 0.85f, ease = 1f - (1f - dl) * (1f - dl);
            for (int k = 0; k < 14; k++) {
                double th = k * Math.PI * 2 / 14 + (k % 3) * 0.17;
                float reach = maxR * (0.28f + 0.1f * (k % 4)) * ease;
                float rad = NovaTheme.dp(getContext(), 5 - (k % 3)) * (1f - dl);
                if (rad < 0.5f) continue;
                drop.setColor(((int) (0xC0 * (1f - dl)) << 24) | 0xFFFFFF);
                c.drawCircle(cx + (float) Math.cos(th) * reach, cy + (float) Math.sin(th) * reach, rad, drop);
            }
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
