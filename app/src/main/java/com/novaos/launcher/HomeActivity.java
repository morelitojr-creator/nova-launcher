package com.novaos.launcher;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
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
    static volatile HomeActivity currentActivity;

    private static final int REQUEST_MOVIE = 4102;
    private static final int REQUEST_SCREEN_RECORD = 4103;
    private static final int REQUEST_RECORD_AUDIO = 4104;
    static final String EXTRA_OPEN_SETTINGS = "nova_open_settings";
    static final String EXTRA_OPEN_UPDATE_INSTALLER = "nova_open_update_installer";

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

    private static volatile java.util.List<AppEntry> cachedApps;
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
    private boolean drawerToolsTab;
    private TextView drawerAllTab, drawerRecentTabView, drawerToolsTabView, drawerEmpty;
    private android.widget.ScrollView drawerToolsView;
    private boolean showAppNames = true;
    private boolean receiversRegistered;
    private static boolean bootAnimationShown;
    private int batteryPercent = -1;
    private boolean charging;
    private int islandCycle;
    private boolean islandCycleDirty;
    private String islandKind = "battery";
    private String islandPackage;
    private GlowWallpaperView glowWallpaper;
    private FrameLayout contentFrame;   // whole NOVA screen, captured for frosted glass
    private LinearLayout dynamicIsland;
    private FrameLayout islandHost;
    private LinearLayout dynamicIslandLabels;
    private ImageView dynamicIslandIcon;
    private TextView dynamicIslandTitle, dynamicIslandDetail;
    private ImageView dynamicIslandArt;
    private LinearLayout dynamicIslandControls;
    private LinearLayout dynamicIslandNavRow;
    private ImageView dynamicIslandPlayPause, dynamicIslandPrev, dynamicIslandNext, dynamicIslandStop;
    private ImageView dynamicIslandOpenBtn, dynamicIslandCycleBtn, dynamicIslandQuickBtn;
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
    private TextView dynamicIslandHeroPrev, dynamicIslandHeroNext;
    private View dynamicIslandHeroDot;
    private GradientDrawable adaptiveTint;
    private ValueAnimator adaptiveAnimator;
    private int adaptiveTop;
    private int adaptiveBottom;
    private android.animation.ObjectAnimator heroSpinAnimator;
    private boolean heroSpinning;
    private LinearLayout dynamicIslandHeroLyrics;
    private int heroRollGen;
    private View[] dynamicIslandEqBars;
    private ValueAnimator dynamicIslandEqAnimator;
    private boolean dynamicIslandEqRunning;
    private android.media.audiofx.Visualizer eqVisualizer;
    private byte[] eqFftBytes;
    private byte[] eqWaveBytes;
    private final float[] eqLevels = {0.3f, 0.3f, 0.3f, 0.3f};
    private final Runnable eqPoll = new Runnable() {
        @Override public void run() {
            if (!dynamicIslandEqRunning || eqVisualizer == null) return;
            pollEqLevels();
            main.postDelayed(this, 50L);
        }
    };
    private TextView dynamicIslandSeekCur, dynamicIslandSeekDur;
    private android.graphics.Bitmap lastShownArt;
    private int artMorphGen;
    private boolean lastShownPlaying;
    private boolean hasShownPlaying;
    private long lastSeekDurationMs;
    private boolean islandSeeking;
    private String lastCustomKey = "";
    private boolean islandExpanded;
    private boolean islandMerged;
    private boolean mergePending;
    private ValueAnimator islandLayoutAnimator;
    private int islandAnimGeneration;
    // Island <-> Quick Controls morph state
    private boolean qcMorphActive;
    private boolean qcOpenPhase;
    private boolean qcRevealed;
    private boolean qcScrubbing;
    private float qcScrubProgress;
    private boolean qcSavedMerged;
    private boolean qcSavedExpanded;
    private int qcSavedW;
    private int qcSavedH;
    private int qcSavedTop;
    private int qcSheetTopMargin;
    private boolean qcTargetDrawer;
    private ValueAnimator drawerCloseAnim;
    private boolean qcTargetTools;
    private ValueAnimator toolsCloseAnim;
    private int qcPhaseGen;
    private boolean qcSpringbackPending;
    private final android.graphics.Rect qcSheet = new android.graphics.Rect();
    private final Runnable mergeIsland = () -> {
        mergePending = false;
        setIslandMerged(true);
    };
    private final Runnable collapseIsland = () -> setIslandExpanded(false);
    private Dialog movieDialog;
    private View dynamicIslandRestore;
    private boolean movieMode;
    private android.view.View screensaverView;
    private LinearLayout ssCol;
    private TextView ssClock;
    private TextView ssDate;
    private boolean screensaverShowing;
    private TextView imePrompt;
    private android.database.ContentObserver imeObserver;
    private long lastUserTouchMs = System.currentTimeMillis();
    private boolean resumed;
    private final Runnable idleCheck = new Runnable() {
        @Override public void run() {
            if (!screensaverShowing && shouldShowScreensaver()) {
                showScreensaver();
                return;
            }
            if (!screensaverShowing) main.postDelayed(idleCheck, 5000L);
        }
    };
    private final Runnable ssTick = new Runnable() {
        @Override public void run() {
            if (!screensaverShowing) return;
            updateScreensaverClock();
            main.postDelayed(this, 1000L);
        }
    };
    private boolean keyboardShown;
    private int pendingRecordAudio = ScreenRecordService.AUDIO_NONE;
    private float islandMorphElevation;
    private Runnable movieChromeHider;

    // control panel
    private QuickControls quickControls;
    private float downY;
    private boolean trackSwipe;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateBattery(i); }
    };
    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { loadApps(true); }
    };
    private final BroadcastReceiver islandReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            renderDynamicIsland();
            String action = i == null ? null : i.getAction();
            if (quickControls != null && quickControls.isOpen()
                    && (QuickControls.ACTION_STATE.equals(action)
                    || NavService.ACTION_NAV_STATE.equals(action))) {
                quickControls.refresh();
            }
        }
    };

    /** Island content updates plus nav-bar visibility changes (the island nav row follows it). */
    private IntentFilter islandFilter() {
        IntentFilter filter = new IntentFilter(DynamicIslandService.ACTION_UPDATED);
        filter.addAction(NavService.ACTION_NAV_STATE);
        filter.addAction(QuickControls.ACTION_STATE);
        return filter;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        currentActivity = this;
        NovaShizuku.init(this);
        NovaUpdater.setStateListener(() -> {
            android.view.View decor = getWindow() == null ? null : getWindow().getDecorView();
            if (decor != null) {
                decor.post(() -> {
                    if (settingsOverlay != null) rebuildSettings();
                });
            }
        });
        NovaUpdater.checkIfNeeded(this);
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
        clock.setTypeface(NovaType.display());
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
                launch((AppEntry) homeAdapter.getItem(pos), v));
        homeGrid.setOnItemLongClickListener((p, v, pos, id) -> {
            showAppActions((AppEntry) homeAdapter.getItem(pos));
            return true;
        });
        homeGrid.setVisibility(View.GONE);
        LinearLayout.LayoutParams homeGridLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(212));
        homeGridLp.bottomMargin = dp(8);
        root.addView(homeGrid, homeGridLp);
        imePrompt = new TextView(this);
        imePrompt.setText("Use NOVA Keys");
        imePrompt.setTextColor(TEXT);
        imePrompt.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        imePrompt.setTypeface(NovaType.strong());
        imePrompt.setGravity(Gravity.CENTER);
        imePrompt.setPadding(dp(20), dp(10), dp(20), dp(10));
        imePrompt.setBackground(NovaTheme.glassStrong(this, 22));
        imePrompt.setClickable(true);
        Motion.applyPress(imePrompt);
        imePrompt.setOnClickListener(
                v -> openSettings(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS));
        imePrompt.setVisibility(View.GONE);
        LinearLayout.LayoutParams imeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        imeLp.gravity = Gravity.CENTER_HORIZONTAL;
        imeLp.bottomMargin = dp(10);
        root.addView(imePrompt, imeLp);
        updateImePrompt();
        imeObserver = new android.database.ContentObserver(
                new android.os.Handler(android.os.Looper.getMainLooper())) {
            @Override public void onChange(boolean selfChange) { updateImePrompt(); }
        };
        getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD),
                false, imeObserver);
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
            if (!shown.isEmpty()) launch(shown.get(0));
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
        listView.setOnItemClickListener((p, v, pos, id) -> launch(shown.get(pos), v));
        listView.setOnItemLongClickListener((p, v, pos, id) -> { showAppActions(shown.get(pos)); return true; });

        FrameLayout frame = new FrameLayout(this);
        contentFrame = frame;
        glowWallpaper = new GlowWallpaperView(this);
        frame.addView(glowWallpaper, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildDynamicIsland(frame);
        buildAppDrawer(frame, sp);
        novaWorkspace = new NovaWorkspace(this, this::dp);
        novaWorkspace.setMorphHooks(new NovaWorkspace.MorphHooks() {
            @Override public boolean tryShowMorph() { return homeTryShowToolsMorph(); }
            @Override public boolean tryHideMorph() { return homeTryHideToolsMorph(); }
        });
        frame.addView(novaWorkspace, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        quickControls = new QuickControls(this, frame, new QuickControls.Actions() {
            @Override public void openSettings(String action) { HomeActivity.this.openSettings(action); }
            @Override public void openOptimizer() { launchNovaTool("optimizer", false); }
            @Override public void requestWriteSettings() { HomeActivity.this.requestWriteSettings(); }
            @Override public void openNovaSettings() { HomeActivity.this.openHomeSettings(); }
            @Override public void powerStateChanged() { applyPowerState(); }
            @Override public void startScreenRecord(int audioMode) { beginScreenRecord(audioMode); }
        });
        quickControls.build();
        quickControls.setMorphListener(new QuickControls.MorphListener() {
            @Override public void onSheetMeasured(android.graphics.Rect rect) { qcSheet.set(rect); }
            @Override public void onCardShowing() { qcFadeIslandOut(); }
            @Override public void onCloseScrub(float progress) { qcRevealScrub(progress); }
            @Override public void onCloseSpringBack() { qcHideIslandAgain(); }
            @Override public void onClosed() { qcLandedClosed(); }
        });
        setContentView(frame);
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
            openHomeSettings();
        }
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
            if (qcMorphActive) return;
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
        Motion.setPowerSaver(QuickControls.batterySaver(this));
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
        logo.setColorFilter(0xFFFFCB66);
        logo.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        logo.setContentDescription("NOVA Launcher");
        column.addView(logo, new LinearLayout.LayoutParams(dp(72), dp(72)));

        TextView wordmark = new TextView(this);
        wordmark.setText("NOVA");
        wordmark.setTextColor(TEXT);
        wordmark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        wordmark.setTypeface(NovaType.title());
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
        fill.setBackground(NovaTheme.pill(this, 2, NovaTheme.ACCENT, 0x00000000));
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
        if (quickControls != null) quickControls.start();
        loadApps();
    }

    private long screensaverDelayMs() {
        long v = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getLong("screensaver_delay_ms", 10 * 60 * 1000L);
        return Math.max(5000L, v);
    }

    private boolean shouldShowScreensaver() {
        if (!getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("screensaver_on", true)) return false;
        if (!resumed || movieMode) return false;
        if (movieDialog != null && movieDialog.isShowing()) return false;
        if (appDrawer != null && appDrawer.getVisibility() == View.VISIBLE) return false;
        if (quickControls != null && quickControls.isOpen()) return false;
        if (novaWorkspace != null && novaWorkspace.getVisibility() == View.VISIBLE) return false;
        if (settingsOverlay != null && settingsOverlay.getParent() != null) return false;
        return System.currentTimeMillis() - lastUserTouchMs >= screensaverDelayMs();
    }

    private void buildScreensaver() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xB305070C);
        root.setClickable(true);
        ssCol = new LinearLayout(this);
        ssCol.setOrientation(LinearLayout.VERTICAL);
        ssCol.setGravity(Gravity.CENTER);
        ssClock = new TextView(this);
        ssClock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 64f);
        ssClock.setTypeface(NovaType.mono());
        ssClock.setTextColor(NovaTheme.TEXT);
        ssClock.setGravity(Gravity.CENTER);
        ssCol.addView(ssClock);
        ssDate = new TextView(this);
        ssDate.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f);
        ssDate.setTextColor(NovaTheme.DIM);
        ssDate.setGravity(Gravity.CENTER);
        ssDate.setPadding(0, dp(6), 0, 0);
        ssCol.addView(ssDate);
        root.addView(ssCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        contentFrame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        screensaverView = root;
    }

    private void updateScreensaverClock() {
        if (ssClock == null) return;
        long now = System.currentTimeMillis();
        ssClock.setText(new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                .format(new java.util.Date(now)));
        ssDate.setText(new java.text.SimpleDateFormat("EEEE, MMMM d", java.util.Locale.US)
                .format(new java.util.Date(now)));
        double t = now / 1000.0;
        if (ssCol != null) {
            ssCol.setTranslationX((float) (Math.sin(t / 40.0) * dp(10)));
            ssCol.setTranslationY((float) (Math.cos(t / 31.0) * dp(6)));
        }
    }

    private void showScreensaver() {
        if (screensaverView == null) buildScreensaver();
        screensaverShowing = true;
        screensaverView.setVisibility(View.VISIBLE);
        screensaverView.setAlpha(0f);
        screensaverView.bringToFront();
        screensaverView.animate().alpha(1f).setDuration(400L).start();
        updateScreensaverClock();
        main.removeCallbacks(ssTick);
        main.post(ssTick);
    }

    private void hideScreensaver() {
        if (!screensaverShowing || screensaverView == null) return;
        screensaverShowing = false;
        main.removeCallbacks(ssTick);
        screensaverView.animate().alpha(0f).setDuration(220L)
                .withEndAction(() -> screensaverView.setVisibility(View.GONE))
                .start();
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        lastUserTouchMs = System.currentTimeMillis();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        hideScreensaver();
        main.removeCallbacks(idleCheck);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        lastUserTouchMs = System.currentTimeMillis();
        main.removeCallbacks(idleCheck);
        main.postDelayed(idleCheck, 5000L);
        hideSystemBars();
        applyKeepAwake();
        applyHomeIcons();
        scheduleImmersiveRetry();
        if (quickControls != null) quickControls.refresh();   // e.g. coming back from a Settings screen
        if (settingsOverlay != null) rebuildSettings();   // permissions may have changed
        updateImePrompt();
        applyPowerState();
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
        if (quickControls != null) quickControls.stop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(idleCheck);
        main.removeCallbacks(ssTick);
        if (imeObserver != null) getContentResolver().unregisterContentObserver(imeObserver);
        if (currentActivity == this) currentActivity = null;
        if (dynamicIslandEqAnimator != null) dynamicIslandEqAnimator.cancel();
        releaseEqVisualizer();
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
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
            openHomeSettings();
            return;
        }
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_UPDATE_INSTALLER, false)) {
            NovaUpdater.openInstaller(this);
            return;
        }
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
        if (quickControls != null && quickControls.isOpen()) { closePanel(); return; }
        if (search.length() > 0) search.setText("");
    }

    // --------------------------------------------------------------- startup modes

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
        if (requestCode == REQUEST_SCREEN_RECORD) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, ScreenRecordService.class)
                        .setAction(ScreenRecordService.ACTION_START)
                        .putExtra(ScreenRecordService.EXTRA_RESULT_CODE, resultCode)
                        .putExtra(ScreenRecordService.EXTRA_RESULT_DATA, data)
                        .putExtra(ScreenRecordService.EXTRA_AUDIO, pendingRecordAudio);
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
                    else startService(svc);
                } catch (RuntimeException ex) {
                    Toast.makeText(this, "Can't start recording", Toast.LENGTH_SHORT).show();
                }
            }
            pendingRecordAudio = ScreenRecordService.AUDIO_NONE;
            return;
        }
        if (requestCode == REQUEST_MOVIE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri videoUri = data.getData();
            try { getContentResolver().takePersistableUriPermission(videoUri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { /* the selected URI can still be played for this session */ }
            playMovie(videoUri);
        }
    }

    /** Starts the record flow: mic permission (when audio is wanted), then projection consent. */
    private void beginScreenRecord(int audioMode) {
        if (ScreenRecordService.isRecording()) {
            ScreenRecordService.stop(this);
            return;
        }
        if (quickControls != null) quickControls.close();
        pendingRecordAudio = audioMode;
        if (audioMode != ScreenRecordService.AUDIO_NONE
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},
                    REQUEST_RECORD_AUDIO);
            return;
        }
        requestScreenRecordConsent();
    }

    private void requestScreenRecordConsent() {
        android.media.projection.MediaProjectionManager manager =
                (android.media.projection.MediaProjectionManager)
                        getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) return;
        try {
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_RECORD);
        } catch (RuntimeException ex) {
            Toast.makeText(this, "Can't start recording", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NovaMusicPane.REQUEST_MUSIC) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (novaWorkspace != null) novaWorkspace.onMusicPermission(granted);
            return;
        }
        if (requestCode != REQUEST_RECORD_AUDIO) return;
        if (grantResults.length > 0
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestScreenRecordConsent();
        } else {
            pendingRecordAudio = ScreenRecordService.AUDIO_NONE;
            Toast.makeText(this, "Microphone permission is needed for audio",
                    Toast.LENGTH_SHORT).show();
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
    private void loadApps() { loadApps(false); }

    private void loadApps(boolean force) {
        java.util.List<AppEntry> cached = cachedApps;
        if (!force && cached != null && !cached.isEmpty()) {
            all.clear();
            all.addAll(cached);
            applyFilter();
            return;
        }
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
                cachedApps = new ArrayList<>(out);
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
        if (drawerToolsTab) {
            if (drawerToolsView != null) drawerToolsView.setVisibility(View.VISIBLE);
            if (listView != null) listView.setVisibility(View.GONE);
            if (drawerEmpty != null) drawerEmpty.setVisibility(View.GONE);
            if (search != null) search.setVisibility(View.GONE);
            return;
        }
        if (drawerToolsView != null) drawerToolsView.setVisibility(View.GONE);
        if (search != null) search.setVisibility(View.VISIBLE);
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
        if (drawerEmpty != null) {
            boolean empty = shown.isEmpty();
            drawerEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
            if (listView != null) listView.setVisibility(empty ? View.GONE : View.VISIBLE);
            if (empty) {
                drawerEmpty.setText(q.isEmpty() ? "No apps" : "No apps match \u201c" + q + "\u201d.");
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
        if (drawerAllTab != null) styleDrawerTab(drawerAllTab, !drawerRecentTab && !drawerToolsTab);
        if (drawerRecentTabView != null) styleDrawerTab(drawerRecentTabView, drawerRecentTab && !drawerToolsTab);
        if (drawerToolsTabView != null) styleDrawerTab(drawerToolsTabView, drawerToolsTab);
    }

    private void styleDrawerTab(TextView tab, boolean selected) {
        tab.setBackground(selected ? NovaTheme.accentWash(this, 13) : null);
        tab.setTextColor(selected ? TEXT : DIM);
        tab.setTypeface(selected ? NovaType.strong() : NovaType.body());
    }

    private void selectDrawerTab(boolean recent) {
        drawerRecentTab = recent;
        drawerToolsTab = false;
        styleDrawerTabs();
        applyFilter();
    }

    private void selectToolsTab() {
        drawerToolsTab = true;
        drawerRecentTab = false;
        styleDrawerTabs();
        applyFilter();
    }

    /** Mini app tapped in the drawer. Tap = fullscreen surface tool;
     *  long-press = bare floating window over any app. */
    private void launchNovaTool(String toolId, boolean fullscreen) {
        closeAppDrawer();
        main.postDelayed(() -> {
            if (fullscreen) {
                Intent appIntent = new Intent(this, NovaAppActivity.class);
                appIntent.putExtra(NovaAppActivity.EXTRA_TOOL, toolId);
                try {
                    startActivity(appIntent);
                } catch (RuntimeException ex) {
                    Toast.makeText(this, "Can't open that app", Toast.LENGTH_SHORT).show();
                }
            } else if (android.provider.Settings.canDrawOverlays(this)) {
                FloatToolsService.openTool(this, toolId);
            } else {
                novaWorkspace.showWorkspace();
                novaWorkspace.launchTool(toolId);
            }
        }, 230L);
    }

    private android.widget.ScrollView buildDrawerTools() {
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVisibility(View.GONE);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(4), dp(6), dp(4), dp(6));
        String[][] tools = {
                {"notes", "Notes", "Create and edit notes", String.valueOf(R.drawable.ic_app_notes)},
                {"calculator", "Calculator", "Quick calculations", String.valueOf(R.drawable.ic_app_calc)},
                {"files", "Files", "App storage and picked files", String.valueOf(R.drawable.ic_app_files)},
                {"optimizer", "Optimizer", "Device status and Shizuku", String.valueOf(R.drawable.ic_app_optimizer)},
                {"timer", "Clock", "Timers, stopwatch, world clock", String.valueOf(R.drawable.ic_timer)},
                {"help", "NOVA Help", "Gestures and features", String.valueOf(R.drawable.ic_app_help)},
                {"search", "Search", "Search the web in NOVA", String.valueOf(R.drawable.ic_search)},
                {"diff", "Diff", "Compare two texts, Meld-style", String.valueOf(R.drawable.ic_tools)},
                {"music", "Music", "YouTube Music + on-device songs", String.valueOf(R.drawable.ic_note)},
                {"tabcast", "TabCast", "Computer audio and screen", String.valueOf(R.drawable.ic_radio)},
        };
        for (String[] tool : tools) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(9), dp(10), dp(9));
            row.setClickable(true);
            ImageView icon = new ImageView(this);
            icon.setImageResource(Integer.parseInt(tool[3]));
            icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            icon.setPadding(dp(4), dp(4), dp(4), dp(4));
            row.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText(tool[1]);
            name.setTextColor(TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            name.setTypeface(NovaType.strong());
            texts.addView(name);
            TextView desc = new TextView(this);
            desc.setText(tool[2]);
            desc.setTextColor(DIM);
            desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            texts.addView(desc);
            LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textsLp.leftMargin = dp(10);
            row.addView(texts, textsLp);
            Motion.applyPress(row);
            String id = tool[0];
            row.setContentDescription(tool[1]);
            row.setOnClickListener(v -> launchNovaTool(id, true));
            row.setOnLongClickListener(v -> {
                launchNovaTool(id, false);
                return true;
            });
            col.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        scroll.addView(col, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    // --------------------------------------------------------------- actions

    private void launch(AppEntry e) {
        launch(e, null);
    }

    /** The app opens out of the tapped icon (clip reveal) instead of the default slide. */
    private android.os.Bundle launchOptions(View source) {
        try {
            View from = source;
            if (from == null || !from.isShown() || from.getWidth() <= 0) {
                from = getWindow().getDecorView();
                int w = from.getWidth();
                int h = from.getHeight();
                return android.app.ActivityOptions.makeClipRevealAnimation(
                        from, w / 2 - dp(24), h / 2 - dp(24), dp(48), dp(48)).toBundle();
            }
            return android.app.ActivityOptions.makeClipRevealAnimation(
                    from, 0, 0, from.getWidth(), from.getHeight()).toBundle();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private void launch(AppEntry e, View source) {
        // Measure the tapped icon before the drawer is hidden.
        final android.os.Bundle options = launchOptions(source);
        closeAppDrawer();
        if (appDrawer != null) {
            appDrawer.animate().cancel();
            appDrawer.setVisibility(View.GONE);
            appDrawer.setAlpha(1f);
        }
        if (appDrawerCard != null) {
            appDrawerCard.animate().cancel();
            appDrawerCard.setScaleX(1f);
            appDrawerCard.setScaleY(1f);
            appDrawerCard.setTranslationY(0f);
            appDrawerCard.setAlpha(1f);
        }
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(e.pkg, e.cls)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            if (options != null) startActivity(i, options); else startActivity(i);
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
        button.setTypeface(NovaType.strong());
        button.setPadding(dp(18), dp(8), dp(18), dp(8));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFF1C1F24);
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
        icon.setBackground(NovaTheme.pill(this, 16, 0x24FFFFFF, 0x33FFE2A8));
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
        appDrawer.setBackgroundColor(0x00000000);
        appDrawer.setOnClickListener(v -> closeAppDrawer());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(12));
        card.setBackground(NovaTheme.panel(this, 28));
        NovaTheme.elevate(card, this, 22);
        card.setClickable(true);
        card.setOnClickListener(v -> { });

        boolean drawerLandscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int barHeight = dp(drawerLandscape ? 36 : 44);
        LinearLayout titlebar = new LinearLayout(this);
        titlebar.setOrientation(LinearLayout.HORIZONTAL);
        titlebar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Apps");
        title.setTextColor(TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(NovaType.title());
        titlebar.addView(title, new LinearLayout.LayoutParams(0, barHeight, 1f));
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
        titlebar.addView(drawerNamesToggle, new LinearLayout.LayoutParams(dp(38), barHeight));
        ImageView close = new ImageView(this);
        close.setImageResource(R.drawable.ic_win_close);
        close.setColorFilter(TEXT);
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setPadding(dp(10), dp(10), dp(10), dp(10));
        close.setContentDescription("Close installed apps");
        Motion.applyPress(close);
        titlebar.addView(close, new LinearLayout.LayoutParams(dp(40), barHeight));
        close.setOnClickListener(v -> closeAppDrawer());
        card.addView(titlebar);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabs.setBackground(NovaTheme.pill(this, 16, 0x1AFFFFFF, 0x14FFFFFF));
        drawerAllTab = drawerTab("All apps", () -> selectDrawerTab(false));
        drawerRecentTabView = drawerTab("Recent", () -> selectDrawerTab(true));
        drawerToolsTabView = drawerTab("NOVA tools", this::selectToolsTab);
        tabs.addView(drawerAllTab);
        tabs.addView(drawerRecentTabView);
        tabs.addView(drawerToolsTabView);
        if (drawerLandscape) {
            drawerAllTab.setPadding(dp(8), dp(4), dp(8), dp(4));
            drawerRecentTabView.setPadding(dp(8), dp(4), dp(8), dp(4));
            drawerToolsTabView.setPadding(dp(8), dp(4), dp(8), dp(4));
        }
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.topMargin = dp(4);
        tabsLp.bottomMargin = dp(2);
        card.addView(tabs, tabsLp);
        styleDrawerTabs();

        if (drawerLandscape) search.setPadding(dp(12), dp(6), dp(12), dp(6));
        searchParams.topMargin = dp(drawerLandscape ? 4 : 6);
        searchParams.bottomMargin = dp(drawerLandscape ? 6 : 8);
        card.addView(search, searchParams);
        card.addView(listView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        drawerToolsView = buildDrawerTools();
        card.addView(drawerToolsView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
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

        host.addView(appDrawer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private android.graphics.drawable.Drawable makeCardBackground() {
        return NovaTheme.sheet(this, 22);
    }

    private void openAppDrawer() {
        showAppNames = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("show_app_names", true);
        if (qcMorphActive && qcTargetDrawer && drawerCloseAnim != null
                && drawerCloseAnim.isRunning()) {
            // Re-opening mid-close: cancel the close, keep the drawer up.
            drawerCloseAnim.removeAllListeners();
            drawerCloseAnim.cancel();
            drawerCloseAnim = null;
            if (appDrawerCard != null) appDrawerCard.setAlpha(1f);
            qcFadeIslandOut();
            return;
        }
        if (novaWorkspace != null) novaWorkspace.hideWorkspace();
        if (dynamicIsland != null && dynamicIsland.getVisibility() == View.VISIBLE
                && !isIslandHidden() && !movieMode
                && quickControls != null && !quickControls.isOpen() && !qcMorphActive
                && appDrawer != null && appDrawer.getVisibility() != View.VISIBLE) {
            openDrawerFromIsland();
            return;
        }
        closePanel();
        if (appDrawer != null) {
            drawerRecentTab = false;
            drawerToolsTab = false;
            styleDrawerTabs();
            updateDrawerNamesToggle();
            if (appDrawerCard != null) {
                appDrawerCard.animate().cancel();
                appDrawerCard.setScaleX(1f);
                appDrawerCard.setScaleY(1f);
                appDrawerCard.setTranslationY(0f);
                appDrawerCard.setAlpha(1f);
            }
            boolean wasVisible = appDrawer.getVisibility() == View.VISIBLE;
            appDrawer.animate().cancel();
            if (!wasVisible) FrostedGlass.capture(contentFrame);
            appDrawer.setVisibility(View.VISIBLE);
            appDrawer.setClickable(true);
            appDrawer.setAlpha(1f);
            appDrawer.bringToFront();
            applyFilter();
            if (!wasVisible && appDrawerCard != null) {
                appDrawerCard.animate().cancel();
                if (appDrawerCard.getWidth() > 0) {
                    appDrawerCard.setPivotX(appDrawerCard.getWidth() / 2f);
                    appDrawerCard.setPivotY(appDrawerCard.getHeight());
                }
                appDrawerCard.setScaleX(0.92f);
                appDrawerCard.setScaleY(0.92f);
                appDrawerCard.setTranslationY(dp(28));
                appDrawerCard.animate().scaleX(1f).scaleY(1f).translationY(0f)
                        .setDuration(320L)
                        .setInterpolator(new OvershootInterpolator(1.2f)).start();
            }
        }
    }

    /** Island morphs into the full-screen Nova tools surface. */
    private boolean homeTryShowToolsMorph() {
        if (FloatToolsService.isFloating()) return false;
        if (toolsCloseAnim != null && toolsCloseAnim.isRunning()) {
            toolsCloseAnim.removeAllListeners();
            toolsCloseAnim.cancel();
            toolsCloseAnim = null;
            if (novaWorkspace != null) novaWorkspace.setAlpha(1f);
            qcFadeIslandOut();
            return true;
        }
        if (novaWorkspace == null || novaWorkspace.getVisibility() == View.VISIBLE) return false;
        if (dynamicIsland == null || dynamicIsland.getVisibility() != View.VISIBLE
                || isIslandHidden() || movieMode) return false;
        if (qcMorphActive || (quickControls != null && quickControls.isOpen())) return false;
        if (appDrawer != null && appDrawer.getVisibility() == View.VISIBLE) return false;
        qcSnapshot();
        qcCancelTimers();
        qcMorphActive = true;
        qcTargetTools = true;
        qcTargetDrawer = false;
        qcOpenPhase = false;
        qcRevealed = false;
        novaWorkspace.prepareMorphShow();
        novaWorkspace.requestLayout();
        final boolean[] done = {false};
        final Runnable finishMeasure = () -> {
            if (done[0]) return;
            done[0] = true;
            int[] loc = new int[2];
            novaWorkspace.getLocationOnScreen(loc);
            int w = novaWorkspace.getWidth();
            int h = novaWorkspace.getHeight();
            if (w > 0 && h > 0) {
                qcSheet.set(loc[0], loc[1], loc[0] + w, loc[1] + h);
            } else {
                qcSheet.set(0, 0, getResources().getDisplayMetrics().widthPixels,
                        getResources().getDisplayMetrics().heightPixels);
            }
            qcComputeSheetTopMargin();
            qcPinHostForScrub();
            qcMorphToSheet(270L, () -> {
                qcFadeIslandOut();
                novaWorkspace.animate().alpha(1f).setDuration(150L).start();
            });
        };
        novaWorkspace.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                        if (novaWorkspace.getWidth() > 0 && novaWorkspace.getHeight() > 0) {
                            novaWorkspace.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                            finishMeasure.run();
                        }
                    }
                });
        novaWorkspace.postDelayed(finishMeasure, 400L);
        return true;
    }

    private boolean homeTryHideToolsMorph() {
        if (FloatToolsService.isFloating()) return false;
        if (!qcMorphActive || !qcTargetTools || novaWorkspace == null) return false;
        if (toolsCloseAnim != null && toolsCloseAnim.isRunning()) return true;
        toolsCloseAnim = ValueAnimator.ofFloat(0f, 1f);
        toolsCloseAnim.setDuration(190L);
        toolsCloseAnim.setInterpolator(new SpringInterpolator(1f, 190L));
        toolsCloseAnim.addUpdateListener(a -> {
            float p = (Float) a.getAnimatedValue();
            qcRevealScrub(p);
            novaWorkspace.setAlpha(1f - p);
        });
        toolsCloseAnim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                toolsCloseAnim = null;
                novaWorkspace.resetAfterMorphHide();
                qcLandedClosed();
            }
        });
        toolsCloseAnim.start();
        return true;
    }

    /** Exact drawer card rect from the same formula buildAppDrawer uses. */
    private android.graphics.Rect drawerCardEstimateRect() {
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        boolean wide = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int w = Math.max(dp(280), Math.min(dp(wide ? 520 : 360), m.widthPixels - dp(28)));
        int h = Math.max(dp(240), Math.min(dp(wide ? 420 : 480),
                m.heightPixels - dp(wide ? 120 : 150)));
        int leftMargin = Math.max(dp(14), (m.widthPixels - w) / 2);
        int topMargin = Math.max(dp(40), m.heightPixels - h - dp(96));
        int[] hostLoc = new int[2];
        if (islandHost != null) islandHost.getLocationOnScreen(hostLoc);
        return new android.graphics.Rect(hostLoc[0] + leftMargin, hostLoc[1] + topMargin,
                hostLoc[0] + leftMargin + w, hostLoc[1] + topMargin + h);
    }

    /** Island morphs into the drawer card (same treatment as Quick Controls).
     *  The morph starts immediately to the card's formula rect; the backdrop
     *  capture and list filter happen behind the holding island instead of
     *  freezing the animation start for a beat. */
    private void openDrawerFromIsland() {
        qcSnapshot();
        qcCancelTimers();
        qcMorphActive = true;
        qcTargetDrawer = true;
        qcOpenPhase = false;
        qcRevealed = false;
        drawerRecentTab = false;
        drawerToolsTab = false;
        styleDrawerTabs();
        updateDrawerNamesToggle();
        if (appDrawerCard != null) {
            appDrawerCard.animate().cancel();
            appDrawerCard.setScaleX(1f);
            appDrawerCard.setScaleY(1f);
            appDrawerCard.setTranslationY(0f);
            appDrawerCard.setAlpha(0f);
        }
        appDrawer.setVisibility(View.VISIBLE);
        appDrawer.setClickable(true);
        appDrawer.setAlpha(1f);
        appDrawer.bringToFront();
        appDrawerCard.requestLayout();
        qcSheet.set(drawerCardEstimateRect());
        qcComputeSheetTopMargin();
        qcPinHostForScrub();
        qcMorphToSheet(270L, () -> {
            // Island is holding at the sheet rect: capture/filter now, invisible
            // behind it (island alpha-0 during capture so it is not baked into
            // the backdrop texture the card samples).
            if (dynamicIsland != null) dynamicIsland.setAlpha(0f);
            FrostedGlass.capture(contentFrame);
            if (dynamicIsland != null) dynamicIsland.setAlpha(1f);
            applyFilter();
            final boolean[] done = {false};
            final Runnable crossfade = () -> {
                qcFadeIslandOut();
                appDrawerCard.animate().alpha(1f).setDuration(150L).start();
            };
            final Runnable finishMeasure = () -> {
                if (done[0]) return;
                done[0] = true;
                int[] loc = new int[2];
                appDrawerCard.getLocationOnScreen(loc);
                int w = appDrawerCard.getWidth();
                int h = appDrawerCard.getHeight();
                if (w > 0 && h > 0) {
                    qcSheet.set(loc[0], loc[1], loc[0] + w, loc[1] + h);
                    qcComputeSheetTopMargin();
                    FrameLayout.LayoutParams lp = qcLp();
                    int curW = lp != null && lp.width > 0 ? lp.width : dynamicIsland.getWidth();
                    int curH = lp != null && lp.height > 0 ? lp.height : dynamicIsland.getHeight();
                    int curTop = lp != null ? lp.topMargin : 0;
                    if (Math.abs(curW - w) > 2 || Math.abs(curH - h) > 2
                            || Math.abs(curTop - qcSheetTopMargin) > 2) {
                        qcPinHostForScrub();
                        qcMorphToSheet(120L, crossfade);
                        return;
                    }
                }
                crossfade.run();
            };
            appDrawerCard.getViewTreeObserver().addOnGlobalLayoutListener(
                    new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override public void onGlobalLayout() {
                            if (appDrawerCard.getWidth() > 0 && appDrawerCard.getHeight() > 0) {
                                appDrawerCard.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                                finishMeasure.run();
                            }
                        }
                    });
            appDrawerCard.postDelayed(finishMeasure, 400L);
        });
    }

    /** Drawer close: card fades while the island morphs back to its saved state. */
    private void closeDrawerMorph() {
        if (drawerCloseAnim != null && drawerCloseAnim.isRunning()) return;
        drawerCloseAnim = ValueAnimator.ofFloat(0f, 1f);
        drawerCloseAnim.setDuration(190L);
        drawerCloseAnim.setInterpolator(new SpringInterpolator(1f, 190L));
        drawerCloseAnim.addUpdateListener(a -> {
            float p = (Float) a.getAnimatedValue();
            qcRevealScrub(p);
            if (appDrawerCard != null) appDrawerCard.setAlpha(1f - p);
        });
        drawerCloseAnim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                drawerCloseAnim = null;
                if (appDrawer != null) {
                    appDrawer.setVisibility(View.GONE);
                    appDrawer.setAlpha(1f);
                }
                if (appDrawerCard != null) {
                    appDrawerCard.setAlpha(1f);
                    appDrawerCard.setScaleX(1f);
                    appDrawerCard.setScaleY(1f);
                    appDrawerCard.setTranslationY(0f);
                }
                qcLandedClosed();
            }
        });
        drawerCloseAnim.start();
    }

    private void closeAppDrawer() {
        if (qcMorphActive && qcTargetDrawer && appDrawer != null
                && appDrawer.getVisibility() == View.VISIBLE) {
            closeDrawerMorph();
        } else if (appDrawer != null && appDrawer.getVisibility() == View.VISIBLE) {
            appDrawer.animate().cancel();
            if (appDrawerCard != null) {
                appDrawerCard.animate().cancel();
                appDrawerCard.animate().scaleX(0.92f).scaleY(0.92f).translationY(dp(28))
                        .setDuration(180L)
                        .setInterpolator(new DecelerateInterpolator(1.4f))
                        .withEndAction(() -> {
                            appDrawer.setVisibility(View.GONE);
                            appDrawer.setAlpha(1f);
                            appDrawerCard.setScaleX(1f);
                            appDrawerCard.setScaleY(1f);
                            appDrawerCard.setTranslationY(0f);
                        }).start();
            } else {
                appDrawer.setVisibility(View.GONE);
                appDrawer.setAlpha(1f);
            }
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
        items.add("App info");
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
                    if (which == 0) openAppInfo(e);
                    else if (which == 1) {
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
        dynamicIsland.setPadding(dp(12), dp(6), dp(12), dp(6));
        adaptiveTint = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0, 0});
        adaptiveTint.setCornerRadius(dp(26));
        dynamicIsland.setBackground(new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        NovaTheme.glassStrong(this, 26), adaptiveTint}));
        NovaTheme.elevate(dynamicIsland, this, 16);
        dynamicIsland.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v,
                                             android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(26));
            }
        });
        dynamicIsland.setClickable(true);
        dynamicIsland.setContentDescription("NOVA Dynamic Island. Tap to expand controls; long press to hide it.");

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        dynamicIsland.addView(row);

        dynamicIslandMusicRow = new LinearLayout(this);
        dynamicIslandMusicRow.setOrientation(LinearLayout.HORIZONTAL);
        dynamicIslandMusicRow.setGravity(Gravity.CENTER_VERTICAL);
        dynamicIslandMusicRow.setPadding(0, dp(4), 0, dp(2));

        // Song block on the left (art, title, EQ); the lyric takes the rest.
        LinearLayout heroLeft = new LinearLayout(this);
        heroLeft.setOrientation(LinearLayout.VERTICAL);
        dynamicIslandMusicRow.addView(heroLeft, new LinearLayout.LayoutParams(
                dp(124), ViewGroup.LayoutParams.WRAP_CONTENT));
        dynamicIslandMusicRow.setVisibility(View.GONE);

        FrameLayout heroTile = new FrameLayout(this);
        heroTile.setBackground(NovaTheme.pill(this, 38, 0x26FFFFFF, 0x2AFFFFFF));
        heroTile.setClickable(true);
        heroTile.setContentDescription("Open music app");
        heroTile.setOnClickListener(v -> openDynamicIslandTarget());
        LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(dp(76), dp(76));
        tileLp.bottomMargin = dp(4);
        heroLeft.addView(heroTile, tileLp);

        dynamicIslandHeroArt = new ImageView(this);
        dynamicIslandHeroArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable heroArtBg = new GradientDrawable();
        heroArtBg.setColor(0x00000000);
        heroArtBg.setCornerRadius(dp(10));
        dynamicIslandHeroArt.setBackground(heroArtBg);
        dynamicIslandHeroArt.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v,
                                             android.graphics.Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        dynamicIslandHeroArt.setClipToOutline(true);
        dynamicIslandHeroArt.setVisibility(View.GONE);
        heroTile.addView(dynamicIslandHeroArt, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        dynamicIslandHeroIcon = new ImageView(this);
        dynamicIslandHeroIcon.setImageResource(R.drawable.ic_note);
        dynamicIslandHeroIcon.setColorFilter(0xFFFFCB66);
        dynamicIslandHeroIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        dynamicIslandHeroIcon.setPadding(dp(20), dp(20), dp(20), dp(20));
        heroTile.addView(dynamicIslandHeroIcon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        dynamicIslandHeroDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(NovaTheme.BG);
        dotBg.setStroke(dp(2), 0x33FFFFFF);
        dynamicIslandHeroDot.setBackground(dotBg);
        dynamicIslandHeroDot.setVisibility(View.GONE);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(14), dp(14));
        dotLp.gravity = Gravity.CENTER;
        heroTile.addView(dynamicIslandHeroDot, dotLp);

        dynamicIslandHeroTitle = new TextView(this);
        dynamicIslandHeroTitle.setTextColor(TEXT);
        dynamicIslandHeroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        dynamicIslandHeroTitle.setTypeface(NovaType.strong());
        dynamicIslandHeroTitle.setGravity(Gravity.START);
        dynamicIslandHeroTitle.setMaxLines(1);
        dynamicIslandHeroTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams heroTitleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLeft.addView(dynamicIslandHeroTitle, heroTitleLp);

        dynamicIslandHeroLyrics = new LinearLayout(this);
        dynamicIslandHeroLyrics.setOrientation(LinearLayout.VERTICAL);
        dynamicIslandHeroLyrics.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams heroLyricsLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        heroLyricsLp.leftMargin = dp(14);
        dynamicIslandMusicRow.addView(dynamicIslandHeroLyrics, heroLyricsLp);

        dynamicIslandHeroPrev = new TextView(this);
        dynamicIslandHeroPrev.setTextColor(DIM);
        dynamicIslandHeroPrev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        dynamicIslandHeroPrev.setGravity(Gravity.START);
        dynamicIslandHeroPrev.setMaxLines(1);
        dynamicIslandHeroPrev.setEllipsize(TextUtils.TruncateAt.END);
        dynamicIslandHeroLyrics.addView(dynamicIslandHeroPrev);

        dynamicIslandHeroLine = new TextView(this);
        dynamicIslandHeroLine.setTextColor(TEXT);
        dynamicIslandHeroLine.setTypeface(NovaType.strong());
        dynamicIslandHeroLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        dynamicIslandHeroLine.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        dynamicIslandHeroLine.setMaxLines(2);
        dynamicIslandHeroLine.setEllipsize(TextUtils.TruncateAt.END);
        dynamicIslandHeroLyrics.addView(dynamicIslandHeroLine);

        dynamicIslandHeroNext = new TextView(this);
        dynamicIslandHeroNext.setTextColor(DIM);
        dynamicIslandHeroNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        dynamicIslandHeroNext.setGravity(Gravity.START);
        dynamicIslandHeroNext.setMaxLines(1);
        dynamicIslandHeroNext.setEllipsize(TextUtils.TruncateAt.END);
        dynamicIslandHeroLyrics.addView(dynamicIslandHeroNext);

        LinearLayout eq = new LinearLayout(this);
        eq.setOrientation(LinearLayout.HORIZONTAL);
        eq.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams eqLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(10));
        eqLp.topMargin = dp(2);
        dynamicIslandEqBars = new View[4];
        for (int i = 0; i < dynamicIslandEqBars.length; i++) {
            View bar = new View(this);
            bar.setBackground(NovaTheme.pill(this, 2, NovaTheme.ACCENT, NovaTheme.ACCENT));
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(3), dp(10));
            barLp.leftMargin = dp(1);
            barLp.rightMargin = dp(1);
            bar.setLayoutParams(barLp);
            bar.setPivotY(dp(10));
            bar.setScaleY(0.3f);
            eq.addView(bar);
            dynamicIslandEqBars[i] = bar;
        }
        heroLeft.addView(eq, eqLp);

        LinearLayout.LayoutParams musicRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dynamicIsland.addView(dynamicIslandMusicRow, musicRowLp);

        dynamicIslandIcon = new ImageView(this);
        dynamicIslandIcon.setImageResource(R.drawable.ic_sparkle);
        dynamicIslandIcon.setColorFilter(0xFFFFCB66);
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
        dynamicIslandTitle.setTypeface(NovaType.strong());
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
        dynamicIslandControls.setPadding(0, dp(2), 0, 0);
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
        dynamicIslandStop = islandControlButton(R.drawable.ic_win_close, "Stop", () -> {
            if ("recording".equals(islandKind)) {
                ScreenRecordService.stop(this);
            } else {
                DynamicIslandService.cancelPomodoro(this);
            }
            setIslandExpanded(false);
            renderDynamicIsland();
        });
        dynamicIslandNext = islandControlButton(R.drawable.ic_next, "Next track", () -> {
            DynamicIslandService.skipNext();
            restartIslandCollapse();
            renderDynamicIsland();
        });
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandPrev);
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandPlayPause);
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandStop);
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandNext);
        dynamicIslandOpenBtn = islandControlButton(R.drawable.ic_open, "Open app", () -> {
            restartIslandCollapse();
            openDynamicIslandTarget();
        });
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandOpenBtn);
        dynamicIslandCycleBtn = islandControlButton(R.drawable.ic_sparkle, "Show next update", () -> {
            islandCycle++;
            restartIslandCollapse();
            renderDynamicIsland();
        });
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandCycleBtn);
        dynamicIslandQuickBtn = islandControlButton(R.drawable.ic_nav_controls, "Quick Controls", () -> {
            restartIslandCollapse();
            openPanel();
        });
        ((LinearLayout) dynamicIslandControls).addView(dynamicIslandQuickBtn);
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
        dynamicIslandSeekRow.setPadding(0, 0, 0, 0);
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

        final float[] islandDown = {0f, 0f};
        final Runnable[] islandHoldHide = new Runnable[1];
        dynamicIsland.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                islandDown[0] = event.getRawX();
                islandDown[1] = event.getRawY();
                qcSnapshot();
                // Hide only after a deliberate 3s hold; any movement cancels it so
                // swiping through notifications is never swallowed.
                islandHoldHide[0] = () -> {
                    v.setPressed(false);
                    setIslandHidden(true);
                };
                v.postDelayed(islandHoldHide[0], 3000L);
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                if (islandHoldHide[0] != null
                        && (Math.abs(event.getRawX() - islandDown[0]) > dp(12)
                        || Math.abs(event.getRawY() - islandDown[1]) > dp(12))) {
                    v.removeCallbacks(islandHoldHide[0]);
                    islandHoldHide[0] = null;
                }
                float dyE = event.getRawY() - islandDown[1];
                float dxE = event.getRawX() - islandDown[0];
                if (!qcScrubbing && dyE > dp(10) && dyE > Math.abs(dxE) * 1.3f
                        && !qcMorphActive && !isIslandHidden() && !movieMode
                        && quickControls != null && !quickControls.isOpen()) {
                    qcScrubbing = true;
                    qcSnapshot();
                    qcCancelTimers();
                    if (quickControls != null) quickControls.prepareMorphOpen();
                    islandAnimGeneration++;
                    if (islandLayoutAnimator != null) {
                        islandLayoutAnimator.cancel();
                        islandLayoutAnimator = null;
                    }
                    applyExpandedRows(false);
                    qcSheet.set(qcSheetEstimate());
                    qcComputeSheetTopMargin();
                    qcPinHostForScrub();
                }
                if (qcScrubbing) {
                    qcScrubProgress = Math.max(0f, Math.min(1f, dyE / dp(150)));
                    qcApplyScrub(qcScrubProgress);
                    return true;
                }
                return false;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (islandHoldHide[0] != null) {
                    v.removeCallbacks(islandHoldHide[0]);
                    islandHoldHide[0] = null;
                }
                if (qcScrubbing) {
                    v.setPressed(false);
                    if (action == MotionEvent.ACTION_UP && qcScrubProgress > 0.3f) {
                        openQcFromIsland();
                    } else {
                        qcScrubbing = false;
                        if (quickControls != null) quickControls.cancelMorphPrepare();
                        if (dynamicIslandIcon != null) dynamicIslandIcon.setAlpha(1f);
                        animateIslandLayout();
                    }
                    return true;
                }
            }
            if (action == MotionEvent.ACTION_UP) {
                float dx = event.getRawX() - islandDown[0];
                float dy = event.getRawY() - islandDown[1];
                if (Math.abs(dx) > dp(40) && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                    v.setPressed(false);
                    cycleIslandBySwipe(dx < 0 ? 1 : -1);
                    return true;
                }
                if (dy > dp(56) && dy > Math.abs(dx) * 1.4f) {
                    v.setPressed(false);
                    openPanel();
                    return true;
                }
            }
            return false;
        });
        dynamicIsland.setOnClickListener(v -> {
            if (qcMorphActive) return;
            if (islandMerged) {
                setIslandMerged(false);
            } else {
                setIslandExpanded(!islandExpanded);
            }
        });
        Motion.applyPress(dynamicIsland);
        // The island lives inside its own host: during a morph the host is pinned
        // once to the union size and only the island view inside is resized, so the
        // activity's layout is never re-measured frame by frame.
        islandHost = new FrameLayout(this);
        FrameLayout.LayoutParams childParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        childParams.topMargin = cutoutTop() + dp(6);   // clear the punch-hole camera
        islandHost.addView(dynamicIsland, childParams);
        host.addView(islandHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));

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
        if (islandLayoutAnimator != null) islandLayoutAnimator.cancel();
        if (dynamicIsland != null) {
            dynamicIsland.setLayerType(View.LAYER_TYPE_NONE, null);
            ViewGroup.LayoutParams lp = dynamicIsland.getLayoutParams();
            if (lp != null) {
                lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                dynamicIsland.setLayoutParams(lp);
            }
            if (islandHost != null) {
                ViewGroup.LayoutParams hostLp = islandHost.getLayoutParams();
                if (hostLp != null) {
                    hostLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                    hostLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    islandHost.setLayoutParams(hostLp);
                }
            }
            if (dynamicIslandLabels != null) {
                dynamicIslandLabels.setAlpha(1f);
                dynamicIslandLabels.setVisibility(View.VISIBLE);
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
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        label.setGravity(Gravity.CENTER);
        label.setLayoutParams(new LinearLayout.LayoutParams(dp(32), ViewGroup.LayoutParams.WRAP_CONTENT));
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

    /** Sets the text and fades it in (used for the lyric line in the
     *  expanded island). Same text = no animation. */
    private String tagText(TextView view) {
        Object t = view == null ? null : view.getTag();
        return t instanceof String ? (String) t : "";
    }

    private void resetHeroView(View view) {
        view.setTranslationY(0f);
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.setAlpha(1f);
    }

    private void cancelHeroRoll() {
        heroRollGen++;
        if (dynamicIslandHeroLyrics != null) {
            dynamicIslandHeroLyrics.animate().cancel();
            dynamicIslandHeroLyrics.setTranslationY(0f);
            dynamicIslandHeroLyrics.setAlpha(1f);
        }
        if (dynamicIslandHeroPrev != null) {
            dynamicIslandHeroPrev.animate().cancel();
            resetHeroView(dynamicIslandHeroPrev);
        }
        if (dynamicIslandHeroLine != null) {
            dynamicIslandHeroLine.animate().cancel();
            resetHeroView(dynamicIslandHeroLine);
        }
        if (dynamicIslandHeroNext != null) {
            dynamicIslandHeroNext.animate().cancel();
            resetHeroView(dynamicIslandHeroNext);
        }
    }

    /** Rolls the lyric stack one slot: the incoming line rises from below
     *  (or above, going backward) growing into the current slot while the
     *  current line slides into the previous/next slot shrinking and
     *  fading to dim style; texts swap at the end with transforms reset. */
    private void rollHeroLyrics(boolean forward, String prev, String cur, String next) {
        final int gen = ++heroRollGen;
        final LinearLayout box = dynamicIslandHeroLyrics;
        if (box == null || dynamicIslandHeroPrev == null || dynamicIslandHeroLine == null
                || dynamicIslandHeroNext == null) return;
        float step = forward
                ? dynamicIslandHeroNext.getTop() - dynamicIslandHeroLine.getTop()
                : dynamicIslandHeroLine.getTop() - dynamicIslandHeroPrev.getTop();
        if (step <= 0) {
            setHeroText(dynamicIslandHeroPrev, prev);
            setHeroText(dynamicIslandHeroLine, cur);
            setHeroText(dynamicIslandHeroNext, next);
            return;
        }
        // Dip-and-drift: stack drifts toward the incoming side fading out,
        // texts swap at low alpha (hiding the font-size change), then it
        // drifts back in. No per-line scaling (that read as an expand-pop).
        float dir = forward ? -1f : 1f;
        float drift = step * 0.4f;
        box.animate().cancel();
        box.setTranslationY(0f);
        box.setAlpha(1f);
        box.animate().translationY(dir * drift).alpha(0.12f).setDuration(170L)
                .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                .withEndAction(() -> {
                    if (gen != heroRollGen) return;
                    setHeroText(dynamicIslandHeroPrev, prev);
                    setHeroText(dynamicIslandHeroLine, cur);
                    setHeroText(dynamicIslandHeroNext, next);
                    box.setTranslationY(-dir * drift);
                    box.setAlpha(0.12f);
                    box.animate().translationY(0f).alpha(1f).setDuration(320L)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                            .start();
                }).start();
    }

    private void setHeroText(TextView view, String text) {
        String t = text == null ? "" : text;
        view.setTag(t);
        view.setText(t);
    }

    private void setTextWithFade(TextView view, String text) {
        if (view == null) return;
        if (text == null) text = "";
        if (text.equals(view.getTag())) return;
        view.setTag(text);
        view.setText(text);
        view.animate().cancel();
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(320L).start();
    }

    private void setIconIfChanged(ImageView view, int res) {
        if (view == null) return;
        Object tag = view.getTag();
        if (tag instanceof Integer && ((Integer) tag) == res) return;
        view.setTag(res);
        view.setImageResource(res);
    }

    /** Tiny equalizer by the cover: bars breathe while playing, rest flat while paused. */
    /** Spins the hero disc while music plays expanded; pauses in place. */
    private void syncHeroSpin(boolean spinning) {
        if (dynamicIslandHeroArt == null) return;
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) spinning = false;
        if (spinning && !heroSpinning) {
            heroSpinning = true;
            if (heroSpinAnimator == null) {
                heroSpinAnimator = android.animation.ObjectAnimator.ofFloat(
                        dynamicIslandHeroArt, "rotation", 0f, 360f);
                heroSpinAnimator.setDuration(9000L);
                heroSpinAnimator.setInterpolator(
                        new android.view.animation.LinearInterpolator());
                heroSpinAnimator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                heroSpinAnimator.setRepeatMode(android.animation.ValueAnimator.RESTART);
            }
            heroSpinAnimator.start();
        } else if (!spinning && heroSpinning) {
            heroSpinning = false;
            if (heroSpinAnimator != null) heroSpinAnimator.pause();
        }
    }

    private void syncEqualizer(boolean playing) {
        if (dynamicIslandEqBars == null) return;
        if (playing && QuickControls.batterySaver(this)) playing = false;
        if (playing && !dynamicIslandEqRunning) {
            dynamicIslandEqRunning = true;
            if (startEqVisualizer()) {
                main.removeCallbacks(eqPoll);
                main.post(eqPoll);
                return;
            }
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
            main.removeCallbacks(eqPoll);
            if (dynamicIslandEqAnimator != null) dynamicIslandEqAnimator.cancel();
            if (eqVisualizer != null) {
                try { eqVisualizer.setEnabled(false); }
                catch (RuntimeException ignored) { }
            }
            for (View bar : dynamicIslandEqBars) bar.setScaleY(0.3f);
            for (int i = 0; i < eqLevels.length; i++) eqLevels[i] = 0.3f;
        }
    }

    private boolean startEqVisualizer() {
        if (eqVisualizer != null) {
            try { eqVisualizer.setEnabled(true); return true; }
            catch (RuntimeException ignored) { return false; }
        }
        try {
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
            eqVisualizer = new android.media.audiofx.Visualizer(0);
            int[] range = android.media.audiofx.Visualizer.getCaptureSizeRange();
            int size = range != null && range.length > 1 ? range[1] : 1024;
            eqFftBytes = new byte[size];
            eqWaveBytes = new byte[size];
            eqVisualizer.setCaptureSize(size);
            eqVisualizer.setEnabled(true);
            return true;
        } catch (RuntimeException ignored) {
            releaseEqVisualizer();
            return false;
        }
    }

    private void releaseEqVisualizer() {
        if (eqVisualizer != null) {
            try { eqVisualizer.setEnabled(false); } catch (RuntimeException ignored) { }
            try { eqVisualizer.release(); } catch (RuntimeException ignored) { }
            eqVisualizer = null;
        }
        main.removeCallbacks(eqPoll);
    }

    private void pollEqLevels() {
        float[] targets = null;
        try {
            if (eqFftBytes != null && eqVisualizer.getFft(eqFftBytes)
                    == android.media.audiofx.Visualizer.SUCCESS) {
                targets = fftBandLevels(eqFftBytes);
            }
        } catch (RuntimeException ignored) { }
        if (targets == null) {
            try {
                if (eqWaveBytes != null && eqVisualizer.getWaveForm(eqWaveBytes)
                        == android.media.audiofx.Visualizer.SUCCESS) {
                    targets = waveLevels(eqWaveBytes);
                }
            } catch (RuntimeException ignored) { }
        }
        if (targets == null) targets = new float[]{0.3f, 0.3f, 0.3f, 0.3f};
        for (int i = 0; i < dynamicIslandEqBars.length && i < eqLevels.length; i++) {
            eqLevels[i] += (targets[i] - eqLevels[i]) * 0.45f;
            dynamicIslandEqBars[i].setScaleY(eqLevels[i]);
        }
    }

    private float[] fftBandLevels(byte[] fft) {
        int bins = fft.length / 2;
        float[] fracs = {0.02f, 0.08f, 0.25f, 1.0f};
        float[] out = new float[4];
        int prev = 1;
        for (int b = 0; b < 4; b++) {
            int end = Math.max(prev + 1, (int) (bins * fracs[b]));
            if (end > bins) end = bins;
            float sum = 0f;
            for (int k = prev; k < end; k++) {
                float re = fft[2 * k];
                float im = fft[2 * k + 1];
                sum += (float) Math.sqrt(re * re + im * im);
            }
            float avg = end > prev ? sum / (end - prev) : 0f;
            float level = Math.min(1f, avg * 0.018f);
            out[b] = 0.3f + 0.7f * level;
            prev = end;
        }
        return out;
    }

    private float[] waveLevels(byte[] wave) {
        float[] out = new float[4];
        int seg = Math.max(1, wave.length / 4);
        for (int b = 0; b < 4; b++) {
            int start = b * seg;
            int end = Math.min(wave.length, start + seg);
            float sum = 0f;
            for (int i = start; i < end; i++) sum += Math.abs(wave[i] - 128);
            float avg = end > start ? sum / (end - start) : 0f;
            float level = Math.min(1f, (avg / 128f) * 2.4f);
            out[b] = 0.3f + 0.7f * level;
        }
        return out;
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
        button.setPadding(dp(7), dp(7), dp(7), dp(7));
        button.setContentDescription(description);
        button.setBackground(NovaTheme.pill(this, 16, 0x24FFFFFF, 0x1FFFFFFF));
        button.setClickable(true);
        Motion.applyPress(button);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(32));
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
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
        animateIslandLayout();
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
        if (ScreenRecordService.isRecording()) options.add("recording");
        if (!TextUtils.isEmpty(state.timerLabel)) options.add("timer");
        if (!TextUtils.isEmpty(state.musicTitle)) options.add("music");
        if (charging) options.add("charging");
        if (!QuickControls.dnd(this) && !TextUtils.isEmpty(state.notificationTitle)) options.add("notification");
        if (options.isEmpty()) options.add("battery");
        if (islandCycleDirty || !(islandExpanded && options.contains(islandKind))) {
            islandKind = options.get(islandCycle % options.size());
            islandCycleDirty = false;
        }
        return islandKind;
    }

    /** Single place that shows/hides the expanded rows, from the destination state. */
    private void applyExpandedRows(boolean expanded) {
        // While a collapse animation runs, keep the old rows up until it lands;
        // render() calls during those 250ms must not yank them away early.
        if (!expanded && islandLayoutAnimator != null && islandLayoutAnimator.isRunning()) return;
        DynamicIslandService.Snapshot state = DynamicIslandService.snapshot();
        String kind = resolveIslandKind(state);
        boolean music = "music".equals(kind);
        boolean musicSeek = music && state.seekFraction >= 0;
        boolean showCustom = music && state.customActionLabels != null
                && !state.customActionLabels.isEmpty();
        if (dynamicIslandControls != null) dynamicIslandControls.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (dynamicIslandNavRow != null) dynamicIslandNavRow.setVisibility(expanded && navSurfaceHidden() ? View.VISIBLE : View.GONE);
        if (dynamicIslandMusicRow != null) {
            int musicRowBefore = dynamicIslandMusicRow.getVisibility();
            dynamicIslandMusicRow.setVisibility(expanded && music ? View.VISIBLE : View.GONE);
            if (expanded && music && musicRowBefore != View.VISIBLE) {
                fadeInRow(dynamicIslandHeroTitle, musicRowBefore);
            }
        }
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

    /**
     * Single morph animator for the island. Merge/unmerge, expand/collapse and row
     * changes all animate width, height, top margin and label alpha together to one
     * composed target, so concurrent transitions can never fight over layout params.
     */
    private void animateIslandLayout() {
        if (dynamicIsland == null || dynamicIslandLabels == null || islandHost == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dynamicIsland.getLayoutParams();
        if (lp == null) return;
        final int generation = ++islandAnimGeneration;
        if (islandLayoutAnimator != null) {
            islandLayoutAnimator.cancel();
            islandLayoutAnimator = null;
        }

        final boolean merged = islandMerged;
        final boolean expanded = islandExpanded;
        final int startWidth = dynamicIsland.getWidth();
        final int startHeight = dynamicIsland.getHeight();
        final int startTop = lp.topMargin;
        final float startAlpha = dynamicIslandLabels.getAlpha();

        applyExpandedRows(expanded);

        int width = getResources().getDisplayMetrics().widthPixels;
        int endWidth;
        int endHeight;
        if (merged) {
            // Measure the compact pill with the labels already gone.
            dynamicIslandLabels.setVisibility(View.GONE);
            dynamicIsland.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            endWidth = dynamicIsland.getMeasuredWidth();
            endHeight = dp(44);
            dynamicIslandLabels.setVisibility(View.VISIBLE);
        } else {
            dynamicIslandLabels.setVisibility(View.VISIBLE);
            // Compact pill is the base; the expanded island spans the screen
            // (seek bar to the bezels).
            applyExpandedRows(false);
            dynamicIsland.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int compactWidth = dynamicIsland.getMeasuredWidth();
            int compactHeight = dynamicIsland.getMeasuredHeight();
            applyExpandedRows(expanded);
            dynamicIsland.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            endWidth = expanded ? Math.max(compactWidth, width - dp(16)) : compactWidth;
            endHeight = expanded ? dynamicIsland.getMeasuredHeight() : compactHeight;
        }
        final int endTop = merged ? Math.max(0, (cutoutTop() - dp(44)) / 2) : cutoutTop() + dp(6);
        final float endAlpha = merged ? 0f : 1f;

        if (startWidth <= 0 || startHeight <= 0 || endWidth <= 0 || endHeight <= 0) {
            finishIslandLayout(merged, expanded, endTop, endAlpha, endWidth, endHeight);
            return;
        }

        // Pin the host once to cover both ends of the morph; only the island
        // view's own size changes from here, so the activity layout is untouched.
        lp.width = startWidth;
        lp.height = startHeight;
        dynamicIsland.setLayoutParams(lp);
        FrameLayout.LayoutParams hostLp = (FrameLayout.LayoutParams) islandHost.getLayoutParams();
        if (hostLp != null) {
            hostLp.width = Math.max(startWidth, endWidth);
            hostLp.height = Math.max(startTop + startHeight, endTop + endHeight);
            islandHost.setLayoutParams(hostLp);
        }

        islandLayoutAnimator = ValueAnimator.ofFloat(0f, 1f);
        final long morphMs = merged ? 420L : expanded ? 520L : 380L;
        islandLayoutAnimator.setDuration(morphMs);
        // Spring: expand overshoots a touch and settles, collapse barely, merge none.
        islandLayoutAnimator.setInterpolator(new SpringInterpolator(
                merged ? 1f : expanded ? 0.62f : 0.82f, morphMs));
        islandLayoutAnimator.addUpdateListener(a -> {
            float f = (Float) a.getAnimatedValue();
            lp.width = startWidth + Math.round((endWidth - startWidth) * f);
            lp.height = startHeight + Math.round((endHeight - startHeight) * f);
            lp.topMargin = startTop + Math.round((endTop - startTop) * f);
            dynamicIsland.setLayoutParams(lp);
            dynamicIslandLabels.setAlpha(startAlpha + (endAlpha - startAlpha) * f);
        });
        islandLayoutAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation != islandAnimGeneration) return;
                islandLayoutAnimator = null;
                finishIslandLayout(merged, expanded, endTop, endAlpha, endWidth, endHeight);
            }
        });
        islandLayoutAnimator.start();
    }

    /** Lands the island on wrap-content at its destination state. */
    private void finishIslandLayout(boolean merged, boolean expanded, int endTop, float endAlpha, int endWidth, int endHeight) {
        if (dynamicIsland == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dynamicIsland.getLayoutParams();
        if (lp == null) return;
        // Hide/restore the rows and labels *before* the final layout pass: applying
        // wrap-content while the old rows are still visible makes the island flash
        // back to its expanded size for one frame (the close flicker).
        if (!expanded) {
            applyExpandedRows(false);
            // Rows faded out with the morph; restore their alpha for later reveals.
            if (dynamicIslandControls != null) dynamicIslandControls.setAlpha(1f);
            if (dynamicIslandNavRow != null) dynamicIslandNavRow.setAlpha(1f);
            if (dynamicIslandMusicRow != null) dynamicIslandMusicRow.setAlpha(1f);
            if (dynamicIslandSeekRow != null) dynamicIslandSeekRow.setAlpha(1f);
            if (dynamicIslandCustomWrap != null) dynamicIslandCustomWrap.setAlpha(1f);
        }
        if (dynamicIslandLabels != null) {
            dynamicIslandLabels.setAlpha(endAlpha);
            dynamicIslandLabels.setVisibility(merged ? View.GONE : View.VISIBLE);
        }
        lp.width = expanded && !merged ? endWidth : ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.height = merged ? dp(44)
                : expanded ? endHeight : ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.topMargin = endTop;
        dynamicIsland.setLayoutParams(lp);
        if (islandHost != null) {
            FrameLayout.LayoutParams hostLp = (FrameLayout.LayoutParams) islandHost.getLayoutParams();
            if (hostLp != null) {
                hostLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                hostLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                islandHost.setLayoutParams(hostLp);
            }
        }
    }

    /** Swipe on the island: next/previous notification when there are several, else next update. */
    private void cycleIslandBySwipe(int delta) {
        if ("notification".equals(islandKind) && DynamicIslandService.cycleNotification(delta)) {
            restartIslandCollapse();
            renderDynamicIsland();
            return;
        }
        islandCycle = Math.floorMod(islandCycle + delta, 1_000_000);
        islandCycleDirty = true;
        restartIslandCollapse();
        renderDynamicIsland();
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
        animateIslandLayout();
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
        if (qcMorphActive) {
            dynamicIsland.setVisibility(qcOpenPhase ? View.GONE : View.VISIBLE);
            if (dynamicIslandRestore != null) dynamicIslandRestore.setVisibility(View.GONE);
            return;
        }
        boolean hidden = isIslandHidden() || movieMode;
        dynamicIsland.setVisibility(hidden ? View.GONE : View.VISIBLE);
        if (!hidden) dynamicIsland.setAlpha(1f);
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

        if ("recording".equals(islandKind)) {
            setIconIfChanged(dynamicIslandIcon, R.drawable.ic_record);
            dynamicIslandIcon.setColorFilter(0xFFFF6B6B);
            setTextIfChanged(dynamicIslandTitle, "Screen recording");
            String recDetail = ScreenRecordService.elapsedLabel() + " · "
                    + ScreenRecordService.audioLabel(ScreenRecordService.audioMode());
            setTextIfChanged(dynamicIslandDetail, islandExpanded
                    ? appendStatus(recDetail, batteryStatus) : recDetail);
        } else if ("timer".equals(islandKind)) {
            setIconIfChanged(dynamicIslandIcon, R.drawable.ic_timer);
            dynamicIslandIcon.setColorFilter(NovaTheme.ACCENT);
            setTextIfChanged(dynamicIslandTitle, state.timerLabel);
            String timerDetail = !TextUtils.isEmpty(state.pomodoroLabel)
                    ? state.pomodoroLabel + (state.timerRunning ? "" : " · paused")
                    : (state.timerRunning ? "Timer running" : "Timer paused");
            String compactTimerDetail = !TextUtils.isEmpty(state.pomodoroLabel)
                    ? ((state.pomodoroLabel.startsWith("Break") ? "Break" : "Focus")
                            + (state.timerRunning ? "" : " · paused"))
                    : (state.timerRunning ? "Running" : "Paused");
            setTextIfChanged(dynamicIslandDetail, islandExpanded
                    ? appendStatus(timerDetail, batteryStatus) : compactTimerDetail);
        } else if ("music".equals(islandKind)) {
            setIconIfChanged(dynamicIslandIcon, shownPlaying ? R.drawable.ic_note : R.drawable.ic_pause);
            dynamicIslandIcon.setColorFilter(0xFFFFCB66);
            setTextIfChanged(dynamicIslandTitle, state.musicTitle);
            String detail = state.musicDetail;
            String line = (shownPlaying ? "Now playing" : "Paused")
                    + (TextUtils.isEmpty(detail) ? "" : " · " + detail);
            // Music detail: no battery/charging suffix (per scope decision).
            setTextIfChanged(dynamicIslandDetail, line);
            islandPackage = state.musicPackage;
            artToShow = state.musicArt;
            String heroLine = !TextUtils.isEmpty(state.musicLyrics) ? state.musicLyrics
                    : !TextUtils.isEmpty(state.musicMeta) ? state.musicMeta : state.musicDetail;
            setTextIfChanged(dynamicIslandHeroTitle, state.musicTitle);
            String oldPrev = tagText(dynamicIslandHeroPrev);
            String oldNext = tagText(dynamicIslandHeroNext);
            String oldCur = tagText(dynamicIslandHeroLine);
            boolean unchanged = oldCur.equals(heroLine)
                    && oldPrev.equals(state.musicPrevLyrics)
                    && oldNext.equals(state.musicNextLyrics);
            boolean forward = !TextUtils.isEmpty(oldNext) && heroLine.equals(oldNext);
            boolean backward = !TextUtils.isEmpty(oldPrev) && heroLine.equals(oldPrev);
            if (unchanged) {
                // Same lines (routine poll render): leave any roll running.
            } else if ((forward || backward)
                    && android.animation.ValueAnimator.areAnimatorsEnabled()
                    && dynamicIslandHeroLine.getHeight() > 0) {
                rollHeroLyrics(forward, state.musicPrevLyrics, heroLine, state.musicNextLyrics);
            } else {
                cancelHeroRoll();
                setTextWithFade(dynamicIslandHeroPrev, state.musicPrevLyrics);
                setTextWithFade(dynamicIslandHeroLine, heroLine);
                setTextWithFade(dynamicIslandHeroNext, state.musicNextLyrics);
            }
        } else if ("charging".equals(islandKind)) {
            setIconIfChanged(dynamicIslandIcon, R.drawable.ic_bolt);
            dynamicIslandIcon.setColorFilter(0xFF6FD39B);
            setTextIfChanged(dynamicIslandTitle, "Charging");
            setTextIfChanged(dynamicIslandDetail, batteryPercent >= 0 ? batteryPercent + "% · plugged in" : "Power connected");
        } else if ("notification".equals(islandKind)) {
            setIconIfChanged(dynamicIslandIcon, R.drawable.ic_bell);
            dynamicIslandIcon.setColorFilter(0xFFC9B79C);
            setTextIfChanged(dynamicIslandTitle, state.notificationTitle);
            String detail = TextUtils.isEmpty(state.notificationDetail) ? "New notification" : state.notificationDetail;
            if (state.notificationCount > 1) detail += " · " + state.notificationCount + " notifications";
            setTextIfChanged(dynamicIslandDetail, islandExpanded
                    ? appendStatus(detail, batteryStatus) : detail);
            islandPackage = state.notificationPackage;
        } else {
            setIconIfChanged(dynamicIslandIcon, batteryPercent >= 0 ? R.drawable.ic_battery : R.drawable.ic_sparkle);
            dynamicIslandIcon.setColorFilter(0xFFFFCB66);
            setTextIfChanged(dynamicIslandTitle, batteryPercent >= 0 ? "Battery" : "NOVA");
            setTextIfChanged(dynamicIslandDetail, batteryPercent >= 0 ? batteryPercent + "%" + (charging ? " · charging" : " remaining") : "Tap for live updates");
        }

        applyIslandArt(artToShow);

        if (dynamicIslandControls != null) {
            boolean music = "music".equals(islandKind);
            dynamicIslandControls.setVisibility(islandExpanded ? View.VISIBLE : View.GONE);
            if (dynamicIslandPrev != null) dynamicIslandPrev.setVisibility(music ? View.VISIBLE : View.GONE);
            if (dynamicIslandNext != null) dynamicIslandNext.setVisibility(music ? View.VISIBLE : View.GONE);
            int extraVis = music ? View.GONE : View.VISIBLE;
            if (dynamicIslandOpenBtn != null) dynamicIslandOpenBtn.setVisibility(extraVis);
            if (dynamicIslandCycleBtn != null) dynamicIslandCycleBtn.setVisibility(extraVis);
            if (dynamicIslandQuickBtn != null) dynamicIslandQuickBtn.setVisibility(extraVis);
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
            if (dynamicIslandStop != null) {
                dynamicIslandStop.setVisibility(
                        timer || "recording".equals(islandKind) ? View.VISIBLE : View.GONE);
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
                animateIslandLayout();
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
        syncHeroSpin(islandExpanded && "music".equals(islandKind) && shownPlaying);
        scheduleIslandMerge();
    }

    /** Applies cover art exactly once per change (no per-render visibility churn). */

    /** Dominant colour of the art (saturation-weighted 4-bit histogram). */
    private int dominantColor(android.graphics.Bitmap art) {
        try {
            android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(
                    art, 24, 24, true);
            int w = small.getWidth();
            int h = small.getHeight();
            int[] px = new int[w * h];
            small.getPixels(px, 0, w, 0, 0, w, h);
            if (small != art) small.recycle();
            java.util.HashMap<Integer, long[]> buckets = new java.util.HashMap<>();
            for (int p : px) {
                int r = (p >> 16) & 0xFF;
                int g = (p >> 8) & 0xFF;
                int b = p & 0xFF;
                int mx = Math.max(r, Math.max(g, b));
                int mn = Math.min(r, Math.min(g, b));
                float sat = mx == 0 ? 0f : (mx - mn) / (float) mx;
                float lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f;
                if (lum < 0.04f) continue;
                int key = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
                long[] acc = buckets.get(key);
                if (acc == null) {
                    acc = new long[4];
                    buckets.put(key, acc);
                }
                int weight = (int) (30 + sat * 170);
                acc[0] += (long) r * weight;
                acc[1] += (long) g * weight;
                acc[2] += (long) b * weight;
                acc[3] += weight;
            }
            long[] best = null;
            for (long[] acc : buckets.values()) {
                if (best == null || acc[3] > best[3]) best = acc;
            }
            if (best == null || best[3] == 0) return 0xFF808080;
            int r = (int) (best[0] / best[3]);
            int g = (int) (best[1] / best[3]);
            int b = (int) (best[2] / best[3]);
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        } catch (RuntimeException ignored) {
            return 0xFF808080;
        }
    }

    /** Fades the island tint layer to the art's dominant colour (or clear). */
    private void applyAdaptiveTint(android.graphics.Bitmap art) {
        int top = 0;
        int bottom = 0;
        if (art != null) {
            int dom = dominantColor(art);
            top = (dom & 0x00FFFFFF) | 0x59000000;
            bottom = (dom & 0x00FFFFFF) | 0x33000000;
        }
        if (top == adaptiveTop && bottom == adaptiveBottom) return;
        if (adaptiveAnimator != null) adaptiveAnimator.cancel();
        final int fromTop = adaptiveTop;
        final int fromBottom = adaptiveBottom;
        final int toTop = top;
        final int toBottom = bottom;
        adaptiveAnimator = ValueAnimator.ofFloat(0f, 1f);
        adaptiveAnimator.setDuration(600L);
        adaptiveAnimator.addUpdateListener(a -> {
            float f = (Float) a.getAnimatedValue();
            adaptiveTop = (Integer) new android.animation.ArgbEvaluator().evaluate(f, fromTop, toTop);
            adaptiveBottom = (Integer) new android.animation.ArgbEvaluator().evaluate(
                    f, fromBottom, toBottom);
            if (adaptiveTint != null) {
                adaptiveTint.setColors(new int[]{adaptiveTop, adaptiveBottom});
            }
        });
        adaptiveAnimator.start();
    }
    private void applyIslandArt(android.graphics.Bitmap art) {
        if (art == lastShownArt) return;
        lastShownArt = art;
        applyAdaptiveTint(art);
        if (dynamicIslandArt != null && art != null) {
            dynamicIslandArt.setImageBitmap(art);
        }
        if (dynamicIslandHeroArt != null && art != null) {
            dynamicIslandHeroArt.setImageBitmap(art);
        }
        morphArtSwap(art != null);
    }

    /** Cross-fades the pill icon into the pill art and the hero placeholder
     *  into the disc (the icon slides down as the replacement fades in)
     *  instead of swapping them instantly. */
    private void morphArtSwap(boolean showArt) {
        int gen = ++artMorphGen;
        View icon = dynamicIslandIcon;
        View art = dynamicIslandArt;
        View heroIcon = dynamicIslandHeroIcon;
        View heroArt = dynamicIslandHeroArt;
        View dot = dynamicIslandHeroDot;
        if (icon != null) {
            icon.setAlpha(showArt ? 1f : 0f);
            icon.setTranslationY(0f);
            icon.setVisibility(View.VISIBLE);
            icon.animate().cancel();
        }
        if (art != null) {
            art.setAlpha(showArt ? 0f : 1f);
            art.setTranslationY(0f);
            art.setVisibility(View.VISIBLE);
            art.animate().cancel();
        }
        if (heroIcon != null) {
            heroIcon.setAlpha(showArt ? 1f : 0f);
            heroIcon.setTranslationY(0f);
            heroIcon.setVisibility(View.VISIBLE);
            heroIcon.animate().cancel();
        }
        if (heroArt != null) {
            heroArt.setAlpha(showArt ? 0f : 1f);
            heroArt.setTranslationY(0f);
            heroArt.setVisibility(View.VISIBLE);
            heroArt.animate().cancel();
        }
        if (icon != null && showArt) {
            icon.animate().alpha(0f).translationY(dp(6)).setDuration(260L).start();
        }
        if (icon != null && !showArt) {
            icon.animate().alpha(1f).setDuration(260L).start();
        }
        if (art != null && showArt) {
            art.animate().alpha(1f).setDuration(260L).start();
        }
        if (art != null && !showArt) {
            art.animate().alpha(0f).setDuration(260L).start();
        }
        if (heroIcon != null && showArt) {
            heroIcon.animate().alpha(0f).setDuration(260L).start();
        }
        if (heroIcon != null && !showArt) {
            heroIcon.animate().alpha(1f).setDuration(260L).start();
        }
        if (heroArt != null && showArt) {
            heroArt.animate().alpha(1f).setDuration(260L).start();
        }
        if (heroArt != null && !showArt) {
            heroArt.animate().alpha(0f).setDuration(260L).start();
        }
        final Runnable settle = new Runnable() {
            @Override public void run() {
                if (gen != artMorphGen) return;
                if (icon != null) icon.setVisibility(showArt ? View.GONE : View.VISIBLE);
                if (art != null) art.setVisibility(showArt ? View.VISIBLE : View.GONE);
                if (heroIcon != null) heroIcon.setVisibility(showArt ? View.GONE : View.VISIBLE);
                if (heroArt != null) heroArt.setVisibility(showArt ? View.VISIBLE : View.GONE);
                if (dot != null) dot.setVisibility(showArt ? View.VISIBLE : View.GONE);
            }
        };
        main.postDelayed(settle, 300L);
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
        addSettingsOption(content, "Three-button bar", "Default",
                !"buttons".equals(style) && !"gestures".equals(style), () -> {
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit().putString("style", "buttons3").apply();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });
        addSettingsOption(content, "Four-button bar", "",
                "buttons".equals(style), () -> {
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit().putString("style", "buttons").apply();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });
        addSettingsOption(content, "Gesture navigation", "",
                "gestures".equals(style), () -> {
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit().putString("style", "gestures").apply();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });
        long autoHide = getSharedPreferences("nova-navigation", MODE_PRIVATE)
                .getLong("autohide_ms", 8000L);
        addSettingsOption(content, "Navigation auto-hide",
                autoHide <= 0 ? "Off" : (autoHide / 1000) + " seconds",
                false, () -> {
                    long next = autoHide <= 0 ? 5000L : autoHide >= 10000L ? 0L : autoHide + 3000L;
                    if (next > 10000L) next = 0L;
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit()
                            .putLong("autohide_ms", next).apply();
                    rebuildSettings();
                });
        String side = getSharedPreferences("nova-navigation", MODE_PRIVATE)
                .getString("nav_side", "right");
        addSettingsOption(content, "Landscape navigation side",
                "right".equals(side) ? "Right" : "Left",
                false, () -> {
                    String next = "right".equals(side) ? "left" : "right";
                    getSharedPreferences("nova-navigation", MODE_PRIVATE).edit()
                            .putString("nav_side", next).apply();
                    rebuildSettings();
                });
        boolean kbCollapse = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("island_keyboard_collapse", true);
        addSettingsOption(content, "Island while typing",
                "",
                kbCollapse, () -> {
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                            .putBoolean("island_keyboard_collapse", !kbCollapse).apply();
                    rebuildSettings();
                });
        addSettingsOption(content, "Set up NOVA navigation", isNavEnabled()
                        ? "Enabled" : "Off",
                false, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                });

        boolean keepAwake = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("keep_awake", false);
        addSettingsOption(content, "Keep screen awake",
                "",
                keepAwake, () -> {
                    boolean next = !getSharedPreferences("nova_launcher", MODE_PRIVATE)
                            .getBoolean("keep_awake", false);
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                            .putBoolean("keep_awake", next).apply();
                    applyKeepAwake();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });

        boolean saverOn = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("screensaver_on", true);
        addSettingsOption(content, "Screensaver", "Clock after 10 idle minutes",
                saverOn, () -> {
                    boolean next = !getSharedPreferences("nova_launcher", MODE_PRIVATE)
                            .getBoolean("screensaver_on", true);
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit()
                            .putBoolean("screensaver_on", next).apply();
                    if (!next) hideScreensaver();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });

        addSettingsOption(content, "Updates", NovaUpdater.stateSubtitle(this),
                false, () -> {
                    if (NovaUpdater.isReady(this)) {
                        NovaUpdater.openInstaller(this);
                    } else if (!NovaUpdater.isBusy()) {
                        NovaUpdater.check(this, true);
                        rebuildSettings();
                    }
                });

        content.addView(settingsSection("BACKGROUND"));
        boolean keepAlive = getSharedPreferences(NavGuardService.PREFS, MODE_PRIVATE)
                .getBoolean(NavGuardService.KEY_KEEP_ALIVE, true);
        addSettingsOption(content, "Keep NOVA alive",
                "",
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
        addSettingsOption(content, "Movie mode", "", false, () -> {
            if (dialogRef[0] != null) dialogRef[0].dismiss();
            openMoviePicker();
        });

        content.addView(settingsSection("DYNAMIC ISLAND"));
        boolean overlayOn = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false);
        boolean canOverlay = Settings.canDrawOverlays(this);
        addSettingsOption(content, "Dynamic Island over other apps",
                !canOverlay ? "Permission needed" : "",
                overlayOn && canOverlay, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    if (!Settings.canDrawOverlays(this)) {
                        // Save the wish, then send the user to grant the permission;
                        // onResume starts the island once permission is granted.
                        getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                                .edit().putBoolean(IslandOverlayService.KEY_OVERLAY_ON, true).apply();
                        openOverlayPermission();
                        return;
                    }
                    if (overlayOn) {
                        getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                                .edit().putBoolean(IslandOverlayService.KEY_OVERLAY_ON, false).apply();
                        IslandOverlayService.stop(this);
                        IslandKeepAliveJobService.cancel(this);
                    } else {
                        getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                                .edit().putBoolean(IslandOverlayService.KEY_OVERLAY_ON, true).apply();
                        IslandOverlayService.start(this);
                    }
                    rebuildSettings();
                });
        addSettingsOption(content, "Display over other apps",
                canOverlay ? "Allowed" : "Not allowed",
                canOverlay, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openOverlayPermission();
                });
        boolean ignoringBattery = isIgnoringBatteryOptimizations();
        addSettingsOption(content, "Auto-start & keep alive",
                "",
                ignoringBattery, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openAutoStartSettings();
                });
        boolean notificationAccess = isNotificationAccessEnabled();
        addSettingsOption(content, "Notification and music access",
                notificationAccess ? "Allowed" : "Off",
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
                novaDefault ? "On" : novaEnabled ? "Installed" : "",
                novaDefault, () -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    openSettings(Settings.ACTION_INPUT_METHOD_SETTINGS);
                });
        boolean micGranted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        addSettingsOption(content, "Keyboard voice typing",
                micGranted ? "Allowed" : "",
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
                    }
                });

        content.addView(settingsSection("APP DRAWER"));
        boolean showAppNames = getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("show_app_names", true);
        addSettingsOption(content, "Icons with app names", "",
                showAppNames, () -> {
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit().putBoolean("show_app_names", true).apply();
                    if (adapter != null) adapter.notifyDataSetChanged();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });
        addSettingsOption(content, "Icons only", "",
                !showAppNames, () -> {
                    getSharedPreferences("nova_launcher", MODE_PRIVATE).edit().putBoolean("show_app_names", false).apply();
                    if (adapter != null) adapter.notifyDataSetChanged();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    rebuildSettings();
                });
        boolean homeIcons = getSharedPreferences("nova_launcher", MODE_PRIVATE)
                .getBoolean("home_icons", false);
        addSettingsOption(content, "Home icons grid",
                "",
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
        boolean solidOn = getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("solid_surfaces", false);
        addSettingsOption(content, "Solid surfaces", "", solidOn, () -> {
            boolean next = !getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("solid_surfaces", false);
            getSharedPreferences("nova_launcher", MODE_PRIVATE).edit().putBoolean("solid_surfaces", next).apply();
            NovaTheme.refresh(this);
            rebuildSettings();
        });
        boolean landscapeOn = getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("lock_landscape", false);
        addSettingsOption(content, "Lock NOVA to landscape", "",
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
            "Keyboard voice typing", "Home icons grid", "Lock NOVA to landscape", "Solid surfaces",
            "Screensaver"));
    /** Rows that only report a permission or system state: the switch must not flip before it is real. */
    private static final java.util.Set<String> STATUS_ROWS = new java.util.HashSet<>(java.util.Arrays.asList(
            "Display over other apps", "Auto-start & keep alive", "Notification and music access",
            "NOVA Keys keyboard", "Keyboard voice typing"));
    private static final java.util.Set<String> CHOICE_ROWS = new java.util.HashSet<>(java.util.Arrays.asList(
            "Four-button bar", "Gesture navigation", "Icons with app names", "Icons only"));

    private void buildSettingsOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(NovaTheme.BG); // matte: lists sit on solid graphite, glass is for floating layers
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
        title.setTypeface(NovaType.strong());
        titles.addView(title);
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
        overlay.setAlpha(0f);
        overlay.animate().alpha(1f).setDuration(200L).start();
        for (int i = 0; i < settingsList.getChildCount(); i++) {
            View row = settingsList.getChildAt(i);
            row.setAlpha(0f);
            row.animate().alpha(1f).setStartDelay(60L + Math.min(i, 14) * 24L)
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
        overlay.animate().cancel();
        overlay.animate().alpha(0f).setDuration(160L)
                .withEndAction(() -> { if (contentFrame != null) contentFrame.removeView(overlay); })
                .start();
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
        label.setTextColor(DIM);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setTypeface(NovaType.medium());
        label.setPadding(dp(6), dp(22), dp(6), dp(8));
        return label;
    }

    private void addSettingsOption(LinearLayout parent, String title, String detail, boolean selected, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(14), dp(13));
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(0xFF181A1E);
        fill.setCornerRadius(dp(16));
        row.setBackground(fill);
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextColor(TEXT);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTypeface(NovaType.strong());
        TextView description = new TextView(this);
        description.setText(detail);
        description.setVisibility(TextUtils.isEmpty(detail) ? View.GONE : View.VISIBLE);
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

    // ---- island <-> Quick Controls morph ----

    private void qcSnapshot() {
        if (dynamicIsland == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dynamicIsland.getLayoutParams();
        qcSavedMerged = islandMerged;
        qcSavedExpanded = islandExpanded;
        qcSavedW = dynamicIsland.getWidth();
        qcSavedH = dynamicIsland.getHeight();
        qcSavedTop = lp != null ? lp.topMargin : cutoutTop() + dp(6);
    }

    private void qcCancelTimers() {
        main.removeCallbacks(collapseIsland);
        main.removeCallbacks(mergeIsland);
        mergePending = false;
    }

    private android.graphics.Rect qcSheetEstimate() {
        android.content.SharedPreferences prefs =
                getSharedPreferences(QuickControls.PREFS, MODE_PRIVATE);
        boolean land = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int w = prefs.getInt("qc_sheet_w", 0);
        int h = prefs.getInt("qc_sheet_h", 0);
        if (prefs.getBoolean("qc_sheet_land", !land) == land && w > 0 && h > 0) {
            int l = prefs.getInt("qc_sheet_l", 0);
            int t = prefs.getInt("qc_sheet_t", 0);
            return new android.graphics.Rect(l, t, l + w, t + h);
        }
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int top = cutoutTop() + dp(6);
        if (land) {
            int cw = Math.max(dp(300), Math.min(dp(460), screenW - dp(36)));
            int left = (screenW - cw) / 2;
            return new android.graphics.Rect(left, top, left + cw, top + dp(360));
        }
        return new android.graphics.Rect(dp(12), top, screenW - dp(12), top + dp(430));
    }

    private void qcComputeSheetTopMargin() {
        if (islandHost == null) return;
        int[] loc = new int[2];
        islandHost.getLocationOnScreen(loc);
        qcSheetTopMargin = qcSheet.top - loc[1];
    }

    private void qcPinHostForScrub() {
        if (islandHost == null) return;
        FrameLayout.LayoutParams hostLp = (FrameLayout.LayoutParams) islandHost.getLayoutParams();
        if (hostLp == null) return;
        hostLp.width = Math.max(qcSavedW, qcSheet.width());
        hostLp.height = Math.max(qcSavedTop + qcSavedH, qcSheetTopMargin + qcSheet.height());
        islandHost.setLayoutParams(hostLp);
    }

    private FrameLayout.LayoutParams qcLp() {
        return dynamicIsland == null ? null
                : (FrameLayout.LayoutParams) dynamicIsland.getLayoutParams();
    }

    private void qcApplyScrub(float p) {
        FrameLayout.LayoutParams lp = qcLp();
        if (lp == null) return;
        lp.width = qcSavedW + Math.round((qcSheet.width() - qcSavedW) * p);
        lp.height = qcSavedH + Math.round((qcSheet.height() - qcSavedH) * p);
        lp.topMargin = qcSavedTop + Math.round((qcSheetTopMargin - qcSavedTop) * p);
        dynamicIsland.setLayoutParams(lp);
        if (dynamicIslandLabels != null) {
            dynamicIslandLabels.setAlpha(qcSavedMerged ? 0f : 1f - p);
        }
        if (dynamicIslandIcon != null) dynamicIslandIcon.setAlpha(1f - p);
    }

    private void qcMorphToSheet(long dur, Runnable done) {
        FrameLayout.LayoutParams lp = qcLp();
        if (lp == null) {
            if (done != null) done.run();
            return;
        }
        final int generation = ++islandAnimGeneration;
        if (islandLayoutAnimator != null) islandLayoutAnimator.cancel();
        applyExpandedRows(false);
        final int startW = lp.width > 0 ? lp.width : Math.max(qcSavedW, dynamicIsland.getWidth());
        final int startH = lp.height > 0 ? lp.height : Math.max(qcSavedH, dynamicIsland.getHeight());
        final int startTop = lp.topMargin;
        final float startAlpha = dynamicIslandLabels != null ? dynamicIslandLabels.getAlpha() : 0f;
        lp.width = startW;
        lp.height = startH;
        dynamicIsland.setLayoutParams(lp);
        islandLayoutAnimator = ValueAnimator.ofFloat(0f, 1f);
        islandLayoutAnimator.setDuration(dur);
        islandLayoutAnimator.setInterpolator(new SpringInterpolator(1f, dur));
        islandLayoutAnimator.addUpdateListener(a -> {
            float f = (Float) a.getAnimatedValue();
            lp.width = startW + Math.round((qcSheet.width() - startW) * f);
            lp.height = startH + Math.round((qcSheet.height() - startH) * f);
            lp.topMargin = startTop + Math.round((qcSheetTopMargin - startTop) * f);
            dynamicIsland.setLayoutParams(lp);
            if (dynamicIslandLabels != null) {
                dynamicIslandLabels.setAlpha(startAlpha * (1f - f));
            }
            if (dynamicIslandIcon != null) dynamicIslandIcon.setAlpha(1f - f);
        });
        islandLayoutAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation != islandAnimGeneration) return;
                islandLayoutAnimator = null;
                if (done != null) done.run();
            }
        });
        islandLayoutAnimator.start();
    }

    private void qcFadeIslandOut() {
        if (dynamicIsland == null) return;
        dynamicIsland.animate().cancel();
        final int gen = ++qcPhaseGen;
        dynamicIsland.animate().alpha(0f).setDuration(150L).withEndAction(() -> {
            if (gen != qcPhaseGen) return;
            qcOpenPhase = true;
            dynamicIsland.setVisibility(View.GONE);
            dynamicIsland.setAlpha(1f);
        }).start();
    }

    private void qcRevealScrub(float p) {
        if (dynamicIsland == null) return;
        FrameLayout.LayoutParams lp = qcLp();
        if (lp == null) return;
        if (qcSpringbackPending) {
            qcSpringbackPending = false;
            qcPhaseGen++;
            dynamicIsland.animate().cancel();
        }
        if (!qcRevealed) {
            qcRevealed = true;
            qcPhaseGen++;
            qcOpenPhase = false;
            dynamicIsland.animate().cancel();
            lp.width = qcSheet.width();
            lp.height = qcSheet.height();
            lp.topMargin = qcSheetTopMargin;
            dynamicIsland.setLayoutParams(lp);
            dynamicIsland.setAlpha(0f);
            dynamicIsland.setVisibility(View.VISIBLE);
            if (dynamicIslandLabels != null) dynamicIslandLabels.setAlpha(0f);
            qcPinHostForScrub();
        }
        dynamicIsland.setAlpha(Math.min(1f, p * 1.4f));
        lp.width = qcSheet.width() + Math.round((qcSavedW - qcSheet.width()) * p);
        lp.height = qcSheet.height() + Math.round((qcSavedH - qcSheet.height()) * p);
        lp.topMargin = qcSheetTopMargin + Math.round((qcSavedTop - qcSheetTopMargin) * p);
        dynamicIsland.setLayoutParams(lp);
    }

    private void qcHideIslandAgain() {
        if (dynamicIsland == null) return;
        dynamicIsland.animate().cancel();
        qcSpringbackPending = true;
        final int gen = ++qcPhaseGen;
        dynamicIsland.animate().alpha(0f).setDuration(120L).withEndAction(() -> {
            if (gen != qcPhaseGen) return;
            qcSpringbackPending = false;
            qcOpenPhase = true;
            qcRevealed = false;
            dynamicIsland.setVisibility(View.GONE);
            dynamicIsland.setAlpha(1f);
        }).start();
    }

    private void qcLandedClosed() {
        qcPhaseGen++;
        qcSpringbackPending = false;
        qcMorphActive = false;
        qcTargetDrawer = false;
        qcTargetTools = false;
        qcOpenPhase = false;
        qcRevealed = false;
        if (dynamicIsland == null) return;
        dynamicIsland.animate().cancel();
        dynamicIsland.setAlpha(1f);
        if (dynamicIslandIcon != null) dynamicIslandIcon.setAlpha(1f);
        if (isIslandHidden() || movieMode) {
            dynamicIsland.setVisibility(View.GONE);
            return;
        }
        dynamicIsland.setVisibility(View.VISIBLE);
        animateIslandLayout();
        if (qcSavedExpanded) restartIslandCollapse();
        else if (!qcSavedMerged) scheduleIslandMerge();
        main.post(() -> renderDynamicIsland());
    }

    private void openQcFromIsland() {
        if (quickControls == null || quickControls.isOpen()) return;
        if (isIslandHidden() || movieMode || dynamicIsland == null
                || dynamicIsland.getVisibility() != View.VISIBLE) {
            quickControls.open();
            return;
        }
        boolean wasScrub = qcScrubbing;
        qcScrubbing = false;
        if (!wasScrub && !qcMorphActive) qcSnapshot();
        qcCancelTimers();
        qcMorphActive = true;
        qcOpenPhase = false;
        qcRevealed = false;
        final float p = qcScrubProgress;
        qcScrubProgress = 0f;
        quickControls.openMorphPrepare(() -> {
            android.graphics.Rect r = quickControls.sheetRectNow();
            if (r.width() <= 0 || r.height() <= 0) {
                qcMorphActive = false;
                quickControls.open();
                return;
            }
            qcSheet.set(r);
            qcComputeSheetTopMargin();
            qcPinHostForScrub();
            long dur = Math.max(90L, Math.round((1f - Math.min(1f, p)) * 270L));
            qcMorphToSheet(dur, () -> quickControls.showCardCrossfade(150L));
        });
    }

    private void openPanel() {
        if (quickControls == null || quickControls.isOpen()) return;
        if (dynamicIsland != null && dynamicIsland.getVisibility() == View.VISIBLE
                && !isIslandHidden() && !movieMode) {
            openQcFromIsland();
        } else {
            quickControls.open();
        }
    }

    private void closePanel() {
        if (quickControls != null) quickControls.close();
    }

    /** Applies the NOVA battery-saver profile to animations and the wallpaper glow. */
    private void applyPowerState() {
        boolean saver = QuickControls.batterySaver(this);
        Motion.setPowerSaver(saver);
        if (glowWallpaper != null) glowWallpaper.setActive(!saver);
    }

    /** Fade a hidden view in instead of popping it. Already-visible views are left alone. */
    private void reveal(View view) {
        if (view == null || view.getVisibility() == View.VISIBLE) return;
        view.setAlpha(0f);
        view.setVisibility(View.VISIBLE);
        view.animate().alpha(1f).setDuration(160L).start();
    }

    /** Swipe down on the header/search area, or on the list when it is already at the top, opens the panel. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        lastUserTouchMs = System.currentTimeMillis();
        if (screensaverShowing) {
            hideScreensaver();
            return true;
        }
        if (quickControls != null && quickControls.onDispatchTouch(ev)) {
            if (ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
                MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            return true;
        }
        if (quickControls == null || !quickControls.isOpen()) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    int[] loc = new int[2];
                    listView.getLocationOnScreen(loc);
                    boolean inList = ev.getRawY() >= loc[1];
                    boolean atTop = listView.getChildCount() == 0
                            || (listView.getFirstVisiblePosition() == 0 && listView.getChildAt(0).getTop() >= 0);
                    downY = ev.getRawY();
                    // Touches starting on the island belong to the island's own
                    // drag-to-controls morph, never to this header gesture
                    // (the synthetic CANCEL below would spring it back closed).
                    boolean onIsland = false;
                    if (dynamicIsland != null
                            && dynamicIsland.getVisibility() == View.VISIBLE
                            && dynamicIsland.getWidth() > 0 && dynamicIsland.getHeight() > 0) {
                        int[] iloc = new int[2];
                        dynamicIsland.getLocationOnScreen(iloc);
                        onIsland = ev.getRawX() >= iloc[0]
                                && ev.getRawX() <= iloc[0] + dynamicIsland.getWidth()
                                && ev.getRawY() >= iloc[1]
                                && ev.getRawY() <= iloc[1] + dynamicIsland.getHeight();
                    }
                    trackSwipe = !onIsland && (!inList || atTop);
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

    /** Shown while NOVA Keys is enabled but another IME is selected (the
     *  system then shows no keyboard at all, e.g. the GMS autofill proxy). */
    private void updateImePrompt() {
        if (imePrompt == null) return;
        String id = getPackageName() + "/.NovaImeService";
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_INPUT_METHODS);
        String current = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean enabledHere = enabled != null && enabled.contains(id);
        imePrompt.setVisibility(enabledHere && !id.equals(current) ? View.VISIBLE : View.GONE);
    }

    private boolean isNavEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(getPackageName() + "/") && enabled.contains("NavService");
    }

    // ---- panel actions ----

    private void requestWriteSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException ex) {
            openSettings(Settings.ACTION_SETTINGS);
        }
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
                row.setAlpha(1f);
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

