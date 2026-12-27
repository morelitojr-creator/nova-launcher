package com.novaos.launcher;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws reminders flying across the screen. The window is a full-width, touch-through lane
 * (it never changes size); each reminder is a glass chip that travels inside it, one lane
 * each, quick in, slow through the middle, quick out.
 */
final class ReminderFly {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static View window;
    private static WindowManager windowManager;
    private static final List<ValueAnimator> running = new ArrayList<>();

    private ReminderFly() { }

    static boolean isShowing() { return window != null; }

    static void show(Context c, List<String> texts) {
        final Context app = c.getApplicationContext();
        final List<String> copy = new ArrayList<>(texts);
        MAIN.post(() -> showNow(app, copy));
    }

    private static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    private static void dismiss() {
        for (ValueAnimator a : new ArrayList<>(running)) a.cancel();
        running.clear();
        if (window != null && windowManager != null) {
            try { windowManager.removeViewImmediate(window); } catch (RuntimeException ignored) { }
        }
        window = null;
        windowManager = null;
    }

    private static void showNow(Context app, List<String> texts) {
        if (texts.isEmpty()) return;
        dismiss();
        NavService nav = NavService.live;
        Context host;
        int type;
        if (nav != null) {
            host = nav;
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        } else if (Settings.canDrawOverlays(app)) {
            host = app;
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        } else {
            return;
        }
        final WindowManager wm = (WindowManager) host.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;
        DisplayMetrics dm = host.getResources().getDisplayMetrics();
        final int screenW = dm.widthPixels;
        final int laneH = dp(host, 56);
        int maxLanes = Math.max(1, Math.min(4, (int) (dm.heightPixels * 0.55f) / laneH));
        final int lanes = Math.min(texts.size(), maxLanes);

        final FrameLayout lane = new FrameLayout(host);
        lane.setClipChildren(false);
        final List<View> chips = new ArrayList<>();
        for (int i = 0; i < lanes; i++) {
            String label = texts.get(i);
            if (i == lanes - 1 && texts.size() > lanes) {
                label = texts.get(i) + "  +" + (texts.size() - lanes) + " more";
            }
            View chip = chip(host, label);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.topMargin = i * laneH + dp(host, 4);
            chip.setVisibility(View.INVISIBLE);
            lane.addView(chip, lp);
            chips.add(chip);
        }

        WindowManager.LayoutParams wp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, lanes * laneH + dp(host, 8), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        wp.gravity = Gravity.TOP | Gravity.START;
        wp.y = Math.max(dp(host, 84), (int) (dm.heightPixels * 0.14f));
        try {
            wm.addView(lane, wp);
        } catch (RuntimeException e) {
            return;
        }
        window = lane;
        windowManager = wm;

        final int[] left = {lanes};
        long longest = 0L;
        for (int i = 0; i < lanes; i++) {
            final View chip = chips.get(i);
            chip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            final float chipW = chip.getMeasuredWidth();
            final float travel = screenW + chipW;
            final long duration = Math.max(4800L, Math.min(9000L,
                    4200L + 45L * ((TextView) ((LinearLayout) chip).getChildAt(1)).getText().length()));
            final long delay = i * 1000L;
            longest = Math.max(longest, delay + duration);
            final float bob = dp(host, 5);
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(duration);
            a.setStartDelay(delay);
            a.setInterpolator(new PathInterpolator(0.25f, 0.6f, 0.75f, 0.4f));
            chip.setTranslationX(screenW);
            a.addUpdateListener(v -> {
                float t = (float) v.getAnimatedValue();
                chip.setVisibility(View.VISIBLE);
                chip.setTranslationX(screenW - t * travel);
                chip.setTranslationY((float) Math.sin(t * Math.PI * 2) * bob);
                chip.setRotation((float) Math.sin(t * Math.PI * 2 + 0.6) * 1.6f);
                float edge = Math.min(1f, Math.min(t / 0.05f, (1f - t) / 0.05f));
                chip.setAlpha(Math.max(0f, edge));
            });
            a.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    running.remove(animation);
                    chip.setVisibility(View.INVISIBLE);
                    if (--left[0] <= 0 && window == lane) dismiss();
                }
            });
            running.add(a);
            chip.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            a.start();
        }
        // Safety net in case animators are disabled or never finish.
        final long cap = longest + 1500L;
        MAIN.postDelayed(() -> { if (window == lane) dismiss(); }, cap);
    }

    private static View chip(Context c, String text) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 14), dp(c, 10), dp(c, 18), dp(c, 10));
        row.setBackground(NovaTheme.glassStrong(c, 22));
        ImageView bell = new ImageView(c);
        bell.setImageResource(R.drawable.ic_bell);
        bell.setColorFilter(NovaTheme.ACCENT);
        row.addView(bell, new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20)));
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        t.setTypeface(NovaType.strong());
        t.setTextColor(NovaTheme.TEXT);
        t.setSingleLine(true);
        t.setMaxWidth(dp(c, 300));
        t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(c, 10);
        row.addView(t, lp);
        return row;
    }
}
