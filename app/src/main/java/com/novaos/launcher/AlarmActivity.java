package com.novaos.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Full-screen alarm ringing screen (lockscreen-capable). Stop dismisses
 *  (and reschedules repeats / disables one-shots); Snooze pushes 10 min. */
public final class AlarmActivity extends Activity {
    private int alarmId = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NovaTheme.immersive(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Intent in = getIntent();
        alarmId = in == null ? -1 : in.getIntExtra("alarm_id", -1);
        String label = in == null ? "" : in.getStringExtra("alarm_label");
        long triggerAt = in == null ? 0 : in.getLongExtra("trigger_at", 0);
        if (label == null) label = "";

        Intent ring = new Intent(this, AlarmRingService.class)
                .setAction(AlarmRingService.ACTION_START);
        ring.putExtra("title", label.isEmpty() ? "Alarm" : label);
        ring.putExtra("subtitle", "Alarm");
        ring.putExtra("kind", "alarm");
        ring.putExtra("alarm_id", alarmId);
        ring.putExtra("trigger_at", triggerAt);
        ring.putExtra("alarm_label", label);
        ring.putExtra("stopLabel", "Stop");
        try {
            startForegroundService(ring);
        } catch (RuntimeException e) {
            try {
                startService(ring);
            } catch (RuntimeException ignored) { }
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(28), dp(24), dp(28), dp(24));
        root.setBackgroundColor(NovaTheme.BG);
        setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView heading = new TextView(this);
        heading.setText("Alarm");
        heading.setTextSize(13f);
        heading.setLetterSpacing(0.24f);
        heading.setTextColor(NovaTheme.ACCENT);
        heading.setTypeface(NovaType.strong());
        heading.setGravity(Gravity.CENTER);
        root.addView(heading);

        TextView time = new TextView(this);
        long shown = triggerAt > 0 ? triggerAt : System.currentTimeMillis();
        time.setText(DateFormat.getTimeInstance(DateFormat.SHORT, Locale.US)
                .format(new Date(shown)));
        time.setTextSize(54f);
        time.setTypeface(NovaType.strong());
        time.setTextColor(NovaTheme.TEXT);
        time.setGravity(Gravity.CENTER);
        time.setPadding(0, dp(10), 0, 0);
        root.addView(time);

        if (!label.isEmpty()) {
            TextView labelView = new TextView(this);
            labelView.setText(label);
            labelView.setTextSize(17f);
            labelView.setTextColor(NovaTheme.TEXT);
            labelView.setGravity(Gravity.CENTER);
            labelView.setPadding(0, dp(8), 0, 0);
            root.addView(labelView);
        }

        TextView date = new TextView(this);
        date.setText(new SimpleDateFormat("EEEE, MMMM d", Locale.US)
                .format(new Date(System.currentTimeMillis())));
        date.setTextSize(13f);
        date.setTextColor(NovaTheme.DIM);
        date.setGravity(Gravity.CENTER);
        date.setPadding(0, dp(6), 0, 0);
        root.addView(date);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58));
        btnLp.topMargin = dp(44);
        btnLp.leftMargin = dp(6);
        btnLp.rightMargin = dp(6);
        root.addView(btnRow, btnLp);

        TextView snooze = new TextView(this);
        snooze.setText("Snooze \u00b7 10 min");
        snooze.setTextSize(15f);
        snooze.setTypeface(NovaType.strong());
        snooze.setGravity(Gravity.CENTER);
        snooze.setTextColor(NovaTheme.TEXT);
        snooze.setBackground(NovaTheme.pill(this, 29, 0x1CFFFFFF, 0x0FFFFFFF));
        btnRow.addView(snooze, new LinearLayout.LayoutParams(0, -1, 1f));
        Motion.applyPressSoft(snooze);
        snooze.setOnClickListener(v -> {
            stopRing();
            if (alarmId >= 0) NovaTimerPane.snoozeAlarm(this, alarmId);
            finish();
        });

        TextView stop = new TextView(this);
        stop.setText("Stop");
        stop.setTextSize(16f);
        stop.setTypeface(NovaType.strong());
        stop.setGravity(Gravity.CENTER);
        stop.setTextColor(NovaTheme.BG);
        stop.setBackground(NovaTheme.pill(this, 29, NovaTheme.ACCENT, 0));
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(0, -1, 1.3f);
        stopLp.leftMargin = dp(10);
        btnRow.addView(stop, stopLp);
        Motion.applyPressSoft(stop);
        stop.setOnClickListener(v -> {
            stopRing();
            if (alarmId >= 0) NovaTimerPane.onAlarmDismissed(this, alarmId);
            finish();
        });
    }

    private void stopRing() {
        try {
            startService(new Intent(this, AlarmRingService.class)
                    .setAction(AlarmRingService.ACTION_STOP));
        } catch (RuntimeException ignored) { }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
