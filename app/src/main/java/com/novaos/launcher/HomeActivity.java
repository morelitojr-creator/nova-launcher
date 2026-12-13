package com.novaos.launcher;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.Rect;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.widget.MediaController;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.GridView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * NOVA Launcher: a minimal home screen.
 * Clock and date (drawn by the system, no timers of ours), real battery level, search, and the list of launchable apps.
 * Receivers are registered only while the screen is visible, so nothing runs in the background.
 */
public class HomeActivity extends Activity {

    private static final int REQUEST_MOVIE = 4102;
    private static final int WINDOWING_MODE_SPLIT_PRIMARY = 3;
    private static final int WINDOWING_MODE_SPLIT_SECONDARY = 4;

    private static final int BG = NovaTheme.BG;
    private static final int SURFACE = NovaTheme.SURFACE;
    private static final int TEXT = NovaTheme.TEXT;
    private static final int DIM = NovaTheme.DIM;
    private static final int ACCENT = NovaTheme.ACCENT;

    private static class AppEntry {
        String label;
        String pkg;
        String cls;
        Drawable icon;
        String searchLabel;   // lowercased once, not on every keystroke
    }

    private interface AppSelectionListener { void onSelected(AppEntry entry); }

    private final List<AppEntry> all = new ArrayList<>();
    private final List<AppEntry> shown = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable immersiveRetry = () -> {
        if (hasWindowFocus()) hideSystemBars();
    };

    private EditText search;
    private GridView listView;
    private GridView homeGrid;
    private AppAdapter homeAdapter;
    private ImageView drawerNamesToggle;
    private AppAdapter adapter;
    private NovaWorkspace novaWorkspace;
    private FrameLayout appDrawer;
    private FrameLayout appDrawerCard;
    private boolean drawerRecentTab;
    private TextView drawerCount, drawerAllTab, drawerRecentTabView, drawerEmpty;
    private boolean showAppNames = true;
    private boolean receiversRegistered;
    private static boolean bootAnimationShown;
    private int batteryPercent = -1;
    private boolean charging;
    private int islandCycle;
    private String islandKind = "battery";
    private String islandPackage;
    private GlowWallpaperView glowWallpaper;
    private FrameLayout contentFrame;   // whole NOVA screen, captured for frosted glass
    private LinearLayout dynamicIsland;
    private LinearLayout dynamicIslandLabels;
    private ImageView dynamicIslandIcon;
    private TextView dynamicIslandTitle, dynamicIslandDetail;
    private ImageView dynamicIslandArt;
    private LinearLayout dynamicIslandControls;
    private LinearLayout dynamicIslandNavRow;
    private ImageView dynamicIslandPlayPause, dynamicIslandPrev, dynamicIslandNext;
    private ImageView dynamicIslandReply, dynamicIslandDismiss;
    private LinearLayout dynamicIslandReplyRow;
    private EditText dynamicIslandReplyText;
    private LinearLayout dynamicIslandSeekRow;
    private SeekBar dynamicIslandSeek;
    private LinearLayout dynamicIslandCustomRow;
    private android.widget.HorizontalScrollView dynamicIslandCustomScroll;
    private android.widget.FrameLayout dynamicIslandCustomWrap;
    private View dynamicIslandCustomFadeL;
    private LinearLayout dynamicIslandMusicRow;
    private ImageView dynamicIslandHeroArt, dynamicIslandHeroIcon;
    private TextView dynamicIslandHeroTitle, dynamicIslandHeroLine;
    private View[] dynamicIslandEqBars;
    private ValueAnimator dynamicIslandEqAnimator;
    private boolean dynamicIslandEqRunning;
    private TextView dynamicIslandSeekCur, dynamicIslandSeekDur;
    private android.graphics.Bitmap lastShownArt;
    private boolean lastShownPlaying;
    private boolean hasShownPlaying;
    private long lastSeekDurationMs;
    private boolean islandSeeking;
    private String lastCustomKey = "";
    private boolean islandExpanded;
    private boolean islandMerged;
    private boolean mergePending;
    private ValueAnimator islandMergeAnimator;
    private int islandMergeGeneration;
    private final Runnable mergeIsland = () -> {
        mergePending = false;
        setIslandMerged(true);
    };
    private ValueAnimator islandHeightAnimator;
    private int islandAnimGeneration;
    private final Runnable collapseIsland = () -> setIslandExpanded(false);
    private Dialog movieDialog;
    private View dynamicIslandRestore;
    private boolean movieMode;
    private boolean keyboardShown;
    private Runnable movieChromeHider;

    // control panel
    private FrameLayout panel;
    private TextView tFlash, tWifi, tBt, tData, tRotate, tAir, tSettings, tBattery, tClock;
    private SeekBar brightness;
    private SeekBar volume;
    private TextView volumeNote;
    private TextView brightnessNote;
    private boolean updatingSlider;
    private float downY;
    private boolean trackSwipe;
    private CameraManager cam;
    private String torchId;
    private boolean torchOn;
    private final CameraManager.TorchCallback torchCb = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String id, boolean enabled) {
            if (id.equals(torchId)) { torchOn = enabled; refreshTiles(); }
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateBattery(i); }
    };
    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { loadApps(); }
    };
    private final BroadcastReceiver islandReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { renderDynamicIsland(); }
    };

    /** Island content updates plus nav-bar visibility changes (the island nav row follows it). */
    private IntentFilter islandFilter() {
        IntentFilter filter = new IntentFilter(DynamicIslandService.ACTION_UPDATED);
        filter.addAction(NavService.ACTION_NAV_STATE);
        return filter;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NovaShizuku.init(this);
        IslandOverlayService.setMovieMode(false);
        applySavedOrientation();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            android.view.WindowManager.LayoutParams windowParams = getWindow().getAttributes();
            windowParams.layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(windowParams);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0x00000000);
        root.setPadding(dp(20), dp(12), dp(20), dp(14));
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        // clock + date, centred like the web preview
        LinearLayout clockBox = new LinearLayout(this);
        clockBox.setOrientation(LinearLayout.VERTICAL);
        clockBox.setGravity(Gravity.CENTER);
        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(TEXT);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 54);
        clock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        clock.setGravity(Gravity.CENTER);
        clockBox.addView(clock);
        TextClock date = new TextClock(this);
        date.setFormat12Hour("EEEE, MMMM d");
        date.setFormat24Hour("EEEE, MMMM d");
        date.setTextColor(DIM);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        date.setGravity(Gravity.CENTER);
        clockBox.addView(date);
        root.addView(clockBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // dock: icon buttons in a glass pill at the bottom
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(8), dp(6), dp(8), dp(6));
        dock.setBackground(NovaTheme.glassStrong(this, 26));
        NovaTheme.elevate(dock, this, 12);
        addDockIcon(dock, R.drawable.ic_launcher_grid, "Apps", this::openAppDrawer);
        addDockIcon(dock, R.drawable.ic_tools, "NOVA tools", () -> novaWorkspace.showWorkspace());
        addDockIcon(dock, R.drawable.ic_nav_controls, "Controls", this::openPanel);
        addDockIcon(dock, R.drawable.ic_settings, "Home settings", this::openHomeSettings);
        homeGrid = new GridView(this);
        homeGrid.setNumColumns(4);
        homeGrid.setVerticalSpacing(dp(6));
        homeGrid.setHorizontalSpacing(dp(6));
        homeGrid.setSelector(android.R.color.transparent);
        homeGrid.setVerticalScrollBarEnabled(false);
        homeAdapter = new AppAdapter(all, true);
        homeGrid.setAdapter(homeAdapter);
        homeGrid.setOnItemClickListener((p, v, pos, id) ->
                launchFloating((AppEntry) homeAdapter.getItem(pos)));
        homeGrid.setOnItemLongClickListener((p, v, pos, id) -> {
            showAppActions((AppEntry) homeAdapter.getItem(pos));
            return true;
        });
        homeGrid.setVisibility(View.GONE);
        LinearLayout.LayoutParams homeGridLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(212));
        homeGridLp.bottomMargin = dp(8);
        root.addView(homeGrid, homeGridLp);
        root.addView(dock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- search ----
        search = new EditText(this);
        search.setHint("Search apps");
        search.setHintTextColor(DIM);
        search.setTextColor(TEXT);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_GO);
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        android.graphics.drawable.Drawable searchIcon = getResources()
                .getDrawable(R.drawable.ic_search, getTheme()).mutate();
        searchIcon.setTint(DIM);
        searchIcon.setBounds(0, 0, dp(18), dp(18));
        search.setCompoundDrawablesRelative(searchIcon, null, null, null);
        search.setCompoundDrawablePadding(dp(8));
        search.setBackground(NovaTheme.glass(this, 18));
        NovaTheme.elevate(search, this, 4);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { applyFilter(); }
        });
        search.setOnEditorActionListener((v, actionId, event) -> {
            if (!shown.isEmpty()) launchFloating(shown.get(0));   // Enter tries the first match in freeform
            return true;
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(8);
        sp.bottomMargin = dp(8);

        // ---- app list ----
        adapter = new AppAdapter(shown, false);
        listView = new GridView(this);
        // Columns must fit the drawer card, not the whole screen: in landscape the
        // screen is wide but the card stays ~360dp, so screen-based columns squeeze icons.
        android.util.DisplayMetrics drawerMetrics = getResources().getDisplayMetrics();
        float widthDp = drawerMetrics.widthPixels / drawerMetrics.density;
        boolean wideScreen = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int maxCardWidth = dp(wideScreen ? 520 : 360);
        int cardWidthDp = Math.round(Math.max(dp(280), Math.min(maxCardWidth,
                drawerMetrics.widthPixels - dp(28))) / drawerMetrics.density);
        if (widthDp < cardWidthDp) cardWidthDp = Math.round(widthDp);
        listView.setNumColumns(Math.max(3, cardWidthDp / 84));
        listView.setVerticalSpacing(dp(6));
        listView.setHorizontalSpacing(dp(6));
        listView.setSelector(android.R.color.transparent);
        listView.setVerticalScrollBarEnabled(false);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((p, v, pos, id) -> launchFloating(shown.get(pos)));
        listView.setOnItemLongClickListener((p, v, pos, id) -> { showAppActions(shown.get(pos)); return true; });

        FrameLayout frame = new FrameLayout(this);
        contentFrame = frame;
        glowWallpaper = new GlowWallpaperView(this);
        frame.addView(glowWallpaper, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildDynamicIsland(frame);
        buildAppDrawer(frame, sp);
        novaWorkspace = new NovaWorkspace(this, this::dp);
        frame.addView(novaWorkspace, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildPanel(frame);
        setContentView(frame);
        // Keyboard state: while the IME is up the island collapses so its controls do not
        // compete with typing; it returns to its normal compact state when the IME closes.
        final View decor = getWindow().getDecorView();
        decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            android.graphics.Rect visible = new android.graphics.Rect();
            decor.getWindowVisibleDisplayFrame(visible);
            int screenH = getResources().getDisplayMetrics().heightPixels;
            boolean keyboard = screenH - visible.bottom > dp(140);
            if (keyboard == keyboardShown) return;
            keyboardShown = keyboard;
            if (keyboard && getSharedPreferences("nova_launcher", MODE_PRIVATE)
                    .getBoolean("island_keyboard_collapse", true)) {
                setIslandExpanded(false);
                setIslandMerged(false);
            }
        });
        Motion.enter(dynamicIsland, dp(-6), 0.97f, 20L, 320L);
        Motion.enter(clockBox, dp(18), 0.985f, 75L, 340L);
        Motion.enter(dock, dp(12), 0.985f, 150L, 320L);
        for (int i = 0; i < dock.getChildCount(); i++) Motion.pop(dock.getChildAt(i), 0.45f, 230L + i * 60L, 420L);
        if (!bootAnimationShown) {
            bootAnimationShown = true;
            showBootAnimation(frame);
        }
        hideSystemBars();
        applyKeepAwake();
        applyHomeIcons();
        scheduleImmersiveRetry();
        findTorch();
    }

    /** Short cold-start splash: sparkle pop, wordmark and a progress sweep, then fade into home. */
    private void showBootAnimation(FrameLayout host) {
        FrameLayout splash = new FrameLayout(this);
        splash.setBackgroundResource(R.drawable.nova_wallpaper);
        splash.setClickable(true);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_sparkle);
        logo.setColorFilter(0xFF9BC2FF);
        logo.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        logo.setContentDescription("NOVA Launcher");
        column.addView(logo, new LinearLayout.LayoutParams(dp(72), dp(72)));

        TextView wordmark = new TextView(this);
        wordmark.setText("NOVA");
        wordmark.setTextColor(TEXT);
        wordmark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        wordmark.setTypeface(Typeface.DEFAULT_BOLD);
        wordmark.setLetterSpacing(0.32f);
        wordmark.setGravity(Gravity.CENTER);
        wordmark.setPadding(0, dp(10), 0, 0);
        column.addView(wordmark);

        TextView sub = new TextView(this);
        sub.setText("LAUNCHER");
        sub.setTextColor(DIM);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        sub.setLetterSpacing(0.45f);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(2), 0, 0);
        column.addView(sub);

        FrameLayout track = new FrameLayout(this);
        track.setBackground(NovaTheme.pill(this, 2, 0x30FFFFFF, 0x00000000));
        View fill = new View(this);
        fill.setBackground(NovaTheme.pill(this, 2, 0xFF7AA2FF, 0x00000000));
        fill.setPivotX(0f);
        fill.setScaleX(0f);
        track.addView(fill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(dp(150), dp(3));
        trackParams.topMargin = dp(26);
        column.addView(track, trackParams);

        splash.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        host.addView(splash, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Runnable finish = () -> Motion.exit(splash, 0f, 0.96f, 380L, () -> host.removeView(splash));
        splash.setOnClickListener(v -> {
            main.removeCallbacks(finish);
            finish.run();
        });
        Motion.pop(logo, 0.55f, 0L, 520L);
        Motion.enter(wordmark, dp(10), 0.96f, 140L, 360L);
        Motion.enter(sub, dp(8), 0.97f, 220L, 340L);
        fill.animate().scaleX(1f)
                .setStartDelay(300L).setDuration(950L)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f))
                .start();
        main.postDelayed(finish, 1550L);
    }

    private void applyHomeIcons() {
        if (homeGrid == null) return;
        boolean on = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("home_icons", false);
        homeGrid.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on && homeAdapter != null) homeAdapter.notifyDataSetChanged();
    }

    /** Holds the screen on while NOVA home is open when the Keep awake setting is on. */
    private void applyKeepAwake() {
        boolean on = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("keep_awake", false);
        if (on) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    /** Hides Android's status and navigation bars while NOVA is the home screen. Edge swipes can reveal them temporarily. */
    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                return;
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void scheduleImmersiveRetry() {
        main.removeCallbacks(immersiveRetry);
        main.removeCallbacks(collapseIsland);
        main.postDelayed(immersiveRetry, 250L);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemBars();
            scheduleImmersiveRetry();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        updateBattery(registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        registerReceiver(packageReceiver, pf);
        registerReceiver(islandReceiver, islandFilter());
        receiversRegistered = true;
        if (cam != null && torchId != null) {
            try { cam.registerTorchCallback(torchCb, main); } catch (RuntimeException ignored) { }
        }
        loadApps();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        applyKeepAwake();
        applyHomeIcons();
        scheduleImmersiveRetry();
        refreshTiles();   // e.g. coming back from a Settings screen
        if (settingsOverlay != null) rebuildSettings();   // permissions may have changed
        if (glowWallpaper != null) glowWallpaper.setActive(true);
        renderDynamicIsland();
        // Over-other-apps island: hide our copy here to avoid a duplicate, and
        // re-start the overlay if the system killed it while we were away.
        IslandOverlayService.setHomeVisible(true);
        getSharedPreferences("nova-navigation", MODE_PRIVATE).edit()
                .putBoolean("home_visible", true).apply();
        if (getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false)
                && Settings.canDrawOverlays(this)) {
            IslandOverlayService.start(this);
            IslandKeepAliveJobService.schedule(this);
        }
        // Adb/Android settings can grant notification access without binding the listener.
        if (isNotificationAccessEnabled() && !DynamicIslandService.isConnected()) {
            DynamicIslandService.ensureConnected(this);
        }
        // Keep the whole process alive so Funtouch cannot silently kill navigation/the island.
        NavGuardService.start(this);
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(mergeIsland);
        IslandOverlayService.setHomeVisible(false);
        getSharedPreferences("nova-navigation", MODE_PRIVATE).edit()
                .putBoolean("home_visible", false).apply();
        main.removeCallbacks(immersiveRetry);
        if (glowWallpaper != null) glowWallpaper.setActive(false);
        if (receiversRegistered) {
            unregisterReceiver(batteryReceiver);
            unregisterReceiver(packageReceiver);
            unregisterReceiver(islandReceiver);
            receiversRegistered = false;
        }
        if (cam != null && torchId != null) {
            try { cam.unregisterTorchCallback(torchCb); } catch (RuntimeException ignored) { }
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (dynamicIslandEqAnimator != null) dynamicIslandEqAnimator.cancel();
        if (movieChromeHider != null) main.removeCallbacks(movieChromeHider);
        movieMode = false;
        IslandOverlayService.setMovieMode(false);
        if (movieDialog != null) {
            movieDialog.setOnDismissListener(null);
            if (movieDialog.isShowing()) movieDialog.dismiss();
            movieDialog = null;
        }
        io.shutdown();
        super.onDestroy();
    }

    /** Home button pressed while we are already open: reset to the clean state. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        applyHomeIcons();
        closePanel();
        novaWorkspace.hideWorkspace();
        closeAppDrawer();
        search.setText("");
        search.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        listView.setSelection(0);
    }

    /** A home screen has nowhere to go "back" to. Back only clears the search box. */
    @Override
    public void onBackPressed() {
        if (settingsOverlay != null) { closeSettings(); return; }
        if (movieDialog != null && movieDialog.isShowing()) { movieDialog.dismiss(); return; }
        if (appDrawer != null && appDrawer.getVisibility() == View.VISIBLE) { closeAppDrawer(); return; }
        if (novaWorkspace != null && novaWorkspace.getVisibility() == View.VISIBLE) { novaWorkspace.hideWorkspace(); return; }
        if (panel.getVisibility() == View.VISIBLE) { closePanel(); return; }
        if (search.length() > 0) search.setText("");
    }

    // --------------------------------------------------------------- startup modes

    private void openModePicker() {
        LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        choices.setPadding(dp(4), dp(4), dp(4), dp(4));
        TextView note = new TextView(this);
        note.setText("Choose two apps for split screen, open one normally, or play a video file.");
        note.setTextColor(DIM);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        note.setPadding(dp(4), 0, dp(4), dp(12));
        choices.addView(note);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("NOVA startup modes")
                .setView(choices)
                .setNegativeButton("Cancel", null)
                .create();
        choices.addView(modeOption("Split screen", "Choose two installed apps and ask Android to place them in split screen.", () -> {
            dialog.dismiss();
            chooseSplitApps();
        }));
        choices.addView(modeOption("Full screen", "Choose an app and ask Android for a full-screen task. The app may still show system bars.", () -> {
            dialog.dismiss();
            chooseApp("Choose an app for full screen", all, entry -> {
                launchFullScreen(entry);
            });
        }));
        choices.addView(modeOption("Movie mode", "Choose a video file for full-screen playback. Uses Android's video player and keeps the screen awake; quality depends on the file and device.", () -> {
            dialog.dismiss();
            openMoviePicker();
        }));
        dialog.setOnShowListener(ignored -> {
            for (int i = 1; i < choices.getChildCount(); i++) {
                View option = choices.getChildAt(i);
                Motion.enter(option, dp(12), 0.985f, (i - 1) * 55L, 250L);
            }
        });
        showAnimatedDialog(dialog);
    }

    private View modeOption(String title, String detail, Runnable action) {
        LinearLayout option = new LinearLayout(this);
        option.setOrientation(LinearLayout.VERTICAL);
        option.setGravity(Gravity.CENTER_VERTICAL);
        option.setPadding(dp(14), dp(12), dp(14), dp(12));
        option.setMinimumHeight(dp(72));
        option.setBackground(makeCardBackground());
        option.setElevation(dp(3));
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextColor(TEXT);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        option.addView(heading);
        TextView description = new TextView(this);
        description.setText(detail);
        description.setTextColor(DIM);
        description.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descriptionParams.topMargin = dp(3);
        option.addView(description, descriptionParams);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(9);
        option.setLayoutParams(lp);
        option.setClickable(true);
        option.setFocusable(true);
        option.setOnClickListener(v -> action.run());
        Motion.applyPress(option);
        return option;
    }

    private void showAnimatedDialog(AlertDialog dialog) {
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(NovaTheme.panel(this, 24));
            dialog.getWindow().setDimAmount(0.6f);
            TextView dialogTitle = dialog.findViewById(
                    getResources().getIdentifier("alertTitle", "id", "android"));
            if (dialogTitle != null) {
                dialogTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
            }
            View content = dialog.getWindow().getDecorView().findViewById(android.R.id.content);
            if (content != null) Motion.pop(content, 0.88f, 0L, 280L);
        }
    }

    private void chooseSplitApps() {
        if (all.size() < 2) {
            Toast.makeText(this, "At least two launchable apps are needed", Toast.LENGTH_LONG).show();
            return;
        }
        chooseApp("Choose the first app", all, first -> {
            List<AppEntry> remaining = new ArrayList<>();
            for (AppEntry entry : all) if (!entry.pkg.equals(first.pkg) || !entry.cls.equals(first.cls)) remaining.add(entry);
            chooseApp("Choose the second app", remaining, second -> launchSplitPair(first, second));
        });
    }

    private void chooseApp(String title, List<AppEntry> source, AppSelectionListener listener) {
        List<AppEntry> snapshot = new ArrayList<>(source);
        if (snapshot.isEmpty()) {
            Toast.makeText(this, "No launchable apps found", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence[] labels = new CharSequence[snapshot.size()];
        for (int i = 0; i < snapshot.size(); i++) labels[i] = snapshot.get(i).label;
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setItems(labels, (d, which) -> listener.onSelected(snapshot.get(which))).setNegativeButton("Cancel", null).create();
        showAnimatedDialog(dialog);
    }

    private Intent appIntent(AppEntry entry, int extraFlags) {
        return new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(entry.pkg, entry.cls)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED | extraFlags);
    }

    private void launchSplitPair(AppEntry first, AppEntry second) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            Toast.makeText(this, "Android split screen needs Android 7.0 or newer", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Bundle primary = ActivityOptions.makeBasic().toBundle();
            primary.putInt("android.activity.windowingMode", WINDOWING_MODE_SPLIT_PRIMARY);
            Bundle secondary = ActivityOptions.makeBasic().toBundle();
            secondary.putInt("android.activity.windowingMode", WINDOWING_MODE_SPLIT_SECONDARY);
            startActivity(appIntent(first, 0), primary);
            RecentApps.record(this, first.pkg);
            // Launch the second task adjacent so Android can place it in the other split pane.
            startActivity(appIntent(second, Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK), secondary);
            RecentApps.record(this, second.pkg);
        } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException ex) {
            Toast.makeText(this, "Android declined split screen. Try opening the first app, then choose Split screen in Recents.", Toast.LENGTH_LONG).show();
            launch(first);
        } catch (RuntimeException ex) {
            Toast.makeText(this, "Split screen isn't available for these apps on this device.", Toast.LENGTH_LONG).show();
            launch(first);
        }
    }

    private void launchFullScreen(AppEntry entry) {
        try {
            Intent intent = appIntent(entry, 0);
            Bundle options = ActivityOptions.makeBasic().toBundle();
            // Android 11 accepts this best-effort request; the launched app still owns its system-bar behavior.
            options.putInt("android.activity.windowingMode", 1);
            startActivity(intent, options);
            RecentApps.record(this, entry.pkg);
        } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException ex) {
            Toast.makeText(this, "Opening with Android's normal full-screen behavior", Toast.LENGTH_SHORT).show();
            launch(entry);
        }
    }

    private void openMoviePicker() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("video/*");
        pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(pick, REQUEST_MOVIE); }
        catch (ActivityNotFoundException ex) { Toast.makeText(this, "No file picker is available", Toast.LENGTH_LONG).show(); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == NovaWorkspace.REQUEST_PICK_FILE) {
            if (novaWorkspace != null) {
                novaWorkspace.onActivityResult(requestCode, resultCode, data);
            }
            return;
        }
        if (requestCode == REQUEST_MOVIE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri videoUri = data.getData();
            try { getContentResolver().takePersistableUriPermission(videoUri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { /* the selected URI can still be played for this session */ }
            playMovie(videoUri);
        }
    }

    private void playMovie(Uri videoUri) {
        VideoView video = new VideoView(this);
        video.setVideoURI(videoUri);
        video.setKeepScreenOn(true);
        FrameLayout stage = new FrameLayout(this);
        stage.setBackgroundColor(0xFF000000);
        stage.addView(video, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView close = new TextView(this);
        close.setText("×  Exit movie mode");
        close.setTextColor(TEXT);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setColor(0xCC141821);
        closeBg.setCornerRadius(dp(24));
        close.setBackground(closeBg);
        FrameLayout.LayoutParams closeLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44), Gravity.TOP | Gravity.START);
        closeLp.setMargins(dp(14), dp(14), dp(14), dp(14));
        stage.addView(close, closeLp);

        Dialog dialog = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        movieDialog = dialog;
        movieMode = true;
        IslandOverlayService.setMovieMode(true);
        renderDynamicIsland();
        dialog.setContentView(stage);
        dialog.setOnDismissListener(d -> {
            movieMode = false;
            IslandOverlayService.setMovieMode(false);
            if (movieChromeHider != null) main.removeCallbacks(movieChromeHider);
            video.stopPlayback();
            video.setKeepScreenOn(false);
            if (movieDialog == dialog) movieDialog = null;
            renderDynamicIsland();
        });
        close.setOnClickListener(v -> dialog.dismiss());

        // The video owns the screen: fade the exit button out after a few seconds and bring
        // it back with a tap, so the controls never sit on top of the picture while watching.
        movieChromeHider = () -> {
            if (movieDialog != dialog || close.getVisibility() != View.VISIBLE) return;
            close.animate().alpha(0f).setDuration(220L)
                    .withEndAction(() -> close.setVisibility(View.GONE)).start();
        };
        main.postDelayed(movieChromeHider, 3000L);
        stage.setOnClickListener(v -> {
            main.removeCallbacks(movieChromeHider);
            if (close.getVisibility() == View.VISIBLE) {
                movieChromeHider.run();
            } else {
                close.setVisibility(View.VISIBLE);
                close.setAlpha(0f);
                close.animate().alpha(1f).setDuration(160L).start();
                main.postDelayed(movieChromeHider, 3000L);
            }
        });
        MediaController controls = new MediaController(this);
        controls.setAnchorView(stage);
        video.setMediaController(controls);
        video.setOnClickListener(v -> stage.performClick());
        video.setOnPreparedListener(player -> {
            hideDialogSystemBars(dialog);
            video.start();
        });
        video.setOnErrorListener((player, what, extra) -> {
            Toast.makeText(this, "This video format could not be played", Toast.LENGTH_LONG).show();
            return false;
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    | android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN
                    | android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
            hideDialogSystemBars(dialog);
        }
        Motion.enter(stage, 0f, 0.99f, 0L, 260L);
    }

    private void hideDialogSystemBars(Dialog dialog) {
        if (dialog.getWindow() == null) return;
        View decor = dialog.getWindow().getDecorView();
        int flags = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        decor.setSystemUiVisibility(flags);
        decor.setOnSystemUiVisibilityChangeListener(visibility -> {
            if ((visibility & (View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION)) == 0) {
                decor.setSystemUiVisibility(flags);
            }
        });
    }

    // ------------------------------------------------------------------ data

    private void updateBattery(Intent i) {
        if (i == null) return;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        if (level >= 0 && scale > 0) batteryPercent = Math.round(level * 100f / scale);
        charging = plugged != 0 && (status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL);
        renderDynamicIsland();
    }

    /** Reads the launchable apps off the main thread, then updates the list. */
    private void loadApps() {
        try {
            io.execute(() -> {
                PackageManager pm = getPackageManager();
                Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> found = pm.queryIntentActivities(query, 0);
                List<AppEntry> out = new ArrayList<>();
                for (ResolveInfo ri : found) {
                    ActivityInfo ai = ri.activityInfo;
                    if (ai == null || ai.packageName.equals(getPackageName())) continue;
                    AppEntry e = new AppEntry();
                    e.label = String.valueOf(ri.loadLabel(pm));
                    e.searchLabel = e.label.toLowerCase(Locale.ROOT);
                    e.pkg = ai.packageName;
                    e.cls = ai.name;
                    e.icon = ri.loadIcon(pm);
                    out.add(e);
                }
                Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
                main.post(() -> {
                    all.clear();
                    all.addAll(out);
                    applyFilter();
                });
            });
        } catch (RuntimeException ignored) {
            // executor already shut down (screen is closing)
        }
    }

    private void applyFilter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();
        if (drawerRecentTab) {
            for (String pkg : RecentApps.get(this)) {
                for (AppEntry e : all) {
                    if (e.pkg.equals(pkg)
                            && (q.isEmpty() || (e.searchLabel != null
                                    ? e.searchLabel : e.label.toLowerCase(Locale.ROOT)).contains(q))) {
                        shown.add(e);
                        break;
                    }
                }
            }
        } else {
            for (AppEntry e : all) {
                if (q.isEmpty() || (e.searchLabel != null
                        ? e.searchLabel : e.label.toLowerCase(Locale.ROOT)).contains(q)) {
                    shown.add(e);
                }
            }
        }
        adapter.notifyDataSetChanged();
        if (homeAdapter != null && homeGrid != null
                && homeGrid.getVisibility() == View.VISIBLE) {
            homeAdapter.notifyDataSetChanged();
        }
        if (drawerCount != null) {
            drawerCount.setText(shown.size() + (drawerRecentTab ? " recent" : " apps"));
        }
        if (drawerEmpty != null) {
            boolean empty = shown.isEmpty();
            drawerEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
            if (listView != null) listView.setVisibility(empty ? View.GONE : View.VISIBLE);
            if (empty) {
                drawerEmpty.setText(drawerRecentTab
                        ? (q.isEmpty() ? "Apps you open from NOVA will appear here."
                                : "No recent apps match \u201c" + q + "\u201d.")
                        : "No apps match \u201c" + q + "\u201d.");
            }
        }
    }

    private TextView drawerTab(String label, Runnable action) {
        TextView tab = new TextView(this);
        tab.setText(label);
        tab.setGravity(Gravity.CENTER);
        tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tab.setPadding(0, dp(7), 0, dp(7));
        tab.setClickable(true);
        Motion.applyPress(tab);
        tab.setOnClickListener(v -> action.run());
        tab.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return tab;
    }

    private void updateDrawerNamesToggle() {
        if (drawerNamesToggle == null) return;
        boolean show = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("show_app_names", true);
        drawerNamesToggle.setColorFilter(show ? TEXT : DIM);
    }

    private void styleDrawerTabs() {
        if (drawerAllTab != null) styleDrawerTab(drawerAllTab, !drawerRecentTab);
        if (drawerRecentTabView != null) styleDrawerTab(drawerRecentTabView, drawerRecentTab);
    }

    private void styleDrawerTab(TextView tab, boolean selected) {
        tab.setBackground(selected ? NovaTheme.accentWash(this, 13) : null);
        tab.setTextColor(selected ? TEXT : DIM);
        tab.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    private void selectDrawerTab(boolean recent) {
        drawerRecentTab = recent;
        styleDrawerTabs();
        applyFilter();
        if (listView != null) Motion.enter(listView, dp(6), 0.985f, 0L, 200L);
    }

    // --------------------------------------------------------------- actions

    private void launch(AppEntry e) {
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(e.pkg, e.cls)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
            RecentApps.record(this, e.pkg);
        } catch (ActivityNotFoundException | SecurityException ex) {
            Toast.makeText(this, "Can't open " + e.label, Toast.LENGTH_SHORT).show();
        }
    }

    private TextView createHomeButton(String label, Runnable action) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        button.setTextColor(TEXT);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setPadding(dp(18), dp(8), dp(18), dp(8));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFF171E2B);
        background.setCornerRadius(dp(16));
        button.setBackground(background);
        Motion.applyPress(button);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void addDockIcon(LinearLayout dock, int iconRes, String description, Runnable action) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setContentDescription(description);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setPadding(dp(11), dp(11), dp(11), dp(11));
        icon.setBackground(NovaTheme.pill(this, 16, 0x24FFFFFF, 0x33D7F2FF));
        NovaTheme.elevate(icon, this, 3);
        Motion.applyPress(icon);
        icon.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(46));
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        dock.addView(icon, lp);
    }

    private void buildAppDrawer(FrameLayout host, LinearLayout.LayoutParams searchParams) {
        appDrawer = new FrameLayout(this);
        appDrawer.setVisibility(View.GONE);
        appDrawer.setBackgroundColor(0x73040911);
        appDrawer.setOnClickListener(v -> closeAppDrawer());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(12));
        card.setBackground(NovaTheme.panel(this, 28));
        NovaTheme.elevate(card, this, 22);
        card.setClickable(true);
        card.setOnClickListener(v -> { });

        LinearLayout titlebar = new LinearLayout(this);
        titlebar.setOrientation(LinearLayout.HORIZONTAL);
        titlebar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Apps");
        title.setTextColor(TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titlebar.addView(title, new LinearLayout.LayoutParams(0, dp(44), 1f));
        drawerCount = new TextView(this);
        drawerCount.setTextColor(DIM);
        drawerCount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        drawerCount.setPadding(0, 0, dp(8), 0);
        titlebar.addView(drawerCount, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        drawerNamesToggle = new ImageView(this);
        drawerNamesToggle.setImageResource(R.drawable.ic_launcher_grid);
        drawerNamesToggle.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        drawerNamesToggle.setPadding(dp(8), dp(8), dp(8), dp(8));
        drawerNamesToggle.setContentDescription("Toggle app names");
        Motion.applyPress(drawerNamesToggle);
        drawerNamesToggle.setOnClickListener(v -> {
            boolean show = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                    .getBoolean("show_app_names", true);
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                    .putBoolean("show_app_names", !show).apply();
            showAppNames = !show;
            updateDrawerNamesToggle();
            if (adapter != null) adapter.notifyDataSetChanged();
            Motion.pop(drawerNamesToggle, 0.85f, 0L, 200L);
        });
        titlebar.addView(drawerNamesToggle, new LinearLayout.LayoutParams(dp(38), dp(44)));
        ImageView close = new ImageView(this);
        close.setImageResource(R.drawable.ic_win_close);
        close.setColorFilter(TEXT);
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setPadding(dp(10), dp(10), dp(10), dp(10));
        close.setContentDescription("Close installed apps");
        Motion.applyPress(close);
        titlebar.addView(close, new LinearLayout.LayoutParams(dp(40), dp(44)));
        close.setOnClickListener(v -> closeAppDrawer());
        card.addView(titlebar);
        TextView hint = new TextView(this);
        hint.setText("Tap to open floating · hold for sizes");
        hint.setTextColor(DIM);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        hint.setPadding(dp(2), dp(2), dp(2), dp(4));
        card.addView(hint);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabs.setBackground(NovaTheme.pill(this, 16, 0x1AFFFFFF, 0x14FFFFFF));
        drawerAllTab = drawerTab("All apps", () -> selectDrawerTab(false));
        drawerRecentTabView = drawerTab("Recent", () -> selectDrawerTab(true));
        tabs.addView(drawerAllTab);
        tabs.addView(drawerRecentTabView);
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.topMargin = dp(4);
        tabsLp.bottomMargin = dp(2);
        card.addView(tabs, tabsLp);
        styleDrawerTabs();

        searchParams.topMargin = dp(6);
        searchParams.bottomMargin = dp(8);
        card.addView(search, searchParams);
        card.addView(listView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        drawerEmpty = new TextView(this);
        drawerEmpty.setGravity(Gravity.CENTER);
        drawerEmpty.setTextColor(DIM);
        drawerEmpty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        drawerEmpty.setPadding(dp(16), dp(16), dp(16), dp(16));
        drawerEmpty.setVisibility(View.GONE);
        card.addView(drawerEmpty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        boolean wideScreen = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int width = Math.max(dp(280), Math.min(dp(wideScreen ? 520 : 360),
                metrics.widthPixels - dp(28)));
        int height = Math.max(dp(240), Math.min(dp(wideScreen ? 420 : 480),
                metrics.heightPixels - dp(wideScreen ? 120 : 150)));
        appDrawerCard = new FrameLayout(this);
        appDrawerCard.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.LEFT);
        cardParams.leftMargin = Math.max(dp(14), (metrics.widthPixels - width) / 2);   // sits centred just above the dock
        cardParams.topMargin = Math.max(dp(40), metrics.heightPixels - height - dp(96));
        appDrawer.addView(appDrawerCard, cardParams);

        title.setOnTouchListener(new View.OnTouchListener() {
            private float startX, startY;
            private int left, top;
            private boolean moved;
            @Override public boolean onTouch(View view, MotionEvent event) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) appDrawerCard.getLayoutParams();
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = event.getRawX(); startY = event.getRawY();
                        left = lp.leftMargin; top = lp.topMargin; moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - startX);
                        int dy = Math.round(event.getRawY() - startY);
                        if (Math.abs(dx) + Math.abs(dy) > dp(5)) moved = true;
                        if (moved) {
                            lp.leftMargin = Math.max(0, Math.min(left + dx, appDrawer.getWidth() - appDrawerCard.getWidth()));
                            lp.topMargin = Math.max(0, Math.min(top + dy, appDrawer.getHeight() - appDrawerCard.getHeight()));
                            appDrawerCard.setLayoutParams(lp);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                    default:
                        return true;
                }
            }
        });
        host.addView(appDrawer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private android.graphics.drawable.Drawable makeCardBackground() {
        return NovaTheme.sheet(this, 22);
    }

    private void openAppDrawer() {
        showAppNames = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("show_app_names", true);
        if (novaWorkspace != null) novaWorkspace.hideWorkspace();
        if (panel != null) closePanel();
        if (appDrawer != null) {
            drawerRecentTab = false;
            styleDrawerTabs();
            updateDrawerNamesToggle();
            if (appDrawer.getVisibility() != View.VISIBLE) FrostedGlass.capture(contentFrame);
            appDrawer.setVisibility(View.VISIBLE);
            appDrawer.setClickable(true);
            Motion.enter(appDrawer, dp(28), 0.94f, 0L, 340L);
            appDrawer.bringToFront();
            applyFilter();
        }
    }

    private void closeAppDrawer() {
        if (appDrawer != null && appDrawer.getVisibility() == View.VISIBLE) {
            appDrawer.setClickable(false);
            Motion.exit(appDrawer, dp(8), 0.99f, 150L, () -> {
                appDrawer.setVisibility(View.GONE);
                appDrawer.setAlpha(1f);
                appDrawer.setTranslationY(0f);
                appDrawer.setScaleX(1f); appDrawer.setScaleY(1f);
                appDrawer.setClickable(true);
            });
        }
        if (search != null) search.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && search != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void showAppActions(AppEntry e) {
        final android.content.pm.LauncherApps launcherApps = (android.content.pm.LauncherApps)
                getSystemService(LAUNCHER_APPS_SERVICE);
        final java.util.List<android.content.pm.ShortcutInfo> shortcuts =
                loadAppShortcuts(launcherApps, e.pkg);
        java.util.List<CharSequence> items = new java.util.ArrayList<>();
        items.add("Open normally");
        items.add("Convert to NOVA window");
        items.add("Try floating · small");
        items.add("Try floating · medium");
        items.add("Try floating · large");
        items.add("App info");
        items.add("Open in split screen");
        items.add("Uninstall");
        final int shortcutHeader = shortcuts.isEmpty() ? -1 : items.size();
        if (!shortcuts.isEmpty()) {
            items.add("Shortcuts");
            for (android.content.pm.ShortcutInfo shortcut : shortcuts) {
                CharSequence label = shortcut.getShortLabel();
                if (TextUtils.isEmpty(label)) label = shortcut.getLongLabel();
                if (TextUtils.isEmpty(label)) label = shortcut.getId();
                items.add(label);
            }
        }
        AlertDialog actionDialog = new AlertDialog.Builder(this)
                .setTitle(e.label)
                .setItems(items.toArray(new CharSequence[0]), (dialog, which) -> {
                    if (which == 0) launch(e);
                    else if (which == 1) {
                        closeAppDrawer();
                        novaWorkspace.showWorkspace();
                        novaWorkspace.openAppWindow(e.pkg, e.label, e.icon,
                                () -> launchFloating(e), () -> launch(e));
                    }
                    else if (which == 2) launchFloating(e, 0.68f, 0.50f, "small");
                    else if (which == 3) launchFloating(e, 0.82f, 0.62f, "medium");
                    else if (which == 4) launchFloating(e, 0.94f, 0.76f, "large");
                    else if (which == 5) openAppInfo(e);
                    else if (which == 6) {
                        closeAppDrawer();
                        android.graphics.Rect bounds = new android.graphics.Rect(0, 0,
                                getResources().getDisplayMetrics().widthPixels,
                                getResources().getDisplayMetrics().heightPixels);
                        if (!tryLaunchWindowingMode(e, WINDOWING_MODE_SPLIT_PRIMARY, bounds)) launch(e);
                    }
                    else if (which == 7) {
                        try {
                            startActivity(new Intent(Intent.ACTION_DELETE,
                                    Uri.parse("package:" + e.pkg)));
                        } catch (RuntimeException ex) {
                            Toast.makeText(this, "Can't uninstall " + e.label,
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                    else if (which == shortcutHeader) {
                        // Section header; not tappable action.
                    } else if (which > shortcutHeader) {
                        android.content.pm.ShortcutInfo shortcut =
                                shortcuts.get(which - shortcutHeader - 1);
                        try {
                            if (launcherApps != null) launcherApps.startShortcut(shortcut, null, null);
                        } catch (RuntimeException ex) {
                            Toast.makeText(this, "That shortcut couldn't open",
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .create();
        showAnimatedDialog(actionDialog);
    }

    /** The app's own dynamic/manifest shortcuts, when NOVA holds shortcut-host permission. */
    private java.util.List<android.content.pm.ShortcutInfo> loadAppShortcuts(
            android.content.pm.LauncherApps launcherApps, String pkg) {
        java.util.List<android.content.pm.ShortcutInfo> result = new ArrayList<>();
        if (launcherApps == null) return result;
        try {
            if (!launcherApps.hasShortcutHostPermission()) return result;
            android.content.pm.LauncherApps.ShortcutQuery query =
                    new android.content.pm.LauncherApps.ShortcutQuery();
            query.setQueryFlags(android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                    | android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                    | android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
            query.setPackage(pkg);
            java.util.List<android.content.pm.ShortcutInfo> found =
                    launcherApps.getShortcuts(query, android.os.Process.myUserHandle());
            if (found != null) {
                for (android.content.pm.ShortcutInfo info : found) {
                    if (info != null && info.isEnabled()) result.add(info);
                    if (result.size() >= 4) break;
                }
            }
        } catch (RuntimeException ignored) { }
        return result;
    }

    /**
     * Requests bounds from Android. Android 11 and Vivo may ignore them unless freeform
     * windowing is enabled by the device, so ordinary full-screen launch remains the fallback.
     */
    private void launchFloating(AppEntry e) {
        launchFloating(e, 0.82f, 0.62f, "medium");
    }

    /**
     * Requests a starting size from Android. If Android opens a true freeform task, its
     * own window controls handle resizing. The launcher cannot force another app to resize.
     */
    /** setLaunchWindowingMode is not in this compile SDK; invoke it reflectively when present. */
    private void setWindowingModeReflective(ActivityOptions options, int mode) {
        try {
            options.getClass().getMethod("setLaunchWindowingMode", int.class).invoke(options, mode);
        } catch (Exception ignored) { }
    }

    private void launchFloating(AppEntry e, float widthFraction, float heightFraction, String sizeName) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int availableWidth = Math.max(dp(240), dm.widthPixels - dp(24));
        int availableHeight = Math.max(dp(280), dm.heightPixels - dp(96));
        int width = Math.min(availableWidth, Math.max(dp(220), Math.round(availableWidth * widthFraction)));
        int height = Math.min(availableHeight, Math.max(dp(260), Math.round(availableHeight * heightFraction)));
        int left = dp(12);
        int top = Math.max(dp(24), dm.heightPixels - height - dp(88));
        Rect bounds = new Rect(left, top, left + width, top + height);

        // Shizuku can ask Android for a real freeform task from the shell identity, which
        // Vivo cannot silently downgrade the way it does for a normal app request.
        if (NovaShizuku.granted()) {
            Toast.makeText(this, "Opening " + sizeName + " freeform window…",
                    Toast.LENGTH_SHORT).show();
            NovaShizuku.launchFloating(this, e.pkg, e.cls, bounds, (ok, output) -> {
                if (isFinishing() || isDestroyed()) return;
                if (ok) {
                    RecentApps.record(this, e.pkg);
                    Toast.makeText(this, "Opened in a freeform window", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Shizuku could not open it; trying NOVA's fallback",
                            Toast.LENGTH_SHORT).show();
                    launchFloatingLegacy(e, bounds, sizeName);
                }
            });
            return;
        }
        launchFloatingLegacy(e, bounds, sizeName);
    }

    private void launchFloatingLegacy(AppEntry e, Rect bounds, String sizeName) {
        // Vivo silently ignores freeform windowing for most apps. Split-primary (the same
        // bundle key the split-pair feature uses) is honoured there, so try it first and
        // fall back to a freeform request, then a normal launch.
        if (tryLaunchWindowingMode(e, WINDOWING_MODE_SPLIT_PRIMARY, bounds)) {
            Toast.makeText(this, "Opening " + sizeName + " floating (split) window.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (tryLaunchWindowingMode(e, 5, bounds)) {
            Toast.makeText(this, "Requesting " + sizeName + " freeform window.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Floating was rejected; opening normally", Toast.LENGTH_LONG).show();
        launch(e);
    }

    private boolean tryLaunchWindowingMode(AppEntry e, int mode, Rect bounds) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(e.pkg, e.cls)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                    .putString("float_target_pkg", e.pkg)
                    .putString("float_target_cls", e.cls)
                    .putLong("float_target_time", System.currentTimeMillis())
                    .apply();
            ActivityOptions options = ActivityOptions.makeBasic();
            options.setLaunchBounds(bounds);
            setWindowingModeReflective(options, mode);
            android.os.Bundle launchOptions = options.toBundle();
            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R) {
                launchOptions.putInt("android.activity.windowingMode", mode);
            }
            startActivity(i, launchOptions);
            RecentApps.record(this, e.pkg);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void openAppInfo(AppEntry e) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", e.pkg, null)));
        } catch (ActivityNotFoundException ex) {
            Toast.makeText(this, "Can't open app info", Toast.LENGTH_SHORT).show();
        }
    }

    /** Height of the display cutout (the punch-hole camera) so top content never covers it. */
    private int cutoutTop() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowInsets insets = getWindowManager().getCurrentWindowMetrics().getWindowInsets();
                return insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout()).top;
            } catch (RuntimeException ignored) { }
        }
        return 0;
    }

    private void buildDynamicIsland(FrameLayout host) {
        dynamicIsland = new LinearLayout(this);
        dynamicIsland.setOrientation(LinearLayout.VERTICAL);
        dynamicIsland.setPadding(dp(14), dp(8), dp(16), dp(8));
        dynamicIsland.setBackground(NovaTheme.glassStrong(this, 26));
        NovaTheme.elevate(dynamicIsland, this, 16);
        dynamicIsland.setClickable(true);
        dynamicIsland.setContentDescription("NOVA Dynamic Island. Tap to expand controls; long press to hide it.");

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        dynamicIsland.addView(row);

        dynamicIslandMusicRow = new LinearLayout(this);
        dynamicIslandMusicRow.setOrientation(LinearLayout.VERTICAL);
        dynamicIslandMusicRow.setGravity(Gravity.CENTER_HORIZONTAL);
        dynamicIslandMusicRow.setPadding(0, dp(10), 0, dp(2));
        dynamicIslandMusicRow.setVisibility(View.GONE);

        FrameLayout heroTile = new FrameLayout(this);
        heroTile.setBackground(NovaTheme.pill(this, 16, 0x26FFFFFF, 0x2AFFFFFF));
        heroTile.setClickable(true);
        heroTile.setContentDescription("Open music app");
        heroTile.setOnClickListener(v -> openDynamicIslandTarget());
        LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(dp(72), dp(72));
        tileLp.gravity = Gravity.CENTER_HORIZONTAL;
        tileLp.bottomMargin = dp(6);
        dynamicIslandMusicRow.addView(heroTile, tileLp);

        dynamicIslandHeroArt = new ImageView(this);
        dynamicIslandHeroArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable heroArtBg = new GradientDrawable();
        heroArtBg.setColor(0x00000000);
        heroArtBg.setCornerRadius(dp(16));
        dynamicIslandHeroArt.setBackground(heroArtBg);
        dynamicIslandHeroArt.setClipToOutline(true);
        dynamicIslandHeroArt.setVisibility(View.GONE);
        heroTile.addView(dynamicIslandHeroArt, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        dynamicIslandHeroIcon = new ImageView(this);
        dynamicIslandHeroIcon.setImageResource(R.drawable.ic_note);
        dynamicIslandHeroIcon.setColorFilter(0xFF9BC2FF);
        dynamicIslandHeroIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        dynamicIslandHeroIcon.setPadding(dp(22), dp(22), dp(22), dp(22));
        heroTile.addView(dynamicIslandHeroIcon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        dynamicIslandHeroTitle = new TextView(this);
        dynamicIslandHeroTitle.setTextColor(TEXT);
        dynamicIslandHeroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        dynamicIslandHeroTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dynamicIslandHeroTitle.setGravity(Gravity.CENTER);
        dynamicIslandHeroTitle.setMaxLines(2);
        dynamicIslandHeroTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams heroTitleLp = new LinearLayout.LayoutParams(
                dp(230), ViewGroup.LayoutParams.WRAP_CONTENT);
        heroTitleLp.gravity = Gravity.CENTER_HORIZONTAL;
        dynamicIslandMusicRow.addView(dynamicIslandHeroTitle, heroTitleLp);

        dynamicIslandHeroLine = new TextView(this);
        dynamicIslandHeroLine.setTextColor(DIM);
        dynamicIslandHeroLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        dynamicIslandHeroLine.setGravity(Gravity.CENTER);
        dynamicIslandHeroLine.setMaxLines(1);
        dynamicIslandHeroLine.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams heroLineLp = new LinearLayout.LayoutParams(
                dp(230), ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLineLp.gravity = Gravity.CENTER_HORIZONTAL;
        dynamicIslandMusicRow.addView(dynamicIslandHeroLine, heroLineLp);

        LinearLayout eq = new LinearLayout(this);
        eq.setOrientation(LinearLayout.HORIZONTAL);
        eq.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams eqLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(16));
        eqLp.gravity = Gravity.CENTER_HORIZONTAL;
        eqLp.topMargin = dp(5);
        dynamicIslandEqBars = new View[4];
        for (int i = 0; i < dynamicIslandEqBars.length; i++) {
            View bar = new View(this);
            bar.setBackground(NovaTheme.pill(this, 2, 0xFF7AA2FF, 0xFF7AA2FF));
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(3), dp(16));
            barLp.leftMargin = dp(1);
            barLp.rightMargin = dp(1);
            bar.setLayoutParams(barLp);
            bar.setPivotY(dp(16));
            bar.setScaleY(0.3f);
            eq.addView(bar);
            dynamicIslandEqBars[i] = bar;
        }
        dynamicIslandMusicRow.addView(eq, eqLp);

        LinearLayout.LayoutParams musicRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dynamicIsland.addView(dynamicIslandMusicRow, musicRowLp);

        dynamicIslandIcon = new ImageView(this);
        dynamicIslandIcon.setImageResource(R.drawable.ic_sparkle);
        dynamicIslandIcon.setColorFilter(0xFF9BC2FF);
        dynamicIslandIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        dynamicIslandIcon.setContentDescription("NOVA status");
        row.addView(dynamicIslandIcon, new LinearLayout.LayoutParams(dp(26), dp(26)));

        dynamicIslandArt = new ImageView(this);
        dynamicIslandArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        dynamicIslandArt.setVisibility(View.GONE);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setColor(0x00000000);
        artBg.setCornerRadius(dp(10));
        dynamicIslandArt.setBackground(artBg);
        dynamicIslandArt.setClipToOutline(true);
        row.addView(dynamicIslandArt, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout labels = new LinearLayout(this);
        dynamicIslandLabels = labels;
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(8), 0, 0, 0);
        dynamicIslandTitle = new TextView(this);
        dynamicIslandTitle.setTextColor(TEXT);
        dynamicIslandTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        dynamicIslandTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dynamicIslandTitle.setSingleLine(true);
        dynamicIslandTitle.setEllipsize(TextUtils.TruncateAt.END);
        dynamicIslandDetail = new TextView(this);
        dynamicIslandDetail.setTextColor(DIM);
        dynamicIslandDetail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        dynamicIslandDetail.setSingleLine(true);
        dynamicIslandDetail.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(dynamicIslandTitle, new LinearLayout.LayoutParams(dp(206), ViewGroup.LayoutParams.WRAP_CONTENT));
        labels.addView(dynamicIslandDetail, new LinearLayout.LayoutParams(dp(206), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(labels);

        dynamicIslandControls = new LinearLayout(this);
        dynamicIslandControls.setOrientation(LinearLayout.HORIZONTAL);
        dynamicIslandControls.setGravity(Gravity.CENTER);
        dynamicIslandControls.setPadding(0, dp(6), 0, 0);
        dynamicIslandControls.setVisibility(View.GONE);
        dynamicIslandPrev = islandControlButton(R.drawable.ic_prev, "Previous track", () -> {
            DynamicIslandService.skipPrevious();
            restartIslandCollapse();
            renderDynamicIsland();
        });
        dynamicIslandPlayPause = islandControlButton(R.drawable.ic_pause, "Play or pause", () -> {
            if ("timer".equals(islandKind)) {
                if (DynamicIslandService.timerRunning(this)) DynamicIslandService.pauseTimer(this);
                else DynamicIslandService.resumeTimer(this);
            } else {
                DynamicIslandService.playPause();
            }
            restartIslandCollapse();
            renderDynamicIsland();
        });
        dynamicIslandNext = islandControlButton(R.drawable.ic_next, "Next track", () -> {
            DynamicIslandService.skipNext();
            restartIslandCollapse();
            renderDynamicIsland();
        });
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandPrev);
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandPlayPause);
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandNext);
        ((LinearLayout) dynamicIslandControls).addView(islandControlButton(R.drawable.ic_open, "Open app", () -> {
            restartIslandCollapse();
            openDynamicIslandTarget();
        }));
        ((LinearLayout) dynamicIslandControls).addView(islandControlButton(R.drawable.ic_sparkle, "Show next update", () -> {
            islandCycle++;
            restartIslandCollapse();
            renderDynamicIsland();
        }));
        dynamicIslandReply = islandControlButton(R.drawable.ic_reply, "Reply", () -> showIslandReply());
        dynamicIslandDismiss = islandControlButton(R.drawable.ic_win_close, "Dismiss notification", () -> {
            DynamicIslandService.dismissLatestNotification();
            restartIslandCollapse();
            renderDynamicIsland();
        });
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandReply);
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandDismiss);
        dynamicIsland.addView(dynamicIslandControls);

        // Compact navigation row: only while the docked bottom bar is hidden. The real
        // system Back/Home run in NavService; the activity cannot perform them itself.
        dynamicIslandNavRow = new LinearLayout(this);
        dynamicIslandNavRow.setOrientation(LinearLayout.HORIZONTAL);
        dynamicIslandNavRow.setGravity(Gravity.CENTER);
        dynamicIslandNavRow.setPadding(0, dp(6), 0, 0);
        dynamicIslandNavRow.setVisibility(View.GONE);
        dynamicIslandNavRow.addView(islandNavButton(R.drawable.ic_nav_back, "Back", NavService.NAV_BACK));
        dynamicIslandNavRow.addView(islandNavButton(R.drawable.ic_nav_home, "Home", NavService.NAV_HOME));
        dynamicIslandNavRow.addView(islandNavButton(R.drawable.ic_nav_recents, "Recent apps", NavService.NAV_RECENTS));
        dynamicIsland.addView(dynamicIslandNavRow);

        dynamicIslandReplyRow = new LinearLayout(this);
        dynamicIslandReplyRow.setOrientation(LinearLayout.HORIZONTAL);
        dynamicIslandReplyRow.setGravity(Gravity.CENTER_VERTICAL);
        dynamicIslandReplyRow.setPadding(0, dp(8), 0, 0);
        dynamicIslandReplyRow.setVisibility(View.GONE);
        dynamicIslandReplyText = new EditText(this);
        dynamicIslandReplyText.setHint("Write a reply");
        dynamicIslandReplyText.setHintTextColor(DIM);
        dynamicIslandReplyText.setTextColor(TEXT);
        dynamicIslandReplyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        dynamicIslandReplyText.setSingleLine(true);
        dynamicIslandReplyText.setBackground(NovaTheme.pill(this, 18, 0x24FFFFFF, 0x1FFFFFFF));
        dynamicIslandReplyText.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams replyLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        replyLp.rightMargin = dp(6);
        dynamicIslandReplyText.setLayoutParams(replyLp);
        dynamicIslandReplyRow.addView(dynamicIslandReplyText);
        dynamicIslandReplyRow.addView(islandControlButton(R.drawable.ic_send, "Send reply", this::sendIslandReply));
        dynamicIsland.addView(dynamicIslandReplyRow);

        dynamicIslandSeekRow = new LinearLayout(this);
        dynamicIslandSeekRow.setOrientation(LinearLayout.HORIZONTAL);
        dynamicIslandSeekRow.setGravity(Gravity.CENTER_VERTICAL);
        dynamicIslandSeekRow.setPadding(0, dp(4), 0, 0);
        dynamicIslandSeekRow.setVisibility(View.GONE);
        dynamicIslandSeek = new SeekBar(this);
        dynamicIslandSeek.setMax(1000);
        try {
            dynamicIslandSeek.setProgressTintList(
                    android.content.res.ColorStateList.valueOf(ACCENT));
            dynamicIslandSeek.setProgressBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        } catch (RuntimeException ignored) { }
        dynamicIslandSeek.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dynamicIslandSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && lastSeekDurationMs > 0) {
                    setTextIfChanged(dynamicIslandSeekCur,
                            fmtTime(Math.round(progress / 1000f * lastSeekDurationMs)));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { islandSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                islandSeeking = false;
                DynamicIslandService.seekToFraction(bar.getProgress() / 1000f);
                restartIslandCollapse();
                renderDynamicIsland();
                // Re-render once the player settles after the seek (buffering blip).
                main.postDelayed(() -> { if (!islandSeeking) renderDynamicIsland(); }, 700L);
            }
        });
        dynamicIslandSeekCur = dynamicIslandSeekTimeLabel();
        dynamicIslandSeekRow.addView(dynamicIslandSeekCur);
        ((LinearLayout) dynamicIslandSeekRow).addView(dynamicIslandSeek);
        dynamicIslandSeekDur = dynamicIslandSeekTimeLabel();
        dynamicIslandSeekRow.addView(dynamicIslandSeekDur);
        dynamicIsland.addView(dynamicIslandSeekRow);

        dynamicIslandCustomRow = new LinearLayout(this);
        dynamicIslandCustomRow.setOrientation(LinearLayout.HORIZONTAL);
        dynamicIslandCustomRow.setGravity(Gravity.CENTER);
        dynamicIslandCustomRow.setPadding(0, dp(8), 0, 0);
        dynamicIslandCustomRow.setVisibility(View.GONE);
        dynamicIslandCustomScroll = new android.widget.HorizontalScrollView(this);
        dynamicIslandCustomScroll.setHorizontalScrollBarEnabled(false);
        reveal(dynamicIslandCustomRow);
        dynamicIslandCustomScroll.addView(dynamicIslandCustomRow);
        android.widget.FrameLayout dynamicIslandCustomWrap = new android.widget.FrameLayout(this);
        dynamicIslandCustomWrap.addView(dynamicIslandCustomScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View fadeRight = makeCustomFade(true);
        dynamicIslandCustomWrap.addView(fadeRight, new FrameLayout.LayoutParams(dp(36),
                dp(32), Gravity.END | Gravity.CENTER_VERTICAL));
        dynamicIslandCustomFadeL = makeCustomFade(false);
        dynamicIslandCustomWrap.addView(dynamicIslandCustomFadeL, new FrameLayout.LayoutParams(dp(36),
                dp(32), Gravity.START | Gravity.CENTER_VERTICAL));
        dynamicIslandCustomFadeL.setAlpha(0f);
        dynamicIslandCustomScroll.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) ->
                dynamicIslandCustomFadeL.setAlpha(scrollX > 0 ? 1f : 0f));
        this.dynamicIslandCustomWrap = dynamicIslandCustomWrap;
        LinearLayout.LayoutParams customWrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dynamicIsland.addView(dynamicIslandCustomWrap, customWrapLp);

        dynamicIsland.setOnClickListener(v -> {
            if (islandMerged) {
                setIslandMerged(false);
                renderDynamicIsland();
            } else {
                setIslandExpanded(!islandExpanded);
                renderDynamicIsland();
            }
        });
        dynamicIsland.setOnLongClickListener(v -> {
            setIslandHidden(true);
            return true;
        });
        Motion.applyPress(dynamicIsland);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        params.topMargin = cutoutTop() + dp(6);   // clear the punch-hole camera
        host.addView(dynamicIsland, params);

        // A quiet touch strip remains where the island was. Long-press it to bring the
        // island back after a long-press hide; it is GONE whenever the island is visible.
        dynamicIslandRestore = new View(this);
        dynamicIslandRestore.setBackgroundColor(0x00000000);
        dynamicIslandRestore.setClickable(true);
        dynamicIslandRestore.setFocusable(false);
        dynamicIslandRestore.setContentDescription("Show the NOVA Dynamic Island");
        FrameLayout.LayoutParams restoreLp = new FrameLayout.LayoutParams(
                dp(96), dp(30), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        restoreLp.topMargin = cutoutTop() + dp(4);
        host.addView(dynamicIslandRestore, restoreLp);
        dynamicIslandRestore.setVisibility(View.GONE);
        dynamicIslandRestore.setOnLongClickListener(v -> {
            setIslandHidden(false);
            return true;
        });
        renderDynamicIsland();
    }

    private boolean isIslandHidden() {
        return getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean("island_hidden", false);
    }

    private void setIslandHidden(boolean hidden) {
        getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE).edit()
                .putBoolean("island_hidden", hidden).apply();
        islandExpanded = false;
        islandMerged = false;
        mergePending = false;
        main.removeCallbacks(collapseIsland);
        main.removeCallbacks(mergeIsland);
        if (islandHeightAnimator != null) islandHeightAnimator.cancel();
        if (dynamicIsland != null) {
            ViewGroup.LayoutParams lp = dynamicIsland.getLayoutParams();
            if (lp != null) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                dynamicIsland.setLayoutParams(lp);
            }
            dynamicIsland.setVisibility(hidden || movieMode ? View.GONE : View.VISIBLE);
        }
        if (dynamicIslandRestore != null) {
            dynamicIslandRestore.setVisibility(hidden && !movieMode ? View.VISIBLE : View.GONE);
        }
        Toast.makeText(this, hidden
                        ? "Island hidden · long-press the top edge to restore"
                        : "Dynamic Island restored",
                Toast.LENGTH_SHORT).show();
        renderDynamicIsland();
    }

    private TextView dynamicIslandSeekTimeLabel() {
        TextView label = new TextView(this);
        label.setTextColor(DIM);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        label.setGravity(Gravity.CENTER);
        label.setLayoutParams(new LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT));
        return label;
    }

    private String fmtTime(long ms) {
        if (ms < 0) ms = 0;
        long secs = ms / 1000;
        long hours = secs / 3600;
        long mins = (secs % 3600) / 60;
        long sec = secs % 60;
        return hours > 0 ? String.format("%d:%02d:%02d", hours, mins, sec)
                : String.format("%d:%02d", mins, sec);
    }

    // Render is called on every poll/broadcast; only touch views when something
    // actually changed so icons/art/text never blink between identical renders.
    private void setTextIfChanged(TextView view, String text) {
        if (view == null) return;
        if (text == null) text = "";
        if (text.equals(view.getTag())) return;
        view.setTag(text);
        view.setText(text);
    }

    private void setIconIfChanged(ImageView view, int res) {
        if (view == null) return;
        Object tag = view.getTag();
        if (tag instanceof Integer && ((Integer) tag) == res) return;
        view.setTag(res);
        view.setImageResource(res);
    }

    /** Tiny equalizer by the cover: bars breathe while playing, rest flat while paused. */
    private void syncEqualizer(boolean playing) {
        if (dynamicIslandEqBars == null) return;
        if (playing && !dynamicIslandEqRunning) {
            dynamicIslandEqRunning = true;
            if (dynamicIslandEqAnimator == null) {
                dynamicIslandEqAnimator = ValueAnimator.ofFloat(0f, 1f);
                dynamicIslandEqAnimator.setDuration(440L);
                dynamicIslandEqAnimator.setRepeatMode(ValueAnimator.REVERSE);
                dynamicIslandEqAnimator.setRepeatCount(ValueAnimator.INFINITE);
                dynamicIslandEqAnimator.addUpdateListener(a -> {
                    float f = (Float) a.getAnimatedValue();
                    for (int i = 0; i < dynamicIslandEqBars.length; i++) {
                        double wave = Math.abs(Math.sin((f + i * 0.23f) * Math.PI));
                        dynamicIslandEqBars[i].setScaleY(0.3f + 0.7f * (float) wave);
                    }
                });
            }
            dynamicIslandEqAnimator.start();
        } else if (!playing && dynamicIslandEqRunning) {
            dynamicIslandEqRunning = false;
            if (dynamicIslandEqAnimator != null) dynamicIslandEqAnimator.cancel();
            for (View bar : dynamicIslandEqBars) bar.setScaleY(0.3f);
        }
    }

    /** Edge fade for the custom-action row: pills dissolve into the glass at the edges. */
    private View makeCustomFade(boolean rightEdge) {
        View fade = new View(this);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                rightEdge ? new int[]{0x00000000, 0x80141E30, 0xF0141E30}
                        : new int[]{0xF0141E30, 0x80141E30, 0x00000000});
        fade.setBackground(g);
        return fade;
    }

    private ImageView islandControlButton(int iconRes, String description, Runnable action) {
        ImageView button = new ImageView(this);
        button.setImageResource(iconRes);
        button.setColorFilter(TEXT);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(9), dp(9), dp(9), dp(9));
        button.setContentDescription(description);
        button.setBackground(NovaTheme.pill(this, 19, 0x24FFFFFF, 0x1FFFFFFF));
        button.setClickable(true);
        Motion.applyPress(button);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(38));
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        button.setLayoutParams(lp);
        return button;
    }

    /** Compact island nav button; the actual system action is executed by NavService. */
    private ImageView islandNavButton(int iconRes, String description, String navAction) {
        return islandControlButton(iconRes, description, () -> {
            NavService.sendCommand(this, navAction);
            restartIslandCollapse();
        });
    }

    /** True while the docked navigation bar is hidden and NavService can execute commands. */
    private boolean navSurfaceHidden() {
        android.content.SharedPreferences nav = getSharedPreferences(NavService.PREFS, MODE_PRIVATE);
        return nav.getBoolean(NavService.KEY_SERVICE_READY, false)
                && nav.getBoolean(NavService.KEY_BAR_HIDDEN, false);
    }

    /** Expands the island in place; it stays open while used and collapses after 10s idle. */
    private void setIslandExpanded(boolean expanded) {
        islandExpanded = expanded;
        main.removeCallbacks(collapseIsland);
        if (expanded) {
            main.postDelayed(collapseIsland, 10000L);
            main.removeCallbacks(mergeIsland);
            mergePending = false;
        } else {
            scheduleIslandMerge();
        }
        if (dynamicIsland == null || dynamicIslandControls == null) return;
        if (!expanded) hideIslandReply();
        animateIslandHeight(expanded);
        if (expanded) {
            ViewGroup row = (ViewGroup) dynamicIslandControls;
            for (int i = 0; i < row.getChildCount(); i++) {
                Motion.pop(row.getChildAt(i), 0.55f, i * 45L, 300L);
            }
            if (dynamicIslandNavRow != null && dynamicIslandNavRow.getVisibility() == View.VISIBLE) {
                for (int i = 0; i < dynamicIslandNavRow.getChildCount(); i++) {
                    Motion.pop(dynamicIslandNavRow.getChildAt(i), 0.55f, i * 45L, 300L);
                }
            }
            if (dynamicIslandArt != null && dynamicIslandArt.getVisibility() == View.VISIBLE) {
                Motion.pop(dynamicIslandArt, 0.9f, 0L, 260L);
            } else if (dynamicIslandIcon != null) {
                Motion.pop(dynamicIslandIcon, 0.85f, 0L, 260L);
            }
        }
    }

    private void showIslandReply() {
        if (dynamicIslandReplyRow == null || dynamicIslandReplyText == null) return;
        reveal(dynamicIslandReplyRow);
        Motion.pop(dynamicIslandReplyRow, 0.95f, 0L, 200L);
        restartIslandCollapse();
        dynamicIslandReplyText.requestFocus();
        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(dynamicIslandReplyText, 0);
    }

    private void hideIslandReply() {
        if (dynamicIslandReplyRow != null) dynamicIslandReplyRow.setVisibility(View.GONE);
        if (dynamicIslandReplyText != null) {
            dynamicIslandReplyText.setText("");
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(dynamicIslandReplyText.getWindowToken(), 0);
        }
    }

    private void sendIslandReply() {
        String text = dynamicIslandReplyText == null ? ""
                : dynamicIslandReplyText.getText().toString().trim();
        boolean ok = DynamicIslandService.replyToLatest(text);
        hideIslandReply();
        restartIslandCollapse();
        renderDynamicIsland();
        Toast.makeText(this, ok ? "Reply sent" : "Couldn't send reply", Toast.LENGTH_SHORT).show();
    }

    /** Kind the island will show for this snapshot (same rule render() uses). */
    private String resolveIslandKind(DynamicIslandService.Snapshot state) {
        ArrayList<String> options = new ArrayList<>();
        if (!TextUtils.isEmpty(state.timerLabel)) options.add("timer");
        if (!TextUtils.isEmpty(state.musicTitle)) options.add("music");
        if (charging) options.add("charging");
        if (!TextUtils.isEmpty(state.notificationTitle)) options.add("notification");
        if (options.isEmpty()) options.add("battery");
        if (!(islandExpanded && options.contains(islandKind))) {
            islandKind = options.get(islandCycle % options.size());
        }
        return islandKind;
    }

    /** Single place that shows/hides the expanded rows, from the destination state. */
    private void applyExpandedRows(boolean expanded) {
        // While a collapse animation runs, keep the old rows up until it lands;
        // render() calls during those 250ms must not yank them away early.
        if (!expanded && islandHeightAnimator != null && islandHeightAnimator.isRunning()) return;
        DynamicIslandService.Snapshot state = DynamicIslandService.snapshot();
        String kind = resolveIslandKind(state);
        boolean music = "music".equals(kind);
        boolean musicSeek = music && state.seekFraction >= 0;
        boolean showCustom = music && state.customActionLabels != null
                && !state.customActionLabels.isEmpty();
        if (dynamicIslandControls != null) dynamicIslandControls.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (dynamicIslandNavRow != null) dynamicIslandNavRow.setVisibility(expanded && navSurfaceHidden() ? View.VISIBLE : View.GONE);
        if (dynamicIslandMusicRow != null) dynamicIslandMusicRow.setVisibility(expanded && music ? View.VISIBLE : View.GONE);
        if (dynamicIslandSeekRow != null) dynamicIslandSeekRow.setVisibility(expanded && musicSeek ? View.VISIBLE : View.GONE);
        if (dynamicIslandCustomWrap != null) dynamicIslandCustomWrap.setVisibility(expanded && showCustom ? View.VISIBLE : View.GONE);
    }

    /** True when a re-render would show or hide an expanded row (seek bar, music, custom). */
    private boolean expandedRowsWouldChange() {
        DynamicIslandService.Snapshot state = DynamicIslandService.snapshot();
        String kind = resolveIslandKind(state);
        boolean music = "music".equals(kind);
        boolean seek = music && state.seekFraction >= 0;
        boolean custom = music && state.customActionLabels != null
                && !state.customActionLabels.isEmpty();
        return (dynamicIslandMusicRow != null && (dynamicIslandMusicRow.getVisibility() == View.VISIBLE) != music)
                || (dynamicIslandNavRow != null
                        && (dynamicIslandNavRow.getVisibility() == View.VISIBLE) != navSurfaceHidden())
                || (dynamicIslandSeekRow != null && (dynamicIslandSeekRow.getVisibility() == View.VISIBLE) != seek)
                || (dynamicIslandCustomWrap != null && (dynamicIslandCustomWrap.getVisibility() == View.VISIBLE) != custom);
    }

    /** Fades a row in after it was newly made visible. */
    private void fadeInRow(View row, int before) {
        if (row == null || before == View.VISIBLE || row.getVisibility() != View.VISIBLE) return;
        row.animate().cancel();
        row.setAlpha(0f);
        row.setTranslationY(-dp(6));
        row.animate().alpha(1f).translationY(0f).setDuration(240L)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    /** Smoothly grows/shrinks the island to the destination height (every expanded row). */
    private void animateIslandHeight(boolean expand) {
        if (dynamicIsland == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dynamicIsland.getLayoutParams();
        if (lp == null) return;
        final int generation = ++islandAnimGeneration;
        if (islandHeightAnimator != null) islandHeightAnimator.cancel();
        int start = dynamicIsland.getHeight();
        int visControls = dynamicIslandControls == null ? View.GONE : dynamicIslandControls.getVisibility();
        int visNav = dynamicIslandNavRow == null ? View.GONE : dynamicIslandNavRow.getVisibility();
        int visMusic = dynamicIslandMusicRow == null ? View.GONE : dynamicIslandMusicRow.getVisibility();
        int visSeek = dynamicIslandSeekRow == null ? View.GONE : dynamicIslandSeekRow.getVisibility();
        int visCustom = dynamicIslandCustomWrap == null ? View.GONE : dynamicIslandCustomWrap.getVisibility();
        applyExpandedRows(expand);
        if (expand) {
            fadeInRow(dynamicIslandNavRow, visNav);
            fadeInRow(dynamicIslandMusicRow, visMusic);
            fadeInRow(dynamicIslandSeekRow, visSeek);
            fadeInRow(dynamicIslandCustomWrap, visCustom);
        }
        int width = getResources().getDisplayMetrics().widthPixels;
        dynamicIsland.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int end = dynamicIsland.getMeasuredHeight();
        if (start <= 0 || end <= 0) return;
        if (start == end) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            dynamicIsland.setLayoutParams(lp);
            return;
        }
        if (!expand) {
            // Keep the old rows on screen while the island shrinks; hide at the end.
            if (dynamicIslandControls != null) dynamicIslandControls.setVisibility(visControls);
            if (dynamicIslandNavRow != null) dynamicIslandNavRow.setVisibility(visNav);
            if (dynamicIslandMusicRow != null) dynamicIslandMusicRow.setVisibility(visMusic);
            if (dynamicIslandSeekRow != null) dynamicIslandSeekRow.setVisibility(visSeek);
            if (dynamicIslandCustomWrap != null) dynamicIslandCustomWrap.setVisibility(visCustom);
        }
        islandHeightAnimator = ValueAnimator.ofInt(start, end);
        islandHeightAnimator.setDuration(expand ? 280L : 220L);
        islandHeightAnimator.setInterpolator(expand
                ? new PathInterpolator(0.2f, 0f, 0f, 1f)
                : new DecelerateInterpolator(1.6f));
        islandHeightAnimator.addUpdateListener(a -> {
            lp.height = (Integer) a.getAnimatedValue();
            dynamicIsland.setLayoutParams(lp);
        });
        islandHeightAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation != islandAnimGeneration) return;
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                if (!expand) applyExpandedRows(false);
                dynamicIsland.setLayoutParams(lp);
            }
        });
        islandHeightAnimator.start();
    }

    private void restartIslandCollapse() {
        if (!islandExpanded) return;
        main.removeCallbacks(collapseIsland);
        main.postDelayed(collapseIsland, 10000L);
    }

    /** After 5 idle seconds the island shrinks up into the camera bezel. */
    private void scheduleIslandMerge() {
        if (islandExpanded || islandMerged || dynamicIsland == null) {
            main.removeCallbacks(mergeIsland);
            mergePending = false;
            return;
        }
        // Snapshot renders happen every few seconds; they must not postpone the merge.
        if (mergePending) return;
        mergePending = true;
        main.postDelayed(mergeIsland, 5000L);
    }

    private void setIslandMerged(boolean merged) {
        if (dynamicIsland == null || dynamicIslandLabels == null) return;
        if (merged == islandMerged && dynamicIsland.getHeight() > 0) {
            if (!merged) scheduleIslandMerge();
            return;
        }
        islandMerged = merged;
        main.removeCallbacks(mergeIsland);
        mergePending = false;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dynamicIsland.getLayoutParams();
        if (lp == null) return;
        int mergedHeight = dp(44);
        int mergedTop = Math.max(0, (cutoutTop() - mergedHeight) / 2);
        int normalTop = cutoutTop() + dp(6);
        if (!merged) {
            reveal(dynamicIslandLabels);
            dynamicIslandLabels.setAlpha(0f);
            dynamicIslandLabels.animate().alpha(1f).setDuration(220L).start();
        } else {
            dynamicIslandLabels.animate().alpha(0f).setDuration(180L).start();
        }
        int startHeight = dynamicIsland.getHeight();
        int startTop = lp.topMargin;
        int endHeight;
        if (merged) {
            endHeight = mergedHeight;
        } else {
            dynamicIsland.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            endHeight = Math.max(startHeight, dynamicIsland.getMeasuredHeight());
        }
        int endTop = merged ? mergedTop : normalTop;
        final int generation = ++islandMergeGeneration;
        if (islandMergeAnimator != null) islandMergeAnimator.cancel();
        islandMergeAnimator = ValueAnimator.ofInt(0, 1000);
        islandMergeAnimator.setDuration(320L);
        islandMergeAnimator.setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f));
        islandMergeAnimator.addUpdateListener(a -> {
            float f = (Integer) a.getAnimatedValue() / 1000f;
            lp.height = startHeight + Math.round((endHeight - startHeight) * f);
            lp.topMargin = startTop + Math.round((endTop - startTop) * f);
            dynamicIsland.setLayoutParams(lp);
        });
        islandMergeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation != islandMergeGeneration) return;
                if (merged) {
                    dynamicIslandLabels.setVisibility(View.GONE);
                    lp.height = mergedHeight;
                } else {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                }
                lp.topMargin = endTop;
                dynamicIsland.setLayoutParams(lp);
            }
        });
        islandMergeAnimator.start();
        if (!merged) scheduleIslandMerge();
    }

    private void refreshCustomActions(java.util.List<String> labels) {
        String key = TextUtils.join("|", labels);
        if (key.equals(lastCustomKey)) return;
        lastCustomKey = key;
        dynamicIslandCustomRow.removeAllViews();
        for (int i = 0; i < labels.size(); i++) {
            final int index = i;
            TextView pill = new TextView(this);
            pill.setText(labels.get(i));
            pill.setTextColor(TEXT);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            pill.setSingleLine(true);
            pill.setEllipsize(TextUtils.TruncateAt.END);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(12), dp(6), dp(12), dp(6));
            pill.setBackground(NovaTheme.pill(this, 14, 0x24FFFFFF, 0x1FFFFFFF));
            pill.setClickable(true);
            Motion.applyPress(pill);
            pill.setOnClickListener(v -> {
                DynamicIslandService.invokeCustomAction(index);
                restartIslandCollapse();
                renderDynamicIsland();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            pill.setLayoutParams(lp);
            dynamicIslandCustomRow.addView(pill);
        }
    }

    private void renderDynamicIsland() {
        if (dynamicIsland == null) return;
        boolean hidden = isIslandHidden() || movieMode;
        dynamicIsland.setVisibility(hidden ? View.GONE : View.VISIBLE);
        if (dynamicIslandRestore != null) {
            dynamicIslandRestore.setVisibility(hidden && !movieMode ? View.VISIBLE : View.GONE);
        }
        if (hidden) return;
        DynamicIslandService.Snapshot state = DynamicIslandService.snapshot();
        resolveIslandKind(state);
        islandPackage = null;
        android.graphics.Bitmap artToShow = null;

        String batteryStatus = batteryPercent < 0 ? ""
                : (charging ? batteryPercent + "% · charging" : batteryPercent + "% battery");

        // While the seek bar is held, freeze the displayed play state so a buffering
        // blip mid-drag cannot flip the icon note <-> pause bars under the finger.
        boolean shownPlaying = state.musicPlaying;
        if (islandSeeking && hasShownPlaying) {
            shownPlaying = lastShownPlaying;
        } else {
            lastShownPlaying = shownPlaying;
            hasShownPlaying = true;
        }

        if ("timer".equals(islandKind)) {
            setIconIfChanged(dynamicIslandIcon, R.drawable.ic_timer);
            dynamicIslandIcon.setColorFilter(0xFF7AA2FF);
            setTextIfChanged(dynamicIslandTitle, state.timerLabel);
            String timerDetail = !TextUtils.isEmpty(state.pomodoroLabel)
                    ? state.pomodoroLabel + (state.timerRunning ? "" : " · paused")
                    : (state.timerRunning ? "Timer running" : "Timer paused");
            setTextIfChanged(dynamicIslandDetail, appendStatus(timerDetail, batteryStatus));
        } else if ("music".equals(islandKind)) {
            setIconIfChanged(dynamicIslandIcon, shownPlaying ? R.drawable.ic_note : R.drawable.ic_pause);
            dynamicIslandIcon.setColorFilter(0xFF9BC2FF);
            setTextIfChanged(dynamicIslandTitle, state.musicTitle);
            String detail = state.musicDetail;
            String line = (shownPlaying ? "Now playing" : "Paused")
                    + (TextUtils.isEmpty(detail) ? "" : " · " + detail);
            setTextIfChanged(dynamicIslandDetail, appendStatus(line, batteryStatus));
            islandPackage = state.musicPackage;
            artToShow = state.musicArt;
            String heroLine = !TextUtils.isEmpty(state.musicLyrics) ? state.musicLyrics
                    : !TextUtils.isEmpty(state.musicMeta) ? state.musicMeta : state.musicDetail;
            setTextIfChanged(dynamicIslandHeroTitle, state.musicTitle);
            setTextIfChanged(dynamicIslandHeroLine, heroLine);
        } else if ("charging".equals(islandKind)) {
            setIconIfChanged(dynamicIslandIcon, R.drawable.ic_bolt);
            dynamicIslandIcon.setColorFilter(0xFFFFD166);
            setTextIfChanged(dynamicIslandTitle, "Charging");
            setTextIfChanged(dynamicIslandDetail, batteryPercent >= 0 ? batteryPercent + "% · plugged in" : "Power connected");
        } else if ("notification".equals(islandKind)) {
            setIconIfChanged(dynamicIslandIcon, R.drawable.ic_bell);
            dynamicIslandIcon.setColorFilter(0xFFB98CFF);
            setTextIfChanged(dynamicIslandTitle, state.notificationTitle);
            String detail = TextUtils.isEmpty(state.notificationDetail) ? "New notification" : state.notificationDetail;
            if (state.notificationCount > 1) detail += " · " + state.notificationCount + " notifications";
            setTextIfChanged(dynamicIslandDetail, appendStatus(detail, batteryStatus));
            islandPackage = state.notificationPackage;
        } else {
            setIconIfChanged(dynamicIslandIcon, batteryPercent >= 0 ? R.drawable.ic_battery : R.drawable.ic_sparkle);
            dynamicIslandIcon.setColorFilter(0xFF9BC2FF);
            setTextIfChanged(dynamicIslandTitle, batteryPercent >= 0 ? "Battery" : "NOVA");
            setTextIfChanged(dynamicIslandDetail, batteryPercent >= 0 ? batteryPercent + "%" + (charging ? " · charging" : " remaining") : "Tap for live updates");
        }

        applyIslandArt(artToShow);

        if (dynamicIslandControls != null) {
            boolean music = "music".equals(islandKind);
            dynamicIslandControls.setVisibility(islandExpanded ? View.VISIBLE : View.GONE);
            if (dynamicIslandPrev != null) dynamicIslandPrev.setVisibility(music ? View.VISIBLE : View.GONE);
            if (dynamicIslandNext != null) dynamicIslandNext.setVisibility(music ? View.VISIBLE : View.GONE);
            boolean timer = "timer".equals(islandKind);
            if (dynamicIslandPlayPause != null) {
                dynamicIslandPlayPause.setVisibility(music || timer ? View.VISIBLE : View.GONE);
                if (music) {
                    setIconIfChanged(dynamicIslandPlayPause,
                            shownPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
                } else if (timer) {
                    setIconIfChanged(dynamicIslandPlayPause,
                            state.timerRunning ? R.drawable.ic_pause : R.drawable.ic_play);
                }
            }
            boolean notif = "notification".equals(islandKind);
            if (dynamicIslandReply != null) {
                dynamicIslandReply.setVisibility(notif && state.notificationCanReply ? View.VISIBLE : View.GONE);
            }
            if (dynamicIslandDismiss != null) {
                dynamicIslandDismiss.setVisibility(notif ? View.VISIBLE : View.GONE);
            }
            if (!notif && dynamicIslandReplyRow != null
                    && dynamicIslandReplyRow.getVisibility() == View.VISIBLE) {
                dynamicIslandReplyRow.setVisibility(View.GONE);
            }
            boolean musicSeek = music && state.seekFraction >= 0;
            if (islandExpanded && dynamicIsland != null && dynamicIsland.getHeight() > 0
                    && expandedRowsWouldChange()) {
                animateIslandHeight(true);
            } else {
                applyExpandedRows(islandExpanded);
            }
            if (dynamicIslandSeek != null && musicSeek && !islandSeeking) {
                dynamicIslandSeek.setProgress(Math.round(state.seekFraction * 1000));
            }
            if (musicSeek && state.musicDurationMs > 0) lastSeekDurationMs = state.musicDurationMs;
            if (!islandSeeking) {
                setTextIfChanged(dynamicIslandSeekCur, fmtTime(state.musicPositionMs));
                setTextIfChanged(dynamicIslandSeekDur, fmtTime(state.musicDurationMs));
            }
            if (dynamicIslandCustomRow != null) {
                boolean showCustom = islandExpanded && music
                        && state.customActionLabels != null && !state.customActionLabels.isEmpty();
                if (showCustom) refreshCustomActions(state.customActionLabels);
            }
        }
        syncEqualizer(islandExpanded && "music".equals(islandKind) && shownPlaying);
        scheduleIslandMerge();
    }

    /** Applies cover art exactly once per change (no per-render visibility churn). */
    private void applyIslandArt(android.graphics.Bitmap art) {
        if (art == lastShownArt) return;
        lastShownArt = art;
        if (dynamicIslandArt != null) {
            if (art != null) {
                dynamicIslandArt.setImageBitmap(art);
                dynamicIslandArt.setVisibility(View.VISIBLE);
            } else {
                dynamicIslandArt.setVisibility(View.GONE);
            }
        }
        if (dynamicIslandIcon != null) {
            dynamicIslandIcon.setVisibility(art != null ? View.GONE : View.VISIBLE);
        }
        if (dynamicIslandHeroArt != null && dynamicIslandHeroIcon != null) {
            if (art != null) {
                dynamicIslandHeroArt.setImageBitmap(art);
                dynamicIslandHeroArt.setVisibility(View.VISIBLE);
                dynamicIslandHeroIcon.setVisibility(View.GONE);
            } else {
                dynamicIslandHeroArt.setVisibility(View.GONE);
                dynamicIslandHeroIcon.setVisibility(View.VISIBLE);
            }
        }
    }

    private String appendStatus(String line, String status) {
        if (TextUtils.isEmpty(status)) return line;
        return TextUtils.isEmpty(line) ? status : line + " · " + status;
    }

    private void openDynamicIslandTarget() {
        if (!TextUtils.isEmpty(islandPackage)) {
            Intent launchIntent = getPackageManager().getLaunchIntentForPackage(islandPackage);
            if (launchIntent != null) {
                try { startActivity(launchIntent); return; }
                catch (ActivityNotFoundException | SecurityException ignored) { }
            }
        }
        if ("charging".equals(islandKind) || "battery".equals(islandKind)) {
            openSettings(Settings.ACTION_BATTERY_SAVER_SETTINGS);
        }
    }

    private boolean isNotificationAccessEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(enabled)) return false;
        ComponentName expected = new ComponentName(this, DynamicIslandService.class);
        for (String value : enabled.split(":")) {
            ComponentName current = ComponentName.unflattenFromString(value);
            if (expected.equals(current)) return true;
        }
        return false;
    }

    private void openOverlayPermission() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.fromParts("package", getPackageName(), null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException ex) {
            try {
                openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                return;
            } catch (RuntimeException ignored) { }
            Toast.makeText(this, "Open Settings → Apps → NOVA Launcher → Display over other apps",
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean isIgnoringBatteryOptimizations() {
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    /** Vivo/Funtouch kills background apps unless Auto-start is allowed; fall back to battery/settings pages. */
    private void openAutoStartSettings() {
        String[][] vivoAutostart = {
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity"},
        };
        for (String[] candidate : vivoAutostart) {
            Intent intent = new Intent()
                    .setComponent(new ComponentName(candidate[0], candidate[1]))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(intent);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        if (isIgnoringBatteryOptimizations()) {
            openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.fromParts("package", getPackageName(), null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException ex) {
            openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        }
    }

    private void openHomeSettings() {
        if (settingsOverlay != null) { rebuildSettings(); return; }
        buildSettingsOverlay();
    }

    private void fillSettings(LinearLayout content) {
        final AlertDialog[] dialogRef = new AlertDialog[1];   // legacy no-op: rows no longer close a dialog

        content.addView(settingsSection("NAVIGATION"));
        String style = getSharedPreferences("nova-navigation", MODE_PRIVATE).getString("style", "buttons3");
        addSettingsOption(content, "Three-button bar", "Back · Home · Recents (default)",
                !"buttons".equals(style) && !"gestures".equals(style), () -> {
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit().putString("style", "buttons3").apply();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    Toast.makeText(this, "Three-button navigation selected", Toast.LENGTH_SHORT).show();
                    rebuildSettings();
                });
        addSettingsOption(content, "Four-button bar", "Back · Home · Recents · Quick Controls",
                "buttons".equals(style), () -> {
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit().putString("style", "buttons").apply();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    Toast.makeText(this, "Four-button navigation selected", Toast.LENGTH_SHORT).show();
                    rebuildSettings();
                });
        addSettingsOption(content, "Gesture navigation", "Swipe inward for Back; swipe up for Home; swipe up and hold for NOVA Recents.",
                "gestures".equals(style), () -> {
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit().putString("style", "gestures").apply();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    Toast.makeText(this, "Gesture navigation selected", Toast.LENGTH_SHORT).show();
                    rebuildSettings();
                });
        long autoHide = getSharedPreferences("nova-navigation", MODE_PRIVATE)
                .getLong("autohide_ms", 8000L);
        addSettingsOption(content, "Navigation auto-hide",
                autoHide <= 0 ? "Off - the bar stays visible"
                        : (autoHide / 1000) + " seconds - tap to change (5/8/10/off)",
                false, () -> {
                    long next = autoHide <= 0 ? 5000L : autoHide >= 10000L ? 0L : autoHide + 3000L;
                    if (next > 10000L) next = 0L;
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit()
                            .putLong("autohide_ms", next).apply();
                    Toast.makeText(this, next <= 0 ? "Navigation stays visible"
                            : "Navigation hides after " + (next / 1000) + " seconds",
                            Toast.LENGTH_SHORT).show();
                    rebuildSettings();
                });
        String side = getSharedPreferences("nova-navigation", MODE_PRIVATE)
                .getString("nav_side", "right");
        addSettingsOption(content, "Landscape navigation side",
                "Currently " + side + " - tap to switch the side rail",
                false, () -> {
                    String next = "right".equals(side) ? "left" : "right";
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit()
                            .putString("nav_side", next).apply();
                    Toast.makeText(this, "Navigation rail on the " + next + " side",
                            Toast.LENGTH_SHORT).show();
                    rebuildSettings();
                });
        boolean kbCollapse = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("island_keyboard_collapse", true);
        addSettingsOption(content, "Island while typing",
                kbCollapse ? "Collapses when the keyboard opens - tap to keep it open"
                        : "Stays open when the keyboard opens - tap to collapse it",
                kbCollapse, () -> {
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                            .putBoolean("island_keyboard_collapse", !kbCollapse).apply();
                    Toast.makeText(this, !kbCollapse ? "Island will collapse while typing"
                            : "Island will stay open while typing", Toast.LENGTH_SHORT).show();
                    rebuildSettings();
                });
        addSettingsOption(content, "Set up NOVA navigation", isNavEnabled()
                        ? "NOVA’s navigation service is enabled. Change its Android accessibility permission."
                        : "Enable NOVA’s accessibility service so its Back, Home, Recents, and gesture controls can work.",
                false, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                });

        boolean keepAwake = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("keep_awake", false);
        addSettingsOption(content, "Keep screen awake",
                keepAwake ? "On · NOVA home stays awake while open. Tap to turn off."
                        : "Off · screen follows the system timeout. Tap to stay awake.",
                keepAwake, () -> {
                    boolean next = !getSharedPreferences("nova_launcher", MODE_PRIVATE)
                            .getBoolean("keep_awake", false);
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                            .putBoolean("keep_awake", next).apply();
                    applyKeepAwake();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });

        content.addView(settingsSection("BACKGROUND"));
        boolean keepAlive = getSharedPreferences(NavGuardService.PREFS, MODE_PRIVATE)
                .getBoolean(NavGuardService.KEY_KEEP_ALIVE, true);
        addSettingsOption(content, "Keep NOVA alive",
                keepAlive
                        ? "On · a silent notification stops Funtouch closing navigation and the island."
                        : "Off · Funtouch may close navigation and the island in the background.",
                keepAlive, () -> {
                    boolean next = !getSharedPreferences(NavGuardService.PREFS, MODE_PRIVATE)
                            .getBoolean(NavGuardService.KEY_KEEP_ALIVE, true);
                    getSharedPreferences(NavGuardService.PREFS, MODE_PRIVATE).edit()
                            .putBoolean(NavGuardService.KEY_KEEP_ALIVE, next).apply();
                    if (next) NavGuardService.start(this); else NavGuardService.stop(this);
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });

        content.addView(settingsSection("STARTUP MODES"));
        addSettingsOption(content, "Split screen · Full screen · Movie mode",
                "Choose how an app or video opens.", false, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openModePicker();
                });

        content.addView(settingsSection("DYNAMIC ISLAND"));
        boolean overlayOn = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false);
        boolean canOverlay = Settings.canDrawOverlays(this);
        addSettingsOption(content, "Dynamic Island over other apps",
                !canOverlay ? "Off · needs Display over other apps permission first."
                        : overlayOn ? (IslandOverlayService.isRunning()
                                ? "On · showing over other apps. Also auto-starts after reboot. Tap to turn off."
                                : "On · tap to start showing over other apps.")
                        : "Off · show battery, music and notifications over every app. Tap to turn on.",
                overlayOn && canOverlay, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    if (!Settings.canDrawOverlays(this)) {
                        // Save the wish, then send the user to grant the permission;
                        // onResume starts the island once permission is granted.
                        getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                                .edit().putBoolean(IslandOverlayService.KEY_OVERLAY_ON, true).apply();
                        Toast.makeText(this, "Allow “Display over other apps”, then go Back — the island starts automatically",
                                Toast.LENGTH_LONG).show();
                        openOverlayPermission();
                        return;
                    }
                    if (overlayOn) {
                        getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                                .edit().putBoolean(IslandOverlayService.KEY_OVERLAY_ON, false).apply();
                        IslandOverlayService.stop(this);
                        IslandKeepAliveJobService.cancel(this);
                        Toast.makeText(this, "Island over other apps OFF", Toast.LENGTH_SHORT).show();
                    } else {
                        getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                                .edit().putBoolean(IslandOverlayService.KEY_OVERLAY_ON, true).apply();
                        IslandOverlayService.start(this);
                        Toast.makeText(this, "Island over other apps ON", Toast.LENGTH_SHORT).show();
                    }
                    rebuildSettings();
                });
        addSettingsOption(content, "Display over other apps",
                canOverlay ? "Allowed · the island may draw over other apps."
                        : "Not allowed · tap to allow NOVA to display over other apps.",
                canOverlay, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openOverlayPermission();
                });
        boolean ignoringBattery = isIgnoringBatteryOptimizations();
        addSettingsOption(content, "Auto-start & keep alive",
                ignoringBattery
                        ? "Battery optimization is off for NOVA · also allow Auto-start in i Manager so Vivo cannot kill the island."
                        : "Tap to stop battery killing NOVA. On Vivo also enable Auto-start for NOVA in i Manager.",
                ignoringBattery, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openAutoStartSettings();
                });
        boolean notificationAccess = isNotificationAccessEnabled();
        addSettingsOption(content, "Notification and music access",
                notificationAccess ? "Enabled · island can show notification previews and active media."
                        : "Grant notification access to show notifications and music. Charging works without it.",
                notificationAccess, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                });

        content.addView(settingsSection("KEYBOARD"));
        String currentIme = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.DEFAULT_INPUT_METHOD);
        String enabledImes = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_INPUT_METHODS);
        boolean novaDefault = currentIme != null && currentIme.contains(".NovaImeService");
        boolean novaEnabled = enabledImes != null && enabledImes.contains(".NovaImeService");
        addSettingsOption(content, "NOVA Keys keyboard",
                novaDefault ? "On · NOVA Keys is your keyboard. Tap to change keyboard."
                        : novaEnabled ? "Installed · tap to choose NOVA Keys as your keyboard."
                        : "Off · tap to enable the NOVA Keys glass keyboard (English + Taglish).",
                novaDefault, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openSettings(Settings.ACTION_INPUT_METHOD_SETTINGS);
                });
        boolean micGranted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        addSettingsOption(content, "Keyboard voice typing",
                micGranted ? "Allowed · the microphone button in NOVA Keys works."
                        : "Off · tap to allow the microphone for NOVA Keys voice typing.",
                micGranted, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    if (micGranted) {
                        try {
                            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", getPackageName(), null))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (RuntimeException ignored) { }
                    } else {
                        requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 7707);
                        Toast.makeText(this, "Allow microphone, then use the mic button in NOVA Keys",
                                Toast.LENGTH_LONG).show();
                    }
                });

        content.addView(settingsSection("APP DRAWER"));
        boolean showAppNames = getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("show_app_names", true);
        addSettingsOption(content, "Icons with app names", "Show the app label under every icon.",
                showAppNames, () -> {
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit().putBoolean("show_app_names", true).apply();
                    if (adapter != null) adapter.notifyDataSetChanged();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });
        addSettingsOption(content, "Icons only", "Hide app labels for a compact grid.",
                !showAppNames, () -> {
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit().putBoolean("show_app_names", false).apply();
                    if (adapter != null) adapter.notifyDataSetChanged();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });
        boolean homeIcons = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("home_icons", false);
        addSettingsOption(content, "Home icons grid",
                homeIcons ? "On · icons-only grid sits above the dock. Tap to turn off."
                        : "Off · show an icons-only app grid on the home screen.",
                homeIcons, () -> {
                    boolean next = !getSharedPreferences("nova_launcher", MODE_PRIVATE)
                            .getBoolean("home_icons", false);
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                            .putBoolean("home_icons", next).apply();
                    applyHomeIcons();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });

        content.addView(settingsSection("DISPLAY"));
        boolean landscapeOn = getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("lock_landscape", false);
        addSettingsOption(content, "Lock NOVA to landscape", "Only affects the NOVA home screen.",
                landscapeOn, () -> {
                    boolean next = !getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("lock_landscape", false);
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit().putBoolean("lock_landscape", next).apply();
                    setRequestedOrientation(next ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                    rebuildSettings();
                });
    }

    // ---------------------------------------------------------- settings page

    private FrameLayout settingsOverlay;
    private ScrollView settingsScroll;
    private LinearLayout settingsList;

    private static final java.util.Set<String> TOGGLE_ROWS = new java.util.HashSet<>(java.util.Arrays.asList(
            "Keep screen awake", "Keep NOVA alive", "Dynamic Island over other apps", "Display over other apps",
            "Auto-start & keep alive", "Notification and music access", "NOVA Keys keyboard",
            "Keyboard voice typing", "Home icons grid", "Lock NOVA to landscape"));
    /** Rows that only report a permission or system state: the switch must not flip before it is real. */
    private static final java.util.Set<String> STATUS_ROWS = new java.util.HashSet<>(java.util.Arrays.asList(
            "Display over other apps", "Auto-start & keep alive", "Notification and music access",
            "NOVA Keys keyboard", "Keyboard voice typing"));
    private static final java.util.Set<String> CHOICE_ROWS = new java.util.HashSet<>(java.util.Arrays.asList(
            "Four-button bar", "Gesture navigation", "Icons with app names", "Icons only"));

    private void buildSettingsOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundResource(R.drawable.nova_wallpaper);
        overlay.setClickable(true);
        settingsOverlay = overlay;

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(26), dp(16), 0);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(10));
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_nav_back);
        back.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        back.setPadding(dp(11), dp(11), dp(11), dp(11));
        back.setContentDescription("Back");
        back.setBackground(NovaTheme.pill(this, 20, 0x1FFFFFFF, 0));
        Motion.applyPress(back);
        back.setOnClickListener(v -> closeSettings());
        header.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(14), 0, 0, 0);
        TextView title = new TextView(this);
        title.setText("Settings");
        title.setTextColor(TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        TextView subtitle = new TextView(this);
        subtitle.setText("Navigation, island, keyboard and display");
        subtitle.setTextColor(DIM);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        titles.addView(title);
        titles.addView(subtitle);
        header.addView(titles);
        page.addView(header);

        settingsScroll = new ScrollView(this);
        settingsScroll.setVerticalScrollBarEnabled(false);
        settingsScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        settingsList = new LinearLayout(this);
        settingsList.setOrientation(LinearLayout.VERTICAL);
        settingsList.setPadding(0, 0, 0, dp(48));
        settingsScroll.addView(settingsList);
        page.addView(settingsScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        overlay.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        fillSettings(settingsList);
        contentFrame.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Motion.enter(overlay, dp(24), 0.97f, 0L, 260L);
        for (int i = 0; i < settingsList.getChildCount(); i++) {
            View row = settingsList.getChildAt(i);
            row.setAlpha(0f);
            row.setTranslationY(dp(14));
            row.animate().alpha(1f).translationY(0f).setStartDelay(60L + Math.min(i, 14) * 24L)
                    .setDuration(240L).start();
        }
    }

    /** Rebuild the rows in place (a switch was flipped) and keep the scroll position. */
    private void rebuildSettings() {
        if (settingsList == null || settingsScroll == null) return;
        final int y = settingsScroll.getScrollY();
        settingsList.removeAllViews();
        fillSettings(settingsList);
        settingsScroll.post(() -> { if (settingsScroll != null) settingsScroll.scrollTo(0, y); });
    }

    private void closeSettings() {
        final FrameLayout overlay = settingsOverlay;
        if (overlay == null) return;
        settingsOverlay = null;
        settingsScroll = null;
        settingsList = null;
        Motion.exit(overlay, dp(20), 0.97f, 200L, () -> contentFrame.removeView(overlay));
    }

    /** Small animated on/off switch. */
    private final class ToggleView extends View {
        private float progress;
        private ValueAnimator animator;
        private final android.animation.ArgbEvaluator evaluator = new android.animation.ArgbEvaluator();
        private final android.graphics.Paint trackPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint knobPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();

        ToggleView(boolean on) {
            super(HomeActivity.this);
            progress = on ? 1f : 0f;
            knobPaint.setColor(0xFFFFFFFF);
        }

        void setOn(boolean on) {
            if (animator != null) animator.cancel();
            animator = ValueAnimator.ofFloat(progress, on ? 1f : 0f);
            animator.setDuration(180L);
            animator.setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f));
            animator.addUpdateListener(a -> { progress = (Float) a.getAnimatedValue(); invalidate(); });
            animator.start();
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(dp(48), dp(28)); }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            float width = getWidth();
            float height = getHeight();
            trackPaint.setColor((Integer) evaluator.evaluate(progress, 0x33FFFFFF, ACCENT));
            rect.set(0f, 0f, width, height);
            canvas.drawRoundRect(rect, height / 2f, height / 2f, trackPaint);
            float radius = height / 2f - dp(3);
            float cx = height / 2f + progress * (width - height);
            canvas.drawCircle(cx, height / 2f, radius, knobPaint);
        }
    }

    private TextView settingsSection(String title) {
        TextView label = new TextView(this);
        String lower = title.toLowerCase();
        label.setText(lower.substring(0, 1).toUpperCase() + lower.substring(1));
        label.setTextColor(ACCENT);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setPadding(dp(6), dp(18), dp(6), dp(8));
        return label;
    }

    private void addSettingsOption(LinearLayout parent, String title, String detail, boolean selected, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(14), dp(13));
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(0x1CFFFFFF);
        fill.setCornerRadius(dp(20));
        row.setBackground(fill);
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextColor(TEXT);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        TextView description = new TextView(this);
        description.setText(detail);
        description.setTextColor(DIM);
        description.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        description.setPadding(0, dp(3), dp(10), 0);
        text.addView(name);
        text.addView(description);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final ToggleView toggle = TOGGLE_ROWS.contains(title) ? new ToggleView(selected) : null;
        if (toggle != null) {
            row.addView(toggle, new LinearLayout.LayoutParams(dp(48), dp(28)));
        } else if (CHOICE_ROWS.contains(title)) {
            View dot = new View(this);
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(selected ? ACCENT : 0x26FFFFFF);
            dot.setBackground(ring);
            row.addView(dot, new LinearLayout.LayoutParams(dp(20), dp(20)));
        } else {
            ImageView chevron = new ImageView(this);
            chevron.setImageResource(R.drawable.ic_nav_back);
            chevron.setRotation(180f);
            chevron.setAlpha(0.55f);
            chevron.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            row.addView(chevron, new LinearLayout.LayoutParams(dp(20), dp(20)));
        }
        Motion.applyPress(row);
        row.setOnClickListener(v -> {
            if (toggle != null && !STATUS_ROWS.contains(title)) {
                toggle.setOn(!selected);
                row.postDelayed(action, 190L);   // let the switch finish sliding first
            } else {
                action.run();
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        parent.addView(row, params);
    }

    private void applySavedOrientation() {
        boolean landscape = getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("lock_landscape", false);
        setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    // ---------------------------------------------------------- control panel

    private void buildPanel(FrameLayout frame) {
        panel = new FrameLayout(this);
        panel.setBackgroundColor(0x99040911);
        panel.setVisibility(View.GONE);
        panel.setFitsSystemWindows(true);
        panel.setOnClickListener(v -> closePanel());   // tap outside the card closes it

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(8));
        card.setClickable(true);                        // taps inside the card must not close the panel
        card.setBackground(NovaTheme.panel(this, 28));
        NovaTheme.elevate(card, this, 24);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), dp(2), dp(2), dp(10));
        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        TextView panelTitle = new TextView(this);
        panelTitle.setText("Quick Controls");
        panelTitle.setTextColor(TEXT);
        panelTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        panelTitle.setTypeface(Typeface.DEFAULT_BOLD);
        TextView panelSubtitle = new TextView(this);
        panelSubtitle.setText("Device shortcuts and brightness");
        panelSubtitle.setTextColor(DIM);
        panelSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        headerText.addView(panelTitle);
        headerText.addView(panelSubtitle);
        header.addView(headerText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView closeButton = new ImageView(this);
        closeButton.setImageResource(R.drawable.ic_win_close);
        closeButton.setColorFilter(TEXT);
        closeButton.setScaleType(ImageView.ScaleType.CENTER);
        closeButton.setPadding(dp(9), dp(9), dp(9), dp(9));
        closeButton.setContentDescription("Close Quick Controls");
        closeButton.setBackground(NovaTheme.pill(this, 19, 0x1FFFFFFF, 0x1FFFFFFF));
        Motion.applyPress(closeButton);
        closeButton.setOnClickListener(v -> closePanel());
        header.addView(closeButton, new LinearLayout.LayoutParams(dp(38), dp(38)));
        card.addView(header);

        tFlash = tile(R.drawable.ic_flashlight, this::toggleTorch);
        tWifi = tile(R.drawable.ic_wifi, this::openInternetPanel);
        tBt = tile(R.drawable.ic_bluetooth, () -> openSettings(Settings.ACTION_BLUETOOTH_SETTINGS));
        tData = tile(R.drawable.ic_data, this::openInternetPanel);
        tRotate = tile(R.drawable.ic_rotate, this::toggleRotation);
        tAir = tile(R.drawable.ic_airplane, () -> openSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS));
        tSettings = tile(R.drawable.ic_settings, this::openHomeSettings);
        tBattery = tile(R.drawable.ic_battery,
                () -> openSettings(Settings.ACTION_BATTERY_SAVER_SETTINGS));
        tClock = tile(R.drawable.ic_timer, () -> openSettings(Settings.ACTION_DATE_SETTINGS));
        card.addView(tileRow(tFlash, tWifi, tBt));
        card.addView(tileRow(tData, tRotate, tAir));
        card.addView(tileRow(tSettings, tBattery, tClock));

        brightnessNote = new TextView(this);
        brightnessNote.setTextColor(DIM);
        brightnessNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        brightnessNote.setPadding(dp(6), dp(12), dp(6), 0);
        card.addView(brightnessNote);

        brightness = new SeekBar(this);
        brightness.setMax(245);                         // 10..255, never fully black
        brightness.setPadding(dp(14), dp(10), dp(14), dp(10));
        brightness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser || updatingSlider) return;
                if (!Settings.System.canWrite(HomeActivity.this)) { requestWriteSettings(); refreshBrightness(); return; }
                try {
                    Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, progress + 10);
                } catch (RuntimeException ex) {
                    Toast.makeText(HomeActivity.this, "Can't change brightness", Toast.LENGTH_SHORT).show();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        card.addView(brightness, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        volumeNote = new TextView(this);
        volumeNote.setTextColor(DIM);
        volumeNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        volumeNote.setPadding(dp(6), dp(10), dp(6), 0);
        card.addView(volumeNote);

        volume = new SeekBar(this);
        volume.setPadding(dp(14), dp(6), dp(14), dp(4));
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                try {
                    if (am != null) am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                    volumeNote.setText("Volume · " + Math.round(progress * 100f
                            / Math.max(1, bar.getMax())) + "%");
                } catch (RuntimeException ex) {
                    Toast.makeText(HomeActivity.this, "Can't change volume",
                            Toast.LENGTH_SHORT).show();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        card.addView(volume, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));


        // handle: tap it, or swipe up on it, to close
        TextView handle = new TextView(this);
        handle.setText("Swipe up or tap outside to close");
        handle.setTextColor(DIM);
        handle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        handle.setGravity(Gravity.CENTER);
        handle.setPadding(0, dp(10), 0, dp(12));
        final float[] startY = new float[1];
        handle.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) { startY[0] = ev.getRawY(); return true; }
            if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                float upward = startY[0] - ev.getRawY();
                if (upward > dp(24) || Math.abs(upward) <= dp(24)) closePanel();
                return true;
            }
            return true;
        });
        card.addView(handle);

        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        cardParams.leftMargin = dp(12);
        cardParams.rightMargin = dp(12);
        cardParams.topMargin = cutoutTop() + dp(62);
        panel.addView(card, cardParams);
        frame.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private TextView tile(int iconRes, Runnable onClick) {
        TextView t = new TextView(this);
        t.setTag(iconRes);
        t.setCompoundDrawablePadding(dp(8));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(4), dp(8), dp(4), dp(8));
        t.setMinHeight(dp(62));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(dp(2), 1f);
        Motion.applyPress(t);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    private LinearLayout tileRow(TextView a, TextView b, TextView c) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (TextView t : new TextView[]{a, b, c}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            row.addView(t, lp);
        }
        return row;
    }

    private void styleTile(TextView t, String title, String sub, boolean active) {
        // Two weights of type in one view keeps tiles compact without extra nested layouts.
        String text = title + "\n" + sub;
        SpannableString span = new SpannableString(text);
        int split = title.length();
        span.setSpan(new AbsoluteSizeSpan(Math.round(12f * getResources().getDisplayMetrics().scaledDensity)),
                0, split, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new StyleSpan(Typeface.BOLD), 0, split, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new ForegroundColorSpan(active ? BG : TEXT), 0, split, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new AbsoluteSizeSpan(Math.round(9.5f * getResources().getDisplayMetrics().scaledDensity)),
                split + 1, text.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new ForegroundColorSpan(active ? 0xC0000812 : 0xFF9BA7BE),
                split + 1, text.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setText(span);
        if (t.getTag() instanceof Integer) {
            Drawable icon = getResources().getDrawable((Integer) t.getTag(), getTheme()).mutate();
            icon.setTint(active ? BG : TEXT);
            icon.setBounds(0, 0, dp(21), dp(21));
            t.setCompoundDrawables(null, icon, null, null);
        }
        t.setBackground(active
                ? NovaTheme.pill(this, 18, 0xC47AA2FF, 0x33D7F2FF)
                : NovaTheme.pill(this, 18, 0x1AFFFFFF, 0x1FFFFFFF));
    }

    private void refreshTiles() {
        if (panel == null) return;
        styleTile(tFlash, "Flashlight", torchId == null ? "Unavailable" : (torchOn ? "On" : "Off"), torchOn);

        boolean wifi = false;
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            wifi = wm != null && wm.isWifiEnabled();
        } catch (RuntimeException ignored) { }
        styleTile(tWifi, "Wi-Fi", wifi ? "On" : "Off", wifi);

        boolean bt = false;
        try {
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            bt = ad != null && ad.isEnabled();
        } catch (RuntimeException ignored) { }
        styleTile(tBt, "Bluetooth", bt ? "On" : "Off", bt);

        styleTile(tData, "Mobile data", "Settings", false);

        boolean rot = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        styleTile(tRotate, "Auto-rotate", rot ? "On" : "Portrait", rot);

        boolean air = Settings.Global.getInt(getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
        styleTile(tAir, "Airplane mode", air ? "On" : "Off", air);
        styleTile(tSettings, "NOVA settings", "Launcher", false);
        styleTile(tBattery, "Battery saver", "Settings", false);
        styleTile(tClock, "Date & time", "Settings", false);

        refreshBrightness();
        refreshVolume();
    }

    private void refreshVolume() {
        if (volume == null) return;
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) { if (volumeNote != null) volumeNote.setText("Volume · unavailable"); return; }
        int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        volume.setMax(max);
        volume.setProgress(cur);
        if (volumeNote != null) {
            volumeNote.setText("Volume · " + Math.round(cur * 100f / max) + "%");
        }
    }

    private void refreshBrightness() {
        int cur = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        updatingSlider = true;
        brightness.setProgress(Math.max(0, Math.min(245, cur - 10)));
        updatingSlider = false;
        boolean can = Settings.System.canWrite(this);
        brightnessNote.setText(can ? "Brightness" : "Brightness (move the slider to allow NOVA Launcher to change it)");
    }

    /** Fade a hidden view in instead of popping it. Already-visible views are left alone. */
    private void reveal(View view) {
        if (view == null || view.getVisibility() == View.VISIBLE) return;
        view.setAlpha(0f);
        view.setVisibility(View.VISIBLE);
        view.animate().alpha(1f).setDuration(160L).start();
    }

    private void openPanel() {
        refreshTiles();
        if (panel.getVisibility() != View.VISIBLE) FrostedGlass.capture(contentFrame);
        panel.setVisibility(View.VISIBLE);
        Motion.enter(panel, -dp(18), 0.99f, 0L, 220L);
        View card = panel.getChildAt(0);
        if (card != null) {
            Motion.pop(card, 0.84f, 25L, 320L);
            for (int i = 1; i < ((ViewGroup) card).getChildCount() - 2; i++) {
                Motion.pop(((ViewGroup) card).getChildAt(i), 0.92f, 70L + (i - 1) * 40L, 260L);
            }
        }
    }

    private void closePanel() {
        if (panel == null || panel.getVisibility() != View.VISIBLE) return;
        Motion.exit(panel, -dp(12), 0.99f, 160L, () -> {
            panel.setVisibility(View.GONE);
            panel.setAlpha(1f);
            panel.setTranslationY(0f);
            panel.setScaleX(1f); panel.setScaleY(1f);
        });
    }

    /** Swipe down on the header/search area, or on the list when it is already at the top, opens the panel. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (panel != null && panel.getVisibility() != View.VISIBLE) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    int[] loc = new int[2];
                    listView.getLocationOnScreen(loc);
                    boolean inList = ev.getRawY() >= loc[1];
                    boolean atTop = listView.getChildCount() == 0
                            || (listView.getFirstVisiblePosition() == 0 && listView.getChildAt(0).getTop() >= 0);
                    downY = ev.getRawY();
                    trackSwipe = !inList || atTop;
                    break;
                }
                case MotionEvent.ACTION_MOVE:
                    if (trackSwipe && ev.getRawY() - downY > dp(110)) {
                        trackSwipe = false;
                        MotionEvent cancel = MotionEvent.obtain(ev);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        openPanel();
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    trackSwipe = false;
                    break;
                default:
                    break;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private boolean isNavEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(getPackageName() + "/") && enabled.contains("NavService");
    }

    // ---- panel actions ----

    private void findTorch() {
        cam = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        if (cam == null) return;
        try {
            for (String id : cam.getCameraIdList()) {
                CameraCharacteristics cc = cam.getCameraCharacteristics(id);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    torchId = id;
                    break;
                }
            }
        } catch (CameraAccessException | RuntimeException ignored) { }
    }

    private void toggleTorch() {
        if (torchId == null) { Toast.makeText(this, "No flashlight found", Toast.LENGTH_SHORT).show(); return; }
        try {
            cam.setTorchMode(torchId, !torchOn);   // the torch callback updates the tile
        } catch (CameraAccessException | RuntimeException ex) {
            Toast.makeText(this, "Can't use the flashlight right now", Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleRotation() {
        if (!Settings.System.canWrite(this)) { requestWriteSettings(); return; }
        boolean on = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        try {
            Settings.System.putInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, on ? 0 : 1);
        } catch (RuntimeException ex) {
            Toast.makeText(this, "Can't change rotation", Toast.LENGTH_SHORT).show();
        }
        refreshTiles();
    }

    private void requestWriteSettings() {
        Toast.makeText(this, "Allow NOVA Launcher to modify system settings, then come back", Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException ex) {
            openSettings(Settings.ACTION_SETTINGS);
        }
    }

    /** Android 10+: a small system panel where Wi-Fi and mobile data can be switched. Older: the Wi-Fi settings page. */
    private void openInternetPanel() {
        openSettings(Build.VERSION.SDK_INT >= 29 ? Settings.Panel.ACTION_INTERNET_CONNECTIVITY : Settings.ACTION_WIFI_SETTINGS);
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action));
        } catch (ActivityNotFoundException | SecurityException ex) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            catch (ActivityNotFoundException ex2) { Toast.makeText(this, "Can't open settings", Toast.LENGTH_SHORT).show(); }
        }
    }

    // --------------------------------------------------------------- adapter

    private static class Holder {
        ImageView icon;
        TextView label;
    }

    private class AppAdapter extends BaseAdapter {
        private final java.util.List<AppEntry> source;
        private final boolean iconsOnly;

        AppAdapter(java.util.List<AppEntry> source, boolean iconsOnly) {
            this.source = source;
            this.iconsOnly = iconsOnly;
        }

        @Override public int getCount() { return source.size(); }
        @Override public Object getItem(int position) { return source.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            Holder h;
            if (v == null) {
                LinearLayout row = new LinearLayout(HomeActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setGravity(Gravity.CENTER_HORIZONTAL);
                row.setPadding(dp(2), dp(8), dp(2), dp(8));
                row.setBackground(NovaTheme.pill(HomeActivity.this, 16, 0x14FFFFFF, 0x14FFFFFF));
                NovaTheme.elevate(row, HomeActivity.this, 3);
                h = new Holder();
                h.icon = new ImageView(HomeActivity.this);
                h.icon.setPadding(dp(5), dp(5), dp(5), dp(5));
                h.icon.setBackground(NovaTheme.pill(HomeActivity.this, 14, 0x14FFFFFF, 0x12FFFFFF));
                row.addView(h.icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
                h.label = new TextView(HomeActivity.this);
                h.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                h.label.setTextColor(TEXT);
                h.label.setGravity(Gravity.CENTER);
                h.label.setSingleLine(true);
                h.label.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(4);
                row.addView(h.label, lp);
                Motion.applyPress(row);
                Motion.enter(row, dp(5), 0.97f, (position % 8) * 18L, 210L);
                row.setTag(h);
                v = row;
            } else {
                h = (Holder) v.getTag();
            }
            AppEntry e = source.get(position);
            h.icon.setImageDrawable(e.icon);
            h.label.setText(e.label);
            h.label.setVisibility(!iconsOnly && showAppNames
                    ? View.VISIBLE : View.GONE);
            v.setContentDescription(e.label);
            return v;
        }
    }
}

