package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.LinearGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.BatteryManager;
import android.os.Build;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/** Charging scene: the island grows into a liquid orb mid-screen showing the battery, the whole screen glows green. */
final class ChargeOrb extends View {
    private static ChargeOrb current;
    private static View watcher;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path(), clip = new Path();
    private final int pct;
    private final float islandY;
    private float morph, glow, time, fillP;
    private ValueAnimator loop, morphAnim, glowAnim, fillAnim;
    private boolean dying;
    private final Drawable bolt;

    private ChargeOrb(Context c, float islandY, int pct) {
        super(c);
        this.islandY = islandY;
        this.pct = Math.max(1, Math.min(100, pct));
        bolt = c.getDrawable(R.drawable.ic_bolt);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    private float dp(float v) { return NovaTheme.dp(getContext(), v); }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w == 0) return;
        float R = dp(88);
        float cx = w / 2f;
        float cy = islandY + (h / 2f - islandY) * morph;
        float r = dp(16) + (R - dp(16)) * morph;
        float breathe = 0.86f + 0.14f * (float) Math.sin(time * 1.6f);
        int G = 0x2FBE6B;

        // 1) whole-screen green glow, strongest around the orb, brighter at the edges
        if (glow > 0.004f) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(cx, cy, Math.max(w, h) * 0.85f,
                    new int[]{(0x78 << 24) | G, (0x3A << 24) | G, (0x20 << 24) | G, (0x52 << 24) | G},
                    new float[]{0f, 0.3f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            p.setAlpha((int) (255 * glow * breathe));
            c.drawRect(0, 0, w, h, p);
            // halo hugging the orb
            p.setShader(new RadialGradient(cx, cy, r * 2.6f,
                    new int[]{(0xA0 << 24) | 0x5BE38A, (0x40 << 24) | G, G}, new float[]{0.3f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            p.setAlpha((int) (255 * glow * breathe));
            c.drawCircle(cx, cy, r * 2.6f, p);
        }

        // 2) orb body
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xAA07120C);
        p.setAlpha(255);
        c.drawCircle(cx, cy, r, p);

        float content = Math.max(0f, Math.min(1f, (morph - 0.45f) / 0.55f));
        if (content > 0.01f) {
            clip.reset();
            clip.addCircle(cx, cy, r - dp(2), Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            float level = cy + r - 2f * r * (pct / 100f) * fillP;
            // two liquid layers, back one slower and lighter
            for (int layer = 0; layer < 2; layer++) {
                path.reset();
                float a = dp(layer == 0 ? 6 : 4.5f) * (0.6f + 0.4f * fillP);
                float k = (layer == 0 ? 0.045f : 0.06f) / (dp(1));
                float sp = layer == 0 ? -1.3f : 1.8f;
                float off = layer == 0 ? 0f : dp(3);
                path.moveTo(cx - r, cy + r + 4);
                for (float x = cx - r; x <= cx + r + 4; x += dp(4)) {
                    float y = level + off + a * (float) Math.sin(x * k + time * sp) + a * 0.5f * (float) Math.sin(x * k * 1.9f - time * sp * 0.8f);
                    path.lineTo(x, y);
                }
                path.lineTo(cx + r + 4, cy + r + 4);
                path.close();
                p.setShader(new LinearGradient(0, level - dp(8), 0, cy + r,
                        layer == 0 ? new int[]{0xAA7CF29A, 0xAA2FBE6B, 0xCC11793F} : new int[]{0xEE5BE38A, 0xEE27A85C, 0xFF0E6A38},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                p.setAlpha((int) (255 * content));
                c.drawPath(path, p);
            }
            // inner glow near the rim
            p.setShader(new RadialGradient(cx, cy, r, new int[]{0x00000000, 0x00000000, (0x55 << 24) | 0x7CF29A},
                    new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            p.setAlpha((int) (255 * content));
            c.drawCircle(cx, cy, r, p);
            c.restore();
        }

        // 3) glassy rim + highlight
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(9));
        p.setColor((0x2E << 24) | 0x7CF29A);
        c.drawCircle(cx, cy, r, p);
        p.setStrokeWidth(dp(2.2f));
        p.setColor((int) (0xE0 * Math.min(1f, glow + 0.2f)) << 24 | 0xA8FFC4);
        c.drawCircle(cx, cy, r, p);
        if (content > 0.01f) {
            p.setStrokeWidth(dp(3));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor((int) (0x80 * content) << 24 | 0xFFFFFF);
            c.drawArc(new RectF(cx - r * 0.78f, cy - r * 0.78f, cx + r * 0.78f, cy + r * 0.78f), 200, 40, false, p);

            // 4) battery readout
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(NovaType.strong());
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(dp(34));
            p.setColor(0xFFFFFFFF);
            p.setAlpha((int) (255 * content));
            p.setShadowLayer(dp(6), 0, dp(1), 0x99000000);
            c.drawText(pct + "%", cx, cy + dp(12), p);
            p.clearShadowLayer();
            if (bolt != null) {
                int bs = (int) dp(22);
                bolt.setBounds((int) cx - bs / 2, (int) (cy - dp(46)), (int) cx + bs / 2, (int) (cy - dp(46)) + bs);
                bolt.setColorFilter(0xFFFFFFFF, android.graphics.PorterDuff.Mode.SRC_IN);
                bolt.setAlpha((int) (255 * content));
                bolt.draw(c);
            }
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
        morphAnim = ValueAnimator.ofFloat(0f, 1f);
        morphAnim.setDuration(780);
        morphAnim.setInterpolator(new SpringInterpolator(0.58f, 780));
        morphAnim.addUpdateListener(a -> morph = (float) a.getAnimatedValue());
        morphAnim.start();
        glowAnim = ValueAnimator.ofFloat(0f, 1f);
        glowAnim.setDuration(1100);
        glowAnim.setStartDelay(250);
        glowAnim.addUpdateListener(a -> glow = (float) a.getAnimatedValue());
        glowAnim.start();
        fillAnim = ValueAnimator.ofFloat(0f, 1f);
        fillAnim.setDuration(1500);
        fillAnim.setStartDelay(350);
        fillAnim.setInterpolator(new SpringInterpolator(0.7f, 1500));
        fillAnim.addUpdateListener(a -> fillP = (float) a.getAnimatedValue());
        fillAnim.start();
        postDelayed(() -> die(), 14000);
    }

    private void die() {
        if (dying) return;
        dying = true;
        float m0 = morph, g0 = glow;
        ValueAnimator out = ValueAnimator.ofFloat(1f, 0f);
        out.setDuration(Motion.isPowerSaver() ? 200 : 520);
        out.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        out.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            morph = m0 * f; glow = g0 * f;
        });
        out.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (loop != null) loop.cancel();
                remove(getContext());
            }
        });
        out.start();
    }

    private static void remove(Context c) {
        WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        try { if (current != null) wm.removeView(current); } catch (Exception ignored) { }
        try { if (watcher != null) wm.removeView(watcher); } catch (Exception ignored) { }
        current = null; watcher = null;
    }

    static void show(Context ctx, float islandY) {
        if (ctx == null || !Settings.canDrawOverlays(ctx)) return;
        if (Motion.potatoOn(ctx)) return;
        final Context app = ctx.getApplicationContext();
        final WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        remove(app);
        Intent b = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int lvl = b == null ? 50 : b.getIntExtra(BatteryManager.EXTRA_LEVEL, 50);
        int scale = b == null ? 100 : b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        final ChargeOrb o = new ChargeOrb(app, islandY, scale > 0 ? lvl * 100 / scale : lvl);
        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        View w = new View(app) {
            @Override public boolean onTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) o.post(o::die);
                return false;
            }
        };
        WindowManager.LayoutParams wp = new WindowManager.LayoutParams(1, 1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        wp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
        try {
            wm.addView(o, lp);
            wm.addView(w, wp);
            current = o; watcher = w;
            o.start();
        } catch (Exception e) {
            try { wm.removeView(o); } catch (Exception ignored) { }
        }
    }
}
