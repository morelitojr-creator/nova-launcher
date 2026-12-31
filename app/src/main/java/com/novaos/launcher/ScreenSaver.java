package com.novaos.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * Idle dim clock for NOVA surfaces (Lite setup, Nova tools). After
 * {@link #IDLE_MS} without interaction (tracked via Activity.onUserInteraction)
 * a dim full-screen clock appears; the next touch/key dismisses it (the
 * overlay itself is clickable, so the dismissing touch never reaches the
 * controls underneath). Text refreshes every 20s while shown — near-free,
 * potato-safe.
 */
final class ScreenSaver {
    private static final long IDLE_MS = 60_000L;
    private static final long TICK_MS = 20_000L;
    private static final String TAG = "nova_screensaver";
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    private static Activity activity;
    private static View overlay;
    private static TextView clockView;
    private static TextView dateView;
    private static TextView battView;

    private static final Runnable SHOW = ScreenSaver::showNow;
    private static final Runnable TICK = new Runnable() {
        @Override public void run() {
            if (overlay == null) return;
            updateTexts();
            HANDLER.postDelayed(this, TICK_MS);
        }
    };

    private ScreenSaver() { }

    static void attach(Activity a) {
        if (a == null) return;
        activity = a;
        poke(a);
    }

    static void detach(Activity a) {
        if (a == null || a != activity) return;
        HANDLER.removeCallbacks(SHOW);
        HANDLER.removeCallbacks(TICK);
        hide();
        activity = null;
    }

    static void poke(Activity a) {
        if (a == null || a != activity) return;
        HANDLER.removeCallbacks(SHOW);
        if (overlay != null) hide();
        HANDLER.postDelayed(SHOW, IDLE_MS);
    }

    private static void showNow() {
        Activity a = activity;
        if (a == null || a.isFinishing() || a.isDestroyed() || overlay != null) return;
        try {
            ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
            FrameLayout root = new FrameLayout(a);
            root.setTag(TAG);
            root.setBackgroundColor(0xCC05070C);
            root.setClickable(true);
            root.setFocusable(true);
            LinearLayout col = new LinearLayout(a);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            clockView = new TextView(a);
            clockView.setTextSize(54f);
            try {
                clockView.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
            } catch (RuntimeException ignored) { }
            clockView.setTextColor(0xFFF2F3F5);
            col.addView(clockView);
            dateView = label(a, 14f, 0xFF9A9FA8);
            col.addView(dateView);
            battView = label(a, 13f, 0xFFFFB224);
            LinearLayout.LayoutParams battLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            battLp.topMargin = dp(a, 10);
            col.addView(battView, battLp);
            FrameLayout.LayoutParams colLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            colLp.gravity = Gravity.CENTER;
            root.addView(col, colLp);
            root.setOnClickListener(v -> poke(a));
            decor.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            overlay = root;
            updateTexts();
            HANDLER.postDelayed(TICK, TICK_MS);
        } catch (RuntimeException ignored) { }
    }

    private static void hide() {
        HANDLER.removeCallbacks(TICK);
        if (overlay != null) {
            try {
                if (overlay.getParent() instanceof ViewGroup) {
                    ((ViewGroup) overlay.getParent()).removeView(overlay);
                }
            } catch (RuntimeException ignored) { }
            overlay = null;
            clockView = dateView = battView = null;
        }
    }

    private static void updateTexts() {
        if (overlay == null || activity == null) return;
        Calendar now = Calendar.getInstance();
        int h = now.get(Calendar.HOUR);
        clockView.setText(h + ":" + String.format(Locale.US, "%02d", now.get(Calendar.MINUTE))
                + (now.get(Calendar.AM_PM) == Calendar.PM ? " PM" : " AM"));
        dateView.setText(new SimpleDateFormat("EEE, MMM d", Locale.US).format(new Date()));
        String batt = "";
        try {
            Intent b = activity.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b != null) {
                int lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                if (lvl >= 0 && scale > 0) {
                    batt = (lvl * 100 / scale) + "%" + (plugged != 0 ? " · Charging" : "");
                }
            }
        } catch (RuntimeException ignored) { }
        battView.setText(batt);
        battView.setVisibility(batt.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static TextView label(Activity a, float sp, int color) {
        TextView t = new TextView(a);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private static int dp(Activity a, float v) {
        return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f);
    }
}
