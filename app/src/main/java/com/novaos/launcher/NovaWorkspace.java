package com.novaos.launcher;

import android.animation.Animator;
import android.app.ActivityManager;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.provider.Settings;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** A NOVA-styled in-launcher workspace for NOVA mini apps (not Android app surfaces). */
final class NovaWorkspace extends FrameLayout {
    private static final int TEXT = NovaTheme.TEXT;
    private static final int DIM = NovaTheme.DIM;
    private static final int ACCENT = NovaTheme.ACCENT;
    private static final int GLASS_TOP = 0xF2263246;
    private static final int GLASS_BOTTOM = 0xF2111722;
    private static final int GLASS_EDGE = 0x55D7F2FF;
    private static final int CELL = 0x16FFFFFF;
    private static final long ANIM_MS = 220L;

    private final Context context;
    private final Dp dp;
    private final FrameLayout desktop;
    private final Map<String, Window> windows = new HashMap<>();
    private int z = 10;
    private LinearLayout picker;

    interface Dp { int px(int value); }

    private static final class Window {
        final String id;
        final FrameLayout frame;
        int x, y, w, h, oldX, oldY, oldW, oldH;   // old* = size before maximize
        int gx, gy, gw, gh;                        // gx.. = gesture start values
        boolean maximized;
        ValueAnimator boundsAnimator;
        View bubble;
        Drawable appIcon;
        Window(String id, FrameLayout frame, int x, int y, int w, int h) {
            this.id = id; this.frame = frame; this.x = x; this.y = y; this.w = w; this.h = h;
        }
    }

    NovaWorkspace(Context context, Dp dp) {
        super(context);
        this.context = context;
        this.dp = dp;
        setVisibility(GONE);
        setBackgroundResource(R.drawable.nova_wallpaper);
        setFocusableInTouchMode(true);

        LinearLayout shell = new LinearLayout(context);
        shell.setOrientation(LinearLayout.VERTICAL);
        // Leave the top strip to the Dynamic Island so its glass/shadow never covers the header.
        shell.setPadding(0, px(54), 0, 0);
        addView(shell, new FrameLayout.LayoutParams(-1, -1));

        // ---- top bar ----
        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(14), px(3), px(6), px(3));
        top.setBackground(NovaTheme.pill(context, 0, 0xCC10151F, 0x33D7F2FF));
        TextView brand = text("NOVA tools", 13, ACCENT);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setLetterSpacing(0.06f);
        top.addView(brand, new LinearLayout.LayoutParams(0, px(44), 1f));
        TextClock clock = new TextClock(context);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(TEXT);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        top.addView(clock);
        ImageView close = iconButton(R.drawable.ic_win_close, "Return to home screen", 44, 12);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(px(44), px(44));
        closeLp.leftMargin = px(6);
        top.addView(close, closeLp);
        close.setOnClickListener(v -> hideWorkspace());
        shell.addView(top);

        desktop = new FrameLayout(context);
        shell.addView(desktop, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView welcome = text("Open a NOVA mini app from the dock", 15, DIM);
        welcome.setGravity(Gravity.CENTER);
        desktop.addView(welcome, new FrameLayout.LayoutParams(-1, -1));

        // ---- dock ----
        HorizontalScrollView scroller = new HorizontalScrollView(context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setFillViewport(true);
        scroller.setBackgroundColor(0xCC0B1019);
        LinearLayout dock = new LinearLayout(context);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(px(8), px(4), px(8), px(4));
        addDock(dock, "Apps", R.drawable.ic_launcher_grid, "apps", this::togglePicker);
        addDock(dock, "Notes", R.drawable.ic_app_notes, "notes", () -> openTool("notes"));
        addDock(dock, "Calc", R.drawable.ic_app_calc, "calculator", () -> openTool("calculator"));
        addDock(dock, "Files", R.drawable.ic_app_files, "files", () -> openTool("files"));
        addDock(dock, "Optimizer", R.drawable.ic_app_optimizer, "optimizer", () -> openTool("optimizer"));
        addDock(dock, "Timer", R.drawable.ic_timer, "timer", () -> openTool("timer"));
        addDock(dock, "Help", R.drawable.ic_app_help, "help", () -> openTool("help"));
        scroller.addView(dock, new FrameLayout.LayoutParams(-2, -1));
        shell.addView(scroller, new LinearLayout.LayoutParams(-1, px(64)));
    }

    private int px(int n) { return dp.px(n); }

    private TextView text(String value, int size, int color) {
        TextView v = new TextView(context);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        return v;
    }

    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(radius));
        return d;
    }

    private android.graphics.drawable.Drawable glass(int radius) {
        return NovaTheme.sheet(context, radius);
    }

    /** A square icon button with a gentle press fade. */
    private ImageView iconButton(int res, String description, int sizeDp, int padDp) {
        ImageView b = new ImageView(context);
        b.setImageResource(res);
        b.setContentDescription(description);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(px(padDp), px(padDp), px(padDp), px(padDp));
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) Motion.pressDown(v);
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) Motion.pressUp(v);
            return false;
        });
        return b;
    }

    void showWorkspace() {
        setVisibility(VISIBLE);
        bringToFront();
        requestFocus();
        Motion.enter(this, px(12), 0.99f, 0L, 250L);
    }

    void hideWorkspace() {
        if (picker != null) { removeView(picker); picker = null; }
        Motion.exit(this, px(8), 0.99f, 170L, () -> {
            setVisibility(GONE);
            setAlpha(1f);
            setTranslationY(0f);
            setScaleX(1f); setScaleY(1f);
        });
    }

    private void addDock(LinearLayout dock, String label, int iconRes, String id, Runnable action) {
        LinearLayout button = new LinearLayout(context);
        button.setOrientation(LinearLayout.VERTICAL);
        button.setGravity(Gravity.CENTER);
        button.setBackground(shape(CELL, 14, 0));
        ImageView icon = new ImageView(context);
        icon.setImageResource(iconRes);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.addView(icon, new LinearLayout.LayoutParams(px(24), px(24)));
        TextView name = text(label, 11, DIM);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        button.addView(name, new LinearLayout.LayoutParams(-2, -2));
        button.setContentDescription(label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(62), px(52));
        lp.leftMargin = px(4); lp.rightMargin = px(4);
        dock.addView(button, lp);
        button.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) Motion.pressDown(v);
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) Motion.pressUp(v);
            return false;
        });
        Motion.applyPress(button);
        button.setOnClickListener(v -> {
            if (!"apps".equals(id)) restore(id);
            action.run();
        });
    }

    private void togglePicker() {
        if (picker != null) {
            LinearLayout old = picker; picker = null;
            Motion.exit(old, px(12), 0.99f, 160L, () -> removeView(old));
            return;
        }
        picker = new LinearLayout(context);
        picker.setOrientation(LinearLayout.VERTICAL);
        picker.setPadding(px(14), px(14), px(14), px(10));
        picker.setBackground(glass(22));
        picker.setElevation(px(16));
        picker.setClickable(true);
        TextView title = text("NOVA apps", 17, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(px(4), 0, 0, px(6));
        picker.addView(title);
        Object[][] items = {
                {"Notes", "notes", R.drawable.ic_app_notes},
                {"Calculator", "calculator", R.drawable.ic_app_calc},
                {"Files", "files", R.drawable.ic_app_files},
                {"Optimizer", "optimizer", R.drawable.ic_app_optimizer},
                {"Timer", "timer", R.drawable.ic_timer},
                {"NOVA Help", "help", R.drawable.ic_app_help}};
        for (Object[] item : items) {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(10), px(8), px(10), px(8));
            row.setBackground(shape(CELL, 14, 0));
            ImageView icon = new ImageView(context);
            icon.setImageResource((Integer) item[2]);
            row.addView(icon, new LinearLayout.LayoutParams(px(26), px(26)));
            TextView label = text((String) item[0], 15, TEXT);
            label.setPadding(px(14), 0, 0, 0);
            row.addView(label, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, px(48));
            rowLp.bottomMargin = px(6);
            picker.addView(row, rowLp);
            final String toolId = (String) item[1];
            Motion.applyPress(row);
            Motion.enter(row, px(6), 0.98f, picker.getChildCount() * 25L, 210L);
            row.setOnClickListener(v -> {
                LinearLayout old = picker; picker = null;
                Motion.exit(old, px(8), 0.99f, 140L, () -> { removeView(old); openTool(toolId); });
            });
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        lp.leftMargin = px(12); lp.rightMargin = px(12); lp.bottomMargin = px(74);
        FrostedGlass.capture(this);
        addView(picker, lp);
        picker.bringToFront();
        Motion.enter(picker, px(18), 0.985f, 0L, 240L);
    }

    private void restore(String id) {
        Window old = windows.get(id);
        if (old != null) {
            if (old.bubble != null) {
                desktop.removeView(old.bubble);
                old.bubble = null;
            }
            if (old.frame.getVisibility() != VISIBLE) {
                old.frame.setVisibility(VISIBLE);
                Motion.enter(old.frame, px(8), 0.96f, 0L, ANIM_MS);
            }
            focus(old);
        }
    }

    private void focus(Window r) {
        r.frame.bringToFront();
        r.frame.setElevation(px(++z));
    }

    private void openTool(String id) {
        restore(id);
        if (windows.containsKey(id)) return;
        String title;
        int iconRes;
        if ("notes".equals(id)) { title = "Notes"; iconRes = R.drawable.ic_app_notes; }
        else if ("calculator".equals(id)) { title = "Calculator"; iconRes = R.drawable.ic_app_calc; }
        else if ("files".equals(id)) { title = "Files"; iconRes = R.drawable.ic_app_files; }
        else if ("optimizer".equals(id)) { title = "Optimizer"; iconRes = R.drawable.ic_app_optimizer; }
        else if ("timer".equals(id)) { title = "Timer"; iconRes = R.drawable.ic_timer; }
        else { title = "NOVA Help"; iconRes = R.drawable.ic_app_help; }

        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int width = Math.min(px(360), Math.max(px(280), dm.widthPixels - px(28)));
        int height = Math.min(px(420), Math.max(px(260), dm.heightPixels - px(190)));
        int offset = (windows.size() % 4) * px(28);
        FrameLayout win = new FrameLayout(context);
        win.setBackground(glass(18));
        win.setElevation(px(++z));

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        win.addView(column, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout titlebar = new LinearLayout(context);
        titlebar.setGravity(Gravity.CENTER_VERTICAL);
        titlebar.setPadding(px(12), 0, px(4), 0);
        GradientDrawable titleBg = new GradientDrawable();
        titleBg.setColor(0x1AFFFFFF);
        titleBg.setCornerRadii(new float[]{px(18), px(18), px(18), px(18), 0, 0, 0, 0});
        titlebar.setBackground(titleBg);
        ImageView titleIcon = new ImageView(context);
        titleIcon.setImageResource(iconRes);
        titlebar.addView(titleIcon, new LinearLayout.LayoutParams(px(20), px(20)));
        TextView titleView = text(title, 14, TEXT);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setPadding(px(10), 0, 0, 0);
        titleView.setGravity(Gravity.CENTER_VERTICAL);
        titlebar.addView(titleView, new LinearLayout.LayoutParams(0, px(46), 1f));
        ImageView minimize = iconButton(R.drawable.ic_win_min, "Minimize " + title, 40, 11);
        ImageView maximize = iconButton(R.drawable.ic_win_max, "Maximize " + title, 40, 12);
        ImageView close = iconButton(R.drawable.ic_win_close, "Close " + title, 40, 11);
        titlebar.addView(minimize, new LinearLayout.LayoutParams(px(40), px(44)));
        titlebar.addView(maximize, new LinearLayout.LayoutParams(px(40), px(44)));
        titlebar.addView(close, new LinearLayout.LayoutParams(px(40), px(44)));
        column.addView(titlebar);
        FrameLayout body = new FrameLayout(context);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
        ImageView grip = iconButton(R.drawable.ic_win_grip, "Resize " + title, 34, 7);
        win.addView(grip, new FrameLayout.LayoutParams(px(34), px(34), Gravity.RIGHT | Gravity.BOTTOM));

        int maxWidth = Math.max(px(260), dm.widthPixels - px(20));
        width = Math.min(width, maxWidth);
        int x = px(10) + offset;
        int y = px(12) + offset;
        final Window record = new Window(id, win, x, y, width, height);
        windows.put(id, record);
        buildToolBody(id, body);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.LEFT);
        lp.leftMargin = x; lp.topMargin = y;
        FrostedGlass.capture(this);
        desktop.addView(win, lp);
        titleView.setOnTouchListener((v, event) -> drag(record, event));
        titleIcon.setOnTouchListener((v, event) -> drag(record, event));
        maximize.setOnClickListener(v -> maximize(record));
        minimize.setOnClickListener(v -> {
            cancelBoundsAnimation(record);
            Motion.exit(win, px(8), 0.96f, ANIM_MS, () -> {
                win.setVisibility(GONE); win.setAlpha(1f); win.setTranslationY(0f); win.setScaleX(1f); win.setScaleY(1f);
            });
        });
        close.setOnClickListener(v -> {
            cancelBoundsAnimation(record);
            Motion.exit(win, px(8), 0.94f, ANIM_MS, () -> { desktop.removeView(win); windows.remove(id); });
        });
        win.setOnClickListener(v -> focus(record));
        grip.setOnTouchListener((v, event) -> resize(record, event));
        focus(record);

        Motion.enter(win, px(10), 0.94f, 0L, 250L);
    }

    /**
     * Converts an installed app into a movable, resizable NOVA window. Android does not let
     * one app embed another app's surface, so the window hosts the app's identity and launch
     * actions; "Open floating" then requests a true Android freeform task for its content.
     */
    void openAppWindow(String pkg, String label, Drawable icon, Runnable openFloating, Runnable openNormal) {
        String id = "app:" + pkg;
        restore(id);
        if (windows.containsKey(id)) return;

        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int width = Math.min(px(360), Math.max(px(280), dm.widthPixels - px(28)));
        int height = Math.min(px(420), Math.max(px(260), dm.heightPixels - px(190)));
        int offset = (windows.size() % 4) * px(28);
        FrameLayout win = new FrameLayout(context);
        win.setBackground(glass(18));
        win.setElevation(px(++z));

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        win.addView(column, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout titlebar = new LinearLayout(context);
        titlebar.setGravity(Gravity.CENTER_VERTICAL);
        titlebar.setPadding(px(12), 0, px(4), 0);
        GradientDrawable titleBg = new GradientDrawable();
        titleBg.setColor(0x1AFFFFFF);
        titleBg.setCornerRadii(new float[]{px(18), px(18), px(18), px(18), 0, 0, 0, 0});
        titlebar.setBackground(titleBg);
        ImageView titleIcon = new ImageView(context);
        titleIcon.setImageDrawable(icon);
        titlebar.addView(titleIcon, new LinearLayout.LayoutParams(px(22), px(22)));
        TextView titleView = text(label, 14, TEXT);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setPadding(px(10), 0, 0, 0);
        titleView.setGravity(Gravity.CENTER_VERTICAL);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titlebar.addView(titleView, new LinearLayout.LayoutParams(0, px(46), 1f));
        ImageView minimize = iconButton(R.drawable.ic_win_min, "Minimize " + label, 40, 11);
        ImageView maximize = iconButton(R.drawable.ic_win_max, "Maximize " + label, 40, 12);
        ImageView close = iconButton(R.drawable.ic_win_close, "Close " + label, 40, 11);
        titlebar.addView(minimize, new LinearLayout.LayoutParams(px(40), px(44)));
        titlebar.addView(maximize, new LinearLayout.LayoutParams(px(40), px(44)));
        titlebar.addView(close, new LinearLayout.LayoutParams(px(40), px(44)));
        column.addView(titlebar);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(px(16), px(18), px(16), px(44));
        ImageView bigIcon = new ImageView(context);
        bigIcon.setImageDrawable(icon);
        bigIcon.setContentDescription(label);
        body.addView(bigIcon, new LinearLayout.LayoutParams(px(64), px(64)));
        TextView name = text(label, 17, TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, px(10), 0, 0);
        body.addView(name);
        TextView pkgView = text(pkg, 11, DIM);
        pkgView.setGravity(Gravity.CENTER);
        pkgView.setPadding(0, px(3), 0, 0);
        body.addView(pkgView);

        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(-1, px(44));
        buttonsLp.topMargin = px(20);
        TextView floatButton = text("Open floating", 13, NovaTheme.BG);
        floatButton.setTypeface(Typeface.DEFAULT_BOLD);
        floatButton.setGravity(Gravity.CENTER);
        floatButton.setBackground(shape(0xFF7AA2FF, 12, 0));
        Motion.applyPress(floatButton);
        floatButton.setOnClickListener(v -> openFloating.run());
        LinearLayout.LayoutParams floatLp = new LinearLayout.LayoutParams(0, -1, 1f);
        floatLp.rightMargin = px(4);
        buttons.addView(floatButton, floatLp);
        TextView normalButton = text("Open normally", 13, TEXT);
        normalButton.setGravity(Gravity.CENTER);
        normalButton.setBackground(shape(CELL, 12, 0));
        Motion.applyPress(normalButton);
        normalButton.setOnClickListener(v -> openNormal.run());
        LinearLayout.LayoutParams normalLp = new LinearLayout.LayoutParams(0, -1, 1f);
        normalLp.leftMargin = px(4);
        buttons.addView(normalButton, normalLp);
        body.addView(buttons, buttonsLp);

        TextView hint = text("Drag the title to move · lower-right grip resizes · expand fills the screen", 11, DIM);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, px(12), 0, 0);
        body.addView(hint);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        ImageView grip = iconButton(R.drawable.ic_win_grip, "Resize " + label, 34, 7);
        win.addView(grip, new FrameLayout.LayoutParams(px(34), px(34), Gravity.RIGHT | Gravity.BOTTOM));

        int maxWidth = Math.max(px(260), dm.widthPixels - px(20));
        width = Math.min(width, maxWidth);
        int x = px(10) + offset;
        int y = px(12) + offset;
        final Window record = new Window(id, win, x, y, width, height);
        record.appIcon = icon;
        windows.put(id, record);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.LEFT);
        lp.leftMargin = x; lp.topMargin = y;
        FrostedGlass.capture(this);
        desktop.addView(win, lp);
        titleView.setOnTouchListener((v, event) -> drag(record, event));
        titleIcon.setOnTouchListener((v, event) -> drag(record, event));
        maximize.setOnClickListener(v -> maximize(record));
        minimize.setOnClickListener(v -> minimizeToBubble(record));
        close.setOnClickListener(v -> {
            cancelBoundsAnimation(record);
            if (record.bubble != null) {
                desktop.removeView(record.bubble);
                record.bubble = null;
            }
            Motion.exit(win, px(8), 0.94f, ANIM_MS, () -> { desktop.removeView(win); windows.remove(id); });
        });
        win.setOnClickListener(v -> focus(record));
        grip.setOnTouchListener((v, event) -> resize(record, event));
        focus(record);
        Motion.pop(win, 0.94f, 0L, 250L);
    }

    /** Shrinks a converted app window into a draggable bubble; tap the bubble to restore it. */
    private void minimizeToBubble(Window record) {
        cancelBoundsAnimation(record);
        if (record.bubble != null) return;
        final int bubbleSize = px(54);
        FrameLayout bubble = new FrameLayout(context);
        bubble.setBackground(NovaTheme.pill(context, 27, 0xE6222F45, 0x66D7E8FF));
        bubble.setElevation(px(18));
        bubble.setContentDescription("Minimized NOVA window — tap to restore");
        ImageView icon = new ImageView(context);
        icon.setImageDrawable(record.appIcon);
        icon.setContentDescription(record.id);
        bubble.addView(icon, new FrameLayout.LayoutParams(px(34), px(34), Gravity.CENTER));
        int bx = clampBubble(record.x + record.w - bubbleSize, desktop.getWidth() - bubbleSize);
        int by = clampBubble(record.y, desktop.getHeight() - bubbleSize - px(70));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                bubbleSize, bubbleSize, Gravity.TOP | Gravity.LEFT);
        lp.leftMargin = bx;
        lp.topMargin = by;
        record.bubble = bubble;
        desktop.addView(bubble, lp);
        record.frame.setVisibility(GONE);
        record.frame.setAlpha(1f);
        record.frame.setTranslationY(0f);
        record.frame.setScaleX(1f);
        record.frame.setScaleY(1f);
        bubble.bringToFront();
        Motion.pop(bubble, 0.6f, 0L, 260L);
        bubble.setOnTouchListener((v, event) -> {
            FrameLayout.LayoutParams blp = (FrameLayout.LayoutParams) v.getLayoutParams();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    record.gx = (int) event.getRawX() - blp.leftMargin;
                    record.gy = (int) event.getRawY() - blp.topMargin;
                    record.gw = (int) event.getRawX();
                    record.gh = (int) event.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    blp.leftMargin = clampBubble((int) event.getRawX() - record.gx,
                            desktop.getWidth() - bubbleSize);
                    blp.topMargin = clampBubble((int) event.getRawY() - record.gy,
                            desktop.getHeight() - bubbleSize - px(70));
                    v.setLayoutParams(blp);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (Math.hypot(event.getRawX() - record.gw, event.getRawY() - record.gh) < px(12)) {
                        restoreFromBubble(record);
                    }
                    return true;
                default:
                    return true;
            }
        });
    }

    private int clampBubble(int value, int max) {
        return Math.max(0, Math.min(value, Math.max(0, max)));
    }

    private void restoreFromBubble(Window record) {
        if (record.bubble != null) {
            desktop.removeView(record.bubble);
            record.bubble = null;
        }
        record.frame.setVisibility(VISIBLE);
        focus(record);
        Motion.pop(record.frame, 0.9f, 0L, 240L);
    }

    private boolean drag(Window record, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelBoundsAnimation(record);
                focus(record);
                record.gx = (int) e.getRawX() - record.x;
                record.gy = (int) e.getRawY() - record.y;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (record.maximized) return true;
                record.x = (int) e.getRawX() - record.gx;
                record.y = (int) e.getRawY() - record.gy;
                clamp(record); applyBounds(record); return true;
            default: return true;
        }
    }

    private boolean resize(Window record, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelBoundsAnimation(record);
                focus(record);
                record.gx = (int) e.getRawX(); record.gy = (int) e.getRawY();
                record.gw = record.w; record.gh = record.h;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (record.maximized) return true;
                record.w = Math.max(px(260), record.gw + (int) e.getRawX() - record.gx);
                record.h = Math.max(px(200), record.gh + (int) e.getRawY() - record.gy);
                clamp(record); applyBounds(record); return true;
            default: return true;
        }
    }

    private void clamp(Window r) {
        int maxW = Math.max(px(260), desktop.getWidth() - px(8));
        int maxH = Math.max(px(200), desktop.getHeight() - px(8));
        r.w = Math.min(r.w, maxW); r.h = Math.min(r.h, maxH);
        r.x = Math.max(0, Math.min(r.x, desktop.getWidth() - r.w));
        r.y = Math.max(0, Math.min(r.y, desktop.getHeight() - px(46)));
    }

    private void applyBounds(Window r) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) r.frame.getLayoutParams();
        lp.width = r.w; lp.height = r.h; lp.leftMargin = r.x; lp.topMargin = r.y;
        r.frame.setLayoutParams(lp);
    }

    private void cancelBoundsAnimation(Window r) {
        ValueAnimator running = r.boundsAnimator;
        r.boundsAnimator = null;
        if (running != null) running.cancel();
    }

    private void animateBounds(Window r, int x, int y, int w, int h) {
        cancelBoundsAnimation(r);
        final int sx = r.x, sy = r.y, sw = r.w, sh = r.h;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            r.x = x; r.y = y; r.w = w; r.h = h;
            applyBounds(r);
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        r.boundsAnimator = animator;
        animator.setDuration(260L);
        animator.setInterpolator(new DecelerateInterpolator(1.6f));
        animator.addUpdateListener(value -> {
            float f = (float) value.getAnimatedValue();
            r.x = Math.round(sx + (x - sx) * f);
            r.y = Math.round(sy + (y - sy) * f);
            r.w = Math.round(sw + (w - sw) * f);
            r.h = Math.round(sh + (h - sh) * f);
            applyBounds(r);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (r.boundsAnimator != animator) return;
                r.x = x; r.y = y; r.w = w; r.h = h;
                applyBounds(r);
                r.boundsAnimator = null;
            }
        });
        animator.start();
    }

    private void maximize(Window r) {
        if (r.maximized) {
            r.maximized = false;
            animateBounds(r, r.oldX, r.oldY, r.oldW, r.oldH);
            return;
        }
        // remember the normal size in separate fields so dragging first never corrupts it
        r.oldX = r.x; r.oldY = r.y; r.oldW = r.w; r.oldH = r.h;
        r.maximized = true;
        animateBounds(r, 0, 0, desktop.getWidth(), desktop.getHeight());
    }

    private void buildToolBody(String id, FrameLayout body) {
        if ("notes".equals(id)) {
            EditText note = new EditText(context);
            note.setGravity(Gravity.TOP | Gravity.LEFT);
            note.setTextColor(TEXT); note.setHintTextColor(DIM);
            note.setHint("Write a note…"); note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            note.setPadding(px(14), px(12), px(14), px(34));
            note.setBackgroundColor(Color.TRANSPARENT);
            SharedPreferences prefs = context.getSharedPreferences("nova-mini-apps", Context.MODE_PRIVATE);
            note.setText(prefs.getString("note", ""));
            note.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int c, int f) {}
                public void onTextChanged(CharSequence s, int a, int b, int c) { prefs.edit().putString("note", s.toString()).apply(); }
                public void afterTextChanged(Editable e) {}
            });
            body.addView(note, new FrameLayout.LayoutParams(-1, -1));
        } else if ("calculator".equals(id)) {
            LinearLayout calc = new LinearLayout(context);
            calc.setOrientation(LinearLayout.VERTICAL); calc.setPadding(px(8), px(6), px(8), px(34));
            TextView display = text("0", 30, TEXT); display.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            display.setSingleLine(true);
            display.setPadding(px(10), 0, px(10), px(4));
            calc.addView(display, new LinearLayout.LayoutParams(-1, px(56)));
            String[][] rows = {
                    {"7", "8", "9", "÷"}, {"4", "5", "6", "×"}, {"1", "2", "3", "−"},
                    {"C", "0", "=", "+"}, {".", "⌫"}};
            StringBuilder expression = new StringBuilder();
            for (String[] keys : rows) {
                LinearLayout row = new LinearLayout(context); row.setGravity(Gravity.CENTER);
                for (String key : keys) {
                    boolean op = "÷×−+=".contains(key);
                    TextView b = text(key, 19, op ? ACCENT : TEXT); b.setGravity(Gravity.CENTER);
                    b.setBackground(shape(op ? 0x337AA2FF : CELL, 14, 0));
                    Motion.applyPress(b);
                    LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, -1, 4f / keys.length);
                    bp.setMargins(px(3), px(3), px(3), px(3)); row.addView(b, bp);
                    b.setOnClickListener(v -> {
                        if ("C".equals(key)) { expression.setLength(0); display.setText("0"); }
                        else if ("⌫".equals(key)) {
                            if (expression.length() > 0) expression.setLength(expression.length() - 1);
                            display.setText(expression.length() == 0 ? "0" : expression.toString());
                        }
                        else if ("=".equals(key)) {
                            String result = calculate(expression.toString());
                            display.setText(result); expression.setLength(0);
                            if (!"Error".equals(result)) expression.append(result);
                        }
                        else { expression.append(key); display.setText(expression.toString()); }
                    });
                }
                calc.addView(row, new LinearLayout.LayoutParams(-1, 0, 1f));
            }
            body.addView(calc, new FrameLayout.LayoutParams(-1, -1));
        } else if ("optimizer".equals(id)) {
            buildOptimizerBody(body);
        } else if ("timer".equals(id)) {
            buildTimerBody(body);
        } else {
            LinearLayout page = new LinearLayout(context);
            page.setOrientation(LinearLayout.VERTICAL); page.setPadding(px(16), px(14), px(16), px(40));
            if ("files".equals(id)) {
                TextView title = text("Sample files", 18, TEXT); title.setTypeface(Typeface.DEFAULT_BOLD); page.addView(title);
                for (String line : new String[]{"Documents", "Pictures", "Downloads", "README.txt"}) {
                    TextView item = text(line, 15, TEXT);
                    item.setPadding(px(12), px(10), px(12), px(10));
                    item.setBackground(shape(CELL, 12, 0));
                    LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, -2);
                    ip.topMargin = px(8);
                    page.addView(item, ip);
                }
                TextView note = text("Demo list only. It does not read phone storage.", 12, DIM);
                note.setPadding(0, px(12), 0, 0);
                page.addView(note);
            } else {
                TextView title = text("NOVA mini apps", 18, TEXT); title.setTypeface(Typeface.DEFAULT_BOLD); page.addView(title);
                TextView note = text("Move windows by dragging the title. Resize from the lower corner. These tools run inside NOVA. Long-press any app in the drawer and choose \u201cConvert to NOVA window\u201d to get a movable NOVA window for it; its Open floating button then requests a true Android freeform task. The Optimizer tool shows RAM and battery and tidies NOVA windows in one tap.", 14, DIM);
                note.setPadding(0, px(10), 0, 0); page.addView(note);
            }
            ScrollView scroll = new ScrollView(context); scroll.addView(page); body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        }
    }

    /** Timer mini app: presets drive the live timer chip in the Dynamic Island. */
    private void buildTimerBody(FrameLayout body) {
        ScrollView scroll = new ScrollView(context);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(16), px(14), px(16), px(44));
        body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        scroll.addView(page);

        TextView title = text("Timer", 18, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(title);

        TextView remaining = text("Not set", 34, TEXT);
        remaining.setTypeface(Typeface.DEFAULT_BOLD);
        remaining.setGravity(Gravity.CENTER);
        remaining.setPadding(0, px(16), 0, 0);
        page.addView(remaining);
        TextView pomoState = text("", 12, DIM);
        pomoState.setGravity(Gravity.CENTER);
        pomoState.setPadding(0, px(4), 0, 0);
        page.addView(pomoState);

        final Runnable[] tickHolder = new Runnable[1];
        LinearLayout presets = new LinearLayout(context);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams presetsLp = new LinearLayout.LayoutParams(-1, px(42));
        presetsLp.topMargin = px(16);
        page.addView(presets, presetsLp);
        for (int minutes : new int[]{1, 5, 10, 15, 25, 45}) {
            TextView preset = text(minutes + "m", 13, TEXT);
            preset.setGravity(Gravity.CENTER);
            preset.setBackground(shape(CELL, 12, 0));
            Motion.applyPress(preset);
            LinearLayout.LayoutParams presetLp = new LinearLayout.LayoutParams(0, -1, 1f);
            presetLp.setMargins(px(3), 0, px(3), 0);
            presets.addView(preset, presetLp);
            preset.setOnClickListener(v -> {
                DynamicIslandService.setTimer(context, minutes * 60000L);
                if (tickHolder[0] != null) tickHolder[0].run();
            });
        }

        TextView startPause = text("Start 5:00", 14, NovaTheme.BG);
        startPause.setTypeface(Typeface.DEFAULT_BOLD);
        startPause.setGravity(Gravity.CENTER);
        startPause.setBackground(shape(0xFF7AA2FF, 12, 0));
        Motion.applyPress(startPause);
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(-1, px(46));
        startLp.topMargin = px(12);
        page.addView(startPause, startLp);
        startPause.setOnClickListener(v -> {
            if (DynamicIslandService.timerRunning(context)) {
                DynamicIslandService.pauseTimer(context);
            } else if (DynamicIslandService.timerRemainingMs(context) > 0) {
                DynamicIslandService.resumeTimer(context);
            } else {
                DynamicIslandService.setTimer(context, 5 * 60000L);
            }
            if (tickHolder[0] != null) tickHolder[0].run();
        });

        TextView cancel = text("Cancel timer", 13, TEXT);
        cancel.setGravity(Gravity.CENTER);
        cancel.setBackground(shape(CELL, 12, 0));
        Motion.applyPress(cancel);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, px(44));
        cancelLp.topMargin = px(10);
        page.addView(cancel, cancelLp);
        cancel.setOnClickListener(v -> {
            DynamicIslandService.cancelPomodoro(context);
            if (tickHolder[0] != null) tickHolder[0].run();
        });

        TextView pomodoro = text("Start Pomodoro 25/5", 13, ACCENT);
        pomodoro.setGravity(Gravity.CENTER);
        pomodoro.setBackground(shape(0x337AA2FF, 12, 0));
        Motion.applyPress(pomodoro);
        LinearLayout.LayoutParams pomoLp = new LinearLayout.LayoutParams(-1, px(44));
        pomoLp.topMargin = px(10);
        page.addView(pomodoro, pomoLp);
        pomodoro.setOnClickListener(v -> {
            DynamicIslandService.startPomodoro(context);
            if (tickHolder[0] != null) tickHolder[0].run();
        });

        TextView note = text("While a timer runs it also shows live in the Dynamic Island — tap the island, then its pause button, to pause it from anywhere. Finishing vibrates once.", 12, DIM);
        note.setPadding(0, px(14), 0, 0);
        page.addView(note);

        tickHolder[0] = () -> {
            if (!remaining.isAttachedToWindow()) return;
            String label = DynamicIslandService.timerLabel(context);
            remaining.setText(label.isEmpty() ? "Not set" : label);
            pomoState.setText(DynamicIslandService.pomodoroLabel(context));
            startPause.setText(DynamicIslandService.timerRunning(context) ? "Pause"
                    : DynamicIslandService.timerRemainingMs(context) > 0 ? "Resume" : "Start 5:00");
            remaining.postDelayed(tickHolder[0], 250L);
        };
        remaining.post(tickHolder[0]);
    }

    /** Optimizer mini app: honest status plus one-tap tidy actions NOVA can actually perform. */
    private void buildOptimizerBody(FrameLayout body) {
        ScrollView scroll = new ScrollView(context);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(16), px(14), px(16), px(44));
        body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        scroll.addView(page);

        TextView title = text("Optimizer", 18, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(title);

        TextView ram = text("", 14, TEXT);
        ram.setPadding(0, px(12), 0, 0);
        page.addView(ram);
        TextView battery = text("", 13, DIM);
        battery.setPadding(0, px(4), 0, 0);
        page.addView(battery);
        TextView batteryHealth = text("", 13, DIM);
        batteryHealth.setPadding(0, px(4), 0, 0);
        page.addView(batteryHealth);
        TextView timeoutState = text("", 13, DIM);
        timeoutState.setPadding(0, px(4), 0, 0);
        page.addView(timeoutState);

        Runnable refreshStats = () -> {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(info);
                ram.setText(String.format(Locale.US, "Available RAM %,d MB of %,d MB",
                        info.availMem / (1024 * 1024), info.totalMem / (1024 * 1024)));
            }
            Intent sticky = context.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky != null) {
                int level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
                battery.setText(level >= 0
                        ? "Battery " + Math.round(level * 100f / Math.max(1, scale)) + "%"
                                + (charging ? " · charging" : " · unplugged")
                        : "Battery level unavailable");
                int health = sticky.getIntExtra(BatteryManager.EXTRA_HEALTH,
                        BatteryManager.BATTERY_HEALTH_UNKNOWN);
                String healthText;
                switch (health) {
                    case BatteryManager.BATTERY_HEALTH_GOOD: healthText = "Good"; break;
                    case BatteryManager.BATTERY_HEALTH_OVERHEAT: healthText = "Overheating"; break;
                    case BatteryManager.BATTERY_HEALTH_DEAD: healthText = "Dead"; break;
                    case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: healthText = "Over voltage"; break;
                    case BatteryManager.BATTERY_HEALTH_COLD: healthText = "Too cold"; break;
                    case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE: healthText = "Fault"; break;
                    default: healthText = "Unknown"; break;
                }
                float tempC = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
                float volts = sticky.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000f;
                batteryHealth.setText(String.format(Locale.US,
                        "Health %s · %.1f\u00b0C · %.2f V", healthText, tempC, volts));
            }
            try {
                int timeout = Settings.System.getInt(context.getContentResolver(),
                        Settings.System.SCREEN_OFF_TIMEOUT, 60000);
                timeoutState.setText(timeout <= 30000
                        ? "Screen timeout: 30 seconds (Optimizer saver on)"
                        : "Screen timeout: " + (timeout / 1000) + " seconds");
            } catch (RuntimeException ignored) { }
        };
        refreshStats.run();

        TextView boost = text("Boost now", 14, NovaTheme.BG);
        boost.setTypeface(Typeface.DEFAULT_BOLD);
        boost.setGravity(Gravity.CENTER);
        boost.setBackground(shape(0xFF7AA2FF, 12, 0));
        Motion.applyPress(boost);
        LinearLayout.LayoutParams boostLp = new LinearLayout.LayoutParams(-1, px(46));
        boostLp.topMargin = px(16);
        page.addView(boost, boostLp);
        boost.setOnClickListener(v -> {
            for (String key : new ArrayList<>(windows.keySet())) {
                if (!"optimizer".equals(key)) {
                    Window other = windows.remove(key);
                    if (other != null) desktop.removeView(other.frame);
                }
            }
            Runtime.getRuntime().gc();
            SharedPreferences islandPrefs = context.getSharedPreferences(
                    IslandOverlayService.PREFS, Context.MODE_PRIVATE);
            if (islandPrefs.getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false)
                    && Settings.canDrawOverlays(context)) {
                IslandOverlayService.stop(context);
                IslandOverlayService.start(context);
            }
            refreshStats.run();
            Toast.makeText(context, "NOVA tidied — other windows closed, island refreshed",
                    Toast.LENGTH_SHORT).show();
        });

        TextView saver = text("Battery saver settings", 13, TEXT);
        saver.setGravity(Gravity.CENTER);
        saver.setBackground(shape(CELL, 12, 0));
        Motion.applyPress(saver);
        LinearLayout.LayoutParams saverLp = new LinearLayout.LayoutParams(-1, px(44));
        saverLp.topMargin = px(10);
        page.addView(saver, saverLp);
        saver.setOnClickListener(v -> {
            try {
                context.startActivity(new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS));
            } catch (RuntimeException ex) {
                try {
                    context.startActivity(new Intent(Settings.ACTION_SETTINGS));
                } catch (RuntimeException ignored) { }
            }
        });

        TextView timeoutBtn = text("Toggle 30-second screen timeout", 13, TEXT);
        timeoutBtn.setGravity(Gravity.CENTER);
        timeoutBtn.setBackground(shape(CELL, 12, 0));
        Motion.applyPress(timeoutBtn);
        LinearLayout.LayoutParams timeoutLp = new LinearLayout.LayoutParams(-1, px(44));
        timeoutLp.topMargin = px(10);
        page.addView(timeoutBtn, timeoutLp);
        timeoutBtn.setOnClickListener(v -> {
            SharedPreferences prefs = context.getSharedPreferences(
                    "nova-mini-apps", Context.MODE_PRIVATE);
            if (!Settings.System.canWrite(context)) {
                Toast.makeText(context, "Allow NOVA to modify system settings first",
                        Toast.LENGTH_SHORT).show();
                try {
                    context.startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            Uri.fromParts("package", context.getPackageName(), null)));
                } catch (RuntimeException ignored) { }
                return;
            }
            try {
                int current = Settings.System.getInt(context.getContentResolver(),
                        Settings.System.SCREEN_OFF_TIMEOUT, 60000);
                if (current <= 30000) {
                    int previous = prefs.getInt("optimizer_timeout", 60000);
                    Settings.System.putInt(context.getContentResolver(),
                            Settings.System.SCREEN_OFF_TIMEOUT, previous);
                    Toast.makeText(context, "Screen timeout restored", Toast.LENGTH_SHORT).show();
                } else {
                    prefs.edit().putInt("optimizer_timeout", current).apply();
                    Settings.System.putInt(context.getContentResolver(),
                            Settings.System.SCREEN_OFF_TIMEOUT, 30000);
                    Toast.makeText(context, "Screen will turn off after 30 seconds",
                            Toast.LENGTH_SHORT).show();
                }
            } catch (RuntimeException ex) {
                Toast.makeText(context, "Couldn't change screen timeout", Toast.LENGTH_SHORT).show();
            }
            refreshStats.run();
        });

        TextView note = text("Boost closes your other NOVA windows and refreshes the island service. Android does not let NOVA kill other apps or fake RAM gains, so the numbers above stay honest.", 12, DIM);
        note.setPadding(0, px(14), 0, 0);
        page.addView(note);
    }

    private String calculate(String value) {
        String expression = value.replace("−", "-").replace("×", "*").replace("÷", "/");
        int op = -1;
        for (int i = 1; i < expression.length(); i++) if ("+-*/".indexOf(expression.charAt(i)) >= 0) { op = i; break; }
        if (op < 1 || op >= expression.length() - 1) return "Error";
        try {
            double a = Double.parseDouble(expression.substring(0, op));
            double b = Double.parseDouble(expression.substring(op + 1));
            char c = expression.charAt(op);
            double n = c == '+' ? a + b : c == '-' ? a - b : c == '*' ? a * b : b == 0 ? Double.NaN : a / b;
            if (Double.isNaN(n) || Double.isInfinite(n)) return "Error";
            if (n == Math.rint(n) && Math.abs(n) < 1e15) return String.valueOf((long) n);   // "12" not "12.0"
            return String.valueOf(n);
        } catch (NumberFormatException ex) { return "Error"; }
    }
}

