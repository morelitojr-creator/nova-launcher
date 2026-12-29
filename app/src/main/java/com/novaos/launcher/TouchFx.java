package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Touch feedback for icon controls: a ring ripples out from the touch point,
 * the control floats a little toward the finger, and toggles that turn on
 * pop a ring of particles. Solid colours only, nothing is blurred.
 */
final class TouchFx {
    private static final Map<View, Boolean> LAST_STATE = new WeakHashMap<>();

    private TouchFx() { }

    private static float dp(View v, float x) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, x,
                v.getResources().getDisplayMetrics());
    }

    /** Adds ripple + float-toward-finger. Never consumes the touch. */
    static void attach(final View view, final int ringColor) {
        if (view == null || Motion.potatoOn(view.getContext())) return;
        view.setOnTouchListener((v, e) -> {
            if (Motion.isPowerSaver() || !ValueAnimator.areAnimatorsEnabled()) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    unclip(v);
                    ripple(v, e.getX(), e.getY(), ringColor);
                    lean(v, e.getX(), e.getY());
                    break;
                case MotionEvent.ACTION_MOVE:
                    lean(v, e.getX(), e.getY());
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().cancel();
                    v.animate().translationX(0f).translationY(0f).setDuration(420L)
                            .setInterpolator(new SpringInterpolator(0.4f, 420L)).start();
                    break;
                default:
            }
            return false;
        });
    }

    /** Lets springs, ripples and bursts overshoot their cell instead of being cut at its edge. */
    static void unclip(View v) {
        android.view.ViewParent p = v.getParent();
        for (int i = 0; i < 6 && p instanceof android.view.ViewGroup; i++) {
            android.view.ViewGroup g = (android.view.ViewGroup) p;
            g.setClipChildren(false);
            g.setClipToPadding(false);
            p = g.getParent();
        }
    }

    private static void lean(View v, float x, float y) {
        float max = dp(v, 4);
        float tx = Math.max(-max, Math.min(max, (x - v.getWidth() / 2f) * 0.14f));
        float ty = Math.max(-max, Math.min(max, (y - v.getHeight() / 2f) * 0.14f));
        v.animate().cancel();
        v.animate().translationX(tx).translationY(ty).setDuration(120L).start();
    }

    private static void ripple(final View v, final float x, final float y, final int color) {
        final float maxR = Math.max(v.getWidth(), v.getHeight()) * 0.75f + dp(v, 6);
        final float startW = dp(v, 3);
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(color);
        final float[] p = {0f};
        final Drawable ring = new Drawable() {
            @Override public void draw(Canvas c) {
                float r = dp(v, 4) + (maxR - dp(v, 4)) * p[0];
                paint.setStrokeWidth(Math.max(0.5f, startW * (1f - p[0])));
                c.drawCircle(x, y, r, paint);
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(android.graphics.ColorFilter f) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
        ring.setBounds(-v.getWidth(), -v.getHeight(), v.getWidth() * 2, v.getHeight() * 2);
        v.getOverlay().add(ring);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(460L);
        a.setInterpolator(new DecelerateInterpolator(1.4f));
        a.addUpdateListener(an -> { p[0] = (Float) an.getAnimatedValue(); v.invalidate(); });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                v.getOverlay().remove(ring);
            }
        });
        a.start();
    }

    /** Short haptic tick; strong = a firmer landing/confirm tick. */
    static void tick(View v, boolean strong) {
        if (v == null) return;
        try {
            v.performHapticFeedback(strong ? android.view.HapticFeedbackConstants.CONTEXT_CLICK
                    : android.view.HapticFeedbackConstants.CLOCK_TICK,
                    android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
        } catch (RuntimeException ignored) { }
    }

    /** Call whenever a toggle is restyled; bursts when it turns on. */
    static void onActive(View v, boolean active, int color) {
        if (v == null) return;
        Boolean prev = LAST_STATE.put(v, active);
        if (prev != null && prev != active) tick(v, active);
        if (prev != null && !prev && active && v.getWidth() > 0
                && !Motion.isPowerSaver() && !Motion.potatoOn(v.getContext())
                && ValueAnimator.areAnimatorsEnabled()) {
            burst(v, color);
        }
    }

    static void burst(final View v, final int color) {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        final int n = 10;
        unclip(v);
        final float[] p = {0f};
        final float cx = v.getWidth() / 2f, cy = v.getHeight() / 2f;
        final float base = Math.min(v.getWidth(), v.getHeight()) / 2f;
        final Drawable dots = new Drawable() {
            @Override public void draw(Canvas c) {
                for (int i = 0; i < n; i++) {
                    double ang = (Math.PI * 2 * i / n) + 0.3;
                    float dist = base * 0.7f + dp(v, 20) * p[0] * (i % 2 == 0 ? 1f : 0.7f);
                    float r = dp(v, 3) * (1f - p[0]);
                    c.drawCircle(cx + (float) Math.cos(ang) * dist,
                            cy + (float) Math.sin(ang) * dist, r, paint);
                }
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(android.graphics.ColorFilter f) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
        dots.setBounds(-v.getWidth(), -v.getHeight(), v.getWidth() * 2, v.getHeight() * 2);
        v.getOverlay().add(dots);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(480L);
        a.setInterpolator(new DecelerateInterpolator(1.2f));
        a.addUpdateListener(an -> { p[0] = (Float) an.getAnimatedValue(); v.invalidate(); });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                v.getOverlay().remove(dots);
            }
        });
        a.start();
    }
}
