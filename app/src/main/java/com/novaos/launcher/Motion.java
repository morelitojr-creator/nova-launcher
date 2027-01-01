package com.novaos.launcher;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.view.animation.OvershootInterpolator;

/** Small shared motion helpers. ViewPropertyAnimator follows Android's animator-duration scale. */
final class Motion {
    /** M3 emphasized-decelerate: fast start, long soft settle. The one easing for enters and presses. */
    static final PathInterpolator EASE_OUT = new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);
    /** M3 emphasized-accelerate, for exits. */
    static final PathInterpolator EASE_IN = new PathInterpolator(0.3f, 0f, 0.8f, 0.15f);
    private static final OvershootInterpolator PRESS_OVERSHOOT = new OvershootInterpolator(0.8f);
    private static boolean powerSaver;
    private static boolean reduced;
    private static boolean potato;
    static boolean isPowerSaver() { return powerSaver || reduced || potato; }
    static boolean potato() { return potato; }
    /** Direct pref read for call sites that cannot trust the synced static. */
    static boolean potatoOn(android.content.Context c) {
        try {
            return c != null && c.getSharedPreferences("nova_launcher", android.content.Context.MODE_PRIVATE)
                    .getBoolean("potato_mode", false);
        } catch (RuntimeException e) { return false; }
    }
    static void setReduced(boolean on) { reduced = on; }

    /** Re-reads battery saver, potato mode and the reduce-motion switch for this process. */
    static void sync(android.content.Context c) {
        powerSaver = QuickControls.batterySaver(c);
        potato = c.getSharedPreferences("nova_launcher", android.content.Context.MODE_PRIVATE)
                .getBoolean("potato_mode", false);
        reduced = c.getSharedPreferences(IslandOverlayService.PREFS, android.content.Context.MODE_PRIVATE)
                .getBoolean("reduce_motion", false);
    }

    private Motion() { }

    /** NOVA battery-saver profile: shorter transitions. (The glass sweep was retired: one signature moment, not sheen on everything.) */
    static void setPowerSaver(boolean on) { powerSaver = on; }

    private static long duration(long ms) {
        if (potato) return 1L;
        return (powerSaver || reduced) ? Math.max(80L, ms / 2) : ms;
    }

    private static long delay(long ms) {
        if (potato) return 0L;
        return (powerSaver || reduced) ? Math.min(ms, 80L) : ms;
    }

    /** Duration for progress-driven launcher transitions that share the NOVA power-saver profile. */
    static long scaledDuration(long ms) { return duration(ms); }

    /** Momentum settle: time to cover dist01 (0..1 of travel) continuing
     *  at fling speed velPerSec (fractions/sec), clamped to the usual
     *  settle range and through the same potato/power scaling. */
    static long settleMs(float dist01, float velPerSec) {
        float speed = Math.max(1.35f, Math.abs(velPerSec));
        long ms = Math.max(120L, Math.min(560L,
                (long) (Math.max(0.01f, dist01) / speed * 1000f)));
        return duration(ms);
    }

    static void enter(View view, float offsetY, float startScale, long delayMs, long durationMs) {
        if (view == null) return;
        view.animate().cancel();
        if (potato || !ValueAnimator.areAnimatorsEnabled()) {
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
                .setInterpolator(EASE_OUT).withLayer().start();
    }

    static void exit(View view, float offsetY, float endScale, long durationMs, Runnable endAction) {
        if (view == null) { if (endAction != null) endAction.run(); return; }
        view.animate().cancel();
        if (potato || !ValueAnimator.areAnimatorsEnabled()) {
            view.setAlpha(0f);
            view.setTranslationY(offsetY);
            view.setScaleX(endScale);
            view.setScaleY(endScale);
            if (endAction != null) endAction.run();
            return;
        }
        view.animate().alpha(0f).translationY(offsetY).scaleX(endScale).scaleY(endScale)
                .setDuration(duration(durationMs)).setInterpolator(EASE_IN)
                .withLayer().withEndAction(endAction).start();
    }

    /** Springy "pop up" entrance: small, transparent, then overshoots into place. */
    static void pop(View view, float startScale, long delayMs, long durationMs) {
        if (view == null) return;
        view.animate().cancel();
        if (potato || !ValueAnimator.areAnimatorsEnabled()) {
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
                .setInterpolator(EASE_OUT)
                .withLayer()
                .start();
    }

    /** Soft scale feedback for ordinary clickable views. */
    static void applyPress(View view) {
        if (view == null) return;
        if (potato) { view.setStateListAnimator(null); return; }
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        final boolean icon = view instanceof android.widget.ImageView;
        StateListAnimator states = new StateListAnimator();
        // Pressed: squash (wider, shorter) with a small tilt on icons.
        AnimatorSet pressed = new AnimatorSet();
        pressed.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 0.92f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.88f),
                ObjectAnimator.ofFloat(view, View.ROTATION, icon ? -7f : 0f),
                ObjectAnimator.ofFloat(view, View.TRANSLATION_Z, 0f, 2f));
        pressed.setDuration(duration(110L));
        pressed.setInterpolator(EASE_OUT);
        // Hover / focus: the icon swells and leans in.
        AnimatorSet hovered = new AnimatorSet();
        hovered.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1.1f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1.1f),
                ObjectAnimator.ofFloat(view, View.ROTATION, icon ? 5f : 0f));
        hovered.setDuration(duration(240L));
        hovered.setInterpolator(new SpringInterpolator(0.55f, duration(240L)));
        // Released: springs back past rest and wobbles into place.
        AnimatorSet released = new AnimatorSet();
        released.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f),
                ObjectAnimator.ofFloat(view, View.ROTATION, 0f),
                ObjectAnimator.ofFloat(view, View.TRANSLATION_Z, 2f, 0f));
        released.setDuration(duration(520L));
        released.setInterpolator(new SpringInterpolator(0.32f, duration(520L)));
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{android.R.attr.state_hovered}, hovered);
        states.addState(new int[]{android.R.attr.state_focused}, hovered);
        states.addState(new int[]{}, released);
        view.setStateListAnimator(states);
    }

    /** The same press feedback without overshoot, for window chrome and tool controls. */
    static void applyPressSoft(View view) {
        if (view == null) return;
        if (potato) { view.setStateListAnimator(null); return; }
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        StateListAnimator states = new StateListAnimator();
        AnimatorSet pressed = new AnimatorSet();
        pressed.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 0.96f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.96f));
        pressed.setDuration(duration(90L));
        pressed.setInterpolator(EASE_OUT);
        AnimatorSet released = new AnimatorSet();
        released.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f));
        released.setDuration(duration(180L));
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
        if (view == null) return;
        if (potato) { view.setScaleX(1f); view.setScaleY(1f); view.setAlpha(1f); return; }
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.animate().cancel();
        view.animate().scaleX(0.94f).scaleY(0.94f).alpha(0.85f)
                .setDuration(duration(90L)).setInterpolator(EASE_OUT).start();
    }

    static void pressUp(View view) {
        if (view == null) return;
        if (potato) { view.setScaleX(1f); view.setScaleY(1f); view.setAlpha(1f); return; }
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.animate().cancel();
        view.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(duration(300L)).setInterpolator(PRESS_OVERSHOOT).start();
    }
}
