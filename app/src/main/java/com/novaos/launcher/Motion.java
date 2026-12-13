package com.novaos.launcher;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/** Small shared motion helpers. ViewPropertyAnimator follows Android's animator-duration scale. */
final class Motion {
    private static final DecelerateInterpolator EASE_OUT = new DecelerateInterpolator(1.6f);
    private static boolean powerSaver;

    private Motion() { }

    /** NOVA battery-saver profile: shorter transitions and no decorative sweeps. */
    static void setPowerSaver(boolean on) { powerSaver = on; }

    private static long duration(long ms) { return powerSaver ? Math.max(80L, ms / 2) : ms; }

    private static long delay(long ms) { return powerSaver ? Math.min(ms, 80L) : ms; }

    static void enter(View view, float offsetY, float startScale, long delayMs, long durationMs) {
        if (view == null) return;
        view.animate().cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            return;
        }
        view.setAlpha(0f);
        view.setTranslationY(offsetY);
        view.setScaleX(startScale);
        view.setScaleY(startScale);
        view.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(delay(delayMs)).setDuration(duration(durationMs))
                .setInterpolator(EASE_OUT).start();
        if (!powerSaver) FrostedGlass.sweep(view, delayMs);
    }

    static void exit(View view, float offsetY, float endScale, long durationMs, Runnable endAction) {
        if (view == null) { if (endAction != null) endAction.run(); return; }
        view.animate().cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.setAlpha(0f);
            view.setTranslationY(offsetY);
            view.setScaleX(endScale);
            view.setScaleY(endScale);
            if (endAction != null) endAction.run();
            return;
        }
        view.animate().alpha(0f).translationY(offsetY).scaleX(endScale).scaleY(endScale)
                .setDuration(duration(durationMs)).setInterpolator(EASE_OUT)
                .withEndAction(endAction).start();
    }

    /** Springy "pop up" entrance: small, transparent, then overshoots into place. */
    static void pop(View view, float startScale, long delayMs, long durationMs) {
        if (view == null) return;
        view.animate().cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.setAlpha(1f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            return;
        }
        view.setAlpha(0f);
        view.setScaleX(startScale);
        view.setScaleY(startScale);
        view.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setStartDelay(delay(delayMs))
                .setDuration(duration(durationMs))
                .setInterpolator(new OvershootInterpolator(1.4f))
                .start();
        if (!powerSaver) FrostedGlass.sweep(view, delayMs);
    }

    /** Soft scale feedback for ordinary clickable views. */
    static void applyPress(View view) {
        if (view == null || !ValueAnimator.areAnimatorsEnabled()) return;
        StateListAnimator states = new StateListAnimator();
        AnimatorSet pressed = new AnimatorSet();
        pressed.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 0.95f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.95f),
                ObjectAnimator.ofFloat(view, View.TRANSLATION_Z, 0f, 2f));
        pressed.setDuration(90L);
        AnimatorSet released = new AnimatorSet();
        released.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f),
                ObjectAnimator.ofFloat(view, View.TRANSLATION_Z, 2f, 0f));
        released.setDuration(300L);
        released.setInterpolator(new OvershootInterpolator(2.6f));
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{}, released);
        view.setStateListAnimator(states);
    }

    /** The same press feedback without overshoot, for window chrome and tool controls. */
    static void applyPressSoft(View view) {
        if (view == null || !ValueAnimator.areAnimatorsEnabled()) return;
        StateListAnimator states = new StateListAnimator();
        AnimatorSet pressed = new AnimatorSet();
        pressed.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 0.96f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.96f));
        pressed.setDuration(90L);
        pressed.setInterpolator(EASE_OUT);
        AnimatorSet released = new AnimatorSet();
        released.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f));
        released.setDuration(180L);
        released.setInterpolator(EASE_OUT);
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{}, released);
        view.setStateListAnimator(states);
    }

    /** Fade and slide a row into place without touching the window bounds. */
    static void revealRow(View view, long delayMs) {
        enter(view, 10f, 0.985f, delayMs, 210L);
    }

    /** Press feedback for controls that consume their own touch events. */
    static void pressDown(View view) {
        if (view == null || !ValueAnimator.areAnimatorsEnabled()) return;
        view.animate().cancel();
        view.animate().scaleX(0.9f).scaleY(0.9f).alpha(0.7f)
                .setDuration(90L).setInterpolator(EASE_OUT).start();
    }

    static void pressUp(View view) {
        if (view == null || !ValueAnimator.areAnimatorsEnabled()) return;
        view.animate().cancel();
        view.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(300L).setInterpolator(new OvershootInterpolator(3f)).start();
    }
}
