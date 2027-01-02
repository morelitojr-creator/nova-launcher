package com.novaos.launcher;

import android.graphics.RectF;
import android.graphics.Paint;
import android.graphics.Canvas;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.view.animation.DecelerateInterpolator;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * NOVA Quick Controls: the control center behind the home "Controls" dock button and the
 * swipe-down gesture. Every tile is wired to a real handler, and unsupported hardware is
 * labelled honestly instead of pretending to toggle.
 *
 * <p>Backed by: Android settings (brightness, rotation), AudioManager (volume), CameraManager
 * (torch), NavService accessibility actions (screenshot, power) and Shizuku shell access for
 * connectivity toggles the platform hides from ordinary apps. Without Shizuku those tiles
 * are explicit shortcuts to the matching system panel, never fake ON/OFF switches.</p>
 */
final class QuickControls {

    /** Island morph bridge: the host island expands into this panel and shrinks back. */
    interface MorphListener {
        /** Card measured at its natural rect (display coords); host island aligns to it. */
        void onSheetMeasured(Rect rect);
        /** Card is crossfading in now; host fades the island out underneath it. */
        void onCardShowing();
        /** Finger-scrubbed close progress 0..1; host reveals/morphs the island. */
        void onCloseScrub(float progress);
        /** Scrub released below threshold; host hides the island again. */
        void onCloseSpringBack();
        /** Card gone; host lands the island on its saved state. */
        void onClosed();
    }

    interface Actions {
        void openSettings(String action);
        void requestWriteSettings();
        void openNovaSettings();
        /** Opens the Optimizer as a floating window. */
        void openOptimizer();
        /** Let the activity react to the NOVA battery-saver profile changing. */
        void powerStateChanged();
        /** Starts a screen recording; the activity asks for mic access and projection consent. */
        void startScreenRecord(int audioMode);
    }

    // ---- shared state (also read by the island and by DynamicIslandService) ----
    static final String PREFS = "nova_launcher";
    static final String KEY_ORDER = "qc_order";
    static final String KEY_HIDDEN = "qc_hidden";
    static final String KEY_EXPANDED = "qc_expanded";
    static final String KEY_DND = "nova_dnd";
    static final String KEY_POWER_SAVER = "nova_battery_saver";
    static final String ACTION_STATE = "com.novaos.launcher.action.QC_STATE";

    // ---- tile ids ----
    static final String T_WIFI = "wifi";
    static final String T_BLUETOOTH = "bluetooth";
    static final String T_DATA = "data";
    static final String T_AIRPLANE = "airplane";
    static final String T_DARK = "dark";
    static final String T_DND = "dnd";
    static final String T_BATTERY = "battery";
    static final String T_ROTATE = "rotate";
    static final String T_AUTO_BRIGHTNESS = "auto_brightness";
    static final String T_FLASHLIGHT = "flashlight";
    static final String T_SCREENSHOT = "screenshot";
    static final String T_RECORD = "record";
    static final String T_POWER = "power";
    static final String T_NOTIFICATIONS = "notifications";
    static final String T_ISLAND = "island";
    static final String T_SETTINGS = "settings";
    static final String T_OPTIMIZER = "optimizer";
    static final String T_CLOCK = "clock";
    static final String T_TABCAST = "tabcast";
    static final String T_HOLD = "holdmenu";
    static final String T_NAMES = "appnames";
    static final String T_LOCK = "touchlock";

    private static final int COMPACT_TILES = 8;

    private static final class Tile {
        final String id;
        final String title;
        final int icon;

        Tile(String id, String title, int icon) {
            this.id = id;
            this.title = title;
            this.icon = icon;
        }
    }

    private static final Tile[] TILES = {
            new Tile(T_WIFI, "Wi-Fi", R.drawable.ic_wifi),
            new Tile(T_BLUETOOTH, "Bluetooth", R.drawable.ic_bluetooth),
            new Tile(T_DATA, "Mobile data", R.drawable.ic_data),
            new Tile(T_AIRPLANE, "Airplane", R.drawable.ic_airplane),
            new Tile(T_DARK, "Dark mode", R.drawable.ic_moon),
            new Tile(T_DND, "Do not disturb", R.drawable.ic_bell),
            new Tile(T_OPTIMIZER, "Optimizer", R.drawable.ic_app_optimizer),
            new Tile(T_BATTERY, "Battery saver", R.drawable.ic_battery),
            new Tile(T_ROTATE, "Auto-rotate", R.drawable.ic_rotate),
            new Tile(T_AUTO_BRIGHTNESS, "Auto brightness", R.drawable.ic_sun),
            new Tile(T_FLASHLIGHT, "Flashlight", R.drawable.ic_flashlight),
            new Tile(T_SCREENSHOT, "Screenshot", R.drawable.ic_capture),
            new Tile(T_RECORD, "Screen record", R.drawable.ic_record),
            new Tile(T_POWER, "Power menu", R.drawable.ic_power),
            new Tile(T_NOTIFICATIONS, "Notifications", R.drawable.ic_nav_controls),
            new Tile(T_ISLAND, "Dynamic Island", R.drawable.ic_sparkle),
            new Tile(T_SETTINGS, "NOVA settings", R.drawable.ic_settings),
            new Tile(T_CLOCK, "Date & time", R.drawable.ic_timer),
            new Tile(T_TABCAST, "TabCast", R.drawable.ic_radio),
            new Tile(T_HOLD, "Hold menu", R.drawable.ic_touch_lock),
            new Tile(T_NAMES, "App names", R.drawable.ic_note),
            new Tile(T_LOCK, "Touch lock", R.drawable.ic_touch_lock),
    };

    private final Activity activity;
    private final FrameLayout parent;
    private final Actions actions;
    private final Handler main = new Handler(Looper.getMainLooper());

    private FrameLayout panel;
    private ScrollView panelScroll;
    private LinearLayout panelCard;
    private ScrollView contentScroll;
    private LinearLayout content;
    private ImageView editBtn;
    private AnimatedSliderView brightness;
    private boolean sliderDragging;
    private ValueAnimator expandHeightAnim;
    private boolean swipeExpandEligible;
    private boolean swipeCollapseEligible;
    private long lastExpandUptime;
    private SeekBar volume;
    private TextView brightnessNote;
    private TextView volumeNote;
    private TextView shizukuNote;
    private boolean updatingSlider;

    private final List<String> order = new ArrayList<>();
    private final Set<String> hidden = new LinkedHashSet<>();
    private final Set<String> busy = new LinkedHashSet<>();
    private final java.util.Map<String, TextView> tileViews = new java.util.HashMap<>();
    private final java.util.ArrayList<View> tileCells = new java.util.ArrayList<>();
    private boolean expanded;
    private boolean editing;
    private boolean started;
    private Runnable onClose;
    private float swipeDownY;
    private boolean swipeTracking;
    private boolean swipeScrubbed;
    private float swipeProg;
    private MorphListener morphListener;
    private boolean morphOpenActive;
    private boolean morphPrepared;
    private boolean closeScrubbing;
    private boolean closeFinishing;
    private float closeProgress;
    private float flingVel;
    private float scrubVel;
    private float lastScrubP;
    private long lastScrubMs;
    private final Rect sheetRectNow = new Rect();
    private ColorDrawable panelBg;
    private ValueAnimator closeAnim;
    private ValueAnimator bgAnim;
    private boolean closeCompleted;
    /** Safety net for the slide-up close: if its animator is cancelled, the
     *  end action never runs and the host activity would stay alive but
     *  invisible over the home screen, eating every touch. */
    private final Runnable closeSafety = () -> {
        if (panel != null && panel.getVisibility() == View.VISIBLE) completeClose();
    };

    private CameraManager cam;
    private String torchId;
    private boolean torchOn;
    private final CameraManager.TorchCallback torchCb = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String id, boolean enabled) {
            if (id != null && id.equals(torchId)) {
                torchOn = enabled;
                refresh();
            }
        }
    };

    QuickControls(Activity activity, FrameLayout parent, Actions actions) {
        this.activity = activity;
        this.parent = parent;
        this.actions = actions;
    }

    // ------------------------------------------------------------------ state

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** NOVA Do-not-disturb: suppresses non-critical NOVA notification previews. */
    static boolean dnd(Context context) {
        return prefs(context).getBoolean(KEY_DND, false);
    }

    static void setDnd(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_DND, on).apply();
        DynamicIslandService.refreshNow();
        broadcastState(context);
    }

    /** NOVA battery-saver profile: fewer decorative animations, no glow, slower polling. */
    static boolean batterySaver(Context context) {
        return prefs(context).getBoolean(KEY_POWER_SAVER, false);
    }

    static void setBatterySaver(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_POWER_SAVER, on).apply();
        Motion.setPowerSaver(on);
        broadcastState(context);
    }

    private static void broadcastState(Context context) {
        Intent intent = new Intent(ACTION_STATE);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
    }

    private SharedPreferences navPrefs() {
        return activity.getSharedPreferences(NavService.PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------- build

    void build() {
        loadConfig();
        panel = new FrameLayout(activity);
        panelBg = new ColorDrawable(0x66000000);
        panel.setBackground(panelBg);
        panel.setVisibility(View.GONE);
        panel.setFitsSystemWindows(true);
        panel.setOnClickListener(v -> { if (android.os.SystemClock.uptimeMillis() - lastExpandUptime > 400L) close(); });

        panelScroll = new ScrollView(activity);
        panelScroll.setClipToPadding(false);
        panelScroll.setFillViewport(false);
        panelScroll.setOnClickListener(v -> { if (android.os.SystemClock.uptimeMillis() - lastExpandUptime > 400L) close(); }); // empty space around the card closes
        panel.addView(panelScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 0, 0, 0);
        panelScroll.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        panelCard = new LinearLayout(activity);
        panelCard.setOrientation(LinearLayout.VERTICAL);
        panelCard.setPadding(dp(14), dp(6), dp(14), dp(2));
        panelCard.setClickable(true);
        {
            // Opaque pill surface (proven fill in Setup rows): the previous
            // GradientDrawable could render transparent after setColor().
            boolean qcSolid = activity.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                    .getBoolean("qc_solid", false);
            android.graphics.drawable.GradientDrawable sheetBg = new android.graphics.drawable.GradientDrawable();
            sheetBg.setColor(qcSolid ? 0xFF1B1C20 : 0xB31B1C20);
            float r32 = dp(26);
            sheetBg.setCornerRadius(r32);
            panelCard.setBackground(sheetBg);
            panelCard.setMinimumHeight(activity.getResources().getDisplayMetrics().heightPixels / 4);
            panelCard.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
                if (morphOpenActive && panelCard.getAlpha() >= 1f) {
                    cacheSheetRect();
                    if (morphListener != null) morphListener.onSheetMeasured(sheetRectNow());
                }
            });
        }
        NovaTheme.elevate(panelCard, activity, 20);
        LinearLayout.LayoutParams cardLp;
        cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        // Floating card like the island: inset from the edges with a gap at the top.
        cardLp.setMargins(dp(12), dp(8), dp(12), 0);
        body.addView(panelCard, cardLp);

        panelCard.addView(buildHeader());

        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        // Landscape: the card wraps its content up to a cap, then the list scrolls inside it.
        contentScroll = isLandscape()
                ? new MaxHeightScrollView(activity, landscapeCardHeight() - dp(54))
                : new ScrollView(activity);
        contentScroll.setClipToPadding(false);
        contentScroll.setFillViewport(false);
        contentScroll.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (isLandscape()) {
            // The fixed-height card scrolls its contents internally.
            panelCard.addView(contentScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            panelCard.addView(contentScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        panelCard.addView(buildSwipeHandle());
        parent.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rebuildContent();
        refresh();
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), 0, 0, dp(4));

        LinearLayout titles = new LinearLayout(activity);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextClock clock = new TextClock(activity);
        clock.setFormat12Hour("EEE, MMM d · h:mm");
        clock.setFormat24Hour("EEE, MMM d · HH:mm");
        clock.setTextColor(NovaTheme.DIM);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        titles.addView(clock);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        editBtn = iconButton(R.drawable.ic_add, "Edit tiles", this::toggleEdit);
        header.addView(editBtn);
        header.addView(iconButton(R.drawable.ic_settings, "NOVA settings",
                () -> actions.openNovaSettings()));
        header.addView(iconButton(R.drawable.ic_win_close, "Close Quick Controls", this::close));
        return header;
    }

    /** Small grab pill at the card's foot: tap here closes the panel. */
    private View buildSwipeHandle() {
        FrameLayout handle = new FrameLayout(activity);
        handle.setClickable(true);
        handle.setContentDescription("Close Quick Controls");
        View pill = new View(activity);
        pill.setBackground(NovaTheme.pill(activity, 2, 0x4DFFFFFF, 0x00000000));
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                dp(36), dp(4), Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        pillLp.bottomMargin = dp(4);
        handle.addView(pill, pillLp);
        handle.setOnClickListener(v -> close());
        final android.view.VelocityTracker[] pillVt = {null};
        final float[] pillDownY = {0f};
        handle.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pillDownY[0] = e.getRawY();
                    if (pillVt[0] == null) pillVt[0] = android.view.VelocityTracker.obtain();
                    pillVt[0].clear();
                    pillVt[0].addMovement(e);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (pillVt[0] != null) pillVt[0].addMovement(e);
                    return false;
                case MotionEvent.ACTION_UP: {
                    if (pillVt[0] != null) {
                        pillVt[0].computeCurrentVelocity(1000);
                        float velY = pillVt[0].getYVelocity();
                        float dy = e.getRawY() - pillDownY[0];
                        pillVt[0].recycle();
                        pillVt[0] = null;
                        if (dy < -dp(24) || velY < -700f) {
                            int h = panelCard != null ? panelCard.getHeight() : 0;
                            flingVel = Math.abs(velY) / Math.max(1, h);
                            close();
                            return true;
                        }
                    }
                    return false;
                }
                case MotionEvent.ACTION_CANCEL:
                    if (pillVt[0] != null) {
                        pillVt[0].recycle();
                        pillVt[0] = null;
                    }
                    return false;
                default:
                    return false;
            }
        });
        handle.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(14)));
        return handle;
    }

    // ------------------------------------------------------------- panel views

    private void rebuildContent() {
        if (content == null) return;
        if (panelCard != null) panelCard.setAlpha(1f);
        content.removeAllViews();
        tileCells.clear();
        if (contentScroll != null) contentScroll.scrollTo(0, 0);
        if (editBtn != null) {
            editBtn.setImageResource(editing ? R.drawable.ic_check : R.drawable.ic_add);
            editBtn.setContentDescription(editing ? "Done editing" : "Edit tiles");
            editBtn.setVisibility(expanded || editing ? View.VISIBLE : View.GONE);
        }
        if (editing) {
            content.addView(buildEditor());
            return;
        }
        content.addView(buildTileGrid());
        content.addView(buildSliders());
        content.addView(buildExpandControl());
    }

    private LinearLayout buildTileGrid() {
        tileViews.clear();
        LinearLayout grid = new LinearLayout(activity);
        grid.setOrientation(LinearLayout.VERTICAL);

        List<String> visible = visibleOrder();
        int limit = expanded ? visible.size() : Math.min(COMPACT_TILES, visible.size());
        int columns = isLandscape() ? 8 : 4;
        LinearLayout row = null;
        for (int i = 0; i < limit; i++) {
            if (i % columns == 0) {
                row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            String id = visible.get(i);
            TextView tile = makeTile(id);
            tileViews.put(id, tile);
            FrameLayout cell = new FrameLayout(activity);
            int size = dp(isLandscape() ? 40 : 46);
            cell.addView(tile, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(0, dp(3), 0, dp(3));
            row.addView(cell, lp);
            tileCells.add(cell);
        }
        // Keep the last row's tiles the same width as every other row.
        if (row != null && limit % columns != 0) {
            for (int i = limit % columns; i < columns; i++) {
                row.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
            }
        }
        return grid;
    }

    private View buildExpandControl() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(0, dp(6), 0, dp(2));
        int extraCount = Math.max(0, visibleOrder().size() - COMPACT_TILES);
        if (extraCount == 0) return box;
        TextView button = chip(expanded ? "Less" : "More", this::toggleExpanded);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        button.setPadding(dp(18), dp(7), dp(18), dp(7));
        box.addView(button);
        return box;
    }

    private TextView makeTile(final String id) {
        TextView t = new TextView(activity);
        t.setTag(iconOf(id));
        t.setCompoundDrawablePadding(dp(2));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, 0);
        t.setCompoundDrawablePadding(0);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setTypeface(NovaType.strong());
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        Motion.applyPress(t);
        TouchFx.attach(t, NovaTheme.ACCENT);
        t.setOnClickListener(v -> runTile(id));
        t.setOnLongClickListener(v -> {
            if (editing) { toggleEdit(); return true; }
            showTileDetailFor(id);
            return true;
        });
        return t;
    }

    private LinearLayout buildSliders() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);

        brightnessNote = label("Brightness");
        brightness = new AnimatedSliderView(activity);
        brightness.setMax(245); // 10..255, never fully black
        brightness.setPadding(dp(20), dp(6), dp(20), dp(6));
        brightness.setListener(new AnimatedSliderView.Listener() {
            @Override public void onProgress(int progress, boolean fromUser) {
                if (Motion.potato()) return;
                if (fromUser) sliderDragging = true;
                if (!fromUser || updatingSlider) return;
                detent(brightness, progress, 245);
                setBrightnessValue(progress + 10, false);
            }
            @Override public void onStop() {
                sliderDragging = false;
                if (!setBrightnessValue(brightness.getProgress() + 10, true)) {
                    refreshBrightness();
                    actions.requestWriteSettings();
                } else {
                    refresh();
                }
            }
        });
        LinearLayout.LayoutParams briLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        briLp.topMargin = dp(2);
        column.addView(brightness, briLp);

        if (!expanded) {
            volume = null;
            volumeNote = null;
            shizukuNote = null;
            return column;
        }
        volumeNote = label("Volume");
        volume = new SeekBar(activity);
        tintSlider(volume);
        volume.setPadding(dp(8), dp(6), dp(8), dp(6));
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (Motion.potato()) return;
                if (fromUser) detent(bar, progress, Math.max(1, bar.getMax()));
                if (!fromUser) return;
                AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
                try {
                    if (am != null) am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                    if (volumeNote != null) volumeNote.setText("Volume · "
                            + Math.round(progress * 100f / Math.max(1, bar.getMax())) + "%");
                } catch (RuntimeException ex) {
                    toast("Can't change volume");
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { sliderDragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) { sliderDragging = false; }
        });
        column.addView(sliderRow(volumeNote, volume));

        shizukuNote = new TextView(activity);
        shizukuNote.setTextColor(NovaTheme.DIM);
        shizukuNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        shizukuNote.setPadding(dp(6), dp(4), dp(6), dp(2));
        shizukuNote.setOnClickListener(v -> openShizukuSetup());
        column.addView(shizukuNote);
        column.addView(buildAccentRow());
        return column;
    }

    private View buildAccentRow() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(6), 0, dp(6));
        for (final int color : NovaTheme.ACCENTS) {
            View dot = new View(activity);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(color);
            g.setStroke(dp(color == NovaTheme.ACCENT ? 2 : 1),
                    color == NovaTheme.ACCENT ? 0xFFFFFFFF : 0x55FFFFFF);
            dot.setBackground(g);
            dot.setContentDescription("Accent color");
            dot.setOnClickListener(v -> {
                NovaTheme.setAccent(activity, color);
                rebuildContent();
                refresh();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
            lp.setMargins(dp(6), 0, dp(6), 0);
            row.addView(dot, lp);
        }
        return row;
    }

    private TextView label(String text) {
        TextView label = new TextView(activity);
        label.setText(text);
        label.setTextColor(NovaTheme.DIM);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setPadding(dp(4), 0, dp(4), 0);
        return label;
    }

    /** One compact slider line: small label on the left, bar filling the rest. */
    private LinearLayout sliderRow(TextView name, SeekBar bar) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(3), dp(2), dp(3), 0);
        row.addView(name, new LinearLayout.LayoutParams(dp(96),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(bar, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** ScrollView that wraps its content up to a maximum height, then scrolls. */
    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeight;
        MaxHeightScrollView(Context context, int maxHeight) {
            super(context);
            this.maxHeight = maxHeight;
        }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
        }
    }

    // ------------------------------------------------------------------ editor

    private View buildEditor() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(2), dp(2), dp(2), dp(4));

        for (String id : order) box.addView(editorRow(id));

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        footer.setPadding(0, dp(8), 0, 0);
        footer.addView(chip("Restore defaults", this::restoreDefaults));
        footer.addView(chip("Done", this::toggleEdit));
        box.addView(footer);
        return box;
    }

    private View editorRow(final String id) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(5), dp(2), dp(5));

        ImageView icon = new ImageView(activity);
        icon.setImageResource(iconOf(id));
        icon.setColorFilter(hidden.contains(id) ? 0x669A9FA8 : NovaTheme.TEXT);
        row.addView(icon, new LinearLayout.LayoutParams(dp(26), dp(26)));

        LinearLayout text = new LinearLayout(activity);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(dp(10), 0, 0, 0);
        TextView title = new TextView(activity);
        title.setText(titleOf(id));
        title.setTextColor(hidden.contains(id) ? 0x809A9FA8 : NovaTheme.TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        title.setTypeface(NovaType.strong());
        TextView sub = new TextView(activity);
        sub.setText(hidden.contains(id) ? "Hidden" : tileSub(id));
        sub.setTextColor(NovaTheme.DIM);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        text.addView(title);
        text.addView(sub);
        row.addView(text, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.addView(miniChip("↑", () -> moveTile(id, -1)));
        row.addView(miniChip("↓", () -> moveTile(id, 1)));
        row.addView(miniChip(hidden.contains(id) ? "Show" : "Hide", () -> toggleHidden(id)));
        return row;
    }

    private TextView miniChip(String text, Runnable action) {
        TextView chip = chip(text, action);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        chip.setPadding(dp(8), dp(5), dp(8), dp(5));
        return chip;
    }

    private void moveTile(String id, int direction) {
        int index = order.indexOf(id);
        int target = index + direction;
        if (index < 0 || target < 0 || target >= order.size()) return;
        order.remove(index);
        order.add(target, id);
        saveConfig();
        rebuildContent();
    }

    private void toggleHidden(String id) {
        if (!hidden.remove(id)) hidden.add(id);
        saveConfig();
        rebuildContent();
    }

    private void restoreDefaults() {
        order.clear();
        for (Tile tile : TILES) order.add(tile.id);
        hidden.clear();
        saveConfig();
        rebuildContent();
    }

    // --------------------------------------------------------------- lifecycle

    void open() {
        if (panel == null) return;
        morphOpenActive = false;
        closeProgress = 0f;
        closeScrubbing = false;
        animatePanelBgTo(0x99, 180L);
        loadConfig();
        editing = false;
        rebuildContent();
        refresh();
        boolean qcSolid = activity.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .getBoolean("qc_solid", false);
        if (panel.getVisibility() != View.VISIBLE && !qcSolid) FrostedGlass.capture(parent);
        panel.setVisibility(View.VISIBLE);
        panel.animate().cancel();
        panel.setAlpha(1f);
        panelCard.animate().cancel();
        panelCard.removeCallbacks(closeSafety);
        closeCompleted = false;
        panelCard.setAlpha(1f);
        float startOff = panelCard.getHeight() > 0
                ? -(panelCard.getHeight() + dp(14)) : -dp(360);
        panelCard.setTranslationY(startOff);
        panelCard.animate().translationY(0f).setDuration(180L)
                .setInterpolator(Motion.EASE_OUT).start();
        panelCard.post(this::cacheSheetRect);
        revealTiles(0, 90L);
    }

    /**
     * Icons come in one after another (a soft rise + scale) instead of arriving with the
     * card. {@code fromIndex} skips tiles that were already on screen.
     */
    private void revealTiles(int fromIndex, long startDelay) {
        if (!prefs(activity).getBoolean("liquid_fx", true)) {
            for (View cell : tileCells) {
                cell.animate().cancel();
                cell.setAlpha(1f);
                cell.setScaleX(1f);
                cell.setScaleY(1f);
                cell.setTranslationY(0f);
            }
            return;
        }
        for (int i = Math.max(0, fromIndex); i < tileCells.size(); i++) {
            View cell = tileCells.get(i);
            cell.animate().cancel();
            if (!ValueAnimator.areAnimatorsEnabled()) {
                cell.setAlpha(1f);
                continue;
            }
            cell.setAlpha(0f);
            cell.setScaleX(0.6f);
            cell.setScaleY(0.6f);
            cell.setTranslationY(dp(10));
            cell.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setStartDelay(startDelay + Math.min(i - Math.max(0, fromIndex), 10) * 34L)
                    .setDuration(300L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.7f))
                    .start();
        }
    }

    /** Finger-driven: icons follow how far the card is open (1 = fully there). */
    private void setTileReveal(float open) {
        float o = Math.max(0f, Math.min(1f, open));
        for (int i = 0; i < tileCells.size(); i++) {
            View cell = tileCells.get(i);
            cell.animate().cancel();
            float t = Math.max(0f, Math.min(1f, o * 1.5f - 0.5f + (i % 8) * -0.0f - i * 0.02f));
            cell.setAlpha(t);
            float sc = 0.6f + 0.4f * t;
            cell.setScaleX(sc);
            cell.setScaleY(sc);
            cell.setTranslationY(dp(10) * (1f - t));
        }
    }

    private void settleTiles() {
        for (View cell : tileCells) {
            cell.animate().cancel();
            cell.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setDuration(140L).start();
        }
    }

    void setOnClose(Runnable onClose) { this.onClose = onClose; }

    void setMorphListener(MorphListener listener) { this.morphListener = listener; }

    boolean isMorphOpen() { return morphOpenActive; }

    boolean isCloseScrubbing() { return closeScrubbing; }

    /** Natural card rect in display coordinates (valid after layout). */
    Rect sheetRectNow() { return new Rect(sheetRectNow); }

    private void cacheSheetRect() {
        if (panelCard == null || panelCard.getWidth() <= 0 || panelCard.getHeight() <= 0) return;
        int[] loc = new int[2];
        panelCard.getLocationOnScreen(loc);
        // Natural (rest) position: ignore the slide-in translation, otherwise a
        // measure taken mid-slide sends the island morph up off-screen first.
        loc[0] -= Math.round(panelCard.getTranslationX());
        loc[1] -= Math.round(panelCard.getTranslationY()) + (panel != null ? Math.round(panel.getTranslationY()) : 0);
        sheetRectNow.set(loc[0], loc[1],
                loc[0] + panelCard.getWidth(), loc[1] + panelCard.getHeight());
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("qc_sheet_l", loc[0]).putInt("qc_sheet_t", loc[1])
                .putInt("qc_sheet_w", panelCard.getWidth()).putInt("qc_sheet_h", panelCard.getHeight())
                .putBoolean("qc_sheet_land", isLandscape()).apply();
    }

    /**
     * Morph-open stage 1: build content, show the panel with the card measured but
     * invisible (alpha 0, backdrop transparent), then report its natural rect so the
     * host island can morph to exactly that rect.
     */
    /** Capture + build everything expensive up front (at drag engage), so the
     *  release-time morph starts immediately instead of freezing on the snapshot. */
    void prepareMorphOpen() {
        if (panel == null || morphPrepared || isOpen()) return;
        morphPrepared = true;
        loadConfig();
        editing = false;
        rebuildContent();
        refresh();
        FrostedGlass.capture(parent);
    }

    void cancelMorphPrepare() { morphPrepared = false; }

    void openMorphPrepare(Runnable onMeasured) {
        if (panel == null) {
            if (onMeasured != null) onMeasured.run();
            return;
        }
        if (!morphPrepared) {
            loadConfig();
            editing = false;
            rebuildContent();
            refresh();
            if (panel.getVisibility() != View.VISIBLE) FrostedGlass.capture(parent);
        }
        morphPrepared = false;
        if (panelBg != null) panelBg.setAlpha(0);
        panel.setVisibility(View.VISIBLE);
        panel.animate().cancel();
        panel.setAlpha(1f);
        panelCard.animate().cancel();
        panelCard.setTranslationY(0f);
        panelCard.setAlpha(0f);
        panelCard.setVisibility(View.VISIBLE);
        panel.requestLayout();
        final boolean[] done = {false};
        final Runnable finishMeasure = () -> {
            if (done[0]) return;
            done[0] = true;
            cacheSheetRect();
            if (morphListener != null) morphListener.onSheetMeasured(sheetRectNow());
            if (onMeasured != null) onMeasured.run();
        };
        panelCard.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                        if (panelCard.getWidth() > 0 && panelCard.getHeight() > 0) {
                            panelCard.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                            finishMeasure.run();
                        }
                    }
                });
        panelCard.postDelayed(finishMeasure, 400L);
    }

    /** Morph-open stage 2: crossfade the card in over the island at the same rect. */
    void showCardCrossfade(long dur) {
        if (panel == null || panel.getVisibility() != View.VISIBLE) {
            // Dismissed while preparing: put the host island back to its saved state.
            morphOpenActive = false;
            if (morphListener != null) morphListener.onClosed();
            return;
        }
        morphOpenActive = true;
        closeFinishing = false;
        closeProgress = 0f;
        closeScrubbing = false;
        cacheSheetRect();
        panelCard.setAlpha(0f);
        // Start the crossfade only once this window actually draws its first
        // frame — fading the host island out before that left a ~1s blank gap
        // on slow cold starts (ghost gone, QC window not yet visible).
        final boolean[] started = {false};
        final Runnable startFade = () -> {
            if (started[0] || panel == null || panel.getVisibility() != View.VISIBLE) return;
            started[0] = true;
            if (morphListener != null) morphListener.onCardShowing();
            panelCard.animate().alpha(1f).setDuration(dur).start();
            animatePanelBgTo(0x99, dur);
            revealTiles(0, dur / 2);
        };
        final android.view.ViewTreeObserver.OnDrawListener[] drawListener =
                new android.view.ViewTreeObserver.OnDrawListener[1];
        drawListener[0] = () -> panelCard.post(() -> {
            try {
                panelCard.getViewTreeObserver().removeOnDrawListener(drawListener[0]);
            } catch (RuntimeException ignored) { }
            startFade.run();
        });
        panelCard.getViewTreeObserver().addOnDrawListener(drawListener[0]);
        panelCard.postDelayed(startFade, 400L);
    }

    private void animatePanelBgTo(int target, long dur) {
        if (panelBg == null) return;
        if (bgAnim != null) bgAnim.cancel();
        bgAnim = ValueAnimator.ofInt(panelBg.getAlpha(), target);
        bgAnim.setDuration(dur);
        bgAnim.addUpdateListener(a -> panelBg.setAlpha((Integer) a.getAnimatedValue()));
        bgAnim.start();
    }

    /** Finger-driven close: card + backdrop fade while the host island morphs back. */
    /** Touch-driven scrub: cancels any running animated close without its end listener firing. */
    private void cancelExpandHeight() {
        if (expandHeightAnim != null) {
            expandHeightAnim.cancel();
            expandHeightAnim = null;
        }
        if (panelCard != null && panelCard.getLayoutParams() != null
                && panelCard.getLayoutParams().height != ViewGroup.LayoutParams.WRAP_CONTENT) {
            panelCard.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
            panelCard.setLayoutParams(panelCard.getLayoutParams());
        }
    }

    void scrubCloseFromTouch(float progress) {
        long nowMs = android.os.SystemClock.uptimeMillis();
        if (lastScrubMs > 0 && nowMs > lastScrubMs) {
            float inst = (progress - lastScrubP) / ((nowMs - lastScrubMs) / 1000f);
            scrubVel = scrubVel * 0.55f + inst * 0.45f;
        }
        lastScrubMs = nowMs;
        lastScrubP = progress;
        cancelExpandHeight();
        if (closeAnim != null) {
            closeAnim.removeAllListeners();
            closeAnim.cancel();
            closeAnim = null;
        }
        closeFinishing = false;
        scrubClose(progress);
    }

    void scrubClose(float progress) {
        if (!morphOpenActive || panel == null) return;
        float p = Math.max(0f, Math.min(1f, progress));
        closeScrubbing = true;
        closeProgress = p;
        panelCard.animate().cancel();
        panelCard.setAlpha(1f - p);
        setTileReveal(1f - p);
        if (panelBg != null) panelBg.setAlpha(Math.round(0x99 * (1f - p * 0.9f)));
        if (morphListener != null) morphListener.onCloseScrub(p);
    }

    void finishCloseScrub(boolean complete) {
        if (!morphOpenActive || panel == null) return;
        if (complete) {
            if (closeFinishing) return;
            closeFinishing = true;
        }
        closeScrubbing = false;
        if (!complete) {
            float backDist = Math.max(0.05f, closeProgress);
            closeProgress = 0f;
            settleTiles();
            panelCard.animate().alpha(1f)
                    .setDuration(Motion.settleMs(backDist, Math.abs(scrubVel))).start();
            animatePanelBgTo(0x99, 120L);
            if (morphListener != null) morphListener.onCloseSpringBack();
            return;
        }
        panelCard.animate().cancel();
        panelCard.animate().alpha(0f).setDuration(110L).start();
        animatePanelBgTo(0, 110L);
        if (morphListener != null) morphListener.onCloseScrub(1f);
        panelCard.postDelayed(() -> {
            panel.setVisibility(View.GONE);
            if (panelBg != null) panelBg.setAlpha(0x99);
            panelCard.setAlpha(1f);
            panelCard.setTranslationY(0f);
            morphOpenActive = false;
            closeFinishing = false;
            closeProgress = 0f;
            if (morphListener != null) morphListener.onClosed();
            if (onClose != null) onClose.run();
        }, 125L);
    }

    /** Animated morph close used by taps/buttons: scrub 0->1 in ~180ms. */
    void closeMorphAnimated() {
        if (panel == null || panel.getVisibility() != View.VISIBLE) return;
        if (closeAnim != null && closeAnim.isRunning()) return;
        closeAnim = ValueAnimator.ofFloat(closeProgress, 1f);
        closeAnim.setDuration(flingVel > 0f
                ? Motion.settleMs(1f - closeProgress, flingVel)
                : Motion.scaledDuration(closeProgress > 0.02f ? 110L : 120L));
        closeAnim.addUpdateListener(a -> scrubClose((Float) a.getAnimatedValue()));
        closeAnim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                finishCloseScrub(true);
            }
            @Override public void onAnimationCancel(Animator animation) {
                // Touch scrubs remove listeners before cancelling, so a cancel
                // reaching here is external (stop/detach): finish the close
                // instead of stranding a faded panel over a live activity.
                finishCloseScrub(true);
            }
        });
        closeAnim.start();
    }

    void close() {
        if (panel == null || panel.getVisibility() != View.VISIBLE) return;
        cancelExpandHeight();
        if (morphOpenActive) {
            closeMorphAnimated();
            return;
        }
        animatePanelBgTo(0, 120L);
        panel.animate().cancel();
        panelCard.animate().cancel();
        float offscreen = panelCard.getHeight() > 0
                ? -(panelCard.getHeight() + dp(14)) : -dp(360);
        closeCompleted = false;
        long qcCloseDur = flingVel > 0f ? Motion.settleMs(1f, flingVel) : Motion.scaledDuration(120L);
        flingVel = 0f;
        panelCard.animate().translationY(offscreen).setDuration(qcCloseDur)
                .setInterpolator(Motion.EASE_IN)
                .withEndAction(this::completeClose).start();
        panelCard.removeCallbacks(closeSafety);
        panelCard.postDelayed(closeSafety, 300L);
        morphPrepared = false;
    }

    /** Single completion point for the slide-up close; idempotent so the
     *  safety timer and the animator end action cannot both fire it. */
    private void completeClose() {
        if (closeCompleted || panel == null || panelCard == null) return;
        closeCompleted = true;
        panelCard.removeCallbacks(closeSafety);
        panel.setVisibility(View.GONE);
        panel.setAlpha(1f);
        panel.setTranslationY(0f);
        panelCard.setTranslationY(0f);
        panelCard.setAlpha(1f);
        panelCard.setScaleX(1f); panelCard.setScaleY(1f);
        if (onClose != null) onClose.run();
    }

    /** Content swaps are instant (no fade transitions). */
    private void fadeContent() {
        if (content == null) return;
        content.animate().cancel();
        content.setAlpha(1f);
    }

    boolean isOpen() {
        return panel != null && panel.getVisibility() == View.VISIBLE;
    }

    /**
     * Activity-level swipe-up-to-close, so it works immediately — even while the
     * enter animation is still running and the touch lands on a tile. Disabled
     * while editing or when the content itself needs to scroll.
     */
    // Explicit More/Less controls replace expand/collapse swipes.
    // The grab pill remains the only close gesture; no activity-wide
    // touch stealing, so tiles/sliders/content scroll normally.
    boolean onDispatchTouch(MotionEvent ev) {
        return false;
    }

    /** Registers the torch callback while the activity is started. */
    void start() {
        started = true;
        findTorch();
        if (cam != null && torchId != null) {
            try { cam.registerTorchCallback(torchCb, main); } catch (RuntimeException ignored) { }
        }
    }

    void stop() {
        started = false;
        if (cam != null && torchId != null) {
            try { cam.unregisterTorchCallback(torchCb); } catch (RuntimeException ignored) { }
        }
    }

    private void findTorch() {
        cam = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
        if (cam == null) return;
        try {
            for (String id : cam.getCameraIdList()) {
                CameraCharacteristics cc = cam.getCameraCharacteristics(id);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && facing != null
                        && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    torchId = id;
                    break;
                }
            }
        } catch (CameraAccessException | RuntimeException ignored) { }
    }

    // ----------------------------------------------------------------- refresh

    void refresh() {
        if (panel == null) return;
        if (editBtn != null) {
            editBtn.setColorFilter(editing ? NovaTheme.ACCENT : NovaTheme.TEXT);
        }
        for (java.util.Map.Entry<String, TextView> entry : tileViews.entrySet()) {
            styleTile(entry.getValue(), entry.getKey());
        }
        refreshBrightness();
        refreshVolume();
        if (shizukuNote != null) {
            shizukuNote.setText("Shizuku: " + NovaShizuku.status(activity));
        }
    }

    private final java.util.Map<View, Integer> tileFill = new java.util.WeakHashMap<>();

    private void styleTile(TextView t, String id) {
        if (t == null) return;
        String title = titleOf(id);
        String sub = tileSub(id);
        boolean active = tileActive(id);
        boolean unavailable = tileUnavailable(id);
        boolean landscape = isLandscape();
        boolean hasSub = !sub.isEmpty();
        String text = hasSub ? title + "\n" + sub : title;
        SpannableString span = new SpannableString(text);
        int split = title.length();
        span.setSpan(new AbsoluteSizeSpan(Math.round(11f
                        * activity.getResources().getDisplayMetrics().scaledDensity)),
                0, split, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new StyleSpan(Typeface.BOLD), 0, split, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new ForegroundColorSpan(active ? NovaTheme.BG : NovaTheme.TEXT),
                0, split, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (hasSub) {
            span.setSpan(new AbsoluteSizeSpan(Math.round(9f
                            * activity.getResources().getDisplayMetrics().scaledDensity)),
                    split + 1, text.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new ForegroundColorSpan(active ? 0xCC0B1B3A : NovaTheme.DIM),
                    split + 1, text.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        t.setText("");
        t.setContentDescription(title + ": " + sub);
        t.setFocusable(true);
        Drawable icon = activity.getResources().getDrawable(iconOf(id),
                activity.getTheme()).mutate();
        icon.setTint(active ? NovaTheme.BG : NovaTheme.TEXT);
        icon.setBounds(0, 0, dp(22), dp(22));
        t.setCompoundDrawables(null, icon, null, null);
        t.setCompoundDrawablePadding(dp(2));
        int tileSize = dp(isLandscape() ? 40 : 46);
        t.setPadding(0, Math.max(0, (tileSize - dp(22)) / 2), 0, 0);
        boolean solidQc = activity.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .getBoolean("qc_solid", false);
        int fill = solidQc ? (active ? NovaTheme.ACCENT : NovaTheme.TILE)
                : (active ? 0xD9000000 | (NovaTheme.ACCENT & 0xFFFFFF) : 0x802E3036);
        android.graphics.drawable.GradientDrawable tileBg = new android.graphics.drawable.GradientDrawable();
        tileBg.setCornerRadius(dp(18));
        tileBg.setColor(fill);
        Integer from = tileFill.get(t);
        tileFill.put(t, fill);
        if (from != null && from != fill && t.getWidth() > 0) {
            final android.graphics.drawable.GradientDrawable anim = tileBg;
            ValueAnimator va = ValueAnimator.ofObject(new android.animation.ArgbEvaluator(), from, fill);
            va.setDuration(260L);
            va.setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f));
            va.addUpdateListener(an -> anim.setColor((Integer) an.getAnimatedValue()));
            va.start();
        }
        t.setBackground(tileBg);
        TouchFx.onActive(t, active, NovaTheme.ACCENT);
        t.setAlpha(unavailable || busy.contains(id) ? 0.5f : 1f);
        t.setEnabled(!busy.contains(id));
    }

    private int lastDetent = -1;

    private void detent(View bar, int progress, int max) {
        int d = Math.round(progress * 4f / Math.max(1, max));
        if (d != lastDetent) {
            if (lastDetent != -1) TouchFx.tick(bar, d == 0 || d == 4);
            lastDetent = d;
        }
    }

    private boolean setBrightnessValue(int value, boolean force) {
        if (Settings.System.canWrite(activity)) {
            try {
                Settings.System.putInt(activity.getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(activity.getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, value);
                return true;
            } catch (RuntimeException ex) {
                toast("Can't change brightness");
            }
        }
        return NovaShizuku.setBrightness(activity, value, force);
    }

    private void refreshBrightness() {
        if (brightness == null) return;
        int cur = 128;
        try {
            cur = Settings.System.getInt(activity.getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, 128);
        } catch (RuntimeException ignored) { }
        updatingSlider = true;
        brightness.setValueProgrammatic(Math.max(0, Math.min(245, cur - 10)));
        updatingSlider = false;
        boolean can = Settings.System.canWrite(activity) || NovaShizuku.canUse();
        if (brightnessNote != null) {
            brightnessNote.setText(can ? "Brightness" : "Brightness · locked");
        }
    }

    private void refreshVolume() {
        if (volume == null) return;
        AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            if (volumeNote != null) volumeNote.setText("Volume · unavailable");
            return;
        }
        int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        volume.setMax(max);
        volume.setProgress(cur);
        if (volumeNote != null) {
            volumeNote.setText("Volume · " + Math.round(cur * 100f / max) + "%");
        }
    }

    // ----------------------------------------------------------------- actions

    private void runTile(String id) {
        if (busy.contains(id)) return;
        if (tileUnavailable(id)) {
            if (T_SCREENSHOT.equals(id) || T_POWER.equals(id)) {
                toast("Enable NOVA Navigation in Accessibility settings first");
                actions.openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            } else if (T_FLASHLIGHT.equals(id)) {
                toast("No flashlight found");
            }
            return;
        }
        switch (id) {
            case T_WIFI: toggleWifi(); break;
            case T_BLUETOOTH: toggleBluetooth(); break;
            case T_DATA: toggleData(); break;
            case T_AIRPLANE: toggleAirplane(); break;
            case T_DARK: toggleDarkMode(); break;
            case T_DND:
                setDnd(activity, !dnd(activity));
                refresh();
                break;
            case T_BATTERY:
                setBatterySaver(activity, !batterySaver(activity));
                actions.powerStateChanged();
                refresh();
                break;
            case T_ROTATE: toggleRotation(); break;
            case T_AUTO_BRIGHTNESS: toggleAutoBrightness(); break;
            case T_FLASHLIGHT: toggleTorch(); break;
            case T_SCREENSHOT: runNavAction(NavService.NAV_SCREENSHOT); break;
            case T_RECORD: showRecordOptions(); break;
            case T_POWER: runNavAction(NavService.NAV_POWER); break;
            case T_NOTIFICATIONS: runNavAction(NavService.NAV_NOTIFICATIONS); break;
            case T_ISLAND: toggleIsland(); break;
            case T_TABCAST: toggleTabCast(); break;
            case T_LOCK: pickTouchLock(); break;
            case T_HOLD:
                prefs(activity).edit().putBoolean("hold_anywhere", !prefs(activity).getBoolean("hold_anywhere", true)).apply();
                refresh();
                break;
            case T_NAMES:
                activity.getSharedPreferences("nova_home", android.content.Context.MODE_PRIVATE).edit()
                        .putBoolean("show_labels", !activity.getSharedPreferences("nova_home",
                                android.content.Context.MODE_PRIVATE).getBoolean("show_labels", false)).apply();
                refresh();
                break;
            case T_SETTINGS: actions.openNovaSettings(); break;
            case T_OPTIMIZER: actions.openOptimizer(); break;
            case T_CLOCK: actions.openSettings(Settings.ACTION_DATE_SETTINGS); break;
            default: break;
        }
    }

    /** Audio-source picker before a screen recording; tapping while recording stops it. */
    private void showRecordOptions() {
        if (!ScreenRecordService.isRecording() && Motion.potato()) {
            toast("Off in Potato mode");
            return;
        }
        if (ScreenRecordService.isRecording()) {
            ScreenRecordService.stop(activity);
            refresh();
            return;
        }
        final int[] modes = {ScreenRecordService.AUDIO_MIC, ScreenRecordService.AUDIO_PHONE,
                ScreenRecordService.AUDIO_NONE};
        CharSequence[] labels = {"Microphone", "Phone audio", "No audio"};
        new AlertDialog.Builder(activity)
                .setTitle("Record audio")
                .setItems(labels, (dialog, which) -> actions.startScreenRecord(modes[which]))
                .show();
    }

    /** Closes the panel first so the capture/power dialog does not include itself. */
    private void runNavAction(final String action) {
        close();
        main.postDelayed(() -> NavService.sendCommand(activity, action), 260L);
    }

    private void toggleWifi() {
        boolean on = wifiOn();
        boolean changed = false;
        try {
            WifiManager wm = (WifiManager) activity.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            changed = wm != null && wm.setWifiEnabled(!on);
        } catch (RuntimeException ignored) { }
        if (changed) {
            refreshLater();
        } else if (shizukuReady()) {
            runShell(T_WIFI, "svc wifi " + (on ? "disable" : "enable"));
        } else {
            openInternetPanel();
        }
    }

    private void toggleBluetooth() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            toast("No Bluetooth adapter");
            return;
        }
        boolean on = adapter.isEnabled();
        boolean changed = false;
        try { changed = on ? adapter.disable() : adapter.enable(); }
        catch (RuntimeException ignored) { }
        if (changed) {
            refreshLater();
        } else if (shizukuReady()) {
            runShell(T_BLUETOOTH, "cmd bluetooth_manager " + (on ? "disable" : "enable"));
        } else {
            actions.openSettings(Settings.ACTION_BLUETOOTH_SETTINGS);
        }
    }

    private void toggleData() {
        if (shizukuReady()) {
            runShell(T_DATA, "svc data " + (mobileDataOn() ? "disable" : "enable"));
        } else {
            openInternetPanel();
        }
    }

    private void toggleAirplane() {
        if (!shizukuReady()) {
            actions.openSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS);
            return;
        }
        boolean on = airplaneOn();
        String state = on ? "disable" : "enable";
        runShell(T_AIRPLANE, "cmd connectivity airplane-mode " + state
                + " || (settings put global airplane_mode_on " + (on ? 0 : 1)
                + " && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state "
                + (!on) + ")");
    }

    private void toggleDarkMode() {
        if (!shizukuReady()) {
            actions.openSettings(Settings.ACTION_DISPLAY_SETTINGS);
            return;
        }
        runShell(T_DARK, "cmd uimode night " + (darkOn() ? "no" : "yes"));
    }

    private void toggleRotation() {
        if (!Settings.System.canWrite(activity)) {
            actions.requestWriteSettings();
            return;
        }
        boolean on = rotationOn();
        try {
            Settings.System.putInt(activity.getContentResolver(),
                    Settings.System.ACCELEROMETER_ROTATION, on ? 0 : 1);
        } catch (RuntimeException ex) {
            toast("Can't change rotation");
        }
        refresh();
    }

    private void toggleAutoBrightness() {
        if (!Settings.System.canWrite(activity)) {
            actions.requestWriteSettings();
            return;
        }
        boolean on = autoBrightnessOn();
        try {
            Settings.System.putInt(activity.getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    on ? Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                            : Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
            if (on) {
                int cur = Settings.System.getInt(activity.getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, 128);
                if (cur < 10) {
                    Settings.System.putInt(activity.getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS, 128);
                }
            }
        } catch (RuntimeException ex) {
            toast("Can't change auto brightness");
        }
        refresh();
    }

    private void toggleTorch() {
        if (torchId == null) {
            toast("No flashlight found");
            return;
        }
        try {
            cam.setTorchMode(torchId, !torchOn); // the torch callback updates the tile
        } catch (CameraAccessException | RuntimeException ex) {
            toast("Can't use the flashlight right now");
        }
    }

    private void showTileDetailFor(String id) {
        IslandOverlayService.showTileDetail(activity, id, titleOf(id), iconOf(id),
                () -> tileSub(id),
                () -> T_TABCAST.equals(id)
                        ? (TabCastService.isRunning() ? "Disconnect" : "Turn on")
                        : (tileActive(id) ? "Turn off" : "Turn on"),
                () -> {
                    runTile(id);
                    refresh();
                    if (T_TABCAST.equals(id) && TabCastService.isRunning()) {
                        IslandOverlayService.showTabCastDetail(activity);
                    }
                });
    }

    private void pickTouchLock() {
        if (TouchLockService.isRunning()) return;
        final int[] mins = {1, 5, 10, 15, 30, 60, 0};
        CharSequence[] labels = {"1 min", "5 min", "10 min", "15 min", "30 min", "1 hour", "Until unlocked"};
        new AlertDialog.Builder(activity)
                .setTitle("Touch lock")
                .setItems(labels, (d, which) -> {
                    close();
                    main.postDelayed(() -> TouchLockService.start(activity, mins[which]), 300L);
                }).show();
    }

    private void toggleTabCast() {
        if (TabCastService.isRunning()) {
            TabCastService.stopNow(activity);
        } else {
            TabCastService.ensure(activity);
            IslandOverlayService.showTabCastDetail(activity);
        }
        main.postDelayed(this::refresh, 600L);
    }

    private void toggleIsland() {
        prefs(activity).edit()
                .putBoolean("island_hidden", !islandHidden())
                .apply();
        broadcastState(activity);
        refresh();
    }

    /** Runs a command through Shizuku, then re-reads the real state. */
    private void runShell(final String id, String command) {
        busy.add(id);
        refresh();
        NovaShizuku.exec(activity, command, (ok, output) -> {
            busy.remove(id);
            if (!ok) toast("That control didn't work on this device");
            refresh();
            main.postDelayed(this::refresh, 1200L);
        });
    }

    private void refreshLater() {
        refresh();
        main.postDelayed(this::refresh, 1200L);
    }

    private void openInternetPanel() {
        actions.openSettings(Build.VERSION.SDK_INT >= 29
                ? Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                : Settings.ACTION_WIFI_SETTINGS);
    }

    private void openShizukuSetup() {
        if (NovaShizuku.installed(activity)) NovaShizuku.request(activity, this::refresh);
        else NovaShizuku.openManager(activity);
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    // -------------------------------------------------------------- capabilities

    private boolean shizukuReady() {
        return NovaShizuku.canUse();
    }

    private boolean navReady() {
        return navPrefs().getBoolean(NavService.KEY_SERVICE_READY, false);
    }

    private boolean wifiOn() {
        try {
            WifiManager wm = (WifiManager) activity.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            return wm != null && wm.isWifiEnabled();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean bluetoothOn() {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            return adapter != null && adapter.isEnabled();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean mobileDataOn() {
        try {
            return Settings.Global.getInt(activity.getContentResolver(),
                    "mobile_data", 0) == 1;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean airplaneOn() {
        try {
            return Settings.Global.getInt(activity.getContentResolver(),
                    Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean rotationOn() {
        try {
            return Settings.System.getInt(activity.getContentResolver(),
                    Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean autoBrightnessOn() {
        try {
            return Settings.System.getInt(activity.getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean islandHidden() {
        return prefs(activity).getBoolean("island_hidden", false);
    }

    private boolean darkOn() {
        int mode = activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    private boolean tileActive(String id) {
        switch (id) {
            case T_WIFI: return wifiOn();
            case T_BLUETOOTH: return bluetoothOn();
            case T_DATA: return mobileDataOn();
            case T_AIRPLANE: return airplaneOn();
            case T_DARK: return darkOn();
            case T_DND: return dnd(activity);
            case T_BATTERY: return batterySaver(activity);
            case T_ROTATE: return rotationOn();
            case T_AUTO_BRIGHTNESS: return autoBrightnessOn();
            case T_FLASHLIGHT: return torchOn;
            case T_RECORD: return ScreenRecordService.isRecording();
            case T_ISLAND: return !islandHidden();
            case T_TABCAST: return TabCastService.isRunning();
            case T_HOLD: return prefs(activity).getBoolean("hold_anywhere", true);
            case T_NAMES: return activity.getSharedPreferences("nova_home", android.content.Context.MODE_PRIVATE).getBoolean("show_labels", false);
            case T_LOCK: return TouchLockService.isRunning();
            default: return false;
        }
    }

    private boolean tileUnavailable(String id) {
        switch (id) {
            case T_FLASHLIGHT: return torchId == null;
            case T_SCREENSHOT:
            case T_POWER:
            case T_NOTIFICATIONS: return !navReady();
            default: return false;
        }
    }

    private String tileSub(String id) {
        if (busy.contains(id)) return "Working…";
        switch (id) {
            case T_WIFI:
                return !shizukuReady() ? "Shortcut" : (wifiOn() ? "On" : "Off");
            case T_BLUETOOTH:
                return bluetoothOn() ? "On" : "Off";
            case T_DATA:
                return !shizukuReady() ? "Shortcut" : (mobileDataOn() ? "On" : "Off");
            case T_AIRPLANE:
                return !shizukuReady() ? "Shortcut" : (airplaneOn() ? "On" : "Off");
            case T_DARK:
                return !shizukuReady() ? "Shortcut" : (darkOn() ? "System on" : "System off");
            case T_DND:
                return dnd(activity) ? "On · NOVA" : "Off · NOVA";
            case T_BATTERY:
                return batterySaver(activity) ? "On · NOVA" : "Off · NOVA";
            case T_ROTATE:
                return rotationOn() ? "On" : "Portrait";
            case T_AUTO_BRIGHTNESS:
                return autoBrightnessOn() ? "On" : "Off";
            case T_FLASHLIGHT:
                return torchId == null ? "Unavailable" : (torchOn ? "On" : "Off");
            case T_SCREENSHOT:
                return navReady() ? "" : "Needs nav";
            case T_RECORD:
                return ScreenRecordService.isRecording()
                        ? ScreenRecordService.elapsedLabel() + " · "
                                + ScreenRecordService.audioLabel(ScreenRecordService.audioMode())
                        : "";
            case T_POWER:
                return navReady() ? "" : "Needs nav";
            case T_NOTIFICATIONS:
                return navReady() ? "" : "Needs nav";
            case T_ISLAND:
                return islandHidden() ? "Hidden" : "Visible";
            case T_TABCAST:
                return TabCastService.isRunning() ? "On" : "Off";
            case T_LOCK:
                return TouchLockService.isRunning() ? "On" : "Off";
            case T_HOLD:
                return prefs(activity).getBoolean("hold_anywhere", true) ? "On" : "Off";
            case T_NAMES:
                return activity.getSharedPreferences("nova_home", android.content.Context.MODE_PRIVATE)
                        .getBoolean("show_labels", false) ? "On" : "Off";
            case T_SETTINGS:
                return Lite.ON ? "Setup" : "Launcher";
            case T_OPTIMIZER:
                return "Open";
            case T_CLOCK:
                return "Open";
            default:
                return "";
        }
    }

    // ------------------------------------------------------------- config

    private void loadConfig() {
        SharedPreferences prefs = prefs(activity);
        order.clear();
        for (String id : split(prefs.getString(KEY_ORDER, ""))) {
            if (tileExists(id) && !order.contains(id)) order.add(id);
        }
        for (Tile tile : TILES) if (!order.contains(tile.id)) order.add(tile.id);
        hidden.clear();
        for (String id : split(prefs.getString(KEY_HIDDEN, ""))) {
            if (tileExists(id)) hidden.add(id);
        }
        expanded = prefs.getBoolean(KEY_EXPANDED, false);
    }

    private void saveConfig() {
        prefs(activity).edit()
                .putString(KEY_ORDER, TextUtils.join(",", order))
                .putString(KEY_HIDDEN, TextUtils.join(",", hidden))
                .putBoolean(KEY_EXPANDED, expanded)
                .apply();
    }

    private List<String> visibleOrder() {
        List<String> visible = new ArrayList<>();
        for (String id : order) if (!hidden.contains(id)) visible.add(id);
        return visible;
    }

    private static List<String> split(String csv) {
        List<String> values = new ArrayList<>();
        if (TextUtils.isEmpty(csv)) return values;
        for (String part : csv.split(",")) {
            if (!TextUtils.isEmpty(part)) values.add(part.trim());
        }
        return values;
    }

    private static boolean tileExists(String id) {
        return findTile(id) != null;
    }

    private static Tile findTile(String id) {
        for (Tile tile : TILES) if (tile.id.equals(id)) return tile;
        return null;
    }

    private static int iconOf(String id) {
        Tile tile = findTile(id);
        return tile == null ? R.drawable.ic_sparkle : tile.icon;
    }

    private static String titleOf(String id) {
        Tile tile = findTile(id);
        return tile == null ? id : tile.title;
    }

    private boolean swipeConsumed;

    /** Drag down opens the full set of tiles, drag up folds back to the default. */
    private void setExpanded(boolean e) {
        if (expanded == e) return;
        if (panelCard != null) panelCard.setAlpha(1f);
        lastExpandUptime = android.os.SystemClock.uptimeMillis();
        expanded = e;
        saveConfig();
        if (expandHeightAnim != null) expandHeightAnim.cancel();
        int oldPanelH = panelCard != null ? panelCard.getHeight() : 0;
        int hadTiles = tileCells.size();
        rebuildContent();
        fadeContent();
        refresh();
        if (e) revealTiles(hadTiles, 60L);
        // Animate the card height old -> new so retracting/expanding grows
        // or shrinks smoothly instead of snapping (the old content
        // translation slide fought the instant height change and glitched).
        // Skipped while the card is still invisible (morph stage 1): the
        // island morph carries the visuals then, and the re-measure below
        // must see the final wrap-content height.
        if (panelCard != null && oldPanelH > 0 && panelCard.getAlpha() >= 1f) {
            android.view.ViewGroup.LayoutParams lp = panelCard.getLayoutParams();
            lp.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            int wSpec = android.view.View.MeasureSpec.makeMeasureSpec(
                    Math.max(1, panelCard.getWidth()), android.view.View.MeasureSpec.EXACTLY);
            int hSpec = android.view.View.MeasureSpec.makeMeasureSpec(
                    0, android.view.View.MeasureSpec.UNSPECIFIED);
            panelCard.measure(wSpec, hSpec);
            final int newPanelH = panelCard.getMeasuredHeight();
            if (newPanelH > 0 && newPanelH != oldPanelH) {
                lp.height = oldPanelH;
                panelCard.setLayoutParams(lp);
                expandHeightAnim = ValueAnimator.ofInt(oldPanelH, newPanelH);
                expandHeightAnim.setDuration(180L);
                expandHeightAnim.setInterpolator(Motion.EASE_OUT);
                expandHeightAnim.addUpdateListener(a -> {
                    lp.height = (Integer) a.getAnimatedValue();
                    panelCard.setLayoutParams(lp);
                });
                expandHeightAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator animation) {
                        lp.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
                        panelCard.setLayoutParams(lp);
                    }
                });
                expandHeightAnim.start();
            }
        }
        // If the island morph is still measuring (card not yet shown), the
        // sheet height just changed: re-report the new rect so the island
        // morphs to the expanded/collapsed size, not the stale one.
        if (morphOpenActive && panelCard != null && panelCard.getAlpha() < 1f
                && morphListener != null) {
            cacheSheetRect();
            morphListener.onSheetMeasured(sheetRectNow());
        }
    }

    private void toggleExpanded() {
        setExpanded(!expanded);
    }

    private void toggleEdit() {
        editing = !editing;
        rebuildContent();
        fadeContent();
        refresh();
    }

    /** Accent fill for a chip whose mode is active, glass otherwise. */
    private void styleChip(TextView chip, boolean active) {
        if (chip == null) return;
        chip.setTextColor(active ? NovaTheme.BG : NovaTheme.TEXT);
        chip.setBackground(active
                ? gradientPill(20, NovaTheme.ACCENT, NovaTheme.ACCENT, 0)
                : gradientPill(20, NovaTheme.TILE, NovaTheme.TILE, 0));
    }

    private android.graphics.drawable.GradientDrawable gradientPill(int radiusDp, int top,
                                                                    int bottom, int stroke) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, bottom});
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), stroke);
        return g;
    }

    /** Hairline track, tiny round thumb: no thick bars. */
    private void tintSlider(SeekBar bar) {
        android.graphics.drawable.GradientDrawable track = new android.graphics.drawable.GradientDrawable();
        track.setColor(0x33FFFFFF);
        track.setCornerRadius(dp(4));
        track.setSize(0, dp(4));
        android.graphics.drawable.GradientDrawable fill = new android.graphics.drawable.GradientDrawable();
        fill.setColor(NovaTheme.ACCENT);
        fill.setCornerRadius(dp(4));
        fill.setSize(0, dp(4));
        android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(
                fill, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{track, clip});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        bar.setProgressDrawable(layers);
        android.graphics.drawable.GradientDrawable thumb = new android.graphics.drawable.GradientDrawable();
        thumb.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        thumb.setColor(0xFFFFFFFF);
        thumb.setSize(dp(16), dp(16));
        bar.setThumb(thumb);
        bar.setThumbOffset(0);
        bar.setSplitTrack(false);
    }

    // ------------------------------------------------------------------ layout

    private boolean isLandscape() {
        return activity.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    private int sideInsetLeft() { return 0; }

    private int sideInsetRight() { return 0; }

    private int topInset() {
        // Flush with the top of the screen, like a dropped shade.
        return 0;
    }

    /** Width of the bounded landscape sheet: wide enough for two columns, not edge-to-edge. */
    private int landscapeCardWidth() {
        android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        int available = metrics.widthPixels - sideInsetLeft() - sideInsetRight() - dp(12);
        return Math.max(dp(300), Math.min(dp(460), available));
    }

    /** Height of the bounded landscape sheet, leaving clear space under it. */
    private int landscapeCardHeight() {
        android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        int available = metrics.heightPixels - topInset() - dp(10);
        return Math.max(dp(200), Math.min(dp(300), available));
    }

    private int cutoutTop() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.view.WindowManager wm = (android.view.WindowManager)
                        activity.getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) {
                    return wm.getMaximumWindowMetrics().getWindowInsets()
                            .getInsetsIgnoringVisibility(
                                    android.view.WindowInsets.Type.displayCutout()).top;
                }
            } catch (RuntimeException ignored) { }
        }
        return 0;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics()));
    }

    // ------------------------------------------------------------------ chips

    private TextView chip(String text, final Runnable action) {
        TextView chip = new TextView(activity);
        chip.setText(text);
        chip.setTextColor(NovaTheme.TEXT);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        chip.setTypeface(NovaType.strong());
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(8), dp(4), dp(8), dp(4));
        chip.setBackground(NovaTheme.pill(activity, 20, NovaTheme.TILE, 0));
        chip.setClickable(true);
        Motion.applyPressSoft(chip);
        chip.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        chip.setLayoutParams(lp);
        return chip;
    }

    private ImageView iconButton(int iconRes, String description, final Runnable action) {
        ImageView button = new ImageView(activity);
        button.setImageResource(iconRes);
        button.setColorFilter(NovaTheme.TEXT);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(dp(6), dp(6), dp(6), dp(6));
        button.setContentDescription(description);
        button.setBackground(NovaTheme.pill(activity, 20, NovaTheme.TILE, 0));
        button.setClickable(true);
        Motion.applyPress(button);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(28), dp(28));
        lp.leftMargin = dp(4);
        button.setLayoutParams(lp);
        return button;
    }
    /** Brightness bar: thick pill track with an animated amber fill, a white
     *  thumb that grows while dragging, and a soft glow at the thumb. The
     *  fill animates (280ms) to programmatic values; while dragging it
     *  follows the finger directly. */
    private static final class AnimatedSliderView extends View {
        interface Listener {
            void onProgress(int value, boolean fromUser);
            void onStop();
        }

        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pill = new RectF();
        private Listener listener;
        private int max = 245;
        private float value;
        private float display;
        private boolean touching;
        private float thumbScale = 1f;
        private ValueAnimator anim;
        private ValueAnimator scaleAnim;

        AnimatedSliderView(Context c) {
            super(c);
            trackPaint.setColor(0x33FFFFFF);
            fillPaint.setColor(NovaTheme.ACCENT);
            thumbPaint.setColor(0xFFFFFFFF);
            shadowPaint.setColor(0x40000000);
            glowPaint.setColor((0x33 << 24) | (NovaTheme.ACCENT & 0xFFFFFF));
            setFocusable(true);
        }

        private float dp(float v) {
            return v * getResources().getDisplayMetrics().density;
        }

        void setMax(int m) { max = Math.max(1, m); }

        void setListener(Listener l) { listener = l; }

        int getProgress() { return Math.round(value); }

        void setValueProgrammatic(int v) {
            value = v;
            animateDisplay(v, 280L);
        }

        private void animateDisplay(float target, long durationMs) {
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(display, target);
            anim.setDuration(durationMs);
            anim.setInterpolator(Motion.EASE_OUT);
            anim.addUpdateListener(a -> {
                display = (Float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        private void animateThumbScale(float to) {
            if (scaleAnim != null) scaleAnim.cancel();
            scaleAnim = ValueAnimator.ofFloat(thumbScale, to);
            scaleAnim.setDuration(130L);
            scaleAnim.setInterpolator(Motion.EASE_OUT);
            scaleAnim.addUpdateListener(a -> {
                thumbScale = (Float) a.getAnimatedValue();
                invalidate();
            });
            scaleAnim.start();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            setMeasuredDimension(getMeasuredWidth(), Math.max(getMeasuredHeight(), (int) dp(44)));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float padL = getPaddingLeft();
            float innerW = w - padL - getPaddingRight();
            if (innerW <= 0) return;
            float cy = h / 2f;
            float trackH = dp(10);
            float r = trackH / 2f;
            float frac = max > 0 ? display / max : 0f;
            if (frac < 0f) frac = 0f;
            if (frac > 1f) frac = 1f;
            float thumbR = dp(9) * thumbScale;
            float thumbX = padL + frac * innerW;
            glowPaint.setAlpha(touching ? 110 : 55);
            canvas.drawCircle(thumbX, cy, thumbR * 1.5f, glowPaint);
            canvas.drawCircle(thumbX, cy + dp(1), thumbR, shadowPaint);
            pill.set(padL, cy - trackH / 2, padL + innerW, cy + trackH / 2);
            canvas.drawRoundRect(pill, r, r, trackPaint);
            float fillRight = Math.max(padL + trackH, thumbX);
            pill.set(padL, cy - trackH / 2, fillRight, cy + trackH / 2);
            canvas.drawRoundRect(pill, r, r, fillPaint);
            canvas.drawCircle(thumbX, cy, thumbR, thumbPaint);
        }

        private void updateFromX(float x) {
            float padL = getPaddingLeft();
            float innerW = getWidth() - padL - getPaddingRight();
            if (innerW <= 0) return;
            float frac = (x - padL) / innerW;
            if (frac < 0f) frac = 0f;
            if (frac > 1f) frac = 1f;
            int v = Math.round(frac * max);
            value = v;
            display = v;
            invalidate();
            if (listener != null) listener.onProgress(v, true);
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    touching = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    animateThumbScale(1.3f);
                    updateFromX(ev.getX());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (touching) updateFromX(ev.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    touching = false;
                    animateThumbScale(1f);
                    if (listener != null) listener.onStop();
                    performClick();
                    return true;
                default:
                    return super.onTouchEvent(ev);
            }
        }

        @Override public void onInitializeAccessibilityNodeInfo(
                android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName(android.widget.SeekBar.class.getName());
            info.setRangeInfo(android.view.accessibility.AccessibilityNodeInfo.RangeInfo.obtain(
                    android.view.accessibility.AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
                    0, max, value));
            info.setContentDescription("Brightness");
        }
    }

}
