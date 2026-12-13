package com.novaos.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.ActivityNotFoundException;
import android.app.ActivityOptions;
import android.content.Intent;
import android.graphics.Rect;
import android.util.Log;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.provider.Settings;
import android.graphics.Point;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
    private TextView recentSubtitle;
    private View gestureBottomZone;
    private View gestureLeftEdge;
    private View gestureRightEdge;
    private View gestureHandle;
    private View edgeBrightnessSlider, edgeBrightnessFill, edgeVolumeSlider, edgeVolumeFill;
    private boolean adjustingEdge;
    private int edgeRegion = -1;
    private SharedPreferences navigationPrefs;
    private float gestureStartX, gestureStartY;
    private long gestureDownTime;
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
    private static final long AUTO_HIDE_MS = 10_000L;
    private static final int GESTURE_BOTTOM = 0;
    private static final int GESTURE_LEFT_EDGE = 1;
    private static final int GESTURE_RIGHT_EDGE = 2;
    private int screenWidth, screenHeight, touchSlop;
    private final Runnable hideBar = () -> {
        List<View> windows = barWindows();
        if (!windows.isEmpty() && recentsOverlay == null) {
            final int generation = barGeneration;
            for (View window : windows) {
                Motion.exit(window, 0f, 0.98f, 240L, () -> {
                    if (barGeneration == generation && recentsOverlay == null) {
                        window.setVisibility(View.INVISIBLE);
                        window.setAlpha(1f); window.setScaleX(1f); window.setScaleY(1f);
                    }
                });
            }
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
        if (barBackground == null || barButtons.size() != 4) return true;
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
        for (View window : barWindows()) {
            window.animate().cancel();
            window.setVisibility(View.INVISIBLE);
            window.setAlpha(1f); window.setScaleX(1f); window.setScaleY(1f);
        }
    }

    private void resetAutoHideTimer() {
        List<View> windows = barWindows();
        if (windows.isEmpty()) return;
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
        handler.postDelayed(hideBar, AUTO_HIDE_MS);
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) return;
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        screenWidth = metrics.widthPixels;
        screenHeight = metrics.heightPixels;
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        navigationPrefs = getSharedPreferences("nova-navigation", MODE_PRIVATE);
        navigationPrefs.registerOnSharedPreferenceChangeListener(navigationStyleListener);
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
                && "gestures".equals(navigationPrefs.getString("style", "buttons"));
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
        int totalW = padX * 2 + buttonW * 4;
        int totalH = padY * 2 + buttonH;

        View backing = new View(this);
        backing.setBackground(glassBackground());
        backing.setElevation(dp(14));
        WindowManager.LayoutParams bgParams = overlayParams(totalW, totalH);
        bgParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        bgParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        bgParams.y = bottomMargin;
        try {
            wm.addView(backing, bgParams);
            barBackground = backing;
            requestImmersive(backing);
        } catch (RuntimeException ignored) {
            barBackground = null;
        }

        int startX = Math.max(padX, (screenWidth - totalW) / 2 + padX);
        int buttonY = bottomMargin + padY;
        boolean ok = true;
        ok &= addDockedButton(startX + buttonW * 0, buttonY, buttonW, buttonH,
                R.drawable.ic_nav_back, "Back (hold to lock screen)",
                () -> performGlobalAction(GLOBAL_ACTION_BACK), this::lockScreen);
        ok &= addDockedButton(startX + buttonW * 1, buttonY, buttonW, buttonH,
                R.drawable.ic_nav_home, "Home (hold for screenshot)",
                () -> performGlobalAction(GLOBAL_ACTION_HOME), this::takeScreenshot);
        ok &= addDockedButton(startX + buttonW * 2, buttonY, buttonW, buttonH,
                R.drawable.ic_nav_recents, "Recent apps (hold to clear history)",
                this::toggleRecents, this::clearRecentsHistory);
        ok &= addDockedButton(startX + buttonW * 3, buttonY, buttonW, buttonH,
                R.drawable.ic_nav_controls, "Notifications and quick settings",
                () -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS), null);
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
        button.setColorFilter(0xFFEAF7FF);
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
        track.setBackground(NovaTheme.pill(this, 6, 0x400B1019, 0x33FFFFFF));
        View fill = new View(this);
        fill.setBackground(NovaTheme.pill(this, 6, 0xFF7AA2FF, 0x00000000));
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

    private boolean handleGesture(MotionEvent event, int region) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                gestureStartX = event.getRawX();
                gestureStartY = event.getRawY();
                gestureDownTime = System.currentTimeMillis();
                showGestureHint();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (region == GESTURE_LEFT_EDGE || region == GESTURE_RIGHT_EDGE) {
                    if (!adjustingEdge && System.currentTimeMillis() - gestureDownTime > 350L) {
                        adjustingEdge = true;
                        edgeRegion = region;
                        showEdgeSlider(region);
                    }
                    if (adjustingEdge && region == edgeRegion) {
                        applyEdgeValue(event.getRawY());
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (adjustingEdge) {
                    adjustingEdge = false;
                    edgeRegion = -1;
                    hideEdgeSliders();
                    return true;
                }
                float dx = event.getRawX() - gestureStartX;
                float dy = event.getRawY() - gestureStartY;
                float threshold = dp(48);
                long held = System.currentTimeMillis() - gestureDownTime;
                if (region == GESTURE_LEFT_EDGE && dx > threshold) {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                } else if (region == GESTURE_RIGHT_EDGE && dx < -threshold) {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                } else if (region == GESTURE_BOTTOM && dy < -threshold) {
                    if (held >= 300L) toggleRecents();
                    else performGlobalAction(GLOBAL_ACTION_HOME);
                } else if (region == GESTURE_BOTTOM && dy > threshold) {
                    performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
                } else if (region == GESTURE_BOTTOM && Math.abs(dx) > threshold) {
                    toggleRecents();
                } else if (region == GESTURE_BOTTOM) {
                    performGlobalAction(GLOBAL_ACTION_HOME);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                adjustingEdge = false;
                edgeRegion = -1;
                hideEdgeSliders();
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
        b.setColorFilter(0xFFEAF7FF);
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

    private void toggleRecents() {
        if (recentsOverlay != null) {
            removeRecents();
            return;
        }

        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundResource(R.drawable.nova_wallpaper);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(32), dp(20), dp(92));
        content.setOnClickListener(v -> removeRecents()); // tap empty space to dismiss the overlay

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("Recent apps");
        title.setTextColor(TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        TextView subtitle = new TextView(this);
        recentSubtitle = subtitle;
        subtitle.setText("Apps opened from NOVA");
        subtitle.setTextColor(DIM);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        titles.addView(title);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clear = new TextView(this);
        clear.setText("Clear all");
        clear.setTextColor(ACCENT);
        clear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        clear.setPadding(dp(8), dp(12), dp(8), dp(12));
        clear.setContentDescription("Clear NOVA recent apps");
        Motion.applyPress(clear);
        clear.setOnClickListener(v -> {
            clearRecentListAnimated();
        });
        header.addView(clear);

        TextView close = new TextView(this);
        close.setText("×");
        close.setTextColor(TEXT);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Close recent apps");
        Motion.applyPress(close);
        header.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        close.setOnClickListener(v -> removeRecents());
        content.addView(header);

        ScrollView scroll = new ScrollView(this);
        recentList = new LinearLayout(this);
        recentList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(recentList);
        content.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        overlay.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout panelNav = new LinearLayout(this);
        panelNav.setOrientation(LinearLayout.HORIZONTAL);
        panelNav.setGravity(Gravity.CENTER);
        panelNav.setPadding(dp(6), dp(4), dp(6), dp(4));
        panelNav.setBackground(glassBackground());
        panelNav.setElevation(dp(14));
        add(panelNav, R.drawable.ic_nav_back, "Close Recents (hold to lock)", this::removeRecents, this::lockScreen);
        add(panelNav, R.drawable.ic_nav_home, "Home (hold for screenshot)", () -> {
            removeRecents();
            performGlobalAction(GLOBAL_ACTION_HOME);
        }, this::takeScreenshot);
        add(panelNav, R.drawable.ic_nav_recents, "Close Recents (hold to clear)", this::removeRecents, this::clearRecentsHistory);
        add(panelNav, R.drawable.ic_nav_controls, "Notifications and quick settings", () -> {
            removeRecents();
            performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
        });
        FrameLayout.LayoutParams panelNavParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        panelNavParams.bottomMargin = dp(14);
        overlay.addView(panelNav, panelNavParams);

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
            Motion.enter(overlay, dp(14), 0.99f, 0L, 230L);
            requestImmersive(overlay);
            scheduleImmersiveReapply();
            refreshRecentList();
        } catch (RuntimeException ex) {
            recentsOverlay = null;
            Toast.makeText(this, "NOVA Recents could not open", Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshRecentList() {
        if (recentList == null) return;
        recentList.removeAllViews();
        PackageManager pm = getPackageManager();
        List<String> packages = RecentApps.get(this);
        if (recentSubtitle != null) {
            recentSubtitle.setText(packages.isEmpty() ? "Your recent list is clear" : packages.size() + " recent apps · tap to reopen");
        }
        int count = 0;
        for (String packageName : packages) {
            try {
                ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
                CharSequence appLabel = pm.getApplicationLabel(info);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(8), dp(10));
                row.setBackground(NovaTheme.glass(this, 20));
                row.setElevation(dp(4));
                row.setMinimumHeight(dp(76));
                row.setContentDescription("Open " + appLabel);

                ImageView icon = new ImageView(this);
                icon.setImageDrawable(pm.getApplicationIcon(info));
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(44), dp(44));
                iconParams.rightMargin = dp(12);
                row.addView(icon, iconParams);

                TextView label = new TextView(this);
                label.setText(appLabel);
                label.setTextColor(TEXT);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                label.setSingleLine(true);
                label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView dismiss = new TextView(this);
                dismiss.setText("×");
                dismiss.setTextColor(DIM);
                dismiss.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
                dismiss.setGravity(Gravity.CENTER);
                dismiss.setBackground(glassBackground());
                dismiss.setContentDescription("Remove " + appLabel + " from NOVA Recents");
                Motion.applyPress(dismiss);
                row.addView(dismiss, new LinearLayout.LayoutParams(dp(44), dp(44)));
                dismiss.setOnClickListener(v -> {
                    Motion.exit(row, dp(6), 0.97f, 150L, () -> {
                        RecentApps.remove(this, packageName);
                        refreshRecentList();
                    });
                });
                row.setOnClickListener(v -> launchRecent(packageName, String.valueOf(appLabel)));
                Motion.applyPress(row);

                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowParams.bottomMargin = dp(10);
                recentList.addView(row, rowParams);
                Motion.enter(row, dp(8), 0.985f, count * 28L, 220L);
                count++;
            } catch (PackageManager.NameNotFoundException ignored) {
                RecentApps.remove(this, packageName);
            }
        }
        if (count == 0) {
            TextView empty = new TextView(this);
            empty.setText("No recent apps yet. Open an app from NOVA and it will appear here.");
            empty.setTextColor(DIM);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            empty.setPadding(dp(4), dp(16), dp(4), dp(16));
            recentList.addView(empty);
        }
    }

    private void clearRecentListAnimated() {
        if (recentList == null) { RecentApps.clear(this); return; }
        LinearLayout list = recentList;
        Motion.exit(list, dp(6), 0.99f, 150L, () -> {
            RecentApps.clear(this);
            list.setAlpha(1f); list.setTranslationY(0f); list.setScaleX(1f); list.setScaleY(1f);
            if (recentList == list) refreshRecentList();
        });
    }

    private void launchRecent(String packageName, String label) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) {
            Toast.makeText(this, "Can't open " + label, Toast.LENGTH_SHORT).show();
            return;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        removeRecents();
        try {
            startActivity(intent);
            RecentApps.record(this, packageName);
        } catch (ActivityNotFoundException | SecurityException ex) {
            Toast.makeText(this, "Can't open " + label, Toast.LENGTH_SHORT).show();
        }
    }

    private void removeRecents() {
        final View oldOverlay = recentsOverlay;
        recentsOverlay = null;
        recentList = null;
        recentSubtitle = null;
        if (wm != null && oldOverlay != null) {
            Motion.exit(oldOverlay, dp(10), 0.99f, 170L, () -> {
                try { wm.removeView(oldOverlay); } catch (RuntimeException ignored) { }
            });
            // Safety net: never let a stale full-screen overlay keep blocking the display.
            handler.postDelayed(() -> {
                try { wm.removeView(oldOverlay); } catch (RuntimeException ignored) { }
            }, 300L);
        }
        scheduleImmersiveReapply();
    }

    private void removeBar() {
        handler.removeCallbacks(hideBar);
        handler.removeCallbacks(hideGestureHint);
        barGeneration++;
        removeRecents();
        removeGestureWindows();
        removeBarButtons();
    }

    private void removeGestureWindows() {
        adjustingEdge = false;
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
        if (navigationPrefs != null) navigationPrefs.unregisterOnSharedPreferenceChangeListener(navigationStyleListener);
        navigationPrefs = null;
        removeBar();
        handler.removeCallbacks(navWatchdog);
        handler.removeCallbacks(reapplyImmersive);
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        if (navigationPrefs != null) navigationPrefs.unregisterOnSharedPreferenceChangeListener(navigationStyleListener);
        navigationPrefs = null;
        handler.removeCallbacks(hideBar);
        handler.removeCallbacks(hideGestureHint);
        removeBar();
        handler.removeCallbacks(navWatchdog);
        handler.removeCallbacks(reapplyImmersive);
        super.onDestroy();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        // Accessibility callbacks are activity signals only; event text/content is not inspected.
        scheduleImmersiveReapply();
        resetAutoHideTimer();
        checkFloatingFullscreen(event);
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
                        .invoke(options, 1);
            } catch (Exception ignored) { }
            android.os.Bundle launchOptions = options.toBundle();
            if (android.os.Build.VERSION.SDK_INT == android.os.Build.VERSION_CODES.R) {
                launchOptions.putInt("android.activity.windowingMode", 1);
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
        handler.removeCallbacks(hideBar);
        handler.removeCallbacks(reapplyImmersive);
    }
}

