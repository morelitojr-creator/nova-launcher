package com.novaos.launcher;

import android.animation.TimeInterpolator;

/**
 * Damped-spring response curve for a normal ValueAnimator (no AndroidX needed).
 * damping &lt; 1 overshoots slightly and settles; 1 = no overshoot. The spring is tuned so it
 * has settled (within ~1%) by the end of the animator's duration.
 */
public final class SpringInterpolator implements TimeInterpolator {
    private final float zeta;
    private final float omega;

    public SpringInterpolator(float dampingRatio, long durationMs) {
        zeta = Math.max(0.3f, Math.min(1f, dampingRatio));
        omega = 4.6f / (zeta * (durationMs / 1000f));
    }

    @Override
    public float getInterpolation(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        float time = t * 4.6f / (zeta * omega);
        double decay = Math.exp(-zeta * omega * time);
        if (zeta >= 0.999f) {
            return (float) (1.0 - decay * (1.0 + omega * time));
        }
        double wd = omega * Math.sqrt(1.0 - zeta * zeta);
        double k = zeta * omega / wd;
        return (float) (1.0 - decay * (Math.cos(wd * time) + k * Math.sin(wd * time)));
    }
}
