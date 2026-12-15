package com.novaos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Shared building blocks for the NOVA mini apps. Everything is drawn with soft fills and
 * spacing; no tool control uses an outline or a shared Drawable instance.
 */
abstract class NovaToolPane extends FrameLayout {
    protected final Context context;

    NovaToolPane(Context context) {
        super(context);
        this.context = context;
        setClipToPadding(false);
        setClipChildren(false);
    }

    protected int dp(float value) {
        return NovaTheme.dp(context, value);
    }

    protected TextView text(String value, float sizeSp, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        view.setLineSpacing(dp(2), 1.08f);
        return view;
    }

    // Desktop look: flat panels, small radii, no gloss. Every pane inherits these.
    private static final int DESKTOP_RADIUS = 6;

    private Drawable flat(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(Math.min(radiusDp, DESKTOP_RADIUS)));
        return drawable;
    }

    protected TextView title(String value) {
        TextView view = text(value, 16f, NovaTheme.TEXT);
        view.setTypeface(NovaType.strong());
        return view;
    }

    protected TextView section(String value) {
        TextView view = text(value, 11.5f, NovaTheme.DIM);
        view.setTypeface(NovaType.medium());
        view.setPadding(dp(2), dp(12), dp(2), dp(5));
        return view;
    }

    protected Drawable cell(int radiusDp) {
        return flat(0x1AFFFFFF, radiusDp);
    }

    protected Drawable cellStrong(int radiusDp) {
        return flat(0x2AFFFFFF, radiusDp);
    }

    protected Drawable accent(int radiusDp) {
        return flat(0xFFFFB224, radiusDp);
    }

    protected Drawable accentWash(int radiusDp) {
        return flat(0x26FFB224, radiusDp);
    }

    protected Drawable glass(int radiusDp) {
        return NovaTheme.sheet(context, radiusDp);
    }

    protected TextView action(String label, boolean primary) {
        TextView view = text(label, 13f, primary ? NovaTheme.BG : NovaTheme.TEXT);
        view.setTypeface(NovaType.strong());
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(36));
        view.setPadding(dp(12), dp(7), dp(12), dp(7));
        view.setBackground(primary ? accent(6) : cellStrong(6));
        Motion.applyPressSoft(view);
        return view;
    }

    protected TextView quietAction(String label) {
        TextView view = action(label, false);
        view.setTextColor(NovaTheme.ACCENT);
        view.setBackground(accentWash(6));
        return view;
    }

    protected ImageView icon(int res, int sizeDp, String description) {
        ImageView view = new ImageView(context);
        view.setImageResource(res);
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        view.setContentDescription(description);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return view;
    }

    protected ImageView iconButton(int res, String description) {
        ImageView view = icon(res, 32, description);
        view.setPadding(dp(8), dp(8), dp(8), dp(8));
        view.setBackground(cell(6));
        Motion.applyPressSoft(view);
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) Motion.pressDown(v);
            else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                Motion.pressUp(v);
            }
            return false;
        });
        return view;
    }

    protected LinearLayout row() {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    protected LinearLayout card(int radiusDp) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(cell(radiusDp));
        return card;
    }

    protected ScrollView scroll(LinearLayout page) {
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    protected void stagger(ViewGroup parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            Motion.revealRow(parent.getChildAt(i), Math.min(180L, i * 32L));
        }
    }

    protected void gap(View view, int heightDp) {
        view.setPadding(view.getPaddingLeft(), view.getPaddingTop(),
                view.getPaddingRight(), view.getPaddingBottom() + dp(heightDp));
    }

    protected void toast(String message) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }
}
