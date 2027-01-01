package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.inputmethod.InputMethodManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NOVA's in-launcher workspace for the floating mini apps. Windows are real views with a
 * single glass surface, 44dp chrome, drag/resize/minimize/maximize and keyboard-aware bounds.
 */
final class NovaWorkspace extends FrameLayout {
    static final int REQUEST_PICK_FILE = 7201;

    private static final int TEXT = NovaTheme.TEXT;
    private static final int DIM = NovaTheme.DIM;
    private static final int ACCENT = NovaTheme.ACCENT;
    private static final int CELL = 0x20FFFFFF;

    private final Context context;
    private final Dp dp;
    private final boolean landscape;
    private final FrameLayout desktop;
    private final ScrollView welcome;
    private final Map<String, Window> windows = new LinkedHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private int z = 10;
    private LinearLayout picker;
    private boolean hiding;
    private MorphHooks morphHooks;
    private Runnable onHiddenListener;
    private Runnable windowsChangedListener;
    private View chromeTop;
    private View chromeDockWrap;
    private boolean bareMode;

    void setWindowsChangedListener(Runnable listener) { this.windowsChangedListener = listener; }

    private void notifyWindowsChanged() {
        updateTaskbar();
        if (suppressNotify) return;
        if (windowsChangedListener != null) windowsChangedListener.run();
    }

    private boolean suppressNotify;
    private Window activeWindow;
    private final Map<String, View> taskbarMarks = new LinkedHashMap<>();
    private final Map<String, View> taskbarButtons = new LinkedHashMap<>();

    /** Running marker under each taskbar icon; the focused app's marker is wide and amber. */
    private void updateTaskbar() {
        for (Map.Entry<String, View> e : taskbarMarks.entrySet()) {
            Window w = windows.get(e.getKey());
            View mark = e.getValue();
            View button = taskbarButtons.get(e.getKey());
            boolean running = w != null;
            boolean focused = running && w == activeWindow && w.bubble == null;
            mark.setVisibility(running ? VISIBLE : INVISIBLE);
            ViewGroup.LayoutParams lp = mark.getLayoutParams();
            int target = px(focused ? 16 : 6);
            if (lp != null && lp.width != target) {
                lp.width = target;
                mark.setLayoutParams(lp);
            }
            mark.setBackground(flatFill(focused ? NovaTheme.ACCENT : 0x99FFFFFF, 2));
            if (button != null) button.setBackground(flatFill(running ? 0x1FFFFFFF : 0x00000000, 8));
        }
    }

    private Drawable flatFill(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(radiusDp));
        return d;
    }

    /** Bare floating mode: no top bar / welcome chrome, just the windows
     *  plus the tools dock, so the nova tools appear on the floating surface. */
    void setBareMode(boolean bare) {
        bareMode = bare;
        if (chromeTop != null) chromeTop.setVisibility(bare ? GONE : VISIBLE);
        if (chromeDockWrap != null) chromeDockWrap.setVisibility(VISIBLE);
        if (bare) {
            if (welcome != null) {
                welcome.animate().cancel();
                welcome.setVisibility(GONE);
            }
        } else {
            showWelcomeIfEmpty();
        }
        notifyWindowsChanged();
    }

    boolean isBareMode() { return bareMode; }

    /** Screen rects of every touchable floating element (window frames + bubbles). */
    java.util.Map<String, Rect> floatTouchRects() {
        java.util.Map<String, Rect> out = new java.util.LinkedHashMap<>();
        int[] loc = new int[2];
        for (Window r : windows.values()) {
            if (r.bubble != null && r.bubble.getVisibility() == VISIBLE) {
                r.bubble.getLocationOnScreen(loc);
                out.put(r.id + "#bubble", new Rect(loc[0], loc[1],
                        loc[0] + r.bubble.getWidth(), loc[1] + r.bubble.getHeight()));
            } else if (r.frame.getVisibility() == VISIBLE) {
                r.frame.getLocationOnScreen(loc);
                out.put(r.id, new Rect(loc[0], loc[1],
                        loc[0] + r.frame.getWidth(), loc[1] + r.frame.getHeight()));
            }
        }
        if (chromeDockWrap != null && chromeDockWrap.getVisibility() == android.view.View.VISIBLE) {
            chromeDockWrap.getLocationOnScreen(loc);
            out.put("dock", new Rect(loc[0], loc[1],
                    loc[0] + chromeDockWrap.getWidth(), loc[1] + chromeDockWrap.getHeight()));
        }
        return out;
    }

    /** True when at least one tool window is open (frame visible or bubble shown). */
    boolean hasWindows() {
        for (Window r : windows.values()) {
            if (r.bubble != null && r.bubble.getVisibility() == VISIBLE) return true;
            if (r.frame.getVisibility() == VISIBLE) return true;
        }
        return false;
    }

    void setOnHiddenListener(Runnable listener) { this.onHiddenListener = listener; }

    private Drawable homeBackground;

    /** Show as the floating overlay surface (no island morph). The surface
     *  goes transparent so the app underneath shows around the windows. */
    void showInOverlay() {
        if (homeBackground == null) homeBackground = getBackground();
        setBackgroundColor(0x00000000);
        hiding = false;
        animate().cancel();
        setAlpha(1f);
        setTranslationY(0f);
        setScaleX(1f);
        setScaleY(1f);
        setVisibility(VISIBLE);
    }

    void launchTool(String id) { openTool(id); }

    /** Opens (or focuses) a tool window maximized to the desktop surface. */
    void openFullscreenTool(String id) {
        if (!validTool(id)) return;
        openTool(id);
        final Window r = windows.get(id);
        if (r == null) return;
        desktop.post(() -> {
            if (windows.get(id) != r || r.maximized) return;
            r.oldX = r.x;
            r.oldY = r.y;
            r.oldW = r.w;
            r.oldH = r.h;
            r.maximized = true;
            r.x = 0;
            r.y = 0;
            r.w = Math.max(pxc(260, 180), desktop.getWidth());
            r.h = Math.max(pxc(220, 140), getHeight());
            clamp(r);
            applyBounds(r);
        });
    }

    void restoreHomeBackground() {
        if (homeBackground != null) setBackground(homeBackground);
    }

    interface Dp { int px(int value); }

    /** Island morph bridge: return true when the host island takes over the transition. */
    interface MorphHooks {
        boolean tryShowMorph();
        boolean tryHideMorph();
    }

    void setMorphHooks(MorphHooks hooks) { this.morphHooks = hooks; }

    /** Morph show stage 1: visible but fully transparent, ready to crossfade in. */
    void prepareMorphShow() {
        hiding = false;
        animate().cancel();
        setAlpha(0f);
        setTranslationY(0f);
        setScaleX(1f);
        setScaleY(1f);
        setVisibility(VISIBLE);
        bringToFront();
    }

    void resetAfterMorphHide() {
        hiding = false;
        animate().cancel();
        setVisibility(GONE);
        setAlpha(1f);
        setTranslationY(0f);
        setScaleX(1f);
        setScaleY(1f);
        if (onHiddenListener != null) onHiddenListener.run();
    }

    private static final class Window {
        final String id;
        final FrameLayout frame;
        final View content;
        final Drawable icon;
        final int iconRes;
        int x, y, w, h, oldX, oldY, oldW, oldH;
        int gx, gy, gw, gh, sx, sy;
        boolean maximized;
        boolean moved;
        long lastTap;
        View bubble;
        View titlebar;
        TextView titleView;
        ImageView maxButton;
        GradientDrawable frameBg;
        GradientDrawable titleBg;
        ValueAnimator boundsAnim;

        Window(String id, FrameLayout frame, View content, Drawable icon, int iconRes,
               int x, int y, int w, int h) {
            this.id = id;
            this.frame = frame;
            this.content = content;
            this.icon = icon;
            this.iconRes = iconRes;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    NovaWorkspace(Context context, Dp dp) {
        super(context);
        this.context = context;
        this.dp = dp;
        this.landscape = context.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        setVisibility(GONE);
        setBackgroundResource(R.drawable.nova_wallpaper);
        setFocusableInTouchMode(false);
        setClipChildren(false);

        LinearLayout shell = new LinearLayout(context);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setPadding(0, pxc(50, 16), 0, 0);
        addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(pxc(12, 8), px(2), pxc(6, 4), px(2));
        top.setBackground(flatFill(0xE60E0F12, 0));
        top.setElevation(px(6));

        ImageView mark = new ImageView(context);
        mark.setImageResource(R.drawable.ic_tools);
        mark.setContentDescription("NOVA tools");
        mark.setPadding(pxc(7, 5), pxc(7, 5), pxc(7, 5), pxc(7, 5));
        top.addView(mark, new LinearLayout.LayoutParams(pxc(26, 24), pxc(26, 24)));

        LinearLayout brandBox = new LinearLayout(context);
        brandBox.setOrientation(LinearLayout.VERTICAL);
        TextView brand = text("NOVA tools", landscape ? 11.5f : 12.5f, TEXT);
        brand.setTypeface(NovaType.strong());
        brand.setLetterSpacing(0.01f);
        brandBox.addView(brand);
        TextView sub = text("Floating mini apps", landscape ? 8.5f : 10f, DIM);
        brandBox.addView(sub);
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        brandLp.leftMargin = px(3);
        top.addView(brandBox, brandLp);

        TextClock clock = new TextClock(context);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(TEXT);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, landscape ? 10.5f : 11.5f);
        top.addView(clock);

        ImageView close = chromeButton(R.drawable.ic_win_close, "Return to home screen");
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                pxc(30, 28), pxc(30, 28));
        closeLp.leftMargin = px(2);
        top.addView(close, closeLp);
        close.setOnClickListener(v -> hideWorkspace());
        chromeTop = top;
        shell.addView(top);

        desktop = new FrameLayout(context);
        shell.addView(desktop, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        desktop.addOnLayoutChangeListener((v, left, topValue, right, bottom,
                                           oldLeft, oldTop, oldRight, oldBottom) -> {
            clampAll();
        });

        welcome = buildWelcome();
        desktop.addView(welcome, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout dockWrap = new LinearLayout(context);
        chromeDockWrap = dockWrap;
        dockWrap.setPadding(pxc(8, 5), px(3), pxc(8, 5), pxc(5, 3));
        shell.addView(dockWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pxc(52, 40)));

        HorizontalScrollView scroller = new HorizontalScrollView(context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setFillViewport(true);
        scroller.setBackground(flatFill(0xE60E0F12, 10));
        LinearLayout dock = new LinearLayout(context);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(px(5), px(4), px(5), px(4));
        scroller.addView(dock, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addDock(dock, "Apps", R.drawable.ic_launcher_grid, "apps", this::togglePicker);
        addDock(dock, "Notes", R.drawable.ic_app_notes, "notes", () -> openTool("notes"));
        addDock(dock, "Calc", R.drawable.ic_app_calc, "calculator", () -> openTool("calculator"));
        addDock(dock, "Files", R.drawable.ic_app_files, "files", () -> openTool("files"));
        addDock(dock, "Optimizer", R.drawable.ic_app_optimizer, "optimizer",
                () -> openTool("optimizer"));
        addDock(dock, "Clock", R.drawable.ic_timer, "timer", () -> openTool("timer"));
        addDock(dock, "Help", R.drawable.ic_app_help, "help", () -> openTool("help"));
        addDock(dock, "Search", R.drawable.ic_search, "search", () -> openTool("search"));
        addDock(dock, "Diff", R.drawable.ic_tools, "diff", () -> openTool("diff"));
        addDock(dock, "Music", R.drawable.ic_note, "music", () -> openTool("music"));
        addDock(dock, "TabCast", R.drawable.ic_radio, "tabcast", () -> openTool("tabcast"));
        addDock(dock, "Clear", R.drawable.ic_win_close, "clear", this::closeAllWindows);
        dockWrap.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private int px(int value) {
        return dp.px(value);
    }

    /** Portrait size, or the smaller landscape value in desktop mode. */
    private int pxc(int portrait, int compact) {
        return px(landscape ? compact : portrait);
    }

    private TextView text(String value, float sizeSp, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        return view;
    }

    private ImageView chromeButton(int res, String description) {
        ImageView view = new ImageView(context);
        view.setImageResource(res);
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        view.setContentDescription(description);
        view.setPadding(px(10), px(10), px(10), px(10));
        view.setBackground(NovaTheme.pill(context, 14, 0x22FFFFFF, 0));
        Motion.applyPressSoft(view);
        return view;
    }

    private ScrollView buildWelcome() {
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(14), px(10), px(14), px(14));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout hero = new LinearLayout(context);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(px(20), px(18), px(20), px(18));
        hero.setBackground(NovaTheme.sheet(context, 26));
        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_tools);
        icon.setPadding(px(9), px(9), px(9), px(9));
        icon.setBackground(NovaTheme.pill(context, 22, NovaTheme.ACTIVE_SURFACE, 0));
        hero.addView(icon, new LinearLayout.LayoutParams(px(48), px(48)));
        TextView title = text("Your floating workspace", 22f, TEXT);
        title.setTypeface(NovaType.strong());
        title.setLetterSpacing(-0.02f);
        title.setPadding(0, px(12), 0, 0);
        hero.addView(title);
        TextView copy = text("Notes, numbers, files and a clock — as movable glass windows "
                + "that stay on top of NOVA. Everything saves on this phone.",
                13f, DIM);
        copy.setPadding(0, px(5), 0, 0);
        hero.addView(copy);

        LinearLayout quick = new LinearLayout(context);
        quick.setOrientation(LinearLayout.VERTICAL);
        quick.setPadding(0, px(14), 0, 0);
        hero.addView(quick);
        addQuickRow(quick, new String[][]{
                {"Notes", "notes", String.valueOf(R.drawable.ic_app_notes)},
                {"Calculator", "calculator", String.valueOf(R.drawable.ic_app_calc)}
        });
        addQuickRow(quick, new String[][]{
                {"Files", "files", String.valueOf(R.drawable.ic_app_files)},
                {"Optimizer", "optimizer", String.valueOf(R.drawable.ic_app_optimizer)}
        });
        addQuickRow(quick, new String[][]{
                {"Clock", "timer", String.valueOf(R.drawable.ic_timer)},
                {"Help", "help", String.valueOf(R.drawable.ic_app_help)}
        });
        addQuickRow(quick, new String[][]{
                {"Search", "search", String.valueOf(R.drawable.ic_search)},
                {"Diff", "diff", String.valueOf(R.drawable.ic_tools)}
        });
        addQuickRow(quick, new String[][]{
                {"Music", "music", String.valueOf(R.drawable.ic_note)},
                {"TabCast", "tabcast", String.valueOf(R.drawable.ic_radio)}
        });

        page.addView(hero);

        return scroll;
    }

    private void addQuickRow(LinearLayout parent, String[][] items) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        for (String[] item : items) {
            LinearLayout tile = new LinearLayout(context);
            tile.setOrientation(LinearLayout.HORIZONTAL);
            tile.setGravity(Gravity.CENTER_VERTICAL);
            tile.setPadding(px(10), px(9), px(10), px(9));
            tile.setBackground(NovaTheme.pill(context, 16, CELL, 0));
            ImageView icon = new ImageView(context);
            icon.setImageResource(Integer.parseInt(item[2]));
            tile.addView(icon, new LinearLayout.LayoutParams(px(22), px(22)));
            TextView label = text(item[0], 12.5f, TEXT);
            label.setTypeface(NovaType.strong());
            label.setPadding(px(8), 0, 0, 0);
            tile.addView(label);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(44), 1f);
            lp.setMargins(px(3), px(3), px(3), px(3));
            row.addView(tile, lp);
            Motion.applyPressSoft(tile);
            tile.setOnClickListener(v -> openTool(item[1]));
            Motion.revealRow(tile, parent.getChildCount() * 25L);
        }
        parent.addView(row);
    }

    private void addDock(LinearLayout dock, String label, int iconRes, String id, Runnable action) {
        LinearLayout button = new LinearLayout(context);
        button.setOrientation(LinearLayout.VERTICAL);
        button.setGravity(Gravity.CENTER);
        button.setBackground(flatFill(0x00000000, 8));
        ImageView icon = new ImageView(context);
        icon.setImageResource(iconRes);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.addView(icon, new LinearLayout.LayoutParams(pxc(20, 16), pxc(20, 16)));
        TextView name = text(label, landscape ? 7.5f : 9f, DIM);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setPadding(0, px(1), 0, 0);
        button.addView(name, new LinearLayout.LayoutParams(-2, -2));
        View mark = new View(context);
        mark.setVisibility(INVISIBLE);
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(px(6), px(2));
        markLp.topMargin = px(1);
        button.addView(mark, markLp);
        button.setContentDescription(label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                pxc(46, 36), pxc(42, 34));
        lp.leftMargin = px(2);
        lp.rightMargin = px(2);
        dock.addView(button, lp);
        taskbarMarks.put(id, mark);
        taskbarButtons.put(id, button);
        Motion.applyPressSoft(button);
        button.setOnClickListener(v -> {
            if ("apps".equals(id) || "clear".equals(id)) { action.run(); return; }
            Window w = windows.get(id);
            // Taskbar behaviour: click the focused app to minimize it, otherwise bring it up.
            if (w != null && w == activeWindow && w.bubble == null
                    && w.frame.getVisibility() == VISIBLE) {
                minimizeToBubble(w);
            } else {
                restore(id);
                action.run();
            }
        });
    }

    void showWorkspace() {
        if (morphHooks != null && morphHooks.tryShowMorph()) return;
        hiding = false;
        animate().cancel();
        setAlpha(1f);
        setTranslationY(0f);
        setScaleX(1f);
        setScaleY(1f);
        if (getVisibility() == VISIBLE) {
            bringToFront();
            return;
        }
        setVisibility(VISIBLE);
        bringToFront();
        Motion.enter(this, px(12), 0.99f, 0L, 250L);
    }

    void hideWorkspace() {
        closePicker();
        hideKeyboard();
        if (getVisibility() != VISIBLE) return;
        if (morphHooks != null && morphHooks.tryHideMorph()) return;
        hiding = true;
        Motion.exit(this, px(8), 0.99f, 170L, () -> {
            if (!hiding) return;
            setVisibility(GONE);
            setAlpha(1f);
            setTranslationY(0f);
            setScaleX(1f);
            setScaleY(1f);
            if (onHiddenListener != null) onHiddenListener.run();
        });
    }

    private void closePicker() {
        if (picker == null) return;
        LinearLayout old = picker;
        picker = null;
        Motion.exit(old, px(10), 0.985f, 150L, () -> removeView(old));
    }

    private void togglePicker() {
        if (picker != null) {
            closePicker();
            return;
        }
        picker = new LinearLayout(context);
        picker.setOrientation(LinearLayout.VERTICAL);
        picker.setPadding(px(14), px(14), px(14), px(10));
        picker.setBackground(NovaTheme.sheet(context, 24));
        picker.setElevation(px(18));
        picker.setClickable(true);
        TextView title = text("NOVA mini apps", 17f, TEXT);
        title.setTypeface(NovaType.strong());
        title.setPadding(px(4), 0, 0, px(7));
        picker.addView(title);
        Object[][] items = {
                {"Notes", "notes", R.drawable.ic_app_notes, "Create and edit notes"},
                {"Calculator", "calculator", R.drawable.ic_app_calc, "Precedence and decimals"},
                {"Files", "files", R.drawable.ic_app_files, "App storage and picked files"},
                {"Optimizer", "optimizer", R.drawable.ic_app_optimizer, "Device status and Shizuku"},
                {"Clock", "timer", R.drawable.ic_timer, "Timers, stopwatch, world clock"},
                {"NOVA Help", "help", R.drawable.ic_app_help, "Gestures and features"}
        };
        for (Object[] item : items) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(pxc(10, 7), pxc(8, 4), pxc(10, 7), pxc(8, 4));
            row.setBackground(NovaTheme.pill(context, 16, CELL, 0));
            ImageView icon = new ImageView(context);
            icon.setImageResource((Integer) item[2]);
            row.addView(icon, new LinearLayout.LayoutParams(pxc(22, 18), pxc(22, 18)));
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(px(12), 0, 0, 0);
            TextView label = text((String) item[0], 14f, TEXT);
            label.setTypeface(NovaType.strong());
            labels.addView(label);
            TextView detail = text((String) item[3], 10.5f, DIM);
            labels.addView(detail);
            row.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(text("›", 20f, DIM));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, pxc(42, 36));
            rowLp.bottomMargin = px(6);
            picker.addView(row, rowLp);
            final String toolId = (String) item[1];
            Motion.applyPressSoft(row);
            Motion.revealRow(row, Math.min(150L, picker.getChildCount() * 26L));
            row.setOnClickListener(v -> {
                closePicker();
                openTool(toolId);
            });
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        lp.leftMargin = px(12);
        lp.rightMargin = px(12);
        lp.bottomMargin = pxc(84, 52);
        FrostedGlass.capture(this);
        addView(picker, lp);
        picker.bringToFront();
        Motion.enter(picker, px(16), 0.99f, 0L, 230L);
    }

    private void restore(String id) {
        Window old = windows.get(id);
        if (old == null) return;
        if (old.bubble != null) {
            desktop.removeView(old.bubble);
            old.bubble = null;
        }
        if (old.frame.getVisibility() != VISIBLE) {
            old.frame.setVisibility(VISIBLE);
            old.frame.setAlpha(0f);
            old.frame.setScaleX(0.96f);
            old.frame.setScaleY(0.96f);
            old.frame.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(210L).setInterpolator(new DecelerateInterpolator(1.7f))
                    .start();
        }
        hideWelcome();
        focus(old);
        notifyWindowsChanged();
    }

    private void focus(Window window) {
        window.frame.bringToFront();
        window.frame.setElevation(px(++z));
        activeWindow = window;
        for (Window w : windows.values()) styleWindow(w);
        updateTaskbar();
    }

    /** Active windows get a brighter titlebar and full-strength title; maximized ones square off. */
    private void styleWindow(Window w) {
        boolean active = w == activeWindow;
        float r = w.maximized ? 0 : px(8);
        if (w.frameBg != null) w.frameBg.setCornerRadius(r);
        if (w.titleBg != null) {
            w.titleBg.setColor(active ? 0xFF252931 : 0xFF1C1E23);
            w.titleBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        }
        if (w.titleView != null) w.titleView.setTextColor(active ? TEXT : DIM);
        if (w.maxButton != null) {
            w.maxButton.setImageResource(w.maximized ? R.drawable.ic_win_restore
                    : R.drawable.ic_win_max);
            w.maxButton.setContentDescription((w.maximized ? "Restore " : "Maximize ") + w.id);
        }
    }

    private void openTool(String id) {
        if (!validTool(id)) return;
        if (windows.containsKey(id)) {
            restore(id);
            return;
        }
        String title;
        int iconRes;
        if ("notes".equals(id)) { title = "Notes"; iconRes = R.drawable.ic_app_notes; }
        else if ("calculator".equals(id)) { title = "Calculator"; iconRes = R.drawable.ic_app_calc; }
        else if ("files".equals(id)) { title = "Files"; iconRes = R.drawable.ic_app_files; }
        else if ("optimizer".equals(id)) { title = "Optimizer"; iconRes = R.drawable.ic_app_optimizer; }
        else if ("timer".equals(id)) { title = "Clock"; iconRes = R.drawable.ic_timer; }
        else if ("search".equals(id)) { title = "Search"; iconRes = R.drawable.ic_search; }
        else if ("diff".equals(id)) { title = "Diff"; iconRes = R.drawable.ic_tools; }
        else if ("music".equals(id)) { title = "Music"; iconRes = R.drawable.ic_note; }
        else if ("tabcast".equals(id)) { title = "TabCast"; iconRes = R.drawable.ic_radio; }
        else { title = "NOVA Help"; iconRes = R.drawable.ic_app_help; }

        View content;
        if ("notes".equals(id)) content = new NovaNotesPane(context);
        else if ("calculator".equals(id)) content = new NovaCalculatorPane(context);
        else if ("files".equals(id)) content = new NovaFilesPane(context);
        else if ("optimizer".equals(id)) {
            content = new NovaOptimizerPane(context, () -> closeOtherWindows("optimizer"));
        } else if ("timer".equals(id)) content = new NovaTimerPane(context);
        else if ("search".equals(id)) content = new NovaSearchPane(context);
        else if ("diff".equals(id)) content = new NovaDiffPane(context);
        else if ("music".equals(id)) content = new NovaMusicPane(context);
        else if ("tabcast".equals(id)) content = new NovaTabCastPane(context);
        else content = new NovaHelpPane(context);
        addWindow(id, title, null, iconRes, content, false);
    }

    private boolean validTool(String id) {
        return "notes".equals(id) || "calculator".equals(id) || "files".equals(id)
                || "optimizer".equals(id) || "timer".equals(id) || "help".equals(id)
                || "search".equals(id) || "diff".equals(id) || "music".equals(id)
                || "tabcast".equals(id);
    }

    void openAppWindow(String pkg, String label, Drawable icon,
                       Runnable openFloating, Runnable openNormal) {
        String id = "app:" + pkg;
        if (windows.containsKey(id)) {
            restore(id);
            return;
        }
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(pxc(18, 10), pxc(18, 8), pxc(18, 10), pxc(30, 12));
        ImageView big = new ImageView(context);
        big.setImageDrawable(icon);
        big.setContentDescription(label);
        body.addView(big, new LinearLayout.LayoutParams(pxc(64, 40), pxc(64, 40)));
        TextView name = text(label, 18f, TEXT);
        name.setTypeface(NovaType.strong());
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, px(10), 0, 0);
        body.addView(name);
        TextView packageName = text(pkg, 11f, DIM);
        packageName.setGravity(Gravity.CENTER);
        packageName.setPadding(0, px(3), 0, 0);
        body.addView(packageName);

        TextView floating = text("Open floating", 14f, NovaTheme.BG);
        floating.setTypeface(NovaType.strong());
        floating.setGravity(Gravity.CENTER);
        floating.setBackground(NovaTheme.pill(context, 16, NovaTheme.ACCENT, 0));
        Motion.applyPressSoft(floating);
        floating.setOnClickListener(v -> openFloating.run());
        LinearLayout.LayoutParams floatLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pxc(46, 34));
        floatLp.topMargin = pxc(20, 10);
        body.addView(floating, floatLp);

        TextView normal = text("Open normally", 14f, TEXT);
        normal.setGravity(Gravity.CENTER);
        normal.setBackground(NovaTheme.pill(context, 16, CELL, 0));
        Motion.applyPressSoft(normal);
        normal.setOnClickListener(v -> openNormal.run());
        LinearLayout.LayoutParams normalLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pxc(44, 32));
        normalLp.topMargin = px(6);
        body.addView(normal, normalLp);

        TextView hint = text("This is a NOVA identity window. Android does not let one app embed "
                + "another app's surface; “Open floating” asks Android (or Shizuku) for a real "
                + "freeform task.", 11.5f, DIM);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, px(14), 0, 0);
        body.addView(hint);
        addWindow(id, label, icon, 0, body, true);
    }

    private void addWindow(String id, String title, Drawable iconDrawable, int iconRes,
                           View content, boolean appWindow) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int desktopH = desktop.getHeight() > 0 ? desktop.getHeight() : dm.heightPixels - px(80);
        int width = landscape
                ? Math.max(px(320), Math.min(px(640), dm.widthPixels - px(32)))
                : Math.min(px(360), Math.max(px(280), dm.widthPixels - px(28)));
        int height = Math.min(landscape ? px(560) : px(430),
                Math.max(px(250), desktopH - px(12)));
        int offset = (windows.size() % 4) * pxc(18, 10);
        int x = px(10) + offset;
        int y = px(10) + offset;

        FrameLayout frame = new FrameLayout(context);
        GradientDrawable frameBg = new GradientDrawable();
        frameBg.setColor(0xFF15171B);
        frameBg.setCornerRadius(px(8));
        frame.setBackground(frameBg);
        frame.setElevation(px(++z));
        frame.setClipToOutline(true);

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        frame.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        int barH = pxc(34, 28);
        LinearLayout titlebar = new LinearLayout(context);
        titlebar.setGravity(Gravity.CENTER_VERTICAL);
        titlebar.setPadding(pxc(10, 8), 0, 0, 0);
        GradientDrawable titleBg = new GradientDrawable();
        titlebar.setBackground(titleBg);

        ImageView titleIcon = new ImageView(context);
        if (iconDrawable != null) titleIcon.setImageDrawable(iconDrawable);
        else if (iconRes != 0) titleIcon.setImageResource(iconRes);
        else titleIcon.setImageResource(R.drawable.ic_tools);
        titlebar.addView(titleIcon, new LinearLayout.LayoutParams(pxc(16, 13), pxc(16, 13)));
        TextView titleView = text(title, landscape ? 11f : 12f, TEXT);
        titleView.setTypeface(NovaType.medium());
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setGravity(Gravity.CENTER_VERTICAL);
        titleView.setPadding(px(8), 0, px(4), 0);
        titlebar.addView(titleView, new LinearLayout.LayoutParams(0, barH, 1f));

        int capW = pxc(44, 38);
        ImageView minimize = captionButton(R.drawable.ic_win_min, "Minimize " + title, false);
        ImageView maximize = captionButton(R.drawable.ic_win_max, "Maximize " + title, false);
        ImageView close = captionButton(R.drawable.ic_win_close, "Close " + title, true);
        titlebar.addView(minimize, new LinearLayout.LayoutParams(capW, barH));
        titlebar.addView(maximize, new LinearLayout.LayoutParams(capW, barH));
        titlebar.addView(close, new LinearLayout.LayoutParams(capW, barH));
        column.addView(titlebar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, barH));

        FrameLayout body = new FrameLayout(context);
        column.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        body.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        width = Math.min(width, Math.max(pxc(260, 200), dm.widthPixels - px(20)));
        final Window record = new Window(id, frame, content, iconDrawable, iconRes,
                x, y, width, height);
        record.titlebar = titlebar;
        record.titleView = titleView;
        record.maxButton = maximize;
        record.frameBg = frameBg;
        record.titleBg = titleBg;

        // Edge and corner resize handles (invisible), like a desktop window.
        int edge = pxc(12, 10);
        int corner = pxc(26, 22);
        addHandle(frame, record, RESIZE_RIGHT, edge, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.RIGHT, 0, barH, 0, corner);
        addHandle(frame, record, RESIZE_LEFT, edge, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.LEFT, 0, barH, 0, corner);
        addHandle(frame, record, RESIZE_BOTTOM, ViewGroup.LayoutParams.MATCH_PARENT, edge,
                Gravity.BOTTOM, corner, 0, corner, 0);
        addHandle(frame, record, RESIZE_BOTTOM | RESIZE_RIGHT, corner, corner,
                Gravity.BOTTOM | Gravity.RIGHT, 0, 0, 0, 0);
        addHandle(frame, record, RESIZE_BOTTOM | RESIZE_LEFT, corner, corner,
                Gravity.BOTTOM | Gravity.LEFT, 0, 0, 0, 0);

        windows.put(id, record);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                width, height, Gravity.TOP | Gravity.LEFT);
        lp.leftMargin = x;
        lp.topMargin = y;
        FrostedGlass.capture(this);
        desktop.addView(frame, lp);
        titlebar.setOnTouchListener((v, event) -> drag(record, event));
        minimize.setOnClickListener(v -> minimizeToBubble(record));
        maximize.setOnClickListener(v -> maximize(record));
        close.setOnClickListener(v -> closeWindow(record));
        frame.setOnClickListener(v -> focus(record));
        hideWelcome();
        focus(record);
        Motion.enter(frame, px(10), 0.94f, 0L, 240L);
        notifyWindowsChanged();
    }

    private static final int RESIZE_LEFT = 1;
    private static final int RESIZE_RIGHT = 2;
    private static final int RESIZE_BOTTOM = 4;

    private void addHandle(FrameLayout frame, Window record, int mask, int w, int h, int gravity,
                           int marginLeft, int marginTop, int marginRight, int marginBottom) {
        View handle = new View(context);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, gravity);
        lp.setMargins(marginLeft, marginTop, marginRight, marginBottom);
        handle.setOnTouchListener((v, event) -> resize(record, event, mask));
        frame.addView(handle, lp);
    }

    /** Flat rectangular caption button: tinted on press, red for close. */
    private ImageView captionButton(int res, String description, boolean danger) {
        ImageView view = new ImageView(context);
        view.setImageResource(res);
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        view.setContentDescription(description);
        view.setPadding(px(12), px(10), px(12), px(10));
        android.graphics.drawable.StateListDrawable states =
                new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},
                new android.graphics.drawable.ColorDrawable(danger ? 0xFFE5484D : 0x33FFFFFF));
        states.addState(new int[0], new android.graphics.drawable.ColorDrawable(0x00000000));
        view.setBackground(states);
        return view;
    }

    private void closeWindow(Window record) {
        if (record == null || windows.get(record.id) != record) return;
        hideKeyboardFor(record.frame);
        windows.remove(record.id);
        if (record.bubble != null) {
            desktop.removeView(record.bubble);
            record.bubble = null;
        }
        record.frame.animate().cancel();
        notifyWindowsChanged();
        Motion.exit(record.frame, px(8), 0.94f, 180L, () -> {
            if (record.frame.getParent() == desktop) desktop.removeView(record.frame);
            showWelcomeIfEmpty();
        });
        showWelcomeIfEmpty();
    }

    /** Closes every open window (the Clear dock button). */
    void closeAllWindows() {
        closeOtherWindows("");
    }

    private void closeOtherWindows(String keepId) {
        List<String> ids = new ArrayList<>(windows.keySet());
        for (String id : ids) {
            if (id.equals(keepId)) continue;
            Window window = windows.remove(id);
            if (window == null) continue;
            window.frame.animate().cancel();
            if (window.bubble != null) desktop.removeView(window.bubble);
            if (window.frame.getParent() == desktop) desktop.removeView(window.frame);
        }
        showWelcomeIfEmpty();
    }

    private void minimizeToBubble(Window record) {
        if (record == null || record.bubble != null) return;
        hideKeyboardFor(record.frame);
        int bubbleSize = pxc(54, 42);
        FrameLayout bubble = new FrameLayout(context);
        bubble.setBackground(NovaTheme.pill(context, 27, 0xE6222F45, 0));
        bubble.setElevation(px(20));
        bubble.setClickable(true);
        bubble.setContentDescription("Minimized " + record.id + " — tap to restore");
        ImageView icon = new ImageView(context);
        if (record.icon != null) icon.setImageDrawable(record.icon);
        else if (record.iconRes != 0) icon.setImageResource(record.iconRes);
        else icon.setImageResource(R.drawable.ic_tools);
        bubble.addView(icon, new FrameLayout.LayoutParams(
                pxc(32, 24), pxc(32, 24), Gravity.CENTER));
        int width = Math.max(desktop.getWidth(), px(260));
        int height = Math.max(desktop.getHeight(), px(260));
        int bx = Math.max(0, Math.min(record.x + record.w - bubbleSize, width - bubbleSize));
        int by = Math.max(0, Math.min(record.y, height - bubbleSize - px(12)));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                bubbleSize, bubbleSize, Gravity.TOP | Gravity.LEFT);
        lp.leftMargin = bx;
        lp.topMargin = by;
        record.bubble = bubble;
        desktop.addView(bubble, lp);
        record.frame.animate().cancel();
        Motion.exit(record.frame, px(6), 0.94f, 170L, () -> {
            record.frame.setVisibility(GONE);
            record.frame.setAlpha(1f);
            record.frame.setTranslationY(0f);
            record.frame.setScaleX(1f);
            record.frame.setScaleY(1f);
        });
        bubble.bringToFront();
        Motion.enter(bubble, px(6), 0.75f, 0L, 200L);
        bubble.setOnTouchListener((v, event) -> {
            FrameLayout.LayoutParams blp = (FrameLayout.LayoutParams) v.getLayoutParams();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (v.getParent() != null) {
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    record.gx = (int) event.getRawX() - blp.leftMargin;
                    record.gy = (int) event.getRawY() - blp.topMargin;
                    record.gw = (int) event.getRawX();
                    record.gh = (int) event.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    blp.leftMargin = clampBubble((int) event.getRawX() - record.gx,
                            width - bubbleSize);
                    blp.topMargin = clampBubble((int) event.getRawY() - record.gy,
                            height - bubbleSize - px(12));
                    v.setLayoutParams(blp);
                    notifyWindowsChanged();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (Math.hypot(event.getRawX() - record.gw,
                            event.getRawY() - record.gh) < px(12)) {
                        restore(record.id);
                    }
                    return true;
                default:
                    return true;
            }
        });
        updateToolsTopBar();
        notifyWindowsChanged();
        showWelcomeIfEmpty();
        // Touch rects sync from laid-out sizes; re-notify after layout so a
        // fresh bubble (0x0 during this same frame) still gets its touch window.
        bubble.post(() -> notifyWindowsChanged());
    }

    private int clampBubble(int value, int max) {
        return Math.max(0, Math.min(value, Math.max(0, max)));
    }

    private android.view.VelocityTracker dragTracker;
    private long animDurationMs;

    private boolean drag(Window record, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                focus(record);
                record.moved = false;
                record.gx = (int) event.getRawX() - record.x;
                record.gy = (int) event.getRawY() - record.y;
                record.sx = (int) event.getRawX();
                record.sy = (int) event.getRawY();
                if (dragTracker == null) dragTracker = android.view.VelocityTracker.obtain();
                dragTracker.clear();
                dragTracker.addMovement(event);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragTracker != null) dragTracker.addMovement(event);
                if (!record.moved && Math.hypot(event.getRawX() - record.sx,
                        event.getRawY() - record.sy) < px(6)) {
                    return true;
                }
                record.moved = true;
                if (record.maximized) {
                    // Dragging a maximized or snapped window pulls it back to its old size.
                    record.maximized = false;
                    record.w = record.oldW;
                    record.h = record.oldH;
                    record.gx = record.w / 2;
                    record.gy = px(12);
                    styleWindow(record);
                }
                record.x = (int) event.getRawX() - record.gx;
                record.y = (int) event.getRawY() - record.gy;
                clamp(record);
                applyBounds(record);
                return true;
            case MotionEvent.ACTION_UP: {
                if (!record.moved) {
                    long now = event.getEventTime();
                    if (now - record.lastTap < 320L) {
                        record.lastTap = 0L;
                        maximize(record);
                    } else {
                        record.lastTap = now;
                    }
                    return true;
                }
                int[] loc = new int[2];
                desktop.getLocationOnScreen(loc);
                float rx = event.getRawX() - loc[0];
                float ry = event.getRawY() - loc[1];
                float velX = 0f, velY = 0f;
                if (dragTracker != null) {
                    dragTracker.computeCurrentVelocity(1000);
                    velX = dragTracker.getXVelocity();
                    velY = dragTracker.getYVelocity();
                    dragTracker.recycle();
                    dragTracker = null;
                }
                float dragVel = (float) Math.hypot(velX, velY) / Math.max(1, desktop.getWidth());
                animDurationMs = Motion.settleMs(0.55f, dragVel);
                if (ry < px(14) || velY < -1400f) maximize(record);
                else if (rx < px(10) || velX < -1400f) snapHalf(record, true);
                else if (rx > desktop.getWidth() - px(10) || velX > 1400f) snapHalf(record, false);
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return true;
        }
    }

    private boolean resize(Window record, MotionEvent event, int mask) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                focus(record);
                record.sx = (int) event.getRawX();
                record.sy = (int) event.getRawY();
                record.gx = record.x;
                record.gy = record.y;
                record.gw = record.w;
                record.gh = record.h;
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (record.maximized) return true;
                int dx = (int) event.getRawX() - record.sx;
                int dy = (int) event.getRawY() - record.sy;
                int minW = pxc(260, 180);
                int minH = pxc(220, 140);
                int w = record.gw;
                int h = record.gh;
                int x = record.gx;
                if ((mask & RESIZE_RIGHT) != 0) w = Math.max(minW, record.gw + dx);
                if ((mask & RESIZE_LEFT) != 0) {
                    w = Math.max(minW, record.gw - dx);
                    x = record.gx + (record.gw - w);
                }
                if ((mask & RESIZE_BOTTOM) != 0) h = Math.max(minH, record.gh + dy);
                record.w = w;
                record.h = h;
                record.x = x;
                clamp(record);
                applyBounds(record);
                return true;
            }
            default:
                return true;
        }
    }

    private void clampAll() {
        if (desktop.getWidth() <= 0 || desktop.getHeight() <= 0) return;
        for (Window window : windows.values()) {
            if (window.bubble == null) {
                clamp(window);
                applyBounds(window);
            }
        }
        notifyWindowsChanged();
    }

    private void clamp(Window window) {
        int maxW = Math.max(pxc(260, 180), desktop.getWidth() - px(8));
        int maxH = Math.max(pxc(220, 140), desktop.getHeight() - px(8));
        window.w = Math.min(window.w, maxW);
        window.h = Math.min(window.h, maxH);
        window.x = Math.max(0, Math.min(window.x, Math.max(0, desktop.getWidth() - window.w)));
        window.y = Math.max(0, Math.min(window.y, Math.max(0, desktop.getHeight() - window.h)));
    }

    private void applyBounds(Window window) {
        ViewGroup.LayoutParams params = window.frame.getLayoutParams();
        if (!(params instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) params;
        lp.width = window.w;
        lp.height = window.h;
        lp.leftMargin = window.x;
        lp.topMargin = window.y;
        window.frame.setLayoutParams(lp);
        notifyWindowsChanged();
        updateToolsTopBar();
    }

    /** Fills the desktop (or restores the previous size) with a short animated resize. */
    /** Hides the tools top bar while a maximized window is on screen (bare
     *  mode always hides it), so maximize really fills the display. */
    private void updateToolsTopBar() {
        if (chromeTop == null) return;
        boolean anyMaximized = false;
        for (Window w : windows.values()) {
            if (w.maximized && w.bubble == null && w.frame.getVisibility() == VISIBLE) {
                anyMaximized = true;
                break;
            }
        }
        int want = (bareMode || anyMaximized) ? GONE : VISIBLE;
        if (chromeTop.getVisibility() != want) chromeTop.setVisibility(want);
    }

    private void maximize(Window window) {
        final int fromX = window.x, fromY = window.y, fromW = window.w, fromH = window.h;
        int toX, toY, toW, toH;
        if (window.maximized) {
            window.maximized = false;
            styleWindow(window);
            animateBounds(window, window.oldX, window.oldY, window.oldW, window.oldH);
        } else {
            window.oldX = window.x;
            window.oldY = window.y;
            window.oldW = window.w;
            window.oldH = window.h;
            window.maximized = true;
            styleWindow(window);
            animateBounds(window, 0, 0, Math.max(pxc(260, 180), desktop.getWidth()),
                    Math.max(pxc(220, 140), getHeight()));
        }
        focus(window);
    }

    /** Snaps to the left or right half of the desktop. */
    private void snapHalf(Window window, boolean left) {
        if (!window.maximized) {
            window.oldX = window.x;
            window.oldY = window.y;
            window.oldW = window.w;
            window.oldH = window.h;
        }
        window.maximized = true;
        styleWindow(window);
        int half = Math.max(pxc(260, 180), desktop.getWidth() / 2);
        animateBounds(window, left ? 0 : desktop.getWidth() - half, 0, half,
                Math.max(pxc(220, 140), getHeight()));
    }

    private void animateBounds(Window window, int tx, int ty, int tw, int th) {
        if (window.boundsAnim != null) window.boundsAnim.cancel();
        final int fx = window.x, fy = window.y, fw = window.w, fh = window.h;
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        long dur = animDurationMs > 0 ? animDurationMs : Motion.scaledDuration(240L);
        animDurationMs = 0;
        animator.setDuration(dur);
        animator.setInterpolator(new DecelerateInterpolator(1.8f));
        suppressNotify = true;
        animator.addUpdateListener(a -> {
            float f = (Float) a.getAnimatedValue();
            window.x = fx + Math.round((tx - fx) * f);
            window.y = fy + Math.round((ty - fy) * f);
            window.w = fw + Math.round((tw - fw) * f);
            window.h = fh + Math.round((th - fh) * f);
            applyBounds(window);
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                suppressNotify = false;
                window.boundsAnim = null;
                window.x = tx;
                window.y = ty;
                window.w = tw;
                window.h = th;
                applyBounds(window);
            }
        });
        window.boundsAnim = animator;
        animator.start();
    }

    private void hideWelcome() {
        if (welcome.getVisibility() != VISIBLE) return;
        welcome.animate().cancel();
        welcome.animate().alpha(0f).setDuration(140L)
                .withEndAction(() -> welcome.setVisibility(GONE)).start();
    }

    private void showWelcomeIfEmpty() {
        if (bareMode || !windows.isEmpty()) return;
        welcome.animate().cancel();
        welcome.setVisibility(VISIBLE);
        welcome.setAlpha(0f);
        welcome.animate().alpha(1f).setDuration(180L).start();
    }

    private void hideKeyboardFor(View window) {
        View focused = findFocus();
        if (focused == null || !isInside(window, focused)) return;
        hideKeyboard();
    }

    private boolean isInside(View root, View child) {
        View current = child;
        while (current != null) {
            if (current == root) return true;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private void hideKeyboard() {
        View focused = findFocus();
        if (focused == null) return;
        InputMethodManager imm = (InputMethodManager) context.getSystemService(
                Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
        focused.clearFocus();
    }

    void onMusicPermission(boolean granted) {
        Window music = windows.get("music");
        if (music != null && music.content instanceof NovaMusicPane) {
            ((NovaMusicPane) music.content).onMusicPermission(granted);
        }
    }

    boolean onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        if (requestCode == NovaFilesPane.REQUEST_TREE) {
            if (resultCode == android.app.Activity.RESULT_OK && data != null && data.getData() != null) {
                Window files = windows.get("files");
                if (files != null && files.content instanceof NovaFilesPane) {
                    ((NovaFilesPane) files.content).onTreePicked(data.getData());
                } else {
                    NovaFilesPane.rememberTree(context, data.getData());
                }
            }
            return true;
        }
        if (requestCode != REQUEST_PICK_FILE || resultCode != android.app.Activity.RESULT_OK) {
            return false;
        }
        Uri uri = data == null ? null : data.getData();
        if (uri == null) return true;
        Window files = windows.get("files");
        if (files != null && files.content instanceof NovaFilesPane) {
            ((NovaFilesPane) files.content).onPicked(uri);
        } else {
            NovaFilesPane.rememberPick(context, uri);
            Toast.makeText(context, "File saved to Picked files. Open Files to see it.",
                    Toast.LENGTH_SHORT).show();
        }
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        main.removeCallbacksAndMessages(null);
        for (Window window : windows.values()) {
            window.frame.animate().cancel();
        }
        super.onDetachedFromWindow();
    }
}
