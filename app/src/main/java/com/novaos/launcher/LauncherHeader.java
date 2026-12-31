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
        clock.setTextColor(0xFFFFFFFF);
        clock.setTextSize(landscape ? 26 : 34);
        clock.setShadowLayer(NovaTheme.dp(context, 6), 0f, NovaTheme.dp(context, 1), 0x66000000);
        clock.setTypeface(NovaType.display());
        clock.setGravity(Gravity.CENTER);
        clockBlock.addView(clock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextClock date = new TextClock(context);
        date.setFormat12Hour("EEEE, d MMMM");
        date.setFormat24Hour("EEEE, d MMMM");
        date.setTextColor(0xCCFFFFFF);
        date.setTextSize(landscape ? 11 : 12);
        date.setShadowLayer(NovaTheme.dp(context, 4), 0f, NovaTheme.dp(context, 1), 0x66000000);
        date.setTypeface(NovaType.medium());
        date.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dateLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dateLp.topMargin = -NovaTheme.dp(context, 2);
        clockBlock.addView(date, dateLp);
        header.addView(clockBlock, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        int pv = NovaTheme.dp(context, landscape ? 2 : 8);
        header.setPadding(0, pv, 0, pv);
        header.setClickable(true);
        header.setContentDescription("Clock");
        header.setOnClickListener(v -> jelly(clockBlock));
        header.post(() -> jelly(clockBlock));
        return header;
    }

    /** Liquid jelly wobble: stretch tall, then spring back wide-then-settled. */
    static void jelly(View v) {
        if (Motion.isPowerSaver() || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        TouchFx.unclip(v);
        v.animate().cancel();
        v.setPivotX(v.getWidth() / 2f);
        v.setPivotY(v.getHeight() / 2f);
        v.setScaleX(0.9f); v.setScaleY(1.14f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(700L)
                .setInterpolator(new SpringInterpolator(0.28f, 700L)).start();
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
