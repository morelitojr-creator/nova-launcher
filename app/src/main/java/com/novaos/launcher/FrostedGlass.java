package com.novaos.launcher;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Real frosted glass without RenderEffect (Android 11 has none). A pane draws a small, blurred
 * copy of what is genuinely behind it inside NOVA, clipped to its rounded shape, then a tint and
 * a soft top light. There is no outline. Two backdrops exist:
 *  - wallpaper: a blurred snapshot of the NOVA wallpaper, for panes that are always on screen;
 *  - content: a blurred snapshot of the NOVA screen taken just before a sheet or window opens.
 * Other apps behind NOVA's overlay services cannot be captured, so those panes stay tint only.
 */
final class FrostedGlass {
    private static final int SCALE = 8;

    private static Bitmap content;
    private static int contentX, contentY, contentW, contentH;
    private static long lastCaptureMs;
    private static Bitmap wallpaper;
    private static int wallpaperW, wallpaperH;

    private FrostedGlass() { }

    /** Drops captured backdrops under memory pressure (system trim). */
    static void trim() {
        if (content != null) {
            content.recycle();
            content = null;
        }
        if (wallpaper != null) {
            wallpaper.recycle();
            wallpaper = null;
            wallpaperW = wallpaperH = 0;
        }
    }

    /** Snapshot the visible NOVA screen (call while the pane that will use it is hidden). */
    static void capture(View root) {
        if (root == null || root.getWidth() <= 0 || root.getHeight() <= 0) return;
        if (Motion.potatoOn(root.getContext())) return;
        // Pane-open bursts recapture the same backdrop repeatedly: reuse a
        // fresh snapshot at the same size/position (it is blurred anyway).
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        long now = System.currentTimeMillis();
        if (content != null && contentW == root.getWidth() && contentH == root.getHeight()
                && contentX == loc[0] && contentY == loc[1] && now - lastCaptureMs < 1500L) {
            return;
        }
        try {
            int w = Math.max(2, root.getWidth() / SCALE);
            int h = Math.max(2, root.getHeight() / SCALE);
            Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(0xFF0C0D10);
            canvas.scale((float) w / root.getWidth(), (float) h / root.getHeight());
            root.draw(canvas);
            blur(bitmap, 3);
            content = bitmap;
            contentX = loc[0];
            contentY = loc[1];
            contentW = root.getWidth();
            contentH = root.getHeight();
            lastCaptureMs = now;
        } catch (RuntimeException | OutOfMemoryError ignored) {
            // keep the previous snapshot; panes fall back to the wallpaper
        }
    }

    private static Bitmap wallpaper(int width, int height) {
        if (wallpaper == null || wallpaperW != width || wallpaperH != height) {
            try {
                Bitmap b = GlowWallpaperView.snapshot(Math.max(2, width / SCALE), Math.max(2, height / SCALE));
                blur(b, 3);
                wallpaper = b;
                wallpaperW = width;
                wallpaperH = height;
            } catch (RuntimeException | OutOfMemoryError e) {
                return null;
            }
        }
        return wallpaper;
    }

    /** Two passes of a box blur on a tiny bitmap approximate a Gaussian. */
    private static void blur(Bitmap bitmap, int radius) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        int[] a = new int[w * h];
        int[] b = new int[w * h];
        bitmap.getPixels(a, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 2; pass++) {
            box(a, b, w, h, radius, true);
            box(b, a, w, h, radius, false);
        }
        bitmap.setPixels(a, 0, w, 0, 0, w, h);
    }

    private static void box(int[] src, int[] dst, int w, int h, int r, boolean horizontal) {
        int div = 2 * r + 1;
        int outer = horizontal ? h : w;
        int inner = horizontal ? w : h;
        for (int o = 0; o < outer; o++) {
            for (int i = 0; i < inner; i++) {
                int red = 0, green = 0, blue = 0;
                for (int k = -r; k <= r; k++) {
                    int j = Math.min(inner - 1, Math.max(0, i + k));
                    int c = horizontal ? src[o * w + j] : src[j * w + o];
                    red += (c >> 16) & 255;
                    green += (c >> 8) & 255;
                    blue += c & 255;
                }
                int out = 0xFF000000 | ((red / div) << 16) | ((green / div) << 8) | (blue / div);
                if (horizontal) dst[o * w + i] = out; else dst[i * w + o] = out;
            }
        }
    }

    /** One light sweep across a pane (used when sheets and windows open). */
    static void sweep(View view, long delayMs) {
        if (view == null || !ValueAnimator.areAnimatorsEnabled()) return;
        if (Motion.potatoOn(view.getContext())) return;
        Drawable d = view.getBackground();
        if (!(d instanceof Pane)) return;
        final Pane pane = (Pane) d;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setStartDelay(delayMs + 120L);
        a.setDuration(760L);
        a.setInterpolator(new DecelerateInterpolator(1.3f));
        a.addUpdateListener(v -> pane.setSheen((Float) v.getAnimatedValue()));
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { pane.setSheen(-1f); }
            @Override public void onAnimationCancel(Animator animation) { pane.setSheen(-1f); }
        });
        a.start();
    }

    static final class Pane extends Drawable {
        private final float radius;
        private final int top, mid, bottom;
        private final boolean useBackdrop;
        private final boolean live;
        private final int displayW, displayH;
        private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF rect = new RectF();
        private final Rect dst = new Rect();
        private final int[] loc = new int[2];
        private float sheen = -1f;
        private float bandWidth;

        Pane(Context context, float radiusDp, int top, int mid, int bottom, boolean live, boolean useBackdrop) {
            this.radius = NovaTheme.dp(context, radiusDp);
            this.top = top;
            this.mid = mid;
            this.bottom = bottom;
            this.live = live;
            this.useBackdrop = useBackdrop;
            this.displayW = context.getResources().getDisplayMetrics().widthPixels;
            this.displayH = context.getResources().getDisplayMetrics().heightPixels;
        }

        void setSheen(float value) {
            sheen = value;
            invalidateSelf();
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            float h = Math.max(1, bounds.height());
            tintPaint.setShader(new LinearGradient(0, 0, 0, h, new int[]{top, mid, bottom},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            // Soft light from above that fades out: a gradient fill, not an edge line.
            lightPaint.setShader(new LinearGradient(0, 0, 0, h * 0.55f,
                    0x2EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            bandWidth = Math.max(1f, bounds.width() * 0.45f);
            sheenPaint.setShader(new LinearGradient(0, 0, bandWidth, 0,
                    new int[]{0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF}, new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            rect.set(b);
            clip.reset();
            clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
            int save = canvas.save();
            canvas.clipPath(clip);

            Callback cb = getCallback();
            if (useBackdrop && cb instanceof View) {
                View host = (View) cb;
                host.getLocationOnScreen(loc);
                Bitmap source = null;
                int originX = 0, originY = 0, w = 0, h = 0;
                if (live && content != null) {
                    source = content;
                    originX = contentX - loc[0];
                    originY = contentY - loc[1];
                    w = contentW;
                    h = contentH;
                } else {
                    source = wallpaper(displayW, displayH);
                    originX = -loc[0];
                    originY = -loc[1];
                    w = displayW;
                    h = displayH;
                }
                if (source != null) {
                    canvas.save();
                    canvas.translate(originX, originY);
                    dst.set(0, 0, w, h);
                    canvas.drawBitmap(source, null, dst, bitmapPaint);
                    canvas.restore();
                }
            }

            canvas.drawRect(rect, tintPaint);
            canvas.drawRect(rect, lightPaint);

            if (sheen >= 0f && sheen <= 1f) {
                float x = -bandWidth + (b.width() + bandWidth * 2f) * sheen;
                sheenPaint.setAlpha((int) (255f * Math.sin(Math.PI * sheen)));
                canvas.save();
                canvas.translate(x, 0f);
                canvas.skew(-0.28f, 0f);
                canvas.drawRect(0f, 0f, bandWidth, b.height(), sheenPaint);
                canvas.restore();
            }
            canvas.restoreToCount(save);
        }

        @Override
        public void getOutline(Outline outline) {
            outline.setRoundRect(getBounds(), radius);
            outline.setAlpha(0.7f);
        }

        @Override public void setAlpha(int alpha) { tintPaint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter colorFilter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
