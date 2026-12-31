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

    private int[] meshCol;

    private void buildMesh(int w, int h) {
        float cell = NovaTheme.dp(getContext(), 9);
        meshW = Math.max(8, Math.round(w / cell)); meshH = Math.max(8, Math.round(h / cell));
        int n = (meshW + 1) * (meshH + 1) * 2;
        mesh = new float[n]; meshOrig = new float[n]; meshCol = new int[(meshW + 1) * (meshH + 1)];
        int k = 0;
        for (int j = 0; j <= meshH; j++) for (int i = 0; i <= meshW; i++) {
            meshOrig[k++] = w * i / (float) meshW;
            meshOrig[k++] = h * j / (float) meshH;
        }
        meshForW = w; meshForH = h;
    }

    private static float packet(float u) {
        float env = u < 0 ? (float) Math.exp(0.42f * u) : (float) Math.exp(-u * u * 3f);
        return env * (float) Math.sin(2.9f * u);
    }

    /** Draws the captured screen with a water wave bending and shading it. */
    private void drawRefraction(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        if (meshForW != w || meshForH != h) buildMesh(w, h);
        System.arraycopy(meshOrig, 0, mesh, 0, mesh.length);
        java.util.Arrays.fill(meshCol, 0xFFFFFFFF);
        float dp = NovaTheme.dp(getContext(), 1);
        for (int r = 0; r < 2; r++) {
            float lag = r * 0.1f;
            float p = (t - lag) / (1f - lag * 1.2f);
            if (p <= 0f) continue;
            float q = Math.min(1f, p);
            float R = maxR * Math.min(p, 1.04f);
            float sigma = dp * (30f - 8f * q);
            float amp = dp * 36f * (float) Math.pow(1f - q, 0.7) * (1f - r * 0.4f);
            if (amp < 0.3f) continue;
            for (int k = 0; k < mesh.length; k += 2) {
                int vi = k / 2, i = vi % (meshW + 1), j = vi / (meshW + 1);
                if (i == 0 || j == 0 || i == meshW || j == meshH) continue;
                float dx = mesh[k] - cx, dy = mesh[k + 1] - cy;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d < 1f) continue;
                float u = (d - R) / sigma;
                if (u < -5.5f || u > 1.4f) continue;
                float g = packet(u);
                float slope = (packet(u + 0.06f) - g) / 0.06f;
                float off = amp * g;
                mesh[k] += dx / d * off;
                mesh[k + 1] += dy / d * off;
                float dark = Math.max(0f, -slope) * 0.16f * (1f - q);
                if (dark > 0.005f) {
                    int cur = meshCol[vi] & 0xFF;
                    int v = Math.max(120, Math.min(cur, (int) (255 * (1f - Math.min(0.45f, dark)))));
                    meshCol[vi] = 0xFF000000 | (v << 16) | (v << 8) | v;
                }
            }
        }
        c.drawBitmapMesh(snap, meshW, meshH, mesh, 0, meshCol, 0, null);
    }

    private float t;
    private ValueAnimator anim, glowAnim;
    private Runnable done;
    private boolean noEdgeGlow, glowTop, holdGlow, glowStarted, released, finished;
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
                else if (released) fadeOut(350);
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
        if (anim != null && !anim.isRunning()) fadeOut(350);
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
        else if (snap != null) snap = null;
        // edge glow the wave leaves behind
        if (!noEdgeGlow && glowA > 0.003f) {
            int h = getHeight(), w = getWidth();
            float gh = h * 0.34f;
            if (glowForH != h) {
                glowForH = h;
                float y0 = glowTop ? 0f : h, y1 = glowTop ? gh : h - gh;
                edge.setShader(new LinearGradient(0, y0, 0, y1,
                        new int[]{(0x99 << 24) | rgb, (0x2C << 24) | rgb, rgb}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            }
            edge.setAlpha((int) (255 * Math.min(1f, glowA)));
            if (glowTop) c.drawRect(0, -getTop(), w, gh, edge); else c.drawRect(0, h - gh, w, h + 400, edge);
        }
        // Liquid shockwave rings from the touch point, drawn over the
        // live app (no snapshot warp): staggered expanding wobble rings
        // with thinning stroke and fading alpha.
        if (anim != null) {
            for (int i = 0; i < RINGS; i++) {
                float local = t * 1.3f - i * 0.16f;
                if (local <= 0f || local >= 1f) continue;
                float ease = 1f - (float) Math.pow(1f - local, 3);
                float r = 6f + ease * maxR * 0.9f;
                float fade = 1f - local;
                ring.setStrokeWidth(Math.max(1.5f, thick * fade * 0.5f));
                ring.setColor((color & 0x00FFFFFF) | ((int) (fade * fade * 210) << 24));
                wobble(r, 0.05f, t * 6f + i * 1.7f, 5 + i * 2);
                c.drawPath(path, ring);
            }
        }
    }

    /** Plays inside a view group (home). */
    static RippleWave play(final ViewGroup host, float x, float y, int color, boolean glowTop, boolean holdGlow) {
        if (host == null || Motion.potatoOn(host.getContext())) return null;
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
    static void playOverlay(final Context ctx, float x, float y, int color) { playOverlay(ctx, x, y, color, null); }

    static void playOverlay(final Context ctx, final float x, final float y, final int color, final Runnable onStart) {
        if (ctx == null || !Settings.canDrawOverlays(ctx)) return;
        if (Motion.potatoOn(ctx)) { if (onStart != null) onStart.run(); return; }
        if (!Motion.isPowerSaver() && NavService.captureScreen(ctx, bmp -> {
            if (bmp != null) playOverlaySnap(ctx, x, y, color, bmp, false, onStart);
            else playOverlayShell(ctx, x, y, color, onStart);
        })) return;
        playOverlayShell(ctx, x, y, color, onStart);
    }

    /** Adds the wave window right away with an already captured screen. Hold waves keep a bottom glow until release(). */
    static RippleWave playOverlaySnap(final Context ctx, float x, float y, int color, Bitmap snap, boolean hold, Runnable onStart) {
        if (ctx == null || !Settings.canDrawOverlays(ctx)) return null;
        if (Motion.potatoOn(ctx)) { if (onStart != null) onStart.run(); return null; }
        final WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        final RippleWave w = new RippleWave(ctx, x, y, color);
        w.snap = snap;
        if (hold) { w.glowTop = false; w.holdGlow = true; } else { w.noEdgeGlow = true; }
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        try {
            wm.addView(w, lp);
            if (onStart != null) onStart.run();
            w.run(() -> { try { wm.removeView(w); } catch (Exception ignored) { } });
            return w;
        } catch (Exception e) {
            return null;
        }
    }

    private static void playOverlayShell(final Context ctx, float x, float y, int color, final Runnable onStart) {
        if (ctx == null || !Settings.canDrawOverlays(ctx)) return;
        final WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        final RippleWave w = new RippleWave(ctx, x, y, color);
        w.glowTop = false; w.holdGlow = false; w.noEdgeGlow = true;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        final java.util.concurrent.atomic.AtomicBoolean started = new java.util.concurrent.atomic.AtomicBoolean();
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable start = () -> {
            if (!started.compareAndSet(false, true)) return;
            try {
                wm.addView(w, lp);
                if (onStart != null) onStart.run();
                w.run(() -> { try { wm.removeView(w); } catch (Exception ignored) { } });
            } catch (Exception ignored) { }
        };
        if (Motion.isPowerSaver() || !NovaShizuku.canUse() || NavService.foregroundIsVideo()) { start.run(); return; }
        // Over other apps: grab the real screen through the shell so the wave can bend it.
        final java.io.File f = new java.io.File(ctx.getExternalFilesDir(null), "rs.png");
        main.postDelayed(start, 1200);
        NovaShizuku.exec(ctx, "screencap -p " + f.getAbsolutePath(), (ok, out) -> {
            if (ok && f.exists()) {
                new Thread(() -> {
                    Bitmap b = null;
                    try {
                        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                        o.inSampleSize = 2;
                        b = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                    } catch (Throwable ignored) { }
                    try { f.delete(); } catch (Throwable ignored) { }
                    final Bitmap fb = b;
                    main.post(() -> { if (!started.get()) { w.snap = fb; start.run(); } });
                }).start();
            } else {
                main.post(start);
            }
        });
    }
}
