package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.LinearGradient;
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
    private RippleWave(Context c, float cx, float cy, int color) {
        super(c);
        this.cx = cx; this.cy = cy; this.color = color;
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        float dx = Math.max(cx, m.widthPixels - cx), dy = Math.max(cy, m.heightPixels - cy);
        maxR = (float) Math.hypot(dx, dy) * 1.05f;
        thick = NovaTheme.dp(c, 26);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        edge.setStyle(Paint.Style.FILL);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    private Bitmap snap;
    private float[] mesh, meshOrig;
    private int meshW, meshH, meshForW = -1, meshForH = -1;

    private void buildMesh(int w, int h) {
        float cell = NovaTheme.dp(getContext(), 14);
        meshW = Math.max(8, Math.round(w / cell)); meshH = Math.max(8, Math.round(h / cell));
        int n = (meshW + 1) * (meshH + 1) * 2;
        mesh = new float[n]; meshOrig = new float[n];
        int k = 0;
        for (int j = 0; j <= meshH; j++) for (int i = 0; i <= meshW; i++) {
            meshOrig[k++] = w * i / (float) meshW;
            meshOrig[k++] = h * j / (float) meshH;
        }
        meshForW = w; meshForH = h;
    }

    /** Draws the captured screen with the wave bending it like a water lens. */
    private void drawRefraction(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        if (meshForW != w || meshForH != h) buildMesh(w, h);
        System.arraycopy(meshOrig, 0, mesh, 0, mesh.length);
        float dp = NovaTheme.dp(getContext(), 1);
        for (int r = 0; r < 2; r++) {
            float lag = r * 0.12f;
            float p = (t - lag) / (1f - lag * 1.2f);
            if (p <= 0f) continue;
            float q = Math.min(1f, p);
            float R = maxR * Math.min(p, 1.04f);
            float sigma = dp * 34f * (1f - q * 0.45f);
            float amp = dp * 20f * (float) Math.pow(1f - q, 0.8) * (1f - r * 0.45f);
            if (amp < 0.3f) continue;
            for (int k = 0; k < mesh.length; k += 2) {
                int i = (k / 2) % (meshW + 1), j = (k / 2) / (meshW + 1);
                if (i == 0 || j == 0 || i == meshW || j == meshH) continue;
                float dx = mesh[k] - cx, dy = mesh[k + 1] - cy;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d < 1f) continue;
                float u = (d - R) / sigma;
                if (u < -2.2f || u > 2.2f) continue;
                float g = (float) (Math.exp(-u * u) * Math.sin(u * 2.4f)) ;
                float off = amp * (g + 0.35f * (float) Math.exp(-u * u * 0.3f) * 0.3f);
                mesh[k] += dx / d * off;
                mesh[k + 1] += dy / d * off;
            }
        }
        c.drawBitmapMesh(snap, meshW, meshH, mesh, 0, null, 0, null);
    }

    private float t;
    private ValueAnimator anim, glowAnim;
    private Runnable done;
    private boolean glowTop, holdGlow, glowStarted, released, finished;
    private float glowA;
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int glowForH = -1;

    private void run(Runnable onDone) {
        done = onDone;
        long dur = Motion.isPowerSaver() ? 520 : 1400;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(dur);
        anim.setInterpolator(new SpringInterpolator(0.74f, dur));
        anim.addUpdateListener(a -> {
            t = (float) a.getAnimatedValue();
            if (!glowStarted && a.getAnimatedFraction() > 0.4f) { glowStarted = true; glowTo(1f, 600); }
            invalidate();
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (!glowStarted) { glowStarted = true; glowTo(1f, 300); }
                if (!holdGlow) postDelayed(() -> fadeOut(1600), 3000);
                else if (released) fadeOut(700);
            }
        });
        anim.start();
    }

    private void glowTo(float to, long ms) {
        if (glowAnim != null) glowAnim.cancel();
        glowAnim = ValueAnimator.ofFloat(glowA, to);
        glowAnim.setDuration(ms);
        glowAnim.addUpdateListener(a -> { glowA = (float) a.getAnimatedValue(); invalidate(); });
        glowAnim.start();
    }

    private void fadeOut(long ms) {
        if (finished) return;
        finished = true;
        if (glowAnim != null) glowAnim.cancel();
        glowAnim = ValueAnimator.ofFloat(glowA, 0f);
        glowAnim.setDuration(ms);
        glowAnim.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        glowAnim.addUpdateListener(a -> { glowA = (float) a.getAnimatedValue(); invalidate(); });
        glowAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { if (done != null) done.run(); }
        });
        glowAnim.start();
    }

    /** Lets a held glow dissipate (hold menu closed). */
    void release() {
        released = true;
        if (anim != null && !anim.isRunning()) fadeOut(900);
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
        if (snap != null && anim != null && anim.isRunning()) drawRefraction(c);
        else if (snap != null) { snap = null; }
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
        // 2) transparent water wavefronts: tint, crest highlight, trough shadow, caustic fill
        for (int i = 0; i < RINGS; i++) {
            float lag = i * 0.12f;
            float p = (t - lag) / (1f - lag * 1.2f);
            if (p <= 0f) continue;
            p = Math.min(p, 1.04f);
            float r = maxR * p;
            float q = Math.min(1f, p);
            float w = Math.max(dp1 * 2f, thick * (1f - q) * (1f - i * 0.25f));
            float amp = 0.03f * (1f - q) + 0.004f;
            float ph = lin * 18f + i * 2.1f;
            float strength = (1f - i * 0.3f) * fade;
            wobble(r, amp, ph, 4 + i);
            if (i == 0) {
                fill.setStyle(Paint.Style.FILL);
                fill.setShader(new RadialGradient(cx, cy, Math.max(1f, r),
                        new int[]{0x00000000 | rgb, 0x00000000 | rgb, ((int) (0x26 * fade) << 24) | rgb},
                        new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
                c.drawPath(path, fill);
            }
            ring.setStrokeJoin(Paint.Join.ROUND);
            // wide soft body of the wave
            ring.setStrokeWidth(w * 1.6f);
            ring.setColor(((int) (0x1E * strength) << 24) | rgb);
            c.drawPath(path, ring);
            // trough: dark thin line just inside (gives depth)
            wobble(r - w * 0.7f, amp, ph, 4 + i);
            ring.setStrokeWidth(Math.max(dp1, w * 0.3f));
            ring.setColor(((int) (0x2E * strength) << 24));
            c.drawPath(path, ring);
            // crest: bright thin line on the leading edge
            wobble(r + w * 0.15f, amp, ph, 4 + i);
            ring.setStrokeWidth(Math.max(dp1, w * 0.16f));
            ring.setColor(((int) (0xB0 * strength) << 24) | 0xFFFFFF);
            c.drawPath(path, ring);
            // soft specular glint offset outward
            wobble(r + w * 0.5f, amp, ph, 4 + i);
            ring.setStrokeWidth(Math.max(dp1 * 0.8f, w * 0.08f));
            ring.setColor(((int) (0x60 * strength) << 24) | rgb);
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
        // 4) edge glow the wave leaves behind
        if (glowA > 0.003f) {
            int h = getHeight(), w = getWidth();
            float gh = h * 0.34f;
            if (glowForH != h) {
                glowForH = h;
                float y0 = glowTop ? 0f : h, y1 = glowTop ? gh : h - gh;
                edge.setShader(new LinearGradient(0, y0, 0, y1,
                        new int[]{(0x88 << 24) | rgb, (0x28 << 24) | rgb, rgb}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            }
            edge.setAlpha((int) (255 * Math.min(1f, glowA)));
            if (glowTop) c.drawRect(0, 0, w, gh, edge); else c.drawRect(0, h - gh, w, h, edge);
            // bright bead where the wave arrived
            float by = glowTop ? 0 : h;
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(new RadialGradient(w / 2f, by, w * 0.55f,
                    0xFFFFFFFF, 0x00000000 | rgb, Shader.TileMode.CLAMP));
            fill.setAlpha((int) (0x66 * Math.min(1f, glowA)));
            c.drawCircle(w / 2f, by, w * 0.55f, fill);
        }
    }

    /** Plays inside a view group (home). */
    static RippleWave play(final ViewGroup host, float x, float y, int color, boolean glowTop, boolean holdGlow) {
        if (host == null) return null;
        final RippleWave w = new RippleWave(host.getContext(), x, y, color);
        w.glowTop = glowTop; w.holdGlow = holdGlow;
        w.setClickable(false);
        final android.app.Activity act = host.getContext() instanceof android.app.Activity
                ? (android.app.Activity) host.getContext() : null;
        if (act != null && Build.VERSION.SDK_INT >= 26 && !Motion.isPowerSaver() && host.getWidth() > 0) {
            try {
                final Bitmap b = Bitmap.createBitmap(Math.max(1, host.getWidth() / 2), Math.max(1, host.getHeight() / 2),
                        Bitmap.Config.ARGB_8888);
                android.view.PixelCopy.request(act.getWindow(), b, res -> {
                    if (res == android.view.PixelCopy.SUCCESS) w.snap = b;
                    host.addView(w, new ViewGroup.LayoutParams(-1, -1));
                    w.run(() -> host.removeView(w));
                }, new android.os.Handler(android.os.Looper.getMainLooper()));
                return w;
            } catch (Exception ignored) { w.snap = null; }
        }
        host.addView(w, new ViewGroup.LayoutParams(-1, -1));
        w.run(() -> host.removeView(w));
        return w;
    }

    /** Plays in a non-touchable overlay window above everything (plug-in). */
    static void playOverlay(final Context ctx, float x, float y, int color) {
        if (ctx == null || !Settings.canDrawOverlays(ctx)) return;
        final WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        final RippleWave w = new RippleWave(ctx, x, y, color);
        w.glowTop = true;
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
