package com.novaos.launcher;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityManager;
import android.content.ActivityNotFoundException;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.util.Log;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.content.res.Configuration;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.provider.Settings;
import android.graphics.Point;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * NOVA's optional navigation overlay. Back, Home and Notifications use Android's supported
 * accessibility global actions. Recents is NOVA's own recent-launch list; it does not inspect
 * Android tasks or read the screen.
 */
public class NavService extends AccessibilityService {

    /** Navigation settings and the state the island reads to become a nav surface. */
    public static final String PREFS = "nova-navigation";
    public static final String KEY_BAR_HIDDEN = "bar_hidden";
    public static final String KEY_SERVICE_READY = "nav_service_ready";
    /** Broadcast the Dynamic Island sends to reach real accessibility actions. */
    public static final String ACTION_NAV_COMMAND = "com.novaos.launcher.action.NAV_COMMAND";
    public static final String EXTRA_NAV_ACTION = "nav_action";
    /** Broadcast NavService sends whenever the bar visibility changes. */
    public static final String ACTION_NAV_STATE = "com.novaos.launcher.action.NAV_STATE";
    public static final String NAV_BACK = "back";
    public static final String NAV_HOME = "home";
    public static final String NAV_RECENTS = "recents";
    public static final String NAV_NOTIFICATIONS = "notifications";
    public static final String NAV_SCREENSHOT = "screenshot";
    public static final String NAV_POWER = "power";
    public static final String NAV_QUICK_CONTROLS = "quick_controls";
    private static final String PERMISSION_NAV_COMMAND =
            "com.novaos.lite.permission.NAV_COMMAND";

    private static final int BG = NovaTheme.BG;
    private static final int SURFACE = NovaTheme.SURFACE;
    private static final int TEXT = NovaTheme.TEXT;
    private static final int DIM = NovaTheme.DIM;
    private static final int ACCENT = NovaTheme.ACCENT;

    private WindowManager wm;
    private View barBackground;
    private final List<View> barButtons = new ArrayList<>();
    private int barGeneration;
    private View recentsOverlay;
    private LinearLayout recentList;
    private View recentsMiniScroll;
    private View recentsClearBtn;
    private View recentsPanel;
    private View recentsCard;
    private View recentsMiniCard;
    private View recentsScrim;
    private View recentsNavPill;
    private HorizontalScrollView recentsProcScroll;
    private LinearLayout recentsProcList;
    private boolean recentsExtended;
    private boolean procInFlight;
    private final java.util.Map<String, Long> procHidden = new java.util.HashMap<>();
    private boolean procHideActive(String key) {
        Long until = procHidden.get(key);
        if (until == null) return false;
        if (until < android.os.SystemClock.uptimeMillis()) { procHidden.remove(key); return false; }
        return true;
    }
    private boolean procProtected(String pkg) {
        return pkg.equals(getPackageName()) || pkg.equals("android");
    }
    private java.util.Set<String> procInstalled;
    private java.util.Set<String> procBlocked;
    private final java.util.Map<String, ProcColumn> procColumns = new java.util.HashMap<>();
    private String procOrderKey;

    private static final class ProcColumn {
        String pkg;
        ImageView iconView;
        LinearLayout root;
        LinearLayout body;
        TextView total;
        final java.util.Map<Integer, android.widget.TextView> ramByPid = new java.util.HashMap<>();
        final java.util.Map<Integer, View> rowByPid = new java.util.HashMap<>();
    }

    private final Runnable procTicker = new Runnable() {
        @Override public void run() {
            if (!recentsExtended || recentsOverlay == null) return;
            sampleProcesses();
            handler.postDelayed(this, 1000L);
        }
    };
    private int recentsCloseGeneration;
    private boolean recentsClosing;
    private View gestureBottomZone;
    private View gestureLeftEdge;
    private View gestureRightEdge;
    private View gestureHandle;
    private View edgeBrightnessSlider, edgeBrightnessFill, edgeVolumeSlider, edgeVolumeFill;
    private boolean adjustingEdge;
    private boolean gestureConsumed;
    private android.view.View backPreview;
    private android.graphics.Bitmap backSnap;
    private boolean backCaptureInFlight;
    private int backPreviewRegion = -1;
    private final Runnable backPreviewTimeout = () -> hideBackPreview(false);
    private float backInward;
    private int backCaptureGen;
    private int edgeRegion = -1;
    private SharedPreferences navigationPrefs;
    private float gestureStartX, gestureStartY;
    private long gestureDownTime;
    private long lastMoveTime;
    private float lastMoveY;
    private android.view.VelocityTracker gestureVelocity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SharedPreferences.OnSharedPreferenceChangeListener navigationStyleListener = (prefs, key) -> {
        if ("style".equals(key)) {
            handler.post(this::rebuildNavigationUi);
        } else if ("home_visible".equals(key)) {
            // While NOVA home is in front, keep the docked bar hidden so it never
            // covers the home dock buttons; it reappears over other apps.
            handler.post(() -> {
                if (prefs.getBoolean("home_visible", false)) hideBarWindows();
                else resetAutoHideTimer();
            });
        }
    };
    private static final long AUTO_HIDE_MS = 8_000L;
    private boolean commandReceiverRegistered;
    /**
     * The Dynamic Island lives in the activity/overlay, which cannot perform system Back or Home.
     * It sends this command broadcast instead and NavService executes the real global action.
     */
    private final BroadcastReceiver navCommandReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getStringExtra(EXTRA_NAV_ACTION);
            if (action == null) return;
            switch (action) {
                case NAV_BACK: performGlobalAction(GLOBAL_ACTION_BACK); break;
                case NAV_HOME: performGlobalAction(GLOBAL_ACTION_HOME); break;
                case NAV_RECENTS: toggleRecents(); break;
                case NAV_NOTIFICATIONS:
                    performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
                    break;
                case NAV_SCREENSHOT:
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
                    }
                    break;
                case NAV_POWER:
                    performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
                    break;
                case NAV_QUICK_CONTROLS:
                    try {
                        startActivity(new Intent(NavService.this, QuickControlsActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (RuntimeException ignored) { }
                    break;
                default: break;
            }
        }
    };

    /** Called by the island (or anything in NOVA) to reach the accessibility actions. */
    public static void sendCommand(Context context, String action) {
        if (context == null || action == null) return;
        Intent intent = new Intent(ACTION_NAV_COMMAND);
        intent.setPackage(context.getPackageName());
        intent.putExtra(EXTRA_NAV_ACTION, action);
        context.sendBroadcast(intent);
    }

    /** Stores a visibility flag and wakes the island so it can grow/shrink its nav row. */
    private void publishNavState(String key, boolean value) {
        if (navigationPrefs == null) return;
        if (navigationPrefs.getBoolean(key, false) == value) return;
        navigationPrefs.edit().putBoolean(key, value).apply();
        Intent state = new Intent(ACTION_NAV_STATE);
        state.setPackage(getPackageName());
        sendBroadcast(state);
    }

    private void publishBarHidden(boolean hidden) {
        publishNavState(KEY_BAR_HIDDEN, hidden);
    }

    private View navRevealStrip;
    private static final int GESTURE_BOTTOM = 0;
    private static final int GESTURE_LEFT_EDGE = 1;
    private static final int GESTURE_RIGHT_EDGE = 2;
    private int screenWidth, screenHeight, touchSlop;
    private final Runnable hideBar = () -> {
        List<View> windows = barWindows();
        if (!windows.isEmpty() && recentsOverlay == null) {
            publishBarHidden(true);
            final int generation = barGeneration;
            for (View window : windows) {
                Motion.exit(window, 0f, 0.98f, 240L, () -> {
                    if (barGeneration == generation && recentsOverlay == null) {
                        window.setVisibility(View.INVISIBLE);
                        window.setAlpha(1f); window.setScaleX(1f); window.setScaleY(1f);
                    }
                });
            }
            handler.postDelayed(this::installRevealStrip, 260L);
        }
    };

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private int immersiveFlags() {
        return View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
    }

    private void requestImmersive(View view) {
        if (view == null) return;
        // Keep sticky flags as a fallback even when WindowInsetsController is available.
        view.setSystemUiVisibility(immersiveFlags());
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            WindowInsetsController controller = view.getWindowInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            }
        }
    }

    private android.graphics.drawable.Drawable glassBackground() {
        return NovaTheme.glassStrong(this, 28);
    }

    private List<View> barWindows() {
        List<View> windows = new ArrayList<>();
        if (barBackground != null) windows.add(barBackground);
        windows.addAll(barButtons);
        return windows;
    }

    private boolean hasBar() {
        return barBackground != null || !barButtons.isEmpty();
    }

    private boolean barMissing() {
        if (barBackground == null
                || (barButtons.size() != 4 && barButtons.size() != 3)) return true;
        if (!attached(barBackground)) return true;
        for (View button : barButtons) if (!attached(button)) return true;
        return false;
    }

    /** Re-attaches navigation windows if the system drops them (common after screen off/unlock
     *  or when Funtouch reclaims the accessibility overlay). */
    private final Runnable navWatchdog = new Runnable() {
        @Override public void run() {
            if (wm != null && navigationPrefs != null) {
                boolean missing = isGestureNavigation()
                        ? !attached(gestureBottomZone) || !attached(gestureLeftEdge) || !attached(gestureRightEdge)
                        : barMissing();
                if (missing) rebuildNavigationUi();
            }
            handler.postDelayed(this, 5000L);
        }
    };

    private boolean attached(View view) {
        return view != null && view.isAttachedToWindow();
    }

    private final Runnable reapplyImmersive = () -> {
        for (View window : barWindows()) requestImmersive(window);
        if (recentsOverlay != null) requestImmersive(recentsOverlay);
        if (gestureBottomZone != null) requestImmersive(gestureBottomZone);
        if (gestureLeftEdge != null) requestImmersive(gestureLeftEdge);
        if (gestureRightEdge != null) requestImmersive(gestureRightEdge);
    };

    // Retry after app/window transitions because the foreground app can replace system-bar flags.
    private void scheduleImmersiveReapply() {
        handler.removeCallbacks(reapplyImmersive);
        handler.postDelayed(reapplyImmersive, 180L);
        handler.postDelayed(reapplyImmersive, 700L);
    }

    private void hideBarWindows() {
        handler.removeCallbacks(hideBar);
        if (!isGestureNavigation()) publishBarHidden(true);
        for (View window : barWindows()) {
            window.animate().cancel();
            window.setVisibility(View.INVISIBLE);
            window.setAlpha(1f); window.setScaleX(1f); window.setScaleY(1f);
        }
    }

    /** Delay before the bar hides itself, from Settings; 0 disables auto-hide. */
    private long autoHideDelay() {
        long value = navigationPrefs == null
                ? AUTO_HIDE_MS : navigationPrefs.getLong("autohide_ms", AUTO_HIDE_MS);
        if (value <= 0L) return 0L;
        return Math.max(5_000L, Math.min(10_000L, value));
    }

    private void resetAutoHideTimer() {
        if (recentsOverlay != null) return;
        List<View> windows = barWindows();
        if (windows.isEmpty()) return;
        if (navRevealStrip != null && wm != null) {
            try { wm.removeView(navRevealStrip); } catch (RuntimeException ignored) { }
            navRevealStrip = null;
        }
        if (navigationPrefs != null && navigationPrefs.getBoolean("home_visible", false)) {
            hideBarWindows();
            return;
        }
        handler.removeCallbacks(hideBar);
        boolean hidden = false;
        for (View window : windows) if (window.getVisibility() != View.VISIBLE) hidden = true;
        for (View window : windows) {
            if (hidden) {
                window.setVisibility(View.VISIBLE);
                Motion.enter(window, 0f, 0.97f, 0L, 180L);
            } else {
                window.animate().cancel();
                window.setAlpha(1f); window.setScaleX(1f); window.setScaleY(1f);
            }
        }
        publishBarHidden(false);
        long delay = autoHideDelay();
        if (delay > 0L) handler.postDelayed(hideBar, delay);
    }

    /**
     * A transparent strip at the bottom edge exists only while the bar is hidden, so the
     * bar can always be swiped or tapped back instead of being unreachable.
     */
    private void installRevealStrip() {
        if (navRevealStrip != null || wm == null) return;
        View strip = new View(this);
        strip.setBackgroundColor(0x01000000);
        strip.setClickable(true);
        strip.setContentDescription("Show NOVA navigation");
        strip.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                resetAutoHideTimer();
            }
            return true;
        });
        WindowManager.LayoutParams lp = overlayParams(
                Math.max(screenWidth, dp(1)), dp(30));
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        try {
            wm.addView(strip, lp);
            navRevealStrip = strip;
        } catch (RuntimeException ignored) { }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        live = this;
        handler.removeCallbacks(touchWatchRetry);
        handler.postDelayed(touchWatchRetry, 2000L);
        NovaUpdater.check(this, false);
        // Auto app-speed optimize after an update: a version jump means the
        // new build is uncompiled; compile now, restart stays screen-off only.
        // Delayed + guarded: never let optimize work crash the connect path.
        handler.postDelayed(() -> {
            try { PerfBoost.onScreenOff(this); } catch (RuntimeException ignored) { }
        }, 3000L);
        if (!focusLoop) { focusLoop = true; handler.postDelayed(focusTicker, 1000L); }
        ReminderStore.reschedule(this);
        try { SmartFreeze.sweep(this); } catch (RuntimeException ignored) { }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) return;
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        screenWidth = metrics.widthPixels;
        screenHeight = metrics.heightPixels;
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        navigationPrefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        navigationPrefs.registerOnSharedPreferenceChangeListener(navigationStyleListener);
        try {
            registerReceiver(navCommandReceiver, new IntentFilter(ACTION_NAV_COMMAND),
                    PERMISSION_NAV_COMMAND, null);
            commandReceiverRegistered = true;
        } catch (RuntimeException ignored) { }
        if (!statsReceiverRegistered) {
            try {
                IntentFilter sf = new IntentFilter();
                sf.addAction(Intent.ACTION_SCREEN_ON);
                sf.addAction(Intent.ACTION_SCREEN_OFF);
                sf.addAction(Intent.ACTION_SHUTDOWN);
                sf.addAction(Intent.ACTION_USER_PRESENT);
                sf.addAction(Intent.ACTION_POWER_CONNECTED);
                registerReceiver(statsReceiver, sf);
                statsReceiverRegistered = true;
            } catch (RuntimeException ignored) { }
        }
        if (!packageReceiverRegistered) {
            try {
                IntentFilter pf = new IntentFilter();
                pf.addAction(Intent.ACTION_PACKAGE_ADDED);
                pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
                pf.addDataScheme("package");
                registerReceiver(packageReceiver, pf);
                packageReceiverRegistered = true;
            } catch (RuntimeException ignored) { }
        }
        registerStepSensorIfEnabled();
        publishNavState(KEY_SERVICE_READY, true);
        if (!hasBar() && gestureBottomZone == null) rebuildNavigationUi();
        NavGuardService.start(this);
        handler.removeCallbacks(navWatchdog);
        handler.postDelayed(navWatchdog, 5000L);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (wm == null) return;
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        screenWidth = metrics.widthPixels;
        screenHeight = metrics.heightPixels;
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        rebuildNavigationUi();
    }

    private boolean isGestureNavigation() {
        return navigationPrefs != null
                && "gestures".equals(navigationPrefs.getString("style", "buttons3"));
    }

    /** Three buttons are the default; "buttons" keeps the four-button bar. */
    private boolean isThreeButtonNavigation() {
        return navigationPrefs == null
                || !"buttons".equals(navigationPrefs.getString("style", "buttons3"));
    }

    private void rebuildNavigationUi() {
        if (wm == null) return;
        removeBar();
        if (isGestureNavigation()) createGestureNavigation();
        else createButtonNavigation();
    }

    private WindowManager.LayoutParams overlayParams(int width, int height) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        lp.systemUiVisibility = immersiveFlags();
        return lp;
    }

    private void createButtonNavigation() {
        // Docked four-button bar: one non-touchable glass backing plus four separate tiny
        // button windows pinned to the bottom edge. Only the button windows can receive
        // touches, so taps beside the bar (and in its padding/gaps) fall through to the
        // app underneath instead of being swallowed by the overlay.
        barGeneration++;
        int buttonW = dp(52);
        int buttonH = dp(48);
        int padX = dp(6);
        int padY = dp(4);
        int bottomMargin = dp(6);
        boolean three = isThreeButtonNavigation();
        int buttonCount = three ? 3 : 4;
        int totalW = padX * 2 + buttonW * buttonCount;
        int totalH = padY * 2 + buttonH;
        // Landscape uses a vertical rail on one side instead of a bottom bar.
        boolean rail = screenWidth > screenHeight;
        boolean railLeft = "left".equals(navigationPrefs == null ? "right"
                : navigationPrefs.getString("nav_side", "right"));
        int gap = dp(4);
        if (rail) {
            totalW = padX * 2 + buttonW;
            totalH = padY * 2 + buttonH * buttonCount + gap * (buttonCount - 1);
        }

        View backing = new View(this);
        backing.setBackground(glassBackground());
        backing.setElevation(dp(14));
        WindowManager.LayoutParams bgParams = overlayParams(totalW, totalH);
        bgParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (rail) {
            // Position the backing from the same metrics as the buttons: END gravity
            // hugs the physical edge while DisplayMetrics excludes the system nav inset,
            // which left the buttons sticking out of the glass box.
            bgParams.gravity = Gravity.BOTTOM | Gravity.LEFT;
            bgParams.x = railLeft ? 0 : screenWidth - totalW;
            bgParams.y = Math.max(0, (screenHeight - totalH) / 2);
        } else {
            bgParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            bgParams.y = bottomMargin;
        }
        try {
            wm.addView(backing, bgParams);
            barBackground = backing;
            requestImmersive(backing);
        } catch (RuntimeException ignored) {
            barBackground = null;
        }

        int startX = Math.max(padX, (screenWidth - totalW) / 2 + padX);
        int buttonY = bottomMargin + padY;
        int[] xs = new int[buttonCount];
        int[] ys = new int[buttonCount];
        if (rail) {
            int railX = (railLeft ? 0 : screenWidth - totalW) + padX;
            int step = buttonH + gap;
            int top = (screenHeight - (step * buttonCount - gap)) / 2;
            for (int i = 0; i < buttonCount; i++) {
                xs[i] = railX;
                ys[i] = screenHeight - (top + i * step) - buttonH;
            }
        } else {
            for (int i = 0; i < buttonCount; i++) {
                xs[i] = startX + buttonW * i;
                ys[i] = buttonY;
            }
        }
        boolean ok = true;
        ok &= addDockedButton(xs[0], ys[0], buttonW, buttonH,
                R.drawable.ic_nav_back, "Back (hold to lock screen)",
                () -> performGlobalAction(GLOBAL_ACTION_BACK), this::lockScreen);
        ok &= addDockedButton(xs[1], ys[1], buttonW, buttonH,
                R.drawable.ic_nav_home, "Home (hold for screenshot)",
                () -> performGlobalAction(GLOBAL_ACTION_HOME), this::takeScreenshot);
        ok &= addDockedButton(xs[2], ys[2], buttonW, buttonH,
                R.drawable.ic_nav_recents, "Recent apps (hold to clear history)",
                this::toggleRecents, this::clearRecentsHistory);
        if (!three) {
            ok &= addDockedButton(xs[3], ys[3], buttonW, buttonH,
                    R.drawable.ic_nav_controls, "Notifications and quick settings",
                    () -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS), null);
        }
        if (!ok) {
            // Never leave a half-built bar behind; the watchdog will retry cleanly.
            removeBarButtons();
            barGeneration++;
            return;
        }
        scheduleImmersiveReapply();
        resetAutoHideTimer();
    }

    /** Adds one bottom-docked navigation button in its own small touchable window. */
    private boolean addDockedButton(int x, int y, int width, int height,
                                    int iconRes, String description, Runnable action, Runnable longAction) {
        ImageView button = new ImageView(this);
        button.setImageResource(iconRes);
        button.setColorFilter(0xFFEDEFF2);
        button.setContentDescription(description);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        button.setClickable(true);
        Motion.applyPress(button);
        button.setOnClickListener(v -> {
            resetAutoHideTimer();
            action.run();
        });
        if (longAction != null) {
            button.setOnLongClickListener(v -> {
                resetAutoHideTimer();
                longAction.run();
                return true;
            });
        }
        WindowManager.LayoutParams lp = overlayParams(width, height);
        lp.gravity = Gravity.BOTTOM | Gravity.LEFT;
        lp.x = x;
        lp.y = y;
        try {
            wm.addView(button, lp);
            barButtons.add(button);
            requestImmersive(button);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void removeBarButtons() {
        if (wm != null) {
            if (barBackground != null) {
                try { wm.removeView(barBackground); } catch (RuntimeException ignored) { }
            }
            for (View button : barButtons) {
                try { wm.removeView(button); } catch (RuntimeException ignored) { }
            }
        }
        barBackground = null;
        barButtons.clear();
    }

    private void createGestureNavigation() {
        // Touch-safe gesture navigation: every gesture zone is its own small overlay window.
        // A single full-screen overlay would swallow every touch on the device, leaving only
        // the edge/bottom strips able to receive input. Small windows let the rest of the
        // screen keep receiving normal taps.
        publishBarHidden(false);
        gestureLeftEdge = addGestureWindow(dp(24), ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.LEFT | Gravity.TOP, GESTURE_LEFT_EDGE);
        gestureRightEdge = addGestureWindow(dp(24), ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.RIGHT | Gravity.TOP, GESTURE_RIGHT_EDGE);

        FrameLayout bottom = new FrameLayout(this);
        bottom.setClickable(true);
        bottom.setBackgroundColor(0x01000000);
        bottom.setOnTouchListener((view, event) -> handleGesture(event, GESTURE_BOTTOM));

        View handle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(0xDDEAF2FF);
        handleBg.setCornerRadius(dp(4));
        handle.setBackground(handleBg);
        handle.setElevation(dp(8));
        handle.setContentDescription("NOVA gesture navigation handle");
        gestureHandle = handle;
        FrameLayout.LayoutParams handleParams = new FrameLayout.LayoutParams(dp(124), dp(6), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        handleParams.bottomMargin = dp(8);
        bottom.addView(handle, handleParams);

        WindowManager.LayoutParams lp = overlayParams(
                WindowManager.LayoutParams.MATCH_PARENT, dp(28));
        lp.gravity = Gravity.BOTTOM;
        try {
            wm.addView(bottom, lp);
            gestureBottomZone = bottom;
            showGestureHint();
            requestImmersive(bottom);
            scheduleImmersiveReapply();
        } catch (RuntimeException ex) {
            gestureBottomZone = null;
            gestureHandle = null;
            Toast.makeText(this, "NOVA gesture navigation could not open", Toast.LENGTH_LONG).show();
        }
    }

    /** Adds one small, touchable gesture strip. Touches outside its bounds reach the app below. */
    private View addGestureWindow(int width, int height, int gravity, int region) {
        View zone = new View(this);
        zone.setClickable(true);
        zone.setBackgroundColor(0x01000000);
        zone.setOnTouchListener((view, event) -> handleGesture(event, region));
        WindowManager.LayoutParams lp = overlayParams(width, height);
        lp.gravity = gravity;
        try {
            wm.addView(zone, lp);
            return zone;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private View makeEdgeSlider(int gravity) {
        FrameLayout track = new FrameLayout(this);
        track.setBackground(NovaTheme.pill(this, 6, 0x40101114, 0x33FFFFFF));
        View fill = new View(this);
        fill.setBackground(NovaTheme.pill(this, 6, NovaTheme.ACCENT, 0x00000000));
        fill.setPivotY(dp(170));
        fill.setScaleY(0f);
        track.addView(fill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.BOTTOM));
        track.setVisibility(View.INVISIBLE);
        WindowManager.LayoutParams lp = overlayParams(dp(12), dp(170));
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        lp.gravity = gravity;
        lp.x = dp(6);
        try {
            wm.addView(track, lp);
        } catch (RuntimeException ignored) { }
        return track;
    }

    private void showEdgeSlider(int region) {
        if (wm == null) return;
        if (region == GESTURE_LEFT_EDGE) {
            if (edgeBrightnessSlider == null) {
                edgeBrightnessSlider = makeEdgeSlider(Gravity.LEFT | Gravity.CENTER_VERTICAL);
                edgeBrightnessFill = ((ViewGroup) edgeBrightnessSlider).getChildAt(0);
            }
            int level = 128;
            try {
                level = Settings.System.getInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, 128);
            } catch (RuntimeException ignored) { }
            float frac = Math.max(0f, Math.min(1f, (level - 10) / 245f));
            if (edgeBrightnessFill != null) edgeBrightnessFill.setScaleY(frac);
            if (!Settings.System.canWrite(this)) {
                Toast.makeText(this, "Brightness hold needs system-settings permission",
                        Toast.LENGTH_SHORT).show();
            } else {
                try {
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                } catch (RuntimeException ignored) { }
            }
            edgeBrightnessSlider.setVisibility(View.VISIBLE);
        } else {
            if (edgeVolumeSlider == null) {
                edgeVolumeSlider = makeEdgeSlider(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                edgeVolumeFill = ((ViewGroup) edgeVolumeSlider).getChildAt(0);
            }
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            float frac = 0.5f;
            if (am != null && am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) > 0) {
                frac = (float) am.getStreamVolume(AudioManager.STREAM_MUSIC)
                        / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            }
            if (edgeVolumeFill != null) edgeVolumeFill.setScaleY(frac);
            edgeVolumeSlider.setVisibility(View.VISIBLE);
        }
    }

    private void applyEdgeValue(float rawY) {
        float frac = Math.max(0f, Math.min(1f, (screenHeight - rawY) / Math.max(1, screenHeight)));
        if (edgeRegion == GESTURE_LEFT_EDGE) {
            if (edgeBrightnessFill != null) edgeBrightnessFill.setScaleY(frac);
            if (Settings.System.canWrite(this)) {
                try {
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS, 10 + Math.round(frac * 245));
                } catch (RuntimeException ignored) { }
            }
        } else if (edgeRegion == GESTURE_RIGHT_EDGE) {
            if (edgeVolumeFill != null) edgeVolumeFill.setScaleY(frac);
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) {
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                try {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(frac * max), 0);
                } catch (RuntimeException ignored) { }
            }
        }
    }

    private void hideEdgeSliders() {
        if (edgeBrightnessSlider != null) edgeBrightnessSlider.setVisibility(View.INVISIBLE);
        if (edgeVolumeSlider != null) edgeVolumeSlider.setVisibility(View.INVISIBLE);
    }

    // ---- predictive back: a small black bezel tab peels toward the finger ----
    // The screen itself never distorts: a live snapshot preview sits still
    // while a solid black wedge (the bezel tab being pulled) grows out of
    // the gesture edge toward the finger, centered on its height.
    // Releasing past the threshold slings the tab out and fires Back;
    // releasing early springs the tab back into the bezel. Captures are
    // generation-guarded and bitmaps are GC-owned (never recycled while
    // a view can still draw them).

    /** Still snapshot + a black bezel tab that peels out toward the finger. */
    private static final class BackBlobView extends android.view.View {
        private static final int MW = 28, MH = 56;
        private android.graphics.Bitmap bmp;
        private float[] verts;
        float wedgeW;
        float fingerY;
        boolean fromLeft = true;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Paint edgePaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path edgePath = new android.graphics.Path();

        {
            edgePaint.setStyle(android.graphics.Paint.Style.FILL);
            edgePaint.setColor(0xFF000000);
        }

        BackBlobView(android.content.Context c) { super(c); }

        void setBitmap(android.graphics.Bitmap b) {
            bmp = b;
            verts = null;
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, oh == 0 ? 0 : ow, oh);
            if (w <= 0 || h <= 0) return;
            int n = (MW + 1) * (MH + 1) * 2;
            verts = new float[n];
            int k = 0;
            for (int j = 0; j <= MH; j++) {
                for (int i = 0; i <= MW; i++) {
                    verts[k++] = w * i / (float) MW;
                    verts[k++] = h * j / (float) MH;
                }
            }
        }

        void applyBlob() {
            invalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            // UI only: no snapshot — the live app keeps running behind
            // the transparent window; only the bezel tab is drawn.
            if (false && bmp == null) return;
            if (wedgeW > 1f) {
                float h = getHeight(), w = getWidth();
                float half = NovaTheme.dp(getContext(), 34);
                float fy = Math.max(half, Math.min(h - half, fingerY));
                float wob = (float) Math.sin(android.os.SystemClock.uptimeMillis() / 90.0)
                        * NovaTheme.dp(getContext(), 3);
                edgePath.reset();
                if (fromLeft) {
                    edgePath.moveTo(0, fy - half);
                    edgePath.cubicTo(wedgeW * 0.78f, fy - half * 0.55f + wob,
                            wedgeW * 0.78f, fy + half * 0.55f - wob, 0, fy + half);
                } else {
                    edgePath.moveTo(w, fy - half);
                    edgePath.cubicTo(w - wedgeW * 0.78f, fy - half * 0.55f + wob,
                            w - wedgeW * 0.78f, fy + half * 0.55f - wob, w, fy + half);
                }
                edgePath.close();
                canvas.drawPath(edgePath, edgePaint);
            }
        }
    }

    private void ensureBackPreview(final int region) {
        if (!liquidFx()) return;
        if (backPreview != null || recentsOverlay != null) return;
        showBackPreview(region);
    }

    private void showBackPreview(int region) {
        if (backPreview != null || wm == null) return;
        BackBlobView iv = new BackBlobView(this);
        iv.fromLeft = region == GESTURE_LEFT_EDGE;
        iv.fingerY = Math.max(1, screenHeight) / 2f;
        backPreviewRegion = region;
        // No outline/elevation: a fullscreen view's shadow reads as a
        // rectangular border on every edge. The droplet tab is the only
        // visual.
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.y = barHeight(this, "status_bar_height");
        try {
            wm.addView(iv, lp);
            backPreview = iv;
            handler.removeCallbacks(backPreviewTimeout);
            handler.postDelayed(backPreviewTimeout, 1500L);
        } catch (RuntimeException e) { }
    }

    private void updateBackPreview(int region, float inwardPx, float rawY) {
        if (!(backPreview instanceof BackBlobView)) return;
        BackBlobView iv = (BackBlobView) backPreview;
        // Just a tiny indicator: small black tab, screen untouched.
        iv.wedgeW = Math.min(inwardPx * 0.7f, dp(28));
        iv.fingerY = rawY - barHeight(this, "status_bar_height");
        iv.applyBlob();
    }

    private void hideBackPreview(boolean complete) {
        handler.removeCallbacks(backPreviewTimeout);
        backCaptureGen++;
        final android.view.View iv = backPreview;
        backPreview = null;
        backSnap = null;
        backCaptureInFlight = false;
        if (iv == null) return;
        iv.animate().cancel();
        if (iv instanceof BackBlobView) {
            final BackBlobView blob = (BackBlobView) iv;
            final float startW = blob.wedgeW;
            android.animation.ValueAnimator anim;
            if (complete) {
                final float targetW = dp(64);
                anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
                anim.setDuration(170);
                anim.addUpdateListener(a -> {
                    float f = (float) a.getAnimatedValue();
                    blob.wedgeW = startW + (targetW - startW) * f;
                    blob.setAlpha(1f - f);
                    blob.applyBlob();
                });
            } else {
                anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
                anim.setDuration(380);
                anim.setInterpolator(new SpringInterpolator(0.55f, 380L));
                anim.addUpdateListener(a -> {
                    float f = (float) a.getAnimatedValue();
                    blob.wedgeW = startW * (1f - f);
                    blob.applyBlob();
                });
            }
            anim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    removeBackPreview(iv);
                }
            });
            anim.start();
        } else {
            removeBackPreview(iv);
        }
    }

    private void removeBackPreview(android.view.View iv) {
        if (wm != null && iv != null) {
            try { wm.removeView(iv); } catch (RuntimeException ignored) { }
        }
        // Bitmap intentionally not recycled: GC owns it once detached,
        // so no draw-after-recycle race is possible.
    }

    private boolean handleGesture(MotionEvent event, int region) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                gestureConsumed = false;
                backCaptureInFlight = false;
                backInward = 0f;
                gestureStartX = event.getRawX();
                gestureStartY = event.getRawY();
                gestureDownTime = System.currentTimeMillis();
                lastMoveTime = gestureDownTime;
                lastMoveY = gestureStartY;
                if (gestureVelocity == null) gestureVelocity = android.view.VelocityTracker.obtain();
                gestureVelocity.clear();
                gestureVelocity.addMovement(event);
                showGestureHint();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (gestureVelocity != null) gestureVelocity.addMovement(event);
                // Only a real movement counts; finger jitter while holding must not
                // keep refreshing the "last move" timestamp.
                if (Math.abs(event.getRawY() - lastMoveY) > dp(4)) {
                    lastMoveY = event.getRawY();
                    lastMoveTime = System.currentTimeMillis();
                }
                if (region == GESTURE_LEFT_EDGE || region == GESTURE_RIGHT_EDGE) {
                    float inward = region == GESTURE_LEFT_EDGE
                            ? event.getRawX() - gestureStartX
                            : gestureStartX - event.getRawX();
                    backInward = inward;
                    if (!adjustingEdge && !gestureConsumed && recentsOverlay == null && inward > dp(12)) {
                        ensureBackPreview(region);
                        updateBackPreview(region, inward, event.getRawY());
                    }
                    if (adjustingEdge && inward > dp(48)) {
                        // Pulled inward mid-hold: this is a Back swipe, not an adjustment.
                        adjustingEdge = false;
                        edgeRegion = -1;
                        hideEdgeSliders();
                        hideBackPreview(true);
                        gestureConsumed = true;
                        if (recentsOverlay == null) performGlobalAction(GLOBAL_ACTION_BACK);
                    } else if (!adjustingEdge && !gestureConsumed
                            && System.currentTimeMillis() - gestureDownTime > 350L
                            && inward <= dp(20)) {
                        // Only a hold that stayed at the edge becomes an
                        // adjustment; a slow inward drag is a Back swipe.
                        adjustingEdge = true;
                        edgeRegion = region;
                        showEdgeSlider(region);
                        hideBackPreview(false);
                    }
                    if (adjustingEdge && region == edgeRegion) {
                        applyEdgeValue(event.getRawY());
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (TouchLockService.isRunning()) {
                    float udx = event.getRawX() - gestureStartX;
                    float udy = event.getRawY() - gestureStartY;
                    boolean unlock = (region == GESTURE_LEFT_EDGE && udx > dp(36))
                            || (region == GESTURE_RIGHT_EDGE && udx < -dp(36))
                            || (region == GESTURE_BOTTOM && udy < -dp(36));
                    if (unlock) {
                        TouchLockService.stop(this);
                        adjustingEdge = false;
                        edgeRegion = -1;
                        hideEdgeSliders();
                        hideBackPreview(false);
                        return true;
                    }
                }
                if (gestureConsumed) {
                    gestureConsumed = false;
                    hideBackPreview(false);
                    return true;
                }
                if (adjustingEdge) {
                    adjustingEdge = false;
                    edgeRegion = -1;
                    hideEdgeSliders();
                    return true;
                }
                float dx = event.getRawX() - gestureStartX;
                float dy = event.getRawY() - gestureStartY;
                long now = System.currentTimeMillis();
                float velocityY = 0f;
                if (gestureVelocity != null) {
                    gestureVelocity.addMovement(event);
                    gestureVelocity.computeCurrentVelocity(1000);
                    velocityY = gestureVelocity.getYVelocity();
                    gestureVelocity.recycle();
                    gestureVelocity = null;
                }
                // Fast flick = Home. A slow drag or a hold before lifting = Recents.
                boolean quickFlick = -velocityY > dp(500);
                boolean held = now - lastMoveTime > 180L;
                float threshold = dp(48);
                if (recentsOverlay != null && region != GESTURE_BOTTOM) {
                    // Recents is up: sideways edge swipes scroll it, they never go Back.
                } else if (region == GESTURE_LEFT_EDGE && dx > threshold) {
                    hideBackPreview(true);
                    performGlobalAction(GLOBAL_ACTION_BACK);
                } else if (region == GESTURE_RIGHT_EDGE && dx < -threshold) {
                    hideBackPreview(true);
                    performGlobalAction(GLOBAL_ACTION_BACK);
                } else if (region == GESTURE_BOTTOM && dy < -threshold) {
                    // Quick swipe up: Home. Swipe up and pause: Recents.
                    if (recentsOverlay != null) { /* Recents stays up; close it with its own gestures */ }
                    else if (quickFlick && !held) performGlobalAction(GLOBAL_ACTION_HOME);
                    else toggleRecents();
                } else if (region == GESTURE_BOTTOM && dy > threshold) {
                    if (recentsOverlay == null) performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
                }
                hideBackPreview(false);
                return true;
            case MotionEvent.ACTION_CANCEL:
                adjustingEdge = false;
                gestureConsumed = false;
                edgeRegion = -1;
                hideEdgeSliders();
                hideBackPreview(false);
                return true;
            default:
                return true;
        }
    }

    private final Runnable hideGestureHint = () -> {
        if (gestureHandle != null) {
            Motion.exit(gestureHandle, 0f, 0.92f, 200L, () -> {
                if (gestureHandle != null) gestureHandle.setVisibility(View.INVISIBLE);
            });
        }
    };

    private void showGestureHint() {
        if (gestureHandle == null) return;
        handler.removeCallbacks(hideGestureHint);
        gestureHandle.setVisibility(View.VISIBLE);
        gestureHandle.setAlpha(1f);
        gestureHandle.setScaleX(1f);
        gestureHandle.setScaleY(1f);
        handler.postDelayed(hideGestureHint, AUTO_HIDE_MS);
    }

    private void add(LinearLayout pill, int iconRes, String description, Runnable action) {
        add(pill, iconRes, description, action, null);
    }

    private void add(LinearLayout pill, int iconRes, String description, Runnable action, Runnable longAction) {
        ImageView b = new ImageView(this);
        b.setImageResource(iconRes);
        b.setColorFilter(0xFFEDEFF2);
        b.setContentDescription(description);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        b.setOnClickListener(v -> {
            resetAutoHideTimer();
            action.run();
        });
        if (longAction != null) {
            b.setOnLongClickListener(v -> {
                resetAutoHideTimer();
                longAction.run();
                return true;
            });
        }
        b.setOnTouchListener((v, ev) -> {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) Motion.pressDown(v);
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) Motion.pressUp(v);
            if (a == MotionEvent.ACTION_UP) resetAutoHideTimer();
            return false;
        });
        pill.addView(b, new LinearLayout.LayoutParams(dp(52), dp(48)));
    }

    private void lockScreen() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        } else {
            Toast.makeText(this, "Lock screen needs Android 9 or newer", Toast.LENGTH_SHORT).show();
        }
    }

    private void takeScreenshot() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
        } else {
            Toast.makeText(this, "Screenshot needs Android 9 or newer", Toast.LENGTH_SHORT).show();
        }
    }

    private void clearRecentsHistory() {
        RecentApps.clear(this);
        if (recentsOverlay != null) refreshRecentList();
        Toast.makeText(this, "Recent apps cleared", Toast.LENGTH_SHORT).show();
    }

    private String lastRecorded = "";

    /** Every app that reaches the screen joins Recents, however it was opened. */
    private void recordForeground(String pkg) {
        if (pkg.equals(lastRecorded) || pkg.equals(getPackageName()) || pkg.equals("android")
                || pkg.equals("com.android.systemui")) return;
        lastRecorded = pkg;
        try {
            if (getPackageManager().getLaunchIntentForPackage(pkg) != null) {
                RecentApps.record(this, pkg);
            }
        } catch (RuntimeException ignored) { }
    }

    private void toggleRecents() {
        if (recentsOverlay != null) {
            removeRecents();
            return;
        }

        handler.removeCallbacks(hideGestureHint);
        if (gestureHandle != null) {
            gestureHandle.animate().cancel();
            gestureHandle.setAlpha(0f);
            gestureHandle.setVisibility(View.INVISIBLE);
        }
        FrameLayout overlay = new FrameLayout(this);
        // Floating windows over the current app: no fullscreen sheet.
        View scrim = new View(this);
        scrim.setBackgroundColor(0x26000000);
        final float[] scrimDownY = {0f};
        final float[] scrimDownX = {0f};
        scrim.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                scrimDownY[0] = event.getRawY();
                scrimDownX[0] = event.getRawX();
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float dy = event.getRawY() - scrimDownY[0];
                float dx = event.getRawX() - scrimDownX[0];
                if (isDownSwipe(dx, dy) || (Math.abs(dy) < dp(10) && Math.abs(dx) < dp(10))) removeRecents();
                else if (-dy > dp(56) && -dy > Math.abs(dx) * 1.6f) extendRecents();
                return true;
            }
            return event.getActionMasked() == MotionEvent.ACTION_MOVE;
        });
        recentsScrim = scrim;
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final TrackScroll scroll = new TrackScroll(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        final float[] scrollDownY = {0f};
        final float[] scrollDownX = {0f};
        scroll.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float dy = event.getRawY() - scroll.downY;
                float dx = event.getRawX() - scroll.downX;
                if (isDownSwipe(dx, dy)) removeRecents();
                else if (-dy > dp(56) && -dy > Math.abs(dx) * 1.6f) extendRecents();
            }
            return false;
        });
        recentList = new LinearLayout(this);
        recentList.setOrientation(LinearLayout.HORIZONTAL);
        recentList.setGravity(Gravity.CENTER_VERTICAL);
        recentList.setPadding(dp(8), dp(16), dp(8), dp(16));
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        scroll.addView(recentList, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Mini window: the bottom gesture line transforms into this floating
        // card holding the recent apps, springing up from the bottom edge.
        LinearLayout miniCard = new LinearLayout(this);
        miniCard.setOrientation(LinearLayout.VERTICAL);
        miniCard.setBackground(glassBackground());
        miniCard.setElevation(dp(16));
        miniCard.setPadding(dp(8), dp(8), dp(8), dp(6));
        miniCard.setClickable(true);
        int miniW = Math.min(getResources().getDisplayMetrics().widthPixels - dp(24), dp(460));
        FrameLayout.LayoutParams miniLp = new FrameLayout.LayoutParams(
                miniW, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        miniLp.bottomMargin = isGestureNavigation() ? dp(22) : dp(88);
        overlay.addView(miniCard, miniLp);
        recentsMiniCard = miniCard;
        recentsMiniScroll = scroll;

        FrameLayout miniHead = new FrameLayout(this);
        miniHead.setClipChildren(false);
        miniHead.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)));
        View miniGrab = new View(this);
        GradientDrawable miniGrabBg = new GradientDrawable();
        miniGrabBg.setCornerRadius(dp(3));
        miniGrabBg.setColor(0x66FFFFFF);
        miniGrab.setBackground(miniGrabBg);
        miniHead.addView(miniGrab, new FrameLayout.LayoutParams(
                dp(38), dp(5), Gravity.CENTER));
        miniCard.addView(miniHead);
        miniCard.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(236)));

        ImageView clear = new ImageView(this);
        clear.setImageResource(R.drawable.ic_delete);
        clear.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        clear.setPadding(dp(11), dp(11), dp(11), dp(11));
        clear.setBackground(NovaTheme.pill(this, 22, 0xFF14161A, 0));
        clear.setElevation(dp(2));
        clear.setContentDescription("Clear all recent apps");
        Motion.applyPress(clear);
        clear.setOnClickListener(v -> clearRecentListAnimated());
        miniHead.addView(clear, new FrameLayout.LayoutParams(
                dp(34), dp(34), Gravity.CENTER_VERTICAL | Gravity.END));
        clear.setTranslationY(dp(36));
        clear.setAlpha(0f);
        clear.animate().translationY(0f).alpha(1f)
                .setInterpolator(new SpringInterpolator(0.7f, 420L))
                .setDuration(420L)
                .setStartDelay(160L)
                .start();
        recentsClearBtn = clear;

        LinearLayout panelNav = new LinearLayout(this);
        panelNav.setOrientation(LinearLayout.HORIZONTAL);
        panelNav.setGravity(Gravity.CENTER);
        panelNav.setPadding(dp(6), dp(4), dp(6), dp(4));
        panelNav.setBackground(glassBackground());
        panelNav.setElevation(dp(14));
        // The Recents nav pill mirrors the navigation style in use: three or
        // four buttons, and none at all in gesture mode (swipe down/cards).
        if (!isGestureNavigation()) {
            add(panelNav, R.drawable.ic_nav_back, "Close Recents (hold to lock)", this::removeRecents, this::lockScreen);
            add(panelNav, R.drawable.ic_nav_home, "Home (hold for screenshot)", () -> {
                removeRecentsNow();
                performGlobalAction(GLOBAL_ACTION_HOME);
            }, this::takeScreenshot);
            add(panelNav, R.drawable.ic_nav_recents, "Close Recents (hold to clear)", this::removeRecents, this::clearRecentsHistory);
            if (!isThreeButtonNavigation()) {
                add(panelNav, R.drawable.ic_nav_controls, "Notifications and quick settings", () -> {
                    removeRecentsNow();
                    performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
                });
            }
            FrameLayout.LayoutParams panelNavParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            panelNavParams.bottomMargin = dp(14);
            overlay.addView(panelNav, panelNavParams);
            recentsNavPill = panelNav;
        }

        recentsPanel = buildRecentsPanel();
        overlay.addView(recentsPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        lp.systemUiVisibility = immersiveFlags();
        try {
            wm.addView(overlay, lp);
            recentsOverlay = overlay;
            recentsCloseGeneration++;
            recentsClosing = false;
            recentsExtended = false;
            overlay.setAlpha(0f);
            overlay.animate().alpha(1f).setDuration(90L).start();
            requestImmersive(overlay);
            scheduleImmersiveReapply();
            refreshRecentList();
            if (recentsMiniCard != null) {
                final View mc = recentsMiniCard;
                mc.post(() -> morphRecents(true, null));
            }
        } catch (RuntimeException ex) {
            recentsOverlay = null;
            recentList = null;
            Toast.makeText(this, "NOVA Recents could not open", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------ Nav Recent stages

    /** Stage 1 is the mini card row (built in toggleRecents). Stage 2 is this
     *  extended panel: one horizontally-scrolling column per app with its
     *  live processes, each killable, plus per-app Stop/Disable. */
    private View buildRecentsPanel() {
        FrameLayout panel = new FrameLayout(this);
        panel.setVisibility(View.GONE);

        // Island-like floating card: capped width, anchored top-center,
        // springs from its own bottom edge (not a fullscreen sheet).
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(NovaTheme.pill(this, 26, 0xF214181F, 0));
        card.setElevation(dp(16));
        card.setPadding(dp(6), dp(8), dp(6), dp(10));
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(screenW - dp(24), dp(460));
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                cardW, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        cardLp.bottomMargin = dp(20);
        panel.addView(card, cardLp);
        recentsCard = card;

        View grab = new View(this);
        GradientDrawable grabBg = new GradientDrawable();
        grabBg.setCornerRadius(dp(3));
        grabBg.setColor(0x66FFFFFF);
        grab.setBackground(grabBg);
        LinearLayout.LayoutParams grabLp = new LinearLayout.LayoutParams(dp(38), dp(5));
        grabLp.gravity = Gravity.CENTER_HORIZONTAL;
        grabLp.topMargin = dp(2);
        grabLp.bottomMargin = dp(8);
        card.addView(grab, grabLp);

        final TrackScroll scroller = new TrackScroll(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setFillViewport(true);
        final float[] downY = {0f};
        final float[] downX = {0f};
        scroller.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downY[0] = event.getRawY();
                downX[0] = event.getRawX();
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                    && isDownSwipe(event.getRawX() - scroller.downX, event.getRawY() - scroller.downY)) {
                collapseRecentsToMini();
            }
            return false;
        });
        recentsProcScroll = scroller;
        recentsProcList = new LinearLayout(this);
        recentsProcList.setOrientation(LinearLayout.HORIZONTAL);
        recentsProcList.setGravity(Gravity.TOP);
        recentsProcList.setPadding(dp(6), dp(2), dp(6), dp(4));
        scroller.addView(recentsProcList, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(272)));

        panel.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downY[0] = event.getRawY();
                downX[0] = event.getRawX();
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                if (isDownSwipe(event.getRawX() - downX[0], event.getRawY() - downY[0])) collapseRecentsToMini();
                return true;
            }
            return event.getActionMasked() == MotionEvent.ACTION_MOVE;
        });
        return panel;
    }

    /** Swipe up on Nav Recent: the mini window springs open into the extended
     *  processes view, growing out of the bottom gesture edge. */
    private void extendRecents() {
        if (recentsExtended || recentsOverlay == null || recentsPanel == null) return;
        recentsExtended = true;
        final View panel = recentsPanel;
        if (recentsMiniCard != null) {
            final View mc = recentsMiniCard;
            mc.animate().cancel();
            mc.setPivotX(mc.getWidth() / 2f);
            mc.setPivotY(mc.getHeight());
            mc.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(160L)
                    .withEndAction(() -> mc.setVisibility(View.GONE)).start();
        }
        if (recentsMiniScroll != null) {
            recentsMiniScroll.animate().cancel();
            recentsMiniScroll.setAlpha(1f);
        }
        if (recentsClearBtn != null) {
            recentsClearBtn.animate().cancel();
            recentsClearBtn.animate().alpha(0f).setDuration(120L).start();
        }
        panel.setVisibility(View.VISIBLE);
        final View card = recentsCard;
        float fromScaleX = 0.85f;
        float fromScaleY = 0.7f;
        if (card != null && recentsMiniCard != null
                && card.getWidth() > 0 && card.getHeight() > 0
                && recentsMiniCard.getWidth() > 0 && recentsMiniCard.getHeight() > 0) {
            fromScaleX = Math.max(0.55f, Math.min(1f,
                    (float) recentsMiniCard.getWidth() / Math.max(1, card.getWidth())));
            fromScaleY = Math.max(0.55f, Math.min(1f,
                    (float) recentsMiniCard.getHeight() / Math.max(1, card.getHeight())));
        }
        if (card != null) {
            final float fsx = fromScaleX;
            final float fsy = fromScaleY;
            card.animate().cancel();
            card.post(() -> {
                card.setPivotX(card.getWidth() / 2f);
                card.setPivotY(card.getHeight());
                card.setTranslationY(dp(24));
                card.setScaleX(fsx);
                card.setScaleY(fsy);
                card.setAlpha(0.9f);
                card.animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                        .setInterpolator(new SpringInterpolator(0.62f, 440L))
                        .setDuration(440L)
                        .start();
            });
        }
        procColumns.clear();
        procOrderKey = null;
        if (recentsProcList != null) recentsProcList.removeAllViews();
        sampleProcesses();
        handler.removeCallbacks(procTicker);
        handler.postDelayed(procTicker, 1000L);
    }

    /** Swipe down on the extended view: shrink back to the mini Nav Recent. */
    private void collapseRecentsToMini() {
        if (!recentsExtended) return;
        recentsExtended = false;
        handler.removeCallbacks(procTicker);
        final View panel = recentsPanel;
        final View card = recentsCard;
        if (panel != null) {
            if (card != null) {
                card.animate().cancel();
                card.animate().translationY(dp(48)).alpha(0f).scaleX(0.94f).scaleY(0.94f)
                        .setDuration(160L)
                        .withEndAction(() -> {
                            panel.setVisibility(View.GONE);
                            card.setAlpha(1f);
                            card.setTranslationY(0f);
                            card.setScaleX(1f);
                            card.setScaleY(1f);
                        }).start();
            } else {
                panel.setVisibility(View.GONE);
            }
        }
        if (recentsMiniCard != null) {
            final View mc = recentsMiniCard;
            mc.animate().cancel();
            mc.setVisibility(View.VISIBLE);
            mc.post(() -> {
                mc.setPivotX(mc.getWidth() / 2f);
                mc.setPivotY(mc.getHeight());
                mc.setTranslationY(dp(40));
                mc.setScaleX(0.92f);
                mc.setScaleY(0.92f);
                mc.setAlpha(0f);
                mc.animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                        .setInterpolator(new SpringInterpolator(0.7f, 360L))
                        .setDuration(360L)
                        .start();
            });
        }
        if (recentsMiniScroll != null) {
            recentsMiniScroll.animate().cancel();
            recentsMiniScroll.setAlpha(1f);
        }
        if (recentsClearBtn != null) {
            recentsClearBtn.animate().cancel();
            recentsClearBtn.setAlpha(1f);
        }
    }

    // ------------------------------------------------------------ extended processes

    private void sampleProcesses() {
        if (procInFlight || !recentsExtended) return;
        if (!NovaShizuku.canUse()) {
            showProcFallback();
            return;
        }
        procInFlight = true;
        NovaShizuku.exec(this, "ps -A -o RSS,PID,NAME | sort -rn | head -200", (ok, output) -> {
            procInFlight = false;
            if (!recentsExtended || recentsProcList == null) return;
            if (!ok || output == null || output.trim().isEmpty()) {
                showProcFallback();
                return;
            }
            applyProcSample(output);
        });
    }

    private void applyProcSample(String output) {
        ensureProcPackages();
        java.util.Map<String, java.util.List<String[]>> byPkg = new java.util.LinkedHashMap<>();
        java.util.Map<String, Long> totals = new java.util.HashMap<>();
        for (String line : output.split("\n")) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 3) continue;
            long rss;
            int pid;
            try {
                rss = Long.parseLong(parts[0]);
                pid = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ex) {
                continue;
            }
            if (rss <= 0) continue;
            String procName = parts[2];
            String pkg = resolveProcPackage(procName);
            if (pkg == null) pkg = "android";
            if (procHideActive("pkg:" + pkg) || procHideActive("pid:" + pid)) continue;
            java.util.List<String[]> rows = byPkg.get(pkg);
            if (rows == null) {
                rows = new ArrayList<>();
                byPkg.put(pkg, rows);
            }
            rows.add(new String[]{procName, String.valueOf(pid), String.valueOf(rss)});
            totals.put(pkg, totals.getOrDefault(pkg, 0L) + rss);
        }
        java.util.List<String> pkgs = new ArrayList<>(byPkg.keySet());
        pkgs.sort((a, b) -> Long.compare(totals.getOrDefault(b, 0L), totals.getOrDefault(a, 0L)));
        if (pkgs.size() > 18) pkgs = new ArrayList<>(pkgs.subList(0, 18));
        if (pkgs.isEmpty()) {
            showProcFallback();
            return;
        }
        String key = android.text.TextUtils.join("|", pkgs);
        if (!key.equals(procOrderKey)) {
            procOrderKey = key;
            int sx = recentsProcScroll != null ? recentsProcScroll.getScrollX() : 0;
            recentsProcList.removeAllViews();
            procColumns.keySet().retainAll(pkgs);
            int ci = 0;
            for (String pkg : pkgs) {
                ProcColumn col = procColumns.get(pkg);
                if (col == null) {
                    col = buildProcColumn(pkg, procProtected(pkg), true);
                    if (col == null) continue;
                    procColumns.put(pkg, col);
                    loadProcIcon(col, pkg, ci);
                }
                recentsProcList.addView(col.root);
                ci++;
            }
            if (recentsProcScroll != null && sx != 0) {
                final int targetX = sx;
                recentsProcScroll.post(() -> recentsProcScroll.scrollTo(targetX, 0));
            }
        }
        for (String pkg : pkgs) {
            ProcColumn col = procColumns.get(pkg);
            if (col == null) continue;
            boolean blocked = procProtected(pkg);
            java.util.List<String[]> rows = byPkg.get(pkg);
            col.total.setText(procMb(totals.getOrDefault(pkg, 0L)) + (rows.size() > 1 ? " \u00D7" + rows.size() : ""));
            java.util.Set<Integer> live = new java.util.HashSet<>();
            for (String[] r : rows) {
                int pid = Integer.parseInt(r[1]);
                long rss = Long.parseLong(r[2]);
                live.add(pid);
                android.widget.TextView ram = col.ramByPid.get(pid);
                if (ram != null) {
                    ram.setText(procMb(rss));
                    continue;
                }
                View row = buildProcRow(col, pkg, blocked, pid, r[0], rss);
                col.rowByPid.put(pid, row);
                col.body.addView(row);
            }
            java.util.List<Integer> stale = new ArrayList<>();
            for (Integer pid : col.rowByPid.keySet()) {
                if (!live.contains(pid)) stale.add(pid);
            }
            for (Integer pid : stale) {
                View v = col.rowByPid.remove(pid);
                col.ramByPid.remove(pid);
                if (v != null) col.body.removeView(v);
            }
        }
    }

    private void showProcFallback() {
        if (recentsProcList == null || "fallback".equals(procOrderKey)) return;
        procOrderKey = "fallback";
        ensureProcPackages();
        procColumns.clear();
        recentsProcList.removeAllViews();
        java.util.List<String> packages = RecentApps.get(this);
        int shown = 0;
        for (String pkg : packages) {
            if (shown >= 12) break;
            ProcColumn col = buildProcColumn(pkg, procBlocked.contains(pkg), false);
            if (col == null) continue;
            col.total.setText("\u2014");
            ImageView note = new ImageView(this);
            note.setImageResource(R.drawable.ic_proc_block);
            note.setAlpha(0.4f);
            note.setContentDescription("Needs Shizuku");
            note.setPadding(dp(4), dp(8), dp(4), 0);
            col.body.addView(note, new LinearLayout.LayoutParams(dp(28), dp(32)));
            procColumns.put(pkg, col);
            recentsProcList.addView(col.root);
            loadProcIcon(col, pkg, shown);
            shown++;
        }
    }

    private ProcColumn buildProcColumn(final String pkg, boolean blocked, boolean fullActions) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            final String label = String.valueOf(pm.getApplicationLabel(info));
            ProcColumn col = new ProcColumn();
            col.pkg = pkg;
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackground(NovaTheme.pill(this, 20, 0xFF14161A, 0));
            root.setPadding(dp(10), dp(10), dp(10), dp(12));
            LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                    dp(232), ViewGroup.LayoutParams.WRAP_CONTENT);
            rootLp.rightMargin = dp(10);
            root.setLayoutParams(rootLp);
            col.root = root;

            LinearLayout head = new LinearLayout(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            ImageView iv = new ImageView(this);
            iv.setContentDescription(label);
            col.iconView = iv;
            head.addView(iv, new LinearLayout.LayoutParams(dp(30), dp(30)));
            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(8), 0, dp(6), 0);
            TextView name = new TextView(this);
            name.setText(label);
            name.setTextColor(TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            name.setTypeface(NovaType.strong());
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            labels.addView(name);
            col.total = new TextView(this);
            col.total.setTextColor(DIM);
            col.total.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            col.total.setTypeface(NovaType.mono());
            labels.addView(col.total);
            head.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            head.setClickable(true);
            head.setContentDescription("Open " + label);
            head.setOnClickListener(v -> launchRecent(pkg, label));
            root.addView(head);

            if (!blocked) {
                LinearLayout actions = new LinearLayout(this);
                actions.setPadding(dp(2), dp(8), dp(2), 0);
                ImageView stop = procIcon(R.drawable.ic_proc_stop, false);
                stop.setContentDescription("Stop " + label);
                LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                stopLp.rightMargin = dp(6);
                stopLp.width = dp(36);
                stopLp.height = dp(28);
                stop.setLayoutParams(stopLp);
                stop.setOnClickListener(v -> {
                    procHidden.put("pkg:" + pkg, android.os.SystemClock.uptimeMillis() + 4000L);
                    dropProcColumn(col);
                    if (fullActions) {
                        NovaShizuku.exec(NavService.this,
                                "(am force-stop " + pkg + " >/dev/null 2>&1 &)", (ok2, out2) -> { });
                    } else {
                        stopPackage(pkg);
                    }
                    handler.postDelayed(NavService.this::sampleProcesses, 1200L);
                });
                actions.addView(stop);
                if (fullActions && !procBlocked.contains(pkg)) {
                    final ImageView smart = procIcon(R.drawable.ic_proc_smart, false);
                    smart.setContentDescription("Smart freeze " + label);
                    LinearLayout.LayoutParams smartLp = new LinearLayout.LayoutParams(dp(36), dp(28));
                    smartLp.rightMargin = dp(6);
                    smart.setLayoutParams(smartLp);
                    smart.setOnClickListener(v -> {
                        SmartFreeze.add(NavService.this, pkg, label);
                        procHidden.put("pkg:" + pkg, android.os.SystemClock.uptimeMillis() + 4000L);
                        dropProcColumn(col);
                    });
                    actions.addView(smart);
                    ImageView disable = procIcon(R.drawable.ic_proc_block, true);
                    disable.setContentDescription("Disable " + label);
                    disable.setOnClickListener(v -> {
                        NovaShizuku.exec(NavService.this, "pm disable-user --user 0 " + pkg,
                                (ok2, out2) -> {
                                    if (!ok2) Toast.makeText(NavService.this,
                                            "Could not disable " + label, Toast.LENGTH_SHORT).show();
                                });
                        handler.postDelayed(NavService.this::sampleProcesses, 600L);
                    });
                    actions.addView(disable);
                }
                root.addView(actions);
            }

            col.body = new LinearLayout(this);
            col.body.setOrientation(LinearLayout.VERTICAL);
            android.widget.ScrollView bodyScroll = new android.widget.ScrollView(this);
            bodyScroll.setVerticalScrollBarEnabled(false);
            bodyScroll.addView(col.body, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(168));
            bodyLp.topMargin = dp(6);
            root.addView(bodyScroll, bodyLp);
            return col;
        } catch (PackageManager.NameNotFoundException ex) {
            return null;
        }
    }

    /** A real downward swipe: far enough and clearly more vertical than sideways. */
    /** Scroller that records where each touch began, even when a child card consumed the DOWN. */
    private static final class TrackScroll extends HorizontalScrollView {
        float downX, downY;
        TrackScroll(Context c) { super(c); }
        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { downX = e.getRawX(); downY = e.getRawY(); }
            return super.dispatchTouchEvent(e);
        }
    }

    private boolean isDownSwipe(float dx, float dy) {
        return dy > dp(72) && dy > Math.abs(dx) * 1.8f;
    }

    private void dropProcColumn(final ProcColumn col) {
        if (col == null || col.root == null) return;
        final View root = col.root;
        root.animate().cancel();
        root.animate().alpha(0f).translationY(-dp(10)).setDuration(140L).withEndAction(() -> {
            if (root.getParent() instanceof ViewGroup) ((ViewGroup) root.getParent()).removeView(root);
            procColumns.remove(col.pkg);
            procOrderKey = null;
        }).start();
    }

    private View buildProcRow(ProcColumn col, String pkg, boolean blocked,
                              final int pid, String procName, long rss) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(5), dp(4), dp(5));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        String shortName = procName;
        if (procName.startsWith(pkg)) {
            shortName = procName.substring(pkg.length());
            if (shortName.isEmpty()) shortName = "main";
        }
        name.setText(shortName);
        name.setTextColor(TEXT);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(name);
        TextView ram = new TextView(this);
        ram.setText(procMb(rss));
        ram.setTextColor(DIM);
        ram.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        ram.setTypeface(NovaType.mono());
        labels.addView(ram);
        col.ramByPid.put(pid, ram);
        row.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        {
            ImageView kill = procIcon(R.drawable.ic_proc_kill, false);
            kill.setContentDescription("Kill process " + pid);
            kill.setOnClickListener(v -> {
                procHidden.put("pid:" + pid, android.os.SystemClock.uptimeMillis() + 4000L);
                col.rowByPid.remove(pid);
                col.ramByPid.remove(pid);
                if (row.getParent() instanceof ViewGroup) ((ViewGroup) row.getParent()).removeView(row);
                NovaShizuku.exec(NavService.this, "(kill -9 " + pid + " >/dev/null 2>&1 &)", (ok2, out2) -> { });
                handler.postDelayed(NavService.this::sampleProcesses, 1200L);
            });
            row.addView(kill);
        }
        return row;
    }

    /** Icons are decoded off the open-animation frame, staggered, so the
     *  spring stays smooth; columns pop their icons in just after. */
    private void loadProcIcon(final ProcColumn col, final String pkg, int index) {
        if (col == null || col.iconView == null || col.root == null) return;
        final ImageView iv = col.iconView;
        col.root.postDelayed(() -> {
            try {
                iv.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
            } catch (Exception ignored) { }
        }, 80L + index * 28L);
    }

    private ImageView procIcon(int res, boolean strong) {
        ImageView b = new ImageView(this);
        b.setImageResource(res);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(7), dp(5), dp(7), dp(5));
        if (strong) b.setColorFilter(0xFFFF8F9E);
        b.setBackground(NovaTheme.pill(this, 14, strong ? 0x22FF8F9E : 0x26FFFFFF, 0));
        b.setClickable(true);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(28)));
        Motion.applyPress(b);
        return b;
    }

    private void ensureProcPackages() {
        if (procInstalled != null) return;
        java.util.Set<String> names = new java.util.HashSet<>();
        PackageManager pm = getPackageManager();
        for (ApplicationInfo info : pm.getInstalledApplications(0)) names.add(info.packageName);
        procInstalled = names;
        procBlocked = new java.util.HashSet<>();
        procBlocked.add(getPackageName());
        procBlocked.add("android");
        procBlocked.add("com.android.systemui");
        procBlocked.add("moe.shizuku.privileged.api");
        procBlocked.add("com.android.settings");
        procBlocked.add("com.android.phone");
        procBlocked.add("com.android.server.telecom");
        procBlocked.add("com.google.android.gms");
        procBlocked.add("com.google.android.gsf");
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(home, 0)) {
            procBlocked.add(r.activityInfo.packageName);
        }
        try {
            String ime = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null && ime.contains("/")) {
                procBlocked.add(ime.substring(0, ime.indexOf('/')));
            }
        } catch (RuntimeException ignored) { }
    }

    /** Maps a process name to the longest installed package that owns it. */
    private String resolveProcPackage(String process) {
        if (process == null || process.isEmpty() || procInstalled == null) return null;
        if (process.startsWith("android.process.") || "system".equals(process)) return null;
        String candidate = process;
        while (true) {
            if (procInstalled.contains(candidate)) return candidate;
            int cut = Math.max(candidate.lastIndexOf('.'), candidate.lastIndexOf(':'));
            if (cut <= 0) return null;
            candidate = candidate.substring(0, cut);
        }
    }

    private static String procMb(long kb) {
        if (kb >= 1024L * 1024L) {
            return String.format(java.util.Locale.US, "%.1f GB", kb / 1048576f);
        }
        return String.format(java.util.Locale.US, "%d MB", kb / 1024L);
    }

    private void refreshRecentList() {
        if (recentList == null) return;
        recentList.removeAllViews();
        PackageManager pm = getPackageManager();
        List<String> packages = RecentApps.get(this);
        int count = 0;
        for (String packageName : packages) {
            try {
                CharSequence appLabel;
                android.graphics.drawable.Drawable appIcon;
                if (packageName.startsWith(AppCatalog.TOOL_RECENT)) {
                    String id = packageName.substring(AppCatalog.TOOL_RECENT.length());
                    appLabel = AppCatalog.toolLabel(id);
                    appIcon = getResources().getDrawable(AppCatalog.toolIconRes(id), getTheme()).mutate();
                    appIcon.setTint(NovaTheme.TEXT);
                } else {
                    ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
                    appLabel = pm.getApplicationLabel(info);
                    appIcon = pm.getApplicationIcon(info);
                }
                View card = recentCard(packageName, appLabel, appIcon,
                        count * 14L);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        dp(168), dp(196));
                params.rightMargin = dp(10);
                params.topMargin = dp(2);
                params.bottomMargin = dp(2);
                recentList.addView(card, params);
                count++;
            } catch (PackageManager.NameNotFoundException ignored) {
                RecentApps.remove(this, packageName);
            }
        }
        if (count == 0) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(30), dp(20), dp(30), dp(20));
            ImageView icon = new ImageView(this);
            icon.setImageResource(R.drawable.ic_launcher_grid);
            icon.setAlpha(0.6f);
            empty.addView(icon, new LinearLayout.LayoutParams(dp(56), dp(56)));
            TextView label = new TextView(this);
            label.setText("No recent apps");
            label.setTextColor(DIM);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            label.setPadding(0, dp(12), 0, 0);
            empty.addView(label);
            recentList.addView(empty, new LinearLayout.LayoutParams(
                    Math.max(dp(240), getResources().getDisplayMetrics().widthPixels - dp(48)),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    /** A full-height glass card, like a real recents entry: icon, name, close and swipe-up. */
    private View recentCard(String packageName, CharSequence appLabel,
                            android.graphics.drawable.Drawable icon, long delayMs) {
        FrameLayout card = new FrameLayout(this);
        card.setBackground(NovaTheme.pill(this, 24, 0xFF14161A, 0));
        card.setElevation(dp(2));
        card.setContentDescription("Open " + appLabel);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        column.setPadding(dp(12), dp(18), dp(12), dp(18));
        ImageView image = new ImageView(this);
        image.setImageDrawable(icon);
        column.addView(image, new LinearLayout.LayoutParams(dp(64), dp(64)));
        TextView name = new TextView(this);
        name.setText(appLabel);
        name.setTextColor(TEXT);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        name.setTypeface(NovaType.strong());
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0, dp(12), 0, 0);
        column.addView(name, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Last-seen state as a tiny icon, and a pin dot, in the top-left corner.
        int stateIcon = 0;
        DynamicIslandService.Snapshot snap = DynamicIslandService.snapshot();
        if (snap != null && packageName.equals(snap.musicPackage)
                && !android.text.TextUtils.isEmpty(snap.musicTitle)) {
            stateIcon = snap.musicPlaying ? R.drawable.ic_note : R.drawable.ic_pause;
        } else if (snap != null && snap.timerRunning && packageName.contains("clock")) {
            stateIcon = R.drawable.ic_timer;
        } else if (ScreenRecordService.isRecording() && packageName.equals(getPackageName())) {
            stateIcon = R.drawable.ic_record;
        }
        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        if (stateIcon != 0) {
            ImageView st = new ImageView(this);
            st.setImageResource(stateIcon);
            st.setColorFilter(0xFF6FD39B);
            st.setPadding(dp(5), dp(5), dp(5), dp(5));
            st.setBackground(NovaTheme.pill(this, 14, 0x1AFFFFFF, 0));
            badges.addView(st, new LinearLayout.LayoutParams(dp(26), dp(26)));
        }
        final ImageView pin = new ImageView(this);
        pin.setImageResource(R.drawable.ic_pin_dot);
        pin.setColorFilter(NovaTheme.ACCENT);
        pin.setPadding(dp(6), dp(6), dp(6), dp(6));
        pin.setVisibility(RecentApps.isPinned(this, packageName) ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams pinLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        pinLp.leftMargin = dp(stateIcon != 0 ? 4 : 0);
        badges.addView(pin, pinLp);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        badgeLp.setMargins(dp(8), dp(8), 0, 0);
        card.addView(badges, badgeLp);

        ImageView close = new ImageView(this);
        close.setImageResource(R.drawable.ic_win_close);
        close.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        close.setPadding(dp(7), dp(7), dp(7), dp(7));
        close.setBackground(NovaTheme.pill(this, 16, 0x1AFFFFFF, 0));
        close.setContentDescription("Remove " + appLabel);
        Motion.applyPress(close);
        FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(
                dp(32), dp(32), Gravity.TOP | Gravity.END);
        closeParams.setMargins(dp(6), dp(6), dp(6), dp(6));
        card.addView(close, closeParams);
        close.setOnClickListener(v -> dismissRecentCard(card, packageName));

        // Real-recents feel: tap opens, drag up dismisses, slight scale while held.
        final float[] startY = {0f};
        final float[] startX = {0f};
        final boolean[] swiping = {false};
        final boolean[] pinned = {false};
        final android.view.VelocityTracker[] cardVt = {null};
        final Runnable pinRun = () -> {
            pinned[0] = true;
            boolean now = RecentApps.togglePin(this, packageName);
            pin.setVisibility(now ? View.VISIBLE : View.GONE);
            TouchFx.tick(card, true);
            card.animate().cancel();
            card.animate().scaleX(1f).scaleY(1f).setDuration(260L)
                    .setInterpolator(new SpringInterpolator(0.4f, 260L)).start();
        };
        card.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startY[0] = event.getRawY();
                    startX[0] = event.getRawX();
                    swiping[0] = false;
                    pinned[0] = false;
                    if (cardVt[0] == null) cardVt[0] = android.view.VelocityTracker.obtain();
                    cardVt[0].clear();
                    cardVt[0].addMovement(event);
                    view.removeCallbacks(pinRun);
                    view.postDelayed(pinRun, 480L);
                    view.animate().cancel();
                    view.animate().scaleX(0.98f).scaleY(0.98f).setDuration(80L).start();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (cardVt[0] != null) cardVt[0].addMovement(event);
                    float drag = event.getRawY() - startY[0];
                    float side = Math.abs(event.getRawX() - startX[0]);
                    // Horizontal drags belong to the card row's scroller, not to dismissal.
                    if (Math.abs(drag) > dp(10) || side > dp(10)) view.removeCallbacks(pinRun);
                    if (Math.abs(drag) > side && drag < -dp(10)) swiping[0] = true;
                    if (swiping[0]) {
                        view.setTranslationY(Math.min(0f, drag));
                        view.setAlpha(Math.max(0.2f,
                                1f + drag / Math.max(1, view.getHeight())));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    view.removeCallbacks(pinRun);
                    if (pinned[0]) return true;
                    float drag = event.getRawY() - startY[0];
                    float sideUp = Math.abs(event.getRawX() - startX[0]);
                    float velY = 0f;
                    if (cardVt[0] != null) {
                        cardVt[0].computeCurrentVelocity(1000);
                        velY = cardVt[0].getYVelocity();
                        cardVt[0].recycle();
                        cardVt[0] = null;
                    }
                    if ((isDownSwipe(event.getRawX() - startX[0], drag) || velY > 1100f) && sideUp < dp(40)) {
                        removeRecents();
                    } else if (swiping[0] && (drag < -dp(70) || velY < -900f)) {
                        dismissRecentCard(view, packageName);
                    } else {
                        long snapMs = Motion.settleMs(
                                Math.min(1f, Math.abs(drag) / Math.max(1, view.getHeight())),
                                Math.abs(velY) / Math.max(1, view.getHeight()));
                        view.animate().translationY(0f).alpha(1f)
                                .scaleX(1f).scaleY(1f).setDuration(snapMs).start();
                        if (!swiping[0] && Math.abs(drag) < dp(10) && sideUp < dp(10)) {
                            launchRecent(packageName, String.valueOf(appLabel));
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    if (cardVt[0] != null) {
                        cardVt[0].recycle();
                        cardVt[0] = null;
                    }
                    view.removeCallbacks(pinRun);
                    view.animate().translationY(0f).alpha(1f)
                            .scaleX(1f).scaleY(1f).setDuration(180L).start();
                    return true;
                default:
                    return true;
            }
        });
        // Spring up out of the bottom nav-gesture edge: cards emerge from
        // below the screen bottom with a slight overshoot settle, like
        // the split-off recording island's emergence.
        card.setPivotY(dp(210));
        card.setTranslationY(dp(110));
        card.setScaleX(0.9f);
        card.setScaleY(0.9f);
        card.setAlpha(0f);
        card.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setInterpolator(new SpringInterpolator(0.62f, 560L))
                .setDuration(560L)
                .setStartDelay(delayMs)
                .start();
        return card;
    }

    private void dismissRecentCard(View card, String packageName) {
        RecentApps.remove(this, packageName);
        stopPackage(packageName);
        final LinearLayout list = recentList;
        card.animate().translationY(-Math.max(card.getHeight(), dp(220))).alpha(0f)
                .setDuration(200L)
                .withEndAction(() -> {
                    if (list != null) {
                        list.removeView(card);
                        if (list.getChildCount() == 0) refreshRecentList();
                    }
                }).start();
    }

    /** Stop the app after it left Recents so it is not still running in the background. */
    private void stopPackage(String packageName) {
        if (packageName == null || packageName.isEmpty()
                || packageName.startsWith(AppCatalog.TOOL_RECENT)
                || getPackageName().equals(packageName)) return;
        if (NovaShizuku.granted()) {
            NovaShizuku.exec(this, "am force-stop " + packageName, (ok, output) -> { });
            return;
        }
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) am.killBackgroundProcesses(packageName);
        } catch (RuntimeException ignored) { }
    }

    private void clearRecentListAnimated() {
        if (recentList == null) { clearRecentsHistory(); return; }
        for (String packageName : RecentApps.get(this)) {
            if (!RecentApps.isPinned(this, packageName)) stopPackage(packageName);
        }
        LinearLayout list = recentList;
        list.animate().cancel();
        list.animate().alpha(0f).setDuration(130L).withEndAction(() -> {
            RecentApps.clear(this);
            list.setAlpha(1f); list.setTranslationY(0f); list.setScaleX(1f); list.setScaleY(1f);
            if (recentList == list) refreshRecentList();
        }).start();
    }

    private void launchRecent(String packageName, String label) {
        if (packageName.startsWith(AppCatalog.TOOL_RECENT)) {
            removeRecentsNow();
            Intent tool = new Intent(this, NovaAppActivity.class)
                    .putExtra(NovaAppActivity.EXTRA_TOOL,
                            packageName.substring(AppCatalog.TOOL_RECENT.length()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { startActivity(tool); } catch (RuntimeException ignored) { }
            return;
        }
        if (SmartFreeze.has(this, packageName)) {
            removeRecentsNow();
            SmartFreeze.launch(this, packageName);
            return;
        }
        Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) {
            Toast.makeText(this, "Can't open " + label, Toast.LENGTH_SHORT).show();
            return;
        }
        // No RESET_TASK_IF_NEEDED: the existing task keeps its state when reopened.
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        removeRecentsNow();
        try {
            startActivity(intent);
            RecentApps.record(this, packageName);
        } catch (ActivityNotFoundException | SecurityException ex) {
            Toast.makeText(this, "Can't open " + label, Toast.LENGTH_SHORT).show();
        }
    }

    /** User-initiated close (swipe down / back / toggle): fade and sink out in
     *  one 180ms shot, then detach. A second close request while the animation
     *  runs finishes it synchronously instead of stacking another one. */
    /** The Recents card is born from (open) and absorbed back into (close) the
     *  nav UI: the gesture line, or the docked button pill. Scale + slide from
     *  that rect, content fading in once the shape has grown. */
    private void morphRecents(final boolean open, final Runnable end) {
        final View mc = recentsMiniCard;
        if (mc == null || mc.getWidth() == 0) { if (end != null) end.run(); return; }
        final int w = mc.getWidth(), h = mc.getHeight();
        final float ow, oh, ty0;
        if (isGestureNavigation() || recentsNavPill == null || recentsNavPill.getWidth() == 0) {
            ow = dp(124); oh = dp(6); ty0 = dp(22 - 8);
        } else {
            ow = recentsNavPill.getWidth(); oh = recentsNavPill.getHeight(); ty0 = dp(88 - 14);
        }
        final float sx0 = Math.min(1f, ow / w), sy0 = Math.min(1f, oh / h);
        mc.setPivotX(w / 2f);
        mc.setPivotY(h);
        final View scrim = recentsScrim;
        android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(0f, 1f);
        final SpringInterpolator spring = open ? new SpringInterpolator(0.8f, 300L) : null;
        va.setDuration(open ? 300L : 220L);
        va.setInterpolator(open ? new android.view.animation.LinearInterpolator()
                : new android.view.animation.AccelerateDecelerateInterpolator());
        va.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            float p = open ? spring.getInterpolation(t) : 1f - t;
            mc.setScaleX(sx0 + (1f - sx0) * p);
            mc.setScaleY(sy0 + (1f - sy0) * p);
            mc.setTranslationY(ty0 * (1f - p));
            float c = open ? Math.max(0f, Math.min(1f, (t - 0.1f) / 0.3f))
                    : Math.max(0f, Math.min(1f, 1f - t * 2.2f));
            if (recentsMiniScroll != null) recentsMiniScroll.setAlpha(c);
            if (recentsClearBtn != null && !open) recentsClearBtn.setAlpha(c);
            if (scrim != null) scrim.setAlpha(open ? Math.min(1f, t * 2f) : 1f - t);
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                if (end != null) end.run();
            }
        });
        mc.setScaleX(open ? sx0 : 1f);
        mc.setScaleY(open ? sy0 : 1f);
        mc.setTranslationY(open ? ty0 : 0f);
        if (open && recentsMiniScroll != null) recentsMiniScroll.setAlpha(0f);
        va.start();
    }

    private void removeRecents() {
        final View overlay = recentsOverlay;
        if (overlay == null) return;
        if (recentsClosing) {
            recentsCloseGeneration++;
            recentsClosing = false;
            detachRecents(overlay);
            return;
        }
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            detachRecents(overlay);
            return;
        }
        recentsClosing = true;
        final int generation = ++recentsCloseGeneration;
        overlay.animate().cancel();
        if (!recentsExtended && recentsMiniCard != null && recentsMiniCard.getWidth() > 0) {
            morphRecents(false, () -> {
                if (generation != recentsCloseGeneration || recentsOverlay != overlay) return;
                recentsClosing = false;
                detachRecents(overlay);
            });
            return;
        }
        overlay.animate().alpha(0f).translationY(dp(28)).scaleX(0.98f).scaleY(0.98f)
                .setDuration(180L)
                .withEndAction(() -> {
                    if (generation != recentsCloseGeneration || recentsOverlay != overlay) return;
                    recentsClosing = false;
                    detachRecents(overlay);
                }).start();
    }

    /** Removes Recents immediately (used when another window is about to open). */
    private void removeRecentsNow() {
        recentsCloseGeneration++;
        recentsClosing = false;
        detachRecents(recentsOverlay);
    }

    private void detachRecents(View oldOverlay) {
        handler.removeCallbacks(procTicker);
        recentsExtended = false;
        recentsMiniScroll = null;
        recentsClearBtn = null;
        recentsPanel = null;
        recentsCard = null;
        recentsMiniCard = null;
        recentsScrim = null;
        recentsNavPill = null;
        recentsProcScroll = null;
        recentsProcList = null;
        procColumns.clear();
        procOrderKey = null;
        procInFlight = false;
        if (recentsOverlay == oldOverlay) recentsOverlay = null;
        recentList = null;
        if (wm != null && oldOverlay != null) {
            oldOverlay.animate().cancel();
            try { wm.removeView(oldOverlay); } catch (RuntimeException ignored) { }
        }
        showGestureHint();
        handler.removeCallbacks(reapplyImmersive);
        handler.postDelayed(reapplyImmersive, 300L);
    }

    private void removeBar() {
        handler.removeCallbacks(hideBar);
        if (navRevealStrip != null && wm != null) {
            try { wm.removeView(navRevealStrip); } catch (RuntimeException ignored) { }
            navRevealStrip = null;
        }
        handler.removeCallbacks(hideGestureHint);
        barGeneration++;
        removeRecentsNow();
        removeGestureWindows();
        removeBarButtons();
    }

    private void removeGestureWindows() {
        adjustingEdge = false;
        gestureConsumed = false;
        hideBackPreview(false);
        edgeRegion = -1;
        if (wm != null) {
            for (View slider : new View[]{edgeBrightnessSlider, edgeVolumeSlider}) {
                if (slider != null) {
                    try { wm.removeView(slider); } catch (RuntimeException ignored) { }
                }
            }
            edgeBrightnessSlider = null;
            edgeBrightnessFill = null;
            edgeVolumeSlider = null;
            edgeVolumeFill = null;
            for (View zone : new View[]{gestureBottomZone, gestureLeftEdge, gestureRightEdge}) {
                if (zone != null) {
                    try { wm.removeView(zone); } catch (RuntimeException ignored) { }
                }
            }
        }
        gestureBottomZone = null;
        gestureLeftEdge = null;
        gestureRightEdge = null;
        gestureHandle = null;
    }

    @Override public boolean onUnbind(Intent intent) {
        if (live == this) live = null;
        handler.removeCallbacks(touchWatchRetry);
        if (touchWatch != null) { touchWatch.stop(); touchWatch = null; }
        publishNavState(KEY_SERVICE_READY, false);
        if (commandReceiverRegistered) {
            try { unregisterReceiver(navCommandReceiver); } catch (RuntimeException ignored) { }
            commandReceiverRegistered = false;
        }
        if (statsReceiverRegistered) {
            try { unregisterReceiver(statsReceiver); } catch (RuntimeException ignored) { }
            statsReceiverRegistered = false;
        }
        if (packageReceiverRegistered) {
            try { unregisterReceiver(packageReceiver); } catch (RuntimeException ignored) { }
            packageReceiverRegistered = false;
        }
        unregisterStepSensor();
        StatsStore.flush(this);
        if (navigationPrefs != null) navigationPrefs.unregisterOnSharedPreferenceChangeListener(navigationStyleListener);
        navigationPrefs = null;
        removeBar();
        handler.removeCallbacks(navWatchdog);
        handler.removeCallbacks(reapplyImmersive);
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        if (live == this) live = null;
        publishNavState(KEY_SERVICE_READY, false);
        if (commandReceiverRegistered) {
            try { unregisterReceiver(navCommandReceiver); } catch (RuntimeException ignored) { }
            commandReceiverRegistered = false;
        }
        if (statsReceiverRegistered) {
            try { unregisterReceiver(statsReceiver); } catch (RuntimeException ignored) { }
            statsReceiverRegistered = false;
        }
        if (packageReceiverRegistered) {
            try { unregisterReceiver(packageReceiver); } catch (RuntimeException ignored) { }
            packageReceiverRegistered = false;
        }
        unregisterStepSensor();
        StatsStore.flush(this);
        if (navigationPrefs != null) navigationPrefs.unregisterOnSharedPreferenceChangeListener(navigationStyleListener);
        navigationPrefs = null;
        handler.removeCallbacks(hideBar);
        handler.removeCallbacks(hideGestureHint);
        removeBar();
        handler.removeCallbacks(navWatchdog);
        handler.removeCallbacks(reapplyImmersive);
        super.onDestroy();
    }
    static volatile NavService live;

    private static int barHeight(Context c, String name) {
        try {
            int id = c.getResources().getIdentifier(name, "dimen", "android");
            return id > 0 ? c.getResources().getDimensionPixelSize(id) : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Grabs the current screen (Android 11+) as a full-size bitmap; false if unavailable. */
    static boolean captureScreen(final Context c, final java.util.function.Consumer<Bitmap> cb) {
        final NavService svc = live;
        if (svc == null || Build.VERSION.SDK_INT < 30) return false;
        final boolean[] done = {false};
        final Handler h = new Handler(Looper.getMainLooper());
        final Runnable timeout = () -> { if (!done[0]) { done[0] = true; cb.accept(null); } };
        h.postDelayed(timeout, 900L);
        try {
            svc.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, svc.getMainExecutor(),
                    new AccessibilityService.TakeScreenshotCallback() {
                        @Override public void onSuccess(AccessibilityService.ScreenshotResult r) {
                            Bitmap out = null;
                            try {
                                Bitmap hw = Bitmap.wrapHardwareBuffer(r.getHardwareBuffer(), r.getColorSpace());
                                if (hw != null) {
                                    Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
                                    // Full size: RippleWave's mesh is built in view
                                    // coordinates, so a half-size snapshot gets
                                    // stretched through it (visible height squash).
                                    // Crop the status/nav bars: the wave window
                                    // lives in the content area below them, and a
                                    // snapshot including them shifts the whole
                                    // picture down by the status bar height.
                                    int top = barHeight(c, "status_bar_height");
                                    int bottom = sw.getHeight();
                                    if (top > 0 && bottom > top + 100) {
                                        out = Bitmap.createBitmap(sw, 0, top, sw.getWidth(), bottom - top);
                                    } else {
                                        out = sw;
                                    }
                                    hw.recycle();
                                }
                                r.getHardwareBuffer().close();
                            } catch (Throwable ignored) { }
                            final Bitmap fo = out;
                            if (!done[0]) { done[0] = true; h.removeCallbacks(timeout); cb.accept(fo); }
                        }
                        @Override public void onFailure(int code) {
                            if (!done[0]) { done[0] = true; h.removeCallbacks(timeout); cb.accept(null); }
                        }
                    });
        } catch (Throwable t) {
            h.removeCallbacks(timeout);
            if (!done[0]) { done[0] = true; return false; }
        }
        return true;
    }

    // ---- hold anywhere: opens the NOVA menu over any app ----
    private volatile int holdGen;
    private final java.util.concurrent.ExecutorService holdExec =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "NOVA-HoldCheck");
                t.setDaemon(true);
                return t;
            });
    private long lastViewEventMs;
    private final Runnable holdRunnable = new Runnable() {
        @Override public void run() {
            if (!((touching || touchDownWatch) && !touchSuppressed && !touchLongClicked
                    && holdAllowed())) return;
            // The finger has been held still: only now look for a clickable view under it, and
            // do that accessibility-tree walk off the main thread (taps and scrolls never pay for it).
            final float x = downX, y = downY;
            final int gen = ++holdGen;
            holdExec.execute(() -> {
                final boolean onClickable = pointOnClickable(x, y);
                handler.post(() -> {
                    if (gen != holdGen || onClickable) return;
                    if ((touching || touchDownWatch) && !touchSuppressed && !touchLongClicked
                            && holdAllowed()) fireHold();
                });
            });
        }
    };
    private HoldMenu overlayMenu;
    private RippleWave overlayGlow;
    private View outsideWatcher;
    private volatile float outX, outY, holdX, holdY, downX, downY;
    private TouchWatch touchWatch;
    private final Runnable touchWatchRetry = new Runnable() {
        @Override public void run() {
            if (touchWatch == null) {
                touchWatch = new TouchWatch(NavService.this, new TouchWatch.Listener() {
                    @Override public void onDown(float x, float y) {
                        touching = true; touchDownWatch = true; lastInteractMs = android.os.SystemClock.elapsedRealtime();
                        touchLongClicked = false;
                        touchSuppressed = IslandOverlayService.pointInIslandTouch(x, y);
                        holdGen++;
                        downX = holdX = x; downY = holdY = y;
                        handler.removeCallbacks(holdRunnable);
                        if (!touchSuppressed) handler.postDelayed(holdRunnable, 650L);
                    }
                    @Override public void onMove(float x, float y) {
                        lastInteractMs = android.os.SystemClock.elapsedRealtime();
                        float dx = x - downX, dy = y - downY;
                        if (dx * dx + dy * dy > dp(14) * dp(14)) { handler.removeCallbacks(holdRunnable); holdGen++; }
                    }
                    @Override public void onUp() {
                        touchDownWatch = false;
                        touchSuppressed = false;
                        touching = false; lastInteractMs = android.os.SystemClock.elapsedRealtime();
                        handler.removeCallbacks(holdRunnable);
                        holdGen++;
                    }
                });
            }
            boolean paused = StatsStore.trackingPaused(NavService.this);
            boolean interactive = true;
            try {
                android.os.PowerManager pm = (android.os.PowerManager)
                        getSystemService(POWER_SERVICE);
                interactive = pm == null || pm.isInteractive();
            } catch (RuntimeException ignored) { }
            if (!touchWatch.running() && !paused && interactive) touchWatch.start();
            // Screen-on reposts this immediately, so backing off while
            // paused/screen-off costs no wake latency.
            handler.postDelayed(this, (paused || !interactive) ? 60000L : 15000L);
        }
    };

    /** Video-foreground check: screenshot captures over a playing video
     *  surface corrupt frames on this device, so snapshot effects stand
     *  down (UI-only fallbacks still run) while one is in front. */
    static String foregroundPkg() {
        NavService svc = live;
        return svc == null ? null : svc.focusFg;
    }

    private boolean liquidFx() {
        return getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("liquid_fx", true);
    }

    static boolean foregroundIsVideo() {
        NavService svc = live;
        String fg = svc == null ? null : svc.focusFg;
        if (fg == null) return false;
        return fg.contains("youtube") || fg.contains("tiktok")
                || fg.contains("musically") || fg.contains("instagram")
                || fg.contains("mxplayer") || fg.contains("vlc")
                || fg.contains("primevideo") || fg.contains("netflix")
                || fg.contains("hulu") || fg.contains("disney")
                || fg.contains("twitch") || fg.contains("aweme");
    }

    /**
     * True when a clickable/long-clickable view sits under (x,y).
     * Metadata only: node class + clickable flags + bounds are read to
     * find the target; text/content is never inspected. Needs
     * canRetrieveWindowContent (user-approved); returns false when the
     * service was bound without it.
     */
    private boolean pointOnClickable(float x, float y) {
        try {
            android.view.accessibility.AccessibilityNodeInfo rootNode = getRootInActiveWindow();
            if (rootNode == null) return false;
            java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo> stack =
                    new java.util.ArrayDeque<>();
            java.util.ArrayList<android.view.accessibility.AccessibilityNodeInfo> visited =
                    new java.util.ArrayList<>();
            stack.push(rootNode);
            boolean hit = false;
            int guard = 0;
            android.graphics.Rect bounds = new android.graphics.Rect();
            while (!stack.isEmpty() && guard++ < 2000) {
                android.view.accessibility.AccessibilityNodeInfo node = stack.pop();
                visited.add(node);
                node.getBoundsInScreen(bounds);
                if (bounds.contains((int) x, (int) y)
                        && (node.isClickable() || node.isLongClickable())) {
                    hit = true;
                    break;
                }
                for (int i = node.getChildCount() - 1; i >= 0; i--) {
                    android.view.accessibility.AccessibilityNodeInfo child = node.getChild(i);
                    if (child != null) stack.push(child);
                }
            }
            for (android.view.accessibility.AccessibilityNodeInfo n : visited) {
                try { n.recycle(); } catch (RuntimeException ignored) { }
            }
            return hit;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean holdAllowed() {
        try {
            SharedPreferences pr = getSharedPreferences("nova_launcher", MODE_PRIVATE);
            if (pr.getBoolean("potato_mode", false)) return false;
            if (!pr.getBoolean("hold_anywhere", true)) return false;
            String fg = focusFg;
            if (fg == null || fg.equals(getPackageName())) return false;
            if (pr.getBoolean("hold_skip_games", true) && GameMode.games(this).contains(fg)) return false;
            if (overlayMenu != null || recentsOverlay != null || FocusLock.active(this)) return false;
            return android.provider.Settings.canDrawOverlays(this);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void fireHold() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        final float x = holdX > 0 ? holdX : dm.widthPixels / 2f;
        final float y = holdY > 0 ? holdY : dm.heightPixels / 2f;
        try {
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) v.vibrate(android.os.VibrationEffect.createOneShot(18, 120));
        } catch (RuntimeException ignored) { }
        if (Motion.isPowerSaver() || foregroundIsVideo()
                || !captureScreen(this, bmp -> showOverlayMenu(x, y, bmp))) {
            showOverlayMenu(x, y, null);
        }
    }

    private void showOverlayMenu(float x, float y, Bitmap snap) {
        if (overlayMenu != null) return;
        final WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        overlayGlow = liquidFx()
                ? RippleWave.playOverlaySnap(this, x, y, 0xFF9FD0FF, snap, true, null)
                : null;
        final HoldMenu m = new HoldMenu(this, new HoldMenu.Host() {
            @Override public void launchTool(String id) {
                Intent i = new Intent(NavService.this, "setup".equals(id) ? LiteActivity.class : NovaAppActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (!"setup".equals(id)) {
                    i.putExtra(NovaAppActivity.EXTRA_TOOL, id);
                    RecentApps.record(NavService.this, AppCatalog.TOOL_RECENT + id);
                }
                try { startActivity(i); } catch (RuntimeException ignored) { }
            }
            @Override public void feature(String id) {
                switch (id) {
                    case "qc": sendCommand(NavService.this, NAV_QUICK_CONTROLS); break;
                    case "recents": sendCommand(NavService.this, NAV_RECENTS); break;
                    case "shot": handler.postDelayed(() -> sendCommand(NavService.this, NAV_SCREENSHOT), 400); break;
                    case "game": GameMode.setEnabled(NavService.this, !GameMode.enabled(NavService.this)); break;
                    case "touchlock": TouchLockService.start(NavService.this); break;
                    case "freeram": NovaShizuku.boost(NavService.this, (ok2, out2) -> { }); break;
                    case "iconpack":
                        try { startActivity(new Intent(NavService.this, HomeSettingsActivity.class)
                                .putExtra("pick_pack", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (RuntimeException ignored) { }
                        break;
                    default:
                        try { startActivity(new Intent(NavService.this, LiteActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (RuntimeException ignored) { }
                }
            }
        }, x, y);
        m.onClose = () -> { if (overlayGlow != null) overlayGlow.release(); overlayGlow = null; };
        m.onRemoved = () -> {
            try { wm.removeView(m); } catch (RuntimeException ignored) { }
            if (overlayMenu == m) overlayMenu = null;
        };
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                android.graphics.PixelFormat.TRANSLUCENT);
        overlayMenu = m;
        handler.postDelayed(() -> {
            if (overlayMenu != m) return;
            try { wm.addView(m, lp); } catch (RuntimeException e) { overlayMenu = null; }
        }, 160L);
    }

    private void installOutsideWatcher() {
        if (outsideWatcher != null) return;
        try {
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            outsideWatcher = new View(this) {
                @Override public boolean onTouchEvent(MotionEvent e) {
                    if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) { outX = e.getRawX(); outY = e.getRawY(); }
                    return false;
                }
            };
            WindowManager.LayoutParams wp = new WindowManager.LayoutParams(1, 1,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                    android.graphics.PixelFormat.TRANSLUCENT);
            wp.gravity = Gravity.TOP | Gravity.START;
            wm.addView(outsideWatcher, wp);
        } catch (RuntimeException e) {
            outsideWatcher = null;
        }
    }

    private volatile String focusFg;
    private volatile long lastInteractMs = android.os.SystemClock.elapsedRealtime();
    private volatile boolean touching;
    private volatile boolean touchDownWatch;
    private volatile boolean touchSuppressed;
    private volatile boolean touchLongClicked;
    private boolean focusLoop;
    private volatile long lastFocusSec = -1L;
    private String statsFgPkg;
    private long statsFgSince;
    private boolean statsReceiverRegistered;
    private boolean packageReceiverRegistered;
    private int statsTickCount;
    private android.hardware.SensorManager stepSensorManager;
    private long lastStepCount = -1L;
    private final android.hardware.SensorEventListener stepListener =
            new android.hardware.SensorEventListener() {
                @Override public void onSensorChanged(android.hardware.SensorEvent e) {
                    if (Motion.potatoOn(NavService.this)) { unregisterStepSensor(); return; }
                    if (e.values.length == 0) return;
                    long total = (long) e.values[0];
                    if (lastStepCount < 0) { lastStepCount = total; return; }
                    long delta = total - lastStepCount;
                    lastStepCount = total;
                    if (delta > 0 && delta < 10000) {
                        StatsStore.addSteps(NavService.this, System.currentTimeMillis(), delta);
                    }
                }
                @Override public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) { }
            };
    private long lastRemCheckMs;
    private final BroadcastReceiver statsReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            long now = System.currentTimeMillis();
            String a = intent.getAction();
            if (Intent.ACTION_SHUTDOWN.equals(a)) {
                // Phone going down: kill finger streams, TabCast server and
                // wakelock, and the step sensor so nothing outlives shutdown.
                TouchWatch.stopAll(context);
                TabCastService.shutdownNow();
                unregisterStepSensor();
            }
            else if (Intent.ACTION_SCREEN_ON.equals(a)) {
                StatsStore.screenOn(context, now);
                registerStepSensorIfEnabled();
                // Resume the finger watcher immediately, not at its 15s retry.
                handler.removeCallbacks(touchWatchRetry);
                handler.post(touchWatchRetry);
            }
            else if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                StatsStore.screenOff(context, now);
                PerfBoost.onScreenOff(context);
                handler.removeCallbacks(touchWatchRetry);
                TouchWatch.stopAll(context);
                unregisterStepSensor();
                TabCastService.stopForScreenOff();
            }
            else if (Intent.ACTION_USER_PRESENT.equals(a)) {
                StatsStore.recordUnlock(context, now);
                ReminderStore.onUnlocked(context);
            }
            else if (Intent.ACTION_POWER_CONNECTED.equals(a)) StatsStore.recordPlug(context, now);
        }
    };
    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null || intent.getData() == null) return;
            String pkg = intent.getData().getSchemeSpecificPart();
            if (pkg != null && !pkg.isEmpty()) {
                StatsStore.recordInstall(context, pkg,
                        Intent.ACTION_PACKAGE_ADDED.equals(intent.getAction()),
                        System.currentTimeMillis());
            }
        }
    };

    private void registerStepSensorIfEnabled() {
        try {
            if (!getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("steps_on", false)) {
                return;
            }
            if (Motion.potatoOn(this)) return;
            if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission(
                    android.Manifest.permission.ACTIVITY_RECOGNITION)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
            stepSensorManager = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
            android.hardware.Sensor step = stepSensorManager == null ? null
                    : stepSensorManager.getDefaultSensor(android.hardware.Sensor.TYPE_STEP_COUNTER);
            if (step != null) {
                stepSensorManager.registerListener(stepListener, step,
                        android.hardware.SensorManager.SENSOR_DELAY_NORMAL);
            }
        } catch (RuntimeException ignored) { }
    }

    private void unregisterStepSensor() {
        try {
            if (stepSensorManager != null) stepSensorManager.unregisterListener(stepListener);
        } catch (RuntimeException ignored) { }
        stepSensorManager = null;
    }

    private void sampleBatteryAndAudio() {
        try {
            Intent sticky = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky != null) {
                int level = sticky.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
                int scale = sticky.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
                int plugged = sticky.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0);
                if (level >= 0 && scale > 0) {
                    StatsStore.recordBattery(this, System.currentTimeMillis(),
                            level * 100 / scale, plugged != 0);
                }
            }
        } catch (RuntimeException ignored) { }
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) {
                for (android.media.AudioDeviceInfo d : am.getDevices(
                        android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
                    int t = d.getType();
                    if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                            || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                            || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
                            || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET) {
                        StatsStore.addHeadphoneSec(this, System.currentTimeMillis(), 60L);
                        break;
                    }
                }
            }
        } catch (RuntimeException ignored) { }
    }

    private void checkReminders() {
        long now = System.currentTimeMillis();
        if (now - lastRemCheckMs < 15000L) return;
        lastRemCheckMs = now;
        try {
            // Pre-focus heads-up, 5 minutes before a scheduled block.
            if (!ReminderFly.isShowing() && recentsOverlay == null) {
                SharedPreferences rp = getSharedPreferences("nova_reminders", MODE_PRIVATE);
                for (FocusSchedule.Item it : FocusSchedule.load(this)) {
                    if (!it.enabled) continue;
                    long nxt = FocusSchedule.nextStart(it, now);
                    long until = nxt - now;
                    if (until > 0 && until <= 5 * 60000L) {
                        String key = "fw_" + it.id + "_" + nxt;
                        if (rp.getLong(key, 0L) <= 0L) {
                            rp.edit().putLong(key, now).apply();
                            flyReminder("Focus in 5 min \u00B7 " + it.label);
                            break;
                        }
                    }
                }
            }
            // Overuse auto-focus (optional, Nova Controls): once today's
            // screen time passes the chosen limit, a 30-min text lock.
            SharedPreferences lp = getSharedPreferences("nova_launcher", MODE_PRIVATE);
            int autoH = lp.getInt("auto_focus_hours", 0);
            if (autoH > 0 && !FocusLock.active(this) && FocusSchedule.textEnd(this) <= now) {
                String todayKey = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                        .format(new java.util.Date(now));
                if (!todayKey.equals(lp.getString("auto_focus_date", ""))) {
                    if (StatsStore.todayScreenSec(this, now) >= autoH * 3600L) {
                        lp.edit().putString("auto_focus_date", todayKey).apply();
                        FocusSchedule.startTextLockNow(this, "Screen time limit", 30);
                    }
                }
            }
        } catch (RuntimeException ignored) { }
    }

    private void flyReminder(String text) {
        ReminderFly.show(this, java.util.Collections.singletonList(text));
    }

    private final Runnable focusTicker = new Runnable() {
        @Override public void run() {
            long idle = android.os.SystemClock.elapsedRealtime() - lastInteractMs;
            boolean wasActive = FocusLock.active(NavService.this);
            FocusLock.tick(NavService.this, focusFg, touching || idle < 60000L);
            if (FocusLock.active(NavService.this)) {
                long remSec = (FocusLock.remainingMs(NavService.this) + 999L) / 1000L;
                if (remSec != lastFocusSec) {
                    lastFocusSec = remSec;
                    DynamicIslandService.refreshNow();
                }
            } else if (wasActive) {
                lastFocusSec = -1L;
                DynamicIslandService.refreshNow();
            }
            if (FocusLock.active(NavService.this)) {
                String lockPkg = FocusLock.pkg(NavService.this);
                if (lockPkg != null && focusFg != null && !lockPkg.equals(focusFg)) {
                    StatsStore.addDistractionSec(NavService.this,
                            System.currentTimeMillis(), 1L);
                }
            }
            if (++statsTickCount % 60 == 0) sampleBatteryAndAudio();
            if (statsTickCount % 30 == 0) StatsStore.saveAsync(NavService.this);
            checkReminders();
            handler.postDelayed(this, 1000L);
        }
    };

    private String focusImePackage() {
        try {
            String id = android.provider.Settings.Secure.getString(getContentResolver(),
                    android.provider.Settings.Secure.DEFAULT_INPUT_METHOD);
            android.content.ComponentName cn = id == null ? null : android.content.ComponentName.unflattenFromString(id);
            return cn == null ? "" : cn.getPackageName();
        } catch (RuntimeException e) {
            return "";
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        switch (event.getEventType()) {
            case AccessibilityEvent.TYPE_TOUCH_INTERACTION_START:
                touching = true; lastInteractMs = android.os.SystemClock.elapsedRealtime(); break;
            case AccessibilityEvent.TYPE_TOUCH_INTERACTION_END:
                touching = false; lastInteractMs = android.os.SystemClock.elapsedRealtime(); break;
            case AccessibilityEvent.TYPE_VIEW_LONG_CLICKED:
                touchLongClicked = true;
                lastInteractMs = android.os.SystemClock.elapsedRealtime(); break;
            case AccessibilityEvent.TYPE_VIEW_CLICKED:
            case AccessibilityEvent.TYPE_VIEW_SCROLLED:
            case AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED:
            case AccessibilityEvent.TYPE_VIEW_SELECTED:
            case AccessibilityEvent.TYPE_VIEW_FOCUSED: lastInteractMs = android.os.SystemClock.elapsedRealtime(); break;
            default: break;
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && event.getPackageName() != null) {
            String top = event.getPackageName().toString();
            if (statsFgPkg == null || !statsFgPkg.equals(top)) {
                long nowMs = System.currentTimeMillis();
                if (statsFgPkg != null) {
                    StatsStore.recordForeground(this, statsFgPkg, statsFgSince, nowMs);
                    StatsStore.recordTransition(this, statsFgPkg, top, nowMs);
                }
                StatsStore.recordLaunch(this, top, nowMs);
                statsFgPkg = top;
                statsFgSince = nowMs;
            }
            if (!top.equals("android") && !top.equals("com.android.systemui")
                    && !top.equals(focusImePackage())) focusFg = top;
            if (FocusLock.active(this)) {
                CharSequence cls = event.getClassName();
                if (!FocusLock.allowed(this, top, cls == null ? null : cls.toString())) {
                    FocusLock.enter(this);
                }
            }
            CharSequence gameCls = event.getClassName();
            GameMode.onForeground(this, top, gameCls == null ? null : gameCls.toString());
            SmartFreeze.onForeground(this, top);
            if (recentsOverlay == null) recordForeground(top);
        }
        if (recentsOverlay != null) return;
        // Accessibility callbacks are activity signals only; event text/content is not inspected.
        // Scroll/click/typing events can arrive many times a second: only window events do the
        // full work, the rest just keep the nav auto-hide timer fresh (at most every 400 ms).
        int evType = event.getEventType();
        boolean windowEvent = evType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || evType == AccessibilityEvent.TYPE_WINDOWS_CHANGED;
        long evNow = android.os.SystemClock.uptimeMillis();
        if (windowEvent) {
            scheduleImmersiveReapply();
            checkFloatingFullscreen(event);
        } else if (evNow - lastViewEventMs < 400L) {
            return;
        } else {
            lastViewEventMs = evNow;
        }
        resetAutoHideTimer();
    }

    /**
     * If a floating launch silently opened fullscreen (Vivo often ignores freeform), retry
     * that app in split-screen primary. Only window bounds are inspected, nothing on screen.
     */
    private void checkFloatingFullscreen(AccessibilityEvent event) {
        try {
            SharedPreferences prefs = getSharedPreferences("nova_launcher", MODE_PRIVATE);
            String pkg = prefs.getString("float_target_pkg", null);
            if (pkg == null) return;
            long targetTime = prefs.getLong("float_target_time", 0);
            boolean stale = System.currentTimeMillis() - targetTime > 4000L;
            if (stale || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    || event.getPackageName() == null
                    || !pkg.contentEquals(event.getPackageName())) {
                if (stale) clearFloatTarget(prefs);
                return;
            }
            android.graphics.Rect bounds = new android.graphics.Rect();
            for (android.view.accessibility.AccessibilityWindowInfo window : getWindows()) {
                if (window == null) continue;
                android.view.accessibility.AccessibilityNodeInfo root = window.getRoot();
                if (root != null && root.getPackageName() != null
                        && pkg.contentEquals(root.getPackageName())) {
                    root.getBoundsInScreen(bounds);
                    root.recycle();
                    break;
                }
            }
            if (bounds.isEmpty() && event.getSource() != null) {
                event.getSource().getBoundsInScreen(bounds);
            }
            String cls = prefs.getString("float_target_cls", "");
            clearFloatTarget(prefs);
            Log.i("NovaFloat", "target=" + pkg + " bounds=" + bounds
                    + " screen=" + screenWidth + "x" + screenHeight);
            boolean fullscreen = bounds.height() > screenHeight * 0.92
                    && bounds.width() > screenWidth * 0.92;
            if (!fullscreen || cls.isEmpty()) return;
            Intent intent = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(pkg, cls)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ActivityOptions options = ActivityOptions.makeBasic();
            int splitHeight = Math.max(dp(260), Math.round(screenHeight * 0.62f));
            int splitTop = dp(24);
            options.setLaunchBounds(new Rect(dp(12), splitTop,
                    screenWidth - dp(12), splitTop + splitHeight));
            try {
                options.getClass().getMethod("setLaunchWindowingMode", int.class)
                        .invoke(options, 3);
            } catch (Exception ignored) { }
            android.os.Bundle launchOptions = options.toBundle();
            if (android.os.Build.VERSION.SDK_INT == android.os.Build.VERSION_CODES.R) {
                launchOptions.putInt("android.activity.windowingMode", 3);
            }
            Toast.makeText(this, "Opened fullscreen — retrying in split screen",
                    Toast.LENGTH_LONG).show();
            try {
                startActivity(intent, launchOptions);
                Log.i("NovaFloat", "split retry launched for " + pkg);
            } catch (RuntimeException ex) {
                Log.e("NovaFloat", "split retry failed for " + pkg, ex);
            }
        } catch (RuntimeException ignored) { }
    }

    private void clearFloatTarget(SharedPreferences prefs) {
        prefs.edit().remove("float_target_pkg").remove("float_target_cls")
                .remove("float_target_time").apply();
    }
    @Override public void onInterrupt() {
        handler.post(() -> {
            if (wm == null || navigationPrefs == null) return;
            boolean missing = isGestureNavigation()
                    ? !attached(gestureBottomZone) || !attached(gestureLeftEdge) || !attached(gestureRightEdge)
                    : barMissing();
            if (missing) rebuildNavigationUi();
            else scheduleImmersiveReapply();
            handler.removeCallbacks(navWatchdog);
            handler.postDelayed(navWatchdog, 1000L);
        });
    }
}

