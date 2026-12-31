package com.novaos.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Text-lock screen: a dark background with just the custom text and a
 * wall-clock countdown. Unlike app focus lock-ins, inactivity does not
 * pause it — it runs to zero no matter what (sleep timers, meals, ...).
 * The end-of-block blaring alarm is fired by FocusSchedule's end alarm;
 * this screen simply mirrors the remaining time and closes then.
 */
public final class TextLockActivity extends Activity {
    static final String ACTION_END = "com.novaos.launcher.TEXTLOCK_END";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView countdown;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long rem = FocusSchedule.textEnd(TextLockActivity.this) - System.currentTimeMillis();
            if (rem <= 0) {
                // AlarmManager end alarm normally fires this; if we reach
                // zero still visible (launched cold), ring it ourselves.
                FocusSchedule.completeText(TextLockActivity.this);
                finish();
                return;
            }
            if (countdown != null) countdown.setText(format(rem));
            handler.postDelayed(this, 250L);
        }
    };
    private final BroadcastReceiver endReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            finish();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NovaTheme.immersive(this);
        if (FocusSchedule.textEnd(this) <= 0) {
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(28), dp(24), dp(28), dp(24));
        root.setBackgroundColor(0xFF000000);
        setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView label = new TextView(this);
        String text = FocusSchedule.textLabel(this);
        label.setText(text.isEmpty() ? "Focus" : text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        label.setTypeface(NovaType.medium());
        label.setTextColor(NovaTheme.DIM);
        label.setGravity(Gravity.CENTER);
        root.addView(label);

        countdown = new TextView(this);
        countdown.setTextSize(TypedValue.COMPLEX_UNIT_SP, 56f);
        countdown.setTypeface(NovaType.mono());
        countdown.setTextColor(NovaTheme.TEXT);
        countdown.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        root.addView(countdown, lp);

        try {
            registerReceiver(endReceiver, new IntentFilter(ACTION_END));
        } catch (RuntimeException ignored) { }
        tick.run();
    }

    private static String format(long ms) {
        long totalSeconds = (ms + 999L) / 1000L;
        long h = totalSeconds / 3600;
        long m = (totalSeconds % 3600) / 60;
        long s = totalSeconds % 60;
        return h > 0
                ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(java.util.Locale.US, "%d:%02d", m, s);
    }

    @Override
    public void onBackPressed() {
        // No-op: text lock runs to zero.
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tick);
        try { unregisterReceiver(endReceiver); } catch (RuntimeException ignored) { }
        super.onDestroy();
    }

    private int dp(int v) {
        return NovaTheme.dp(this, v);
    }
}
