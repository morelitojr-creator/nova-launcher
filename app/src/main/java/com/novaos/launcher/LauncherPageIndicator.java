package com.novaos.launcher;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

/** Compact workspace page dots. */
final class LauncherPageIndicator extends LinearLayout {
    private int dotCount = -1;

    LauncherPageIndicator(Context context) {
        super(context);
        setGravity(Gravity.CENTER);
        setOrientation(HORIZONTAL);
    }

    void setPage(int selected, int count) {
        count = Math.max(1, count);
        selected = Math.max(0, Math.min(count - 1, selected));
        if (dotCount != count) {
            dotCount = count;
            removeAllViews();
            for (int i = 0; i < count; i++) {
                View dot = new View(getContext());
                GradientDrawable shape = new GradientDrawable();
                shape.setColor(NovaTheme.SUBTLE_WHITE);
                shape.setCornerRadius(NovaTheme.dp(getContext(), 4));
                dot.setBackground(shape);
                dot.setContentDescription("Page " + (i + 1));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        NovaTheme.dp(getContext(), 5), NovaTheme.dp(getContext(), 5));
                lp.leftMargin = NovaTheme.dp(getContext(), 3);
                lp.rightMargin = NovaTheme.dp(getContext(), 3);
                addView(dot, lp);
            }
        }
        for (int i = 0; i < getChildCount(); i++) {
            View dot = getChildAt(i);
            boolean active = i == selected;
            if (dot.getBackground() instanceof GradientDrawable) {
                ((GradientDrawable) dot.getBackground()).setColor(
                        active ? NovaTheme.ACCENT : NovaTheme.SUBTLE_WHITE);
            }
            dot.setScaleX(active ? 1.35f : 1f);
            dot.setScaleY(active ? 1.35f : 1f);
        }
    }
}
