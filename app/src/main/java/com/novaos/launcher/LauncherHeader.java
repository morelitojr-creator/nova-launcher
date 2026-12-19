package com.novaos.launcher;

import android.content.Context;
import android.content.res.Configuration;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.view.ViewGroup;

/** Responsive clock header and reusable drag-remove target. */
final class LauncherHeader {
    private LauncherHeader() { }

    static View create(Context context, Runnable openDrawer) {
        boolean landscape = context.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        FrameLayout header = new FrameLayout(context);
        LinearLayout clockBlock = new LinearLayout(context);
        clockBlock.setOrientation(LinearLayout.VERTICAL);
        clockBlock.setGravity(Gravity.CENTER_HORIZONTAL);
        TextClock clock = new TextClock(context);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(NovaTheme.TEXT);
        clock.setTextSize(landscape ? 30 : 38);
        clock.setTypeface(NovaType.display());
        clock.setGravity(Gravity.CENTER);
        clockBlock.addView(clock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextClock date = new TextClock(context);
        date.setFormat12Hour("EEEE, d MMMM");
        date.setFormat24Hour("EEEE, d MMMM");
        date.setTextColor(NovaTheme.DIM);
        date.setTextSize(landscape ? 11 : 13);
        date.setTypeface(NovaType.medium());
        date.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dateLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dateLp.topMargin = -NovaTheme.dp(context, 2);
        clockBlock.addView(date, dateLp);
        header.addView(clockBlock, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        ImageView drawerShortcut = new ImageView(context);
        drawerShortcut.setImageResource(R.drawable.ic_launcher_grid);
        drawerShortcut.setColorFilter(NovaTheme.ACCENT);
        drawerShortcut.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = NovaTheme.dp(context, 10);
        drawerShortcut.setPadding(pad, pad, pad, pad);
        drawerShortcut.setBackground(NovaTheme.pill(context, 15, NovaTheme.ACTIVE_SURFACE, 0));
        drawerShortcut.setContentDescription("Open app drawer");
        drawerShortcut.setClickable(true);
        Motion.applyPress(drawerShortcut);
        drawerShortcut.setOnClickListener(v -> openDrawer.run());
        header.addView(drawerShortcut, new FrameLayout.LayoutParams(
                NovaTheme.dp(context, 42), NovaTheme.dp(context, 42),
                Gravity.RIGHT | Gravity.CENTER_VERTICAL));
        return header;
    }

    static View createRemoveTarget(Context context) {
        TextView target = new TextView(context);
        target.setText("Remove");
        target.setTextColor(NovaTheme.TEXT);
        target.setTextSize(13);
        target.setTypeface(NovaType.medium());
        target.setGravity(Gravity.CENTER);
        target.setBackground(NovaTheme.pill(context, 20, NovaTheme.REMOVE_SURFACE, 0));
        target.setContentDescription("Remove from home screen");
        return target;
    }
}
