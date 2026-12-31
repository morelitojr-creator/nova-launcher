package com.novaos.launcher;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Branded loading screen for NOVA entry surfaces (Lite setup, launcher
 * home). Shown over the first frame, dismissed when the first content is
 * built (finish()) or after a short timeout, whichever comes first; tap
 * skips. Potato mode makes it instant. Purely a loading veil — it never
 * blocks input beyond its own short lifetime.
 */
final class BootSplash {
    private static final String TAG = "nova_boot_splash";
    private static final long MIN_MS = 450L;
    private static final long TIMEOUT_MS = 1800L;
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static Activity shownActivity;
    private static long shownAtMs;

    private BootSplash() { }

    static void show(Activity a) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        try {
            ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
            if (decor.findViewWithTag(TAG) != null) return;
            FrameLayout root = new FrameLayout(a);
            root.setTag(TAG);
            root.setBackgroundColor(NovaTheme.BG);
            root.setClickable(true);
            root.setFocusable(true);

            LinearLayout col = new LinearLayout(a);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout.LayoutParams colLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            colLp.gravity = Gravity.CENTER;
            TextView word = new TextView(a);
            word.setText("NOVA");
            word.setTextSize(36f);
            word.setTypeface(NovaType.strong());
            word.setTextColor(NovaTheme.TEXT);
            word.setLetterSpacing(0.34f);
            col.addView(word);

            FrameLayout track = new FrameLayout(a);
            GradientDrawable trackBg = new GradientDrawable();
            trackBg.setColor(0xFF23262C);
            trackBg.setCornerRadius(dp(a, 2));
            track.setBackground(trackBg);
            View fill = new View(a);
            GradientDrawable fillBg = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xFFFFB224, 0xFF6FE38B});
            fillBg.setCornerRadius(dp(a, 2));
            fill.setBackground(fillBg);
            fill.setPivotX(0f);
            fill.setScaleX(0f);
            track.addView(fill, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(dp(a, 160), dp(a, 3));
            trackLp.topMargin = dp(a, 18);
            col.addView(track, trackLp);
            root.addView(col, colLp);
            root.setTag(TAG);
            decor.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            shownActivity = a;
            shownAtMs = System.currentTimeMillis();

            Motion.pop(word, 0.92f, 0L, 320L);
            ValueAnimator progress = ValueAnimator.ofFloat(0f, 1f);
            progress.setDuration(Motion.scaledDuration(850L));
            progress.addUpdateListener(v -> {
                float f = (Float) v.getAnimatedValue();
                fill.setScaleX(f);
            });
            progress.start();
            if (!Motion.potato()) {
                ObjectAnimator ls = ObjectAnimator.ofFloat(word, "letterSpacing", 0.52f, 0.34f);
                ls.setDuration(Motion.scaledDuration(700L));
                ls.start();
            }
            root.setOnClickListener(v -> finish(a));
            HANDLER.postDelayed(() -> finish(a), TIMEOUT_MS);
        } catch (RuntimeException ignored) { }
    }

    static void finish(Activity a) {
        if (a == null) return;
        HANDLER.post(() -> {
            try {
                ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
                View root = decor.findViewWithTag(TAG);
                if (root == null || root.getParent() == null) return;
                if (shownActivity != a) return;
                shownActivity = null;
                long elapsed = System.currentTimeMillis() - shownAtMs;
                long wait = Motion.potato() ? 0L : Math.max(0L, MIN_MS - elapsed);
                Runnable dismiss = () -> {
                    try {
                        if (root.getParent() == null) return;
                        if (Motion.potato()) {
                            decor.removeView(root);
                        } else {
                            root.animate().alpha(0f)
                                    .setDuration(Motion.scaledDuration(180L))
                                    .withEndAction(() -> {
                                        try { decor.removeView(root); } catch (RuntimeException ignored) { }
                                    }).start();
                        }
                    } catch (RuntimeException ignored) { }
                };
                if (wait > 0) HANDLER.postDelayed(dismiss, wait);
                else dismiss.run();
            } catch (RuntimeException ignored) { }
        });
    }

    private static int dp(Activity a, float v) {
        return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f);
    }
}
