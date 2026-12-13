package com.novaos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Timer controls that drive the live timer chip in the Dynamic Island. */
final class NovaTimerPane extends NovaToolPane {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView remaining;
    private final TextView state;
    private final TextView startPause;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!isAttachedToWindow()) return;
            refresh();
            main.postDelayed(this, 250L);
        }
    };

    NovaTimerPane(Context context) {
        super(context);
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(10), dp(14), dp(16));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        TextView heading = text("Focus timer", 13f, NovaTheme.DIM);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setLetterSpacing(0.05f);
        page.addView(heading);

        remaining = text("Not set", 38f, NovaTheme.TEXT);
        remaining.setTypeface(Typeface.DEFAULT_BOLD);
        remaining.setGravity(Gravity.CENTER);
        remaining.setIncludeFontPadding(false);
        remaining.setPadding(0, dp(16), 0, 0);
        remaining.setAutoSizeTextTypeUniformWithConfiguration(
                24, 38, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        page.addView(remaining);

        state = text("Choose a preset or start Pomodoro.", 12f, NovaTheme.DIM);
        state.setGravity(Gravity.CENTER);
        state.setPadding(0, dp(5), 0, 0);
        page.addView(state);

        for (int[] rowMinutes : new int[][]{{1, 5, 10}, {15, 25, 45}}) {
            LinearLayout row = row();
            row.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
            rowLp.topMargin = dp(8);
            page.addView(row, rowLp);
            for (int minutes : rowMinutes) {
                TextView preset = action(minutes + " min", false);
                preset.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
                preset.setMinHeight(0);
                preset.setPadding(dp(4), 0, dp(4), 0);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                lp.setMargins(dp(3), 0, dp(3), 0);
                row.addView(preset, lp);
                preset.setOnClickListener(v -> {
                    DynamicIslandService.setTimer(context, minutes * 60000L);
                    refresh();
                });
            }
        }

        startPause = action("Start 5:00", true);
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        startLp.topMargin = dp(14);
        page.addView(startPause, startLp);
        startPause.setOnClickListener(v -> {
            if (DynamicIslandService.timerRunning(context)) {
                DynamicIslandService.pauseTimer(context);
            } else if (DynamicIslandService.timerRemainingMs(context) > 0) {
                DynamicIslandService.resumeTimer(context);
            } else {
                DynamicIslandService.setTimer(context, 5 * 60000L);
            }
            refresh();
        });

        TextView cancel = action("Cancel timer", false);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        cancelLp.topMargin = dp(8);
        page.addView(cancel, cancelLp);
        cancel.setOnClickListener(v -> {
            DynamicIslandService.cancelPomodoro(context);
            refresh();
        });

        TextView pomodoro = quietAction("Start Pomodoro · 25 / 5");
        LinearLayout.LayoutParams pomoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        pomoLp.topMargin = dp(8);
        page.addView(pomodoro, pomoLp);
        pomodoro.setOnClickListener(v -> {
            DynamicIslandService.startPomodoro(context);
            refresh();
        });

        TextView note = text("The timer stays live in the Dynamic Island while you use other apps. "
                + "Tap the island controls to pause or resume. Finishing vibrates once.",
                11.5f, NovaTheme.DIM);
        note.setPadding(dp(4), dp(12), dp(4), 0);
        page.addView(note);

        refresh();
        main.post(tick);
    }

    private void refresh() {
        if (!isAttachedToWindow()) return;
        String label = DynamicIslandService.timerLabel(context);
        remaining.setText(label.isEmpty() ? "Not set" : label);
        String pomodoro = DynamicIslandService.pomodoroLabel(context);
        state.setText(pomodoro.isEmpty()
                ? "Choose a preset or start Pomodoro."
                : pomodoro);
        startPause.setText(DynamicIslandService.timerRunning(context)
                ? "Pause"
                : DynamicIslandService.timerRemainingMs(context) > 0 ? "Resume" : "Start 5:00");
    }

    @Override
    protected void onDetachedFromWindow() {
        main.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }
}
