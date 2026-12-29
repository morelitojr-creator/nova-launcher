package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** Slow, low-contrast animated glow layer behind the NOVA home screen. */
final class GlowWallpaperView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ValueAnimator animator;
    private Shader blueGlow;
    private Shader violetGlow;
    private float glowRadius;
    private float phase = 0.5f;
    private boolean active;

    GlowWallpaperView(Context context) {
        super(context);
        setWillNotDraw(false);
    }

    GlowWallpaperView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
    }

    void setActive(boolean enabled) {
        enabled = enabled && !Motion.potatoOn(getContext());
        active = enabled;
        if (enabled) startGlow();
        else stopGlow();
    }

    private void startGlow() {
        if (!active || Motion.potatoOn(getContext()) || !isAttachedToWindow()
                || (animator != null && animator.isStarted())) return;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(11000L);
        animator.setRepeatMode(ValueAnimator.REVERSE);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(value -> {
            float next = (float) value.getAnimatedValue();
            // This glow drifts over 11 seconds; skipping sub-pixel steps halves the
            // full-screen redraws with no visible difference.
            if (Math.abs(next - phase) < 0.0035f) return;
            phase = next;
            invalidate();
        });
        animator.start();
    }

    private void stopGlow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startGlow();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopGlow();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        glowRadius = Math.max(width, height) * 0.58f;
        blueGlow = new RadialGradient(0f, 0f, glowRadius,
                new int[]{0x24FFB224, 0x0AFFB224, 0x000C0D10}, null, Shader.TileMode.CLAMP);
        violetGlow = new RadialGradient(0f, 0f, glowRadius,
                new int[]{0x1AC9B79C, 0x08C9B79C, 0x000C0D10}, null, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        canvas.drawColor(0xFF0C0D10);
        if (Motion.potatoOn(getContext())) return;
        drawGlow(canvas, width * (0.18f + 0.10f * phase), height * 0.24f, blueGlow);
        drawGlow(canvas, width * (0.82f - 0.08f * phase), height * 0.62f, violetGlow);
        drawGlow(canvas, width * (0.45f + 0.10f * (1f - phase)), height * 1.02f, blueGlow);
    }

    /** Small still frame of the same glow, used as the frosted-glass backdrop. */
    static android.graphics.Bitmap snapshot(int width, int height) {
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(0xFF0C0D10);
        float radius = Math.max(width, height) * 0.58f;
        Shader blue = new RadialGradient(0f, 0f, radius,
                new int[]{0x24FFB224, 0x0AFFB224, 0x000C0D10}, null, Shader.TileMode.CLAMP);
        Shader violet = new RadialGradient(0f, 0f, radius,
                new int[]{0x1AC9B79C, 0x08C9B79C, 0x000C0D10}, null, Shader.TileMode.CLAMP);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float[][] spots = {{0.23f, 0.24f}, {0.78f, 0.62f}, {0.50f, 1.02f}};
        Shader[] shaders = {blue, violet, blue};
        for (int i = 0; i < 3; i++) {
            int save = canvas.save();
            canvas.translate(width * spots[i][0], height * spots[i][1]);
            p.setShader(shaders[i]);
            canvas.drawCircle(0f, 0f, radius, p);
            canvas.restoreToCount(save);
        }
        return bitmap;
    }

    private void drawGlow(Canvas canvas, float x, float y, Shader shader) {
        if (shader == null || glowRadius <= 0f) return;
        int save = canvas.save();
        canvas.translate(x, y);
        paint.setShader(shader);
        canvas.drawCircle(0f, 0f, glowRadius, paint);
        paint.setShader(null);
        canvas.restoreToCount(save);
    }
}
