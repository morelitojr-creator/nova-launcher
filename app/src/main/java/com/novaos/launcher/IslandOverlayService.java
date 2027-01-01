package com.novaos.launcher;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.SensorManager;
import android.hardware.SensorEventListener;
import android.hardware.SensorEvent;
import android.hardware.Sensor;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.net.Uri;
import android.widget.ProgressBar;
import android.media.AudioManager;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraAccessException;
import android.content.res.Configuration;
import android.net.wifi.WifiManager;
import android.bluetooth.BluetoothAdapter;

import java.util.ArrayList;

/**
 * Optional Dynamic Island that floats over other apps.
 * Started/stopped from NOVA Settings; keep-alive is handled by START_STICKY,
 * a watchdog that re-attaches the window, and the boot receiver.
 * Battery/charging works on its own; notification/music data comes from
 * {@link DynamicIslandService} when notification access is granted.
 */
public final class IslandOverlayService extends Service {
    public static final String PREFS = "nova_launcher";
    public static final String KEY_OVERLAY_ON = "island_overlay_on";

    private static volatile boolean homeVisible;
    private static volatile boolean running;
    private static volatile boolean movieMode;
    static volatile IslandOverlayService instance;

    private WindowManager wm;
    private FrameLayout islandHost;
    private FrameLayout.LayoutParams islandChildLp;
    private LinearLayout island;
    private ImageView islandIcon;
    private LinearLayout islandFavRow;
    private final java.util.LinkedHashMap<String, LinearLayout> qcFavRoots = new java.util.LinkedHashMap<>();
    private String qcFavKey = "";
    private LinearLayout islandLabels;
    private TextView islandTitle, islandDetail;
    private ImageView islandArt;
    private LinearLayout islandControls;
    private LinearLayout islandNavRow;
    private ImageView islandPlayPause, islandPrev, islandNext, islandStop;
    private ImageView islandOpenBtn, islandCycleBtn, islandQuickBtn;
    private ImageView islandReply, islandDismiss;
    private LinearLayout islandReplyRow;
    private EditText islandReplyText;
    private LinearLayout islandSeekRow;
    private SeekBar islandSeek;
    private LinearLayout islandCustomRow;
    private LinearLayout islandRecRow;
    private LinearLayout islandTabRow;
    private TextView tabStateView;
    private TextView tabCodeView;
    private TextView tabStatsView;
    private LinearLayout islandTileRow;
    private TextView tileTitleView;
    private TextView tileDetailView;
    private TextView tileActionView;
    private TextView tileSettingsView;
    private LinearLayout islandBattRow;
    private TextView battPctView;
    private TextView battStateView;
    private TextView islandRecTimer;
    private ImageView islandRecDot;
    private ImageView islandRecPause;
    private android.widget.ScrollView qcSection;
    private LinearLayout qcTilesBox;
    private SeekBar qcBrightnessBar;
    private LinearLayout qcVolumeRow;
    private SeekBar qcVolumeBar;
    private TextView qcMoreBtn;
    private boolean qcInlineMore;
    private boolean qcInlineShown;
    private boolean qcSliderDragging;
    private String qcOrderKey;
    private final java.util.Map<String, LinearLayout> qcTileRoots = new java.util.HashMap<>();
    private final java.util.Set<String> qcBusy = new java.util.LinkedHashSet<>();
    private CameraManager qcCam;
    private String qcTorchId;
    private volatile boolean qcTorchOn;
    private final CameraManager.TorchCallback qcTorchCb = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String id, boolean enabled) {
            if (id != null && id.equals(qcTorchId)) {
                qcTorchOn = enabled;
                if (islandExpanded) refreshQcTiles();
            }
        }
    };
    private android.widget.HorizontalScrollView islandCustomScroll;
    private android.widget.FrameLayout islandCustomWrap;
    private LinearLayout islandMusicRow;
    private LinearLayout islandMainRow;
    private ChargingWaveView chargingWave;
    private ChargingWaterDrawable chargingWater;
    private ImageView islandHeroArt, islandHeroIcon;
    private TextView islandHeroTitle, islandHeroLine;
    private TextView islandHeroPrev, islandHeroNext;
    private View islandHeroDot;
    private GradientDrawable adaptiveTint;
    private ChargeRingDrawable chargingGlow;
    private ValueAnimator chargingPulse;
    private ValueAnimator adaptiveAnimator;
    private int adaptiveTop;
    private int adaptiveBottom;
    private android.animation.ObjectAnimator heroSpinAnimator;
    private boolean heroSpinning;
    private LinearLayout islandHeroLyrics;
    private int heroRollGen;
    private View[] islandEqBars;
    private ValueAnimator islandEqAnimator;
    private boolean islandEqRunning;
    private android.media.audiofx.Visualizer eqVisualizer;
    private byte[] eqFftBytes;
    private byte[] eqWaveBytes;
    private final float[] eqLevels = {0.3f, 0.3f, 0.3f, 0.3f};
    private final Runnable eqPoll = new Runnable() {
        @Override public void run() {
            if (!islandEqRunning || eqVisualizer == null) return;
            pollEqLevels();
            handler.postDelayed(this, 50L);
        }
    };
    private TextView islandSeekCur, islandSeekDur;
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
    private String mergedNotificationKey = "";
    private String mergedMusicKey = "";
    private int mergedBattery = -1;
    private boolean mergedCharging;
    private ValueAnimator islandLayoutAnimator;
    private int islandAnimGeneration;
    // Island <-> Quick Controls morph state
    private boolean qcMorphActive;
    private boolean qcOpenPhase;
    private boolean qcRevealed;
    private boolean qcCardShown;
    private volatile boolean qcActivityOpen;
    private boolean qcScrubbing;
    private float qcScrubProgress;
    private float islandVelY;
    private float islandLastMoveY;
    private long islandLastMoveMs;
    private long islandSettleMs;
    private boolean islandCycled;
    private boolean qcDragTouch;
    private boolean qcLaunchMorph;
    private boolean qcSavedMerged;
    private boolean qcSavedExpanded;
    private int qcSavedW;
    private int qcSavedH;
    private int qcSavedTop;
    private int qcSheetTopMargin;
    private final android.graphics.Rect qcSheet = new android.graphics.Rect();
    private Runnable qcShowCardCallback;
    private int qcPhaseGen;
    private boolean qcSpringbackPending;
    private Runnable qcOpenTimeout;

    /** Called by QuickControlsActivity when it goes away without a morph close. */
    static void notifyQcActivityOpened() {
        IslandOverlayService s = instance;
        if (s != null) {
            s.qcActivityOpen = true;
            s.handler.post(s.syncTouch);
            s.render();
        }
    }

    static void notifyQcActivityClosed() {
        IslandOverlayService s = instance;
        if (s != null) s.onQcActivityGone();
    }

    private void onQcActivityGone() {
        qcActivityOpen = false;
        // Plain (non-morph) QC close lands here: re-render immediately or the
        // island stays GONE until the next broadcast/touch happens to render.
        handler.post(syncTouch);
        handler.post(this::render);
        if (!qcMorphActive) return;
        qcPhaseGen++;
        qcSpringbackPending = false;
        handler.removeCallbacks(qcOpenTimeout);
        qcMorphActive = false;
        qcOpenPhase = false;
        qcRevealed = false;
        qcCardShown = false;
        qcLaunchMorph = false;
        qcDragTouch = false;
        qcScrubbing = false;
        morphing = false;
        if (island == null) return;
        island.animate().cancel();
        island.setAlpha(1f);
        island.setVisibility(View.VISIBLE);
        animateIslandLayout();
        handler.post(syncTouch);
        handler.post(this::render);
    }

    boolean consumeQcLaunchMorph() {
        boolean v = qcLaunchMorph;
        qcLaunchMorph = false;
        return v;
    }

    void setShowCardCallback(Runnable r) { qcShowCardCallback = r; }

    void onSheetMeasuredFromQc(android.graphics.Rect rect) {
        if (!qcMorphActive || rect == null || rect.width() <= 0) {
            runShowCard();
            return;
        }
        qcSheet.set(rect);
        qcSheetTopMargin = rect.top;
        // Card already shown: the island stays hidden and simply tracks
        // QC's current size (expand/retract) so the close morph starts
        // from the right rect. No morph restart, no re-crossfade.
        if (qcCardShown) return;
        int curW = islandChildLp != null && islandChildLp.width > 0
                ? islandChildLp.width : (island != null ? island.getWidth() : 0);
        int curH = islandChildLp != null && islandChildLp.height > 0
                ? islandChildLp.height : (island != null ? island.getHeight() : 0);
        int curTop = islandChildLp != null ? islandChildLp.topMargin : 0;
        if (Math.abs(curW - rect.width()) <= 2 && Math.abs(curH - rect.height()) <= 2
                && Math.abs(curTop - rect.top) <= 2) {
            runShowCard();
            return;
        }
        qcMorphToSheet(140L, this::runShowCard);
    }

    private void runShowCard() {
        Runnable r = qcShowCardCallback;
        qcShowCardCallback = null;
        if (r != null) r.run();
    }
    private final Runnable mergeIsland = () -> {
        mergePending = false;
        setIslandMerged(true);
    };
    private WindowManager.LayoutParams islandLp;
    /**
     * The island is drawn in a fixed, never-resized, non-touchable window ({@link #islandHost}).
     * Touches come through this separate invisible window that is resized to the island's
     * bounds and forwards events. Resizing a window shows its stale buffer at the new origin
     * for a frame or two (the pill jumped sideways on open/close); the invisible one can
     * resize freely because there is nothing in it to glitch.
     */
    private FrameLayout islandTouch;
    private WindowManager.LayoutParams islandTouchLp;
    private boolean morphing;
    private android.view.GestureDetector restoreDetector;
    private final Runnable syncTouch = this::syncTouchWindow;
    private View islandRestore;
    private final Runnable collapseIsland = () -> setIslandExpanded(false);
    private int batteryPercent = -1;
    private int batteryVoltageMv = -1;
    private int batteryTempTenths = Integer.MIN_VALUE;
    private int batteryCurrentMa;
    private boolean charging;
    private boolean chargeSeen;

    /** Plugging in: a ring of green particles bursts off the island, the water splashes, one tick. */
    private void onPlugIn() {
        if (island == null || Motion.isPowerSaver()) return;
        handler.post(() -> {
            // come out of the bezel, then ripple the screen from the island
            TouchFx.tick(island, true);
            if (chargingWater != null) chargingWater.splash();
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            final float iy = restingTop(true) + mergedIslandSize() / 2f;
            RippleWave.playOverlay(IslandOverlayService.this, dm.widthPixels / 2f, dm.heightPixels / 2f, 0xFF2FBE6B,
                    () -> ChargeOrb.show(IslandOverlayService.this, iy));
        });
    }

    private boolean batteryLow() {
        return batteryPercent >= 0 && batteryPercent <= 15 && !charging;
    }
    private int islandCycle;
    private boolean islandCycleDirty;
    private String islandKind = "battery";
    private String forcedKind;
    private long forcedKindUntilMs;
    private static volatile String pendingTileTitle = "";
    private static volatile String pendingTileId = "";
    private static volatile int pendingTileIcon;
    private static volatile java.util.function.Supplier<String> pendingTileDetail;
    private static volatile java.util.function.Supplier<String> pendingTileActionLabel;
    private static volatile Runnable pendingTileAction;
    private static volatile long pendingTileUntilMs;
    private String islandPackage;
    private boolean receiversRegistered;
    private boolean keyboardShown;
    private float islandMorphElevation;

    private final Handler handler = new Handler(Looper.getMainLooper());

    /** Re-attaches the window if the system dropped it, and refreshes content. */
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (!Settings.canDrawOverlays(IslandOverlayService.this)) {
                stopSelf();
                return;
            }
            addIslandWindows();
            render();
            handler.postDelayed(this, QuickControls.batterySaver(IslandOverlayService.this)
                    ? 10000L : 5000L);
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            updateBattery(i);
            render();
        }
    };
    private final BroadcastReceiver islandReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            render();
        }
    };

    /** Main's HomeActivity calls this so the overlay does not duplicate its
     *  home-screen island. Lite's home draws no island, so nothing calls it
     *  here and the overlay island stays up on the home screen. */
    public static void setHomeVisible(boolean visible) {
        homeVisible = visible;
        IslandOverlayService service = instance;
        if (service != null) service.handler.post(service::render);
    }

    /** Hide the overlay island while a full-screen video owns the display. */
    public static void setMovieMode(boolean active) {
        movieMode = active;
        IslandOverlayService service = instance;
        if (service != null) service.handler.post(service::render);
    }

    public static boolean isRunning() { return running; }

    public static void start(Context context) {
        Intent intent = new Intent(context, IslandOverlayService.class);
        try { context.startService(intent); } catch (RuntimeException ignored) { }
    }

    public static void stop(Context context) {
        try { context.stopService(new Intent(context, IslandOverlayService.class)); }
        catch (RuntimeException ignored) { }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        qcOpenTimeout = () -> {
            if (!qcMorphActive || qcCardShown) return;
            // Activity is alive and will finish the morph via its draw listener;
            // only land the island back if the activity never actually opened.
            if (qcActivityOpen) { handler.postDelayed(qcOpenTimeout, 4500L); return; }
            qcPhaseGen++;
            qcSpringbackPending = false;
            qcMorphActive = false;
            qcLaunchMorph = false;
            qcOpenPhase = false;
            qcRevealed = false;
            if (island != null) {
                island.animate().cancel();
                island.setAlpha(1f);
                island.setVisibility(View.VISIBLE);
                animateIslandLayout();
            }
            handler.post(syncTouch);
            handler.post(this::render);
        };
        running = true;
        instance = this;
        Motion.sync(this);
        findQcTorch();
        if (qcCam != null && qcTorchId != null) {
            try { qcCam.registerTorchCallback(qcTorchCb, handler); } catch (RuntimeException ignored) { }
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        updateBattery(registerReceiver(batteryReceiver,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        registerReceiver(islandReceiver, islandFilter());
        receiversRegistered = true;
        handler.post(watchdog);
    }

    /** Island content updates plus nav-bar visibility changes (the island nav row follows it). */
    private IntentFilter islandFilter() {
        IntentFilter filter = new IntentFilter(DynamicIslandService.ACTION_UPDATED);
        filter.addAction(NavService.ACTION_NAV_STATE);
        filter.addAction(QuickControls.ACTION_STATE);
        return filter;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (wm == null || !Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (islandHost == null) buildIsland();
        addIslandWindows();
        render();
        IslandKeepAliveJobService.schedule(this);
        NavGuardService.start(this);
        // START_STICKY: Android restarts us after the process is killed (while it is allowed to).
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (instance == this) instance = null;
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(collapseIsland);
        handler.removeCallbacks(mergeIsland);
        if (islandEqAnimator != null) islandEqAnimator.cancel();
        if (chargingPulse != null) chargingPulse.cancel();
        if (chargingGlow != null) chargingGlow.setActive(false);
        if (iconAnim != null) { iconAnim.cancel(); iconAnim = null; }
        if (chargingWater != null) chargingWater.setActive(false);
        releaseEqVisualizer();
        if (receiversRegistered) {
            try { unregisterReceiver(batteryReceiver); } catch (RuntimeException ignored) { }
            try { unregisterReceiver(islandReceiver); } catch (RuntimeException ignored) { }
            receiversRegistered = false;
        }
        if (qcCam != null && qcTorchId != null) {
            try { qcCam.unregisterTorchCallback(qcTorchCb); } catch (RuntimeException ignored) { }
        }
        removeIsland();
        super.onDestroy();
    }

    private WindowManager.LayoutParams islandParams() {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        // Fixed size for its whole life: wide and tall enough for the biggest island. It never
        // takes touches, so the empty area around the pill does not block the app below.
        int height = Math.min(getResources().getDisplayMetrics().heightPixels, dp(420));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.x = islandXOffset();
        lp.y = 0;
        islandLp = lp;
        return lp;
    }

    private WindowManager.LayoutParams touchParams() {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                1, 1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        islandTouchLp = lp;
        return lp;
    }

    /** Re-adds the island windows so they stack above same-type overlay
     *  windows added later (e.g. the TabCast receiver covering its pane).
     *  The host window is touch-transparent except over the pill, so this
     *  does not steal touches from the window below. */
    static void raiseWindows() {
        IslandOverlayService s = instance;
        if (s == null || s.wm == null) return;
        try {
            if (s.islandHost != null && s.islandHost.getParent() != null) {
                s.wm.removeView(s.islandHost);
                s.wm.addView(s.islandHost,
                        s.islandLp != null ? s.islandLp : s.islandParams());
            }
        } catch (RuntimeException ignored) { }
        try {
            if (s.islandTouch != null && s.islandTouch.getParent() != null) {
                s.wm.removeView(s.islandTouch);
                s.wm.addView(s.islandTouch,
                        s.islandTouchLp != null ? s.islandTouchLp : s.touchParams());
            }
        } catch (RuntimeException ignored) { }
    }

    /** Adds the drawing window first and the touch window on top of it. */
    private void addIslandWindows() {
        if (wm == null || islandHost == null) return;
        try {
            if (islandHost.getParent() == null) wm.addView(islandHost, islandParams());
            if (islandTouch != null && islandTouch.getParent() == null) {
                wm.addView(islandTouch, touchParams());
            }
        } catch (RuntimeException ignored) { }
        handler.post(syncTouch);
    }

    /** Pulsing green ring + soft green spot-shadow halo while charging. */
    private String iconAnimKind = "";
    private android.animation.Animator iconAnim;

    /** Each kind gets its own idle motion on the island icon: the bolt
     *  pulses, the note sways, the bell rings, the timer swings, the dot blinks. */
    private void syncIconAnim(String kind) {
        if (islandIcon == null) return;
        String k = kind == null ? "" : kind;
        if (k.equals(iconAnimKind) && iconAnim != null) return;
        iconAnimKind = k;
        if (iconAnim != null) { iconAnim.cancel(); iconAnim = null; }
        islandIcon.setRotation(0f);
        islandIcon.setScaleX(1f);
        islandIcon.setScaleY(1f);
        islandIcon.setTranslationY(0f);
        if (Motion.isPowerSaver() || !ValueAnimator.areAnimatorsEnabled()) return;
        android.animation.ObjectAnimator a;
        android.animation.PropertyValuesHolder sx, sy, rot, ty;
        switch (k) {
            case "charging":
                sx = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.22f);
                sy = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.22f);
                a = android.animation.ObjectAnimator.ofPropertyValuesHolder(islandIcon, sx, sy);
                a.setDuration(620L);
                a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
                break;
            case "music":
                rot = android.animation.PropertyValuesHolder.ofFloat(View.ROTATION, -12f, 12f);
                ty = android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, dp(1), -dp(2));
                a = android.animation.ObjectAnimator.ofPropertyValuesHolder(islandIcon, rot, ty);
                a.setDuration(520L);
                a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
                break;
            case "notification": {
                rot = android.animation.PropertyValuesHolder.ofKeyframe(View.ROTATION,
                        android.animation.Keyframe.ofFloat(0f, 0f),
                        android.animation.Keyframe.ofFloat(0.04f, -20f),
                        android.animation.Keyframe.ofFloat(0.09f, 18f),
                        android.animation.Keyframe.ofFloat(0.14f, -14f),
                        android.animation.Keyframe.ofFloat(0.19f, 10f),
                        android.animation.Keyframe.ofFloat(0.24f, -5f),
                        android.animation.Keyframe.ofFloat(0.3f, 0f),
                        android.animation.Keyframe.ofFloat(1f, 0f));
                a = android.animation.ObjectAnimator.ofPropertyValuesHolder(islandIcon, rot);
                a.setDuration(3400L);
                a.setRepeatMode(ValueAnimator.RESTART);
                a.setInterpolator(new android.view.animation.LinearInterpolator());
                a.setRepeatCount(ValueAnimator.INFINITE);
                a.start();
                iconAnim = a;
                return;
            }
            case "timer":
                rot = android.animation.PropertyValuesHolder.ofFloat(View.ROTATION, -14f, 14f);
                a = android.animation.ObjectAnimator.ofPropertyValuesHolder(islandIcon, rot);
                a.setDuration(900L);
                a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
                break;
            case "battery_low": {
                rot = android.animation.PropertyValuesHolder.ofKeyframe(View.ROTATION,
                        android.animation.Keyframe.ofFloat(0f, 0f),
                        android.animation.Keyframe.ofFloat(0.05f, -14f),
                        android.animation.Keyframe.ofFloat(0.1f, 14f),
                        android.animation.Keyframe.ofFloat(0.15f, -10f),
                        android.animation.Keyframe.ofFloat(0.2f, 10f),
                        android.animation.Keyframe.ofFloat(0.27f, 0f),
                        android.animation.Keyframe.ofFloat(1f, 0f));
                a = android.animation.ObjectAnimator.ofPropertyValuesHolder(islandIcon, rot);
                a.setDuration(2600L);
                a.setInterpolator(new android.view.animation.LinearInterpolator());
                a.setRepeatMode(ValueAnimator.RESTART);
                a.setRepeatCount(ValueAnimator.INFINITE);
                a.start();
                iconAnim = a;
                return;
            }
            case "recording":
                a = android.animation.ObjectAnimator.ofFloat(islandIcon, View.ALPHA, 1f, 0.35f);
                a.setDuration(650L);
                break;
            default:
                sx = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.1f);
                sy = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.1f);
                a = android.animation.ObjectAnimator.ofPropertyValuesHolder(islandIcon, sx, sy);
                a.setDuration(1700L);
                a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        }
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.start();
        iconAnim = a;
    }

    private void updateChargingGlow(boolean active) {
        if (chargingGlow == null) return;
        if (island != null) {
            island.setElevation(active ? dp(18) : dp(16));
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                island.setOutlineSpotShadowColor(active ? 0xB32FBE6B : 0xFF000000);
            }
        }
        chargingGlow.setActive(active);
    }

    private boolean islandExpandUp() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("island_expand_up", true);
    }

    private boolean islandCircle() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("island_circle", false);
    }

    /** Horizontal island offset in px: pref island_x -1 (left), 0 (center), 1 (right). */
    private int islandXOffset() {
        int step = getSharedPreferences(PREFS, MODE_PRIVATE).getInt("island_x", 0);
        if (step < -1) step = -1;
        if (step > 1) step = 1;
        return dp(step * 72);
    }

    private int mergedIslandSize() {
        return dp(islandCircle() ? 38 : 34);
    }

    /** Resting top margin of the island inside its window: below the camera, or up in the bezel. */
    private int restingTop(boolean merged) {
        return merged ? Math.max(0, (cutoutTop() - mergedIslandSize()) / 2) : cutoutTop() + dp(18);
    }

    /**
     * Keeps the invisible touch window exactly over the island (or over the restore strip while
     * the island is hidden). It is untouchable while the island morphs or is not shown.
     */
    private void syncTouchWindow() {
        if (wm == null || islandTouch == null || islandTouch.getParent() == null
                || islandTouchLp == null || island == null) return;
        if (qcDragTouch && islandTouchLp != null && wm != null
                && islandTouch != null && islandTouch.getParent() != null) {
            WindowManager.LayoutParams lp = islandTouchLp;
            int w = Math.max(1, qcSheet.width());
            int h = Math.max(1, qcSheet.height());
            int flags = lp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            if (lp.width != w || lp.height != h || lp.y != qcSheetTopMargin || lp.flags != flags) {
                lp.width = w;
                lp.height = h;
                lp.y = qcSheetTopMargin;
                lp.flags = flags;
                try { wm.updateViewLayout(islandTouch, lp); } catch (RuntimeException ignored) { }
            }
            return;
        }
        boolean hiddenMode = isIslandHidden() && !homeVisible && !movieMode && !qcActivityOpen;
        // On the home screen this island is GONE (shown=false) and the home
        // island takes the taps; over other apps this touch window is the target.
        boolean shown = !hiddenMode && !movieMode && !qcCardShown && !qcActivityOpen
                && island.getVisibility() == View.VISIBLE
                && island.getWidth() > 0 && island.getHeight() > 0 && !morphing;
        int w = 1;
        int h = 1;
        int y = 0;
        boolean touchable = false;
        if (hiddenMode) {
            w = dp(96);
            h = dp(30);
            y = cutoutTop() + dp(18);
            touchable = true;
        } else if (shown && islandChildLp != null) {
            w = island.getWidth();
            h = island.getHeight();
            y = islandChildLp.topMargin;
            if (islandMerged) {
                // Generous hit area around the bezel circle: the visible
                // circle is cropped by the screen top, so an exact-size
                // window is nearly impossible to grab reliably.
                w = Math.max(w, dp(84));
                h = Math.max(h, dp(56));
                y = Math.max(0, y - dp(9));
            }
            touchable = true;
        }
        WindowManager.LayoutParams lp = islandTouchLp;
        int flags = touchable
                ? lp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                : lp.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        int x = islandXOffset() - Math.round(recShift);
        if (lp.width == w && lp.height == h && lp.y == y && lp.x == x && lp.flags == flags) return;
        lp.width = w;
        lp.height = h;
        lp.y = y;
        lp.x = x;
        lp.flags = flags;
        try { wm.updateViewLayout(islandTouch, lp); } catch (RuntimeException ignored) { }
    }

    /** Height of the display cutout so the floating island never covers the camera. */
    /** On-screen bounds of the island pill, or null while it isn't laid out or is hidden. */
    /** True when (px,py) is inside the island touch window (pill, expanded
     *  QC sheet, or the generous merged hit area). Used to keep the
     *  hold-anywhere menu from firing on island/QC touches. */
    static boolean pointInIslandTouch(float px, float py) {
        IslandOverlayService s = instance;
        if (s == null || s.islandTouchLp == null || s.islandTouch == null
                || s.islandTouch.getParent() == null) return false;
        android.view.WindowManager.LayoutParams lp = s.islandTouchLp;
        if ((lp.flags & android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
            return false;
        }
        float m = NovaTheme.dp(s, 10);
        // Window gravity is TOP|CENTER_HORIZONTAL: lp.x is an offset from
        // center, not the absolute left edge.
        float left = (s.getResources().getDisplayMetrics().widthPixels - lp.width) / 2f + lp.x;
        return px >= left - m && px <= left + lp.width + m
                && py >= lp.y - m && py <= lp.y + lp.height + m;
    }

    static android.graphics.Rect islandBounds() {
        IslandOverlayService s = instance;
        if (s == null || s.island == null || s.island.getWidth() == 0
                || s.island.getParent() == null
                || s.island.getVisibility() != View.VISIBLE
                || s.island.getAlpha() < 0.5f || s.qcMorphActive
                || s.isIslandHidden()) return null;
        int[] loc = new int[2];
        s.island.getLocationOnScreen(loc);
        return new android.graphics.Rect(loc[0], loc[1],
                loc[0] + s.island.getWidth(), loc[1] + s.island.getHeight());
    }

    private float recShift;
    private android.animation.ValueAnimator recShiftAnim;

    /** Slides the island left so it and the recording pill sit centred as a pair. */
    static void setRecordShift(float px) {
        IslandOverlayService s = instance;
        if (s != null) s.animateRecShift(px);
    }

    private void animateRecShift(float to) {
        if (island == null || Math.abs(to - recShift) < 1f) return;
        if (recShiftAnim != null) recShiftAnim.cancel();
        recShiftAnim = android.animation.ValueAnimator.ofFloat(recShift, to);
        recShiftAnim.setDuration(android.animation.ValueAnimator.areAnimatorsEnabled() ? 420L : 1L);
        recShiftAnim.setInterpolator(to > recShift
                ? new DecelerateInterpolator(1.8f)
                : new android.view.animation.AccelerateDecelerateInterpolator());
        recShiftAnim.addUpdateListener(a -> {
            recShift = (float) a.getAnimatedValue();
            if (island != null) island.setTranslationX(-recShift);
        });
        recShiftAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                handler.removeCallbacks(syncTouch);
                handler.post(syncTouch);
            }
        });
        recShiftAnim.start();
    }

    /** True while the island is showing its expanded rows. */
    static boolean islandIsExpanded() {
        IslandOverlayService s = instance;
        return s != null && s.islandExpanded;
    }

    private int cutoutTop() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowManager windows = (WindowManager) getSystemService(WINDOW_SERVICE);
                if (windows != null) {
                    WindowInsets insets = windows.getMaximumWindowMetrics().getWindowInsets();
                    return insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout()).top;
                }
            } catch (RuntimeException ignored) { }
        }
        return 0;
    }

    private android.graphics.drawable.LayerDrawable islandLayers;
    private boolean solidApplied;

    /** Solid mode swaps the glass pane for an opaque black pill (no tint, no blur). */
    private void applyIslandSurface() {
        if (islandLayers == null) return;
        boolean solid = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("island_solid", true);
        if (solid == solidApplied) return;
        solidApplied = solid;
        if (solid) {
            GradientDrawable black = new GradientDrawable();
            black.setColor(0xFF000000);
            black.setCornerRadius(dp(26));
            islandLayers.setDrawable(0, black);
        } else {
            islandLayers.setDrawable(0, NovaTheme.panel(this, 26));
        }
        adaptiveTint.setAlpha(solid ? 0 : 255);
        island.invalidate();
    }

    private void buildIsland() {
        island = new LinearLayout(this);
        island.setOrientation(LinearLayout.VERTICAL);
        island.setPadding(dp(12), dp(6), dp(12), dp(6));
        adaptiveTint = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0, 0});
        adaptiveTint.setCornerRadius(dp(26));
        chargingGlow = new ChargeRingDrawable();
        islandLayers = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        NovaTheme.panel(this, 26), adaptiveTint,
                        chargingWater = new ChargingWaterDrawable(), chargingGlow});
        island.setBackground(islandLayers);
        solidApplied = false;
        NovaTheme.elevate(island, this, 16);
        island.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v,
                                             android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(26));
            }
        });
        island.setClickable(true);
        island.setContentDescription("NOVA Dynamic Island. Tap to expand controls; long press to hide it.");

        LinearLayout row = new LinearLayout(this);
        islandMainRow = row;
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        island.addView(row);
        chargingWave = new ChargingWaveView(this);
        chargingWave.setVisibility(View.GONE);
        LinearLayout.LayoutParams waveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(118));
        waveLp.topMargin = dp(2);
        island.addView(chargingWave, 1, waveLp);

        islandMusicRow = new LinearLayout(this);
        islandMusicRow.setOrientation(LinearLayout.HORIZONTAL);
        islandMusicRow.setGravity(Gravity.CENTER_VERTICAL);
        islandMusicRow.setPadding(0, dp(4), 0, dp(2));

        // Song block on the left (art, title, EQ); the lyric takes the rest.
        LinearLayout heroLeft = new LinearLayout(this);
        heroLeft.setOrientation(LinearLayout.VERTICAL);
        islandMusicRow.addView(heroLeft, new LinearLayout.LayoutParams(
                dp(124), ViewGroup.LayoutParams.WRAP_CONTENT));
        islandMusicRow.setVisibility(View.GONE);

        FrameLayout heroTile = new FrameLayout(this);
        heroTile.setBackground(NovaTheme.pill(this, 38, 0x26FFFFFF, 0x2AFFFFFF));
        heroTile.setClickable(true);
        heroTile.setContentDescription("Open music app");
        heroTile.setOnClickListener(v -> openTarget());
        LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(dp(76), dp(76));
        tileLp.bottomMargin = dp(4);
        heroLeft.addView(heroTile, tileLp);

        islandHeroArt = new ImageView(this);
        islandHeroArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable heroArtBg = new GradientDrawable();
        heroArtBg.setColor(0x00000000);
        heroArtBg.setCornerRadius(dp(10));
        islandHeroArt.setBackground(heroArtBg);
        islandHeroArt.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v,
                                             android.graphics.Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        islandHeroArt.setClipToOutline(true);
        islandHeroArt.setVisibility(View.GONE);
        heroTile.addView(islandHeroArt, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        islandHeroIcon = new ImageView(this);
        islandHeroIcon.setImageResource(R.drawable.ic_note);
        islandHeroIcon.setColorFilter(0xFFFFCB66);
        islandHeroIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        islandHeroIcon.setPadding(dp(20), dp(20), dp(20), dp(20));
        heroTile.addView(islandHeroIcon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        islandHeroDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(0xFF05070C);
        dotBg.setStroke(dp(2), 0x33FFFFFF);
        islandHeroDot.setBackground(dotBg);
        islandHeroDot.setVisibility(View.GONE);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(14), dp(14));
        dotLp.gravity = Gravity.CENTER;
        heroTile.addView(islandHeroDot, dotLp);

        islandHeroTitle = new TextView(this);
        islandHeroTitle.setTextColor(0xFFFFFFFF);
        islandHeroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        islandHeroTitle.setTypeface(NovaType.strong());
        islandHeroTitle.setGravity(Gravity.START);
        islandHeroTitle.setMaxLines(1);
        islandHeroTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams heroTitleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLeft.addView(islandHeroTitle, heroTitleLp);

        islandHeroLyrics = new LinearLayout(this);
        islandHeroLyrics.setOrientation(LinearLayout.VERTICAL);
        islandHeroLyrics.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams heroLyricsLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        heroLyricsLp.leftMargin = dp(14);
        islandMusicRow.addView(islandHeroLyrics, heroLyricsLp);

        islandHeroPrev = new TextView(this);
        islandHeroPrev.setTextColor(0xFF9A9FA8);
        islandHeroPrev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        islandHeroPrev.setGravity(Gravity.START);
        islandHeroPrev.setMaxLines(1);
        islandHeroPrev.setEllipsize(TextUtils.TruncateAt.END);
        islandHeroLyrics.addView(islandHeroPrev);

        islandHeroLine = new TextView(this);
        islandHeroLine.setTextColor(0xFFFFFFFF);
        islandHeroLine.setTypeface(NovaType.strong());
        islandHeroLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        islandHeroLine.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        islandHeroLine.setMaxLines(2);
        islandHeroLine.setEllipsize(TextUtils.TruncateAt.END);
        islandHeroLyrics.addView(islandHeroLine);

        islandHeroNext = new TextView(this);
        islandHeroNext.setTextColor(0xFF9A9FA8);
        islandHeroNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        islandHeroNext.setGravity(Gravity.START);
        islandHeroNext.setMaxLines(1);
        islandHeroNext.setEllipsize(TextUtils.TruncateAt.END);
        islandHeroLyrics.addView(islandHeroNext);

        LinearLayout eq = new LinearLayout(this);
        eq.setOrientation(LinearLayout.HORIZONTAL);
        eq.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams eqLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(10));
        eqLp.topMargin = dp(2);
        islandEqBars = new View[4];
        for (int i = 0; i < islandEqBars.length; i++) {
            View bar = new View(this);
            bar.setBackground(NovaTheme.pill(this, 2, 0xFFFFB224, 0xFFFFB224));
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(3), dp(10));
            barLp.leftMargin = dp(1);
            barLp.rightMargin = dp(1);
            bar.setLayoutParams(barLp);
            bar.setPivotY(dp(10));
            bar.setScaleY(0.3f);
            eq.addView(bar);
            islandEqBars[i] = bar;
        }
        heroLeft.addView(eq, eqLp);

        LinearLayout.LayoutParams musicRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        island.addView(islandMusicRow, musicRowLp);

        islandIcon = new ImageView(this);
        islandIcon.setImageResource(R.drawable.ic_sparkle);
        islandIcon.setColorFilter(0xFFFFCB66);
        islandIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        islandIcon.setContentDescription("NOVA status");
        row.addView(islandIcon, new LinearLayout.LayoutParams(dp(22), dp(22)));

        islandArt = new ImageView(this);
        islandArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        islandArt.setVisibility(View.GONE);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setColor(0x00000000);
        artBg.setCornerRadius(dp(10));
        islandArt.setBackground(artBg);
        islandArt.setClipToOutline(true);
        row.addView(islandArt, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout labels = new LinearLayout(this);
        islandLabels = labels;
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(8), 0, 0, 0);
        islandTitle = new TextView(this);
        islandTitle.setTextColor(0xFFFFFFFF);
        islandTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        islandTitle.setTypeface(NovaType.strong());
        islandTitle.setSingleLine(true);
        islandTitle.setEllipsize(TextUtils.TruncateAt.END);
        islandDetail = new TextView(this);
        islandDetail.setTextColor(0xFF9A9FA8);
        islandDetail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        islandDetail.setSingleLine(true);
        islandDetail.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(islandTitle, new LinearLayout.LayoutParams(dp(150), ViewGroup.LayoutParams.WRAP_CONTENT));
        labels.addView(islandDetail, new LinearLayout.LayoutParams(dp(150), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(labels);

        islandControls = new LinearLayout(this);
        islandControls.setOrientation(LinearLayout.HORIZONTAL);
        islandControls.setGravity(Gravity.CENTER);
        islandControls.setPadding(0, dp(2), 0, 0);
        islandControls.setVisibility(View.GONE);
        islandPrev = islandControlButton(R.drawable.ic_prev, "Previous track", () -> {
            DynamicIslandService.skipPrevious();
            restartIslandCollapse();
            render();
        });
        islandPlayPause = islandControlButton(R.drawable.ic_pause, "Play or pause", () -> {
            if ("timer".equals(islandKind)) {
                if (DynamicIslandService.timerRunning(this)) DynamicIslandService.pauseTimer(this);
                else DynamicIslandService.resumeTimer(this);
            } else {
                DynamicIslandService.playPause();
            }
            restartIslandCollapse();
            render();
        });
        islandStop = islandControlButton(R.drawable.ic_win_close, "Stop", () -> {
            if ("recording".equals(islandKind)) {
                ScreenRecordService.stop(this);
            } else {
                DynamicIslandService.cancelPomodoro(this);
            }
            setIslandExpanded(false);
            render();
        });
        islandNext = islandControlButton(R.drawable.ic_next, "Next track", () -> {
            DynamicIslandService.skipNext();
            restartIslandCollapse();
            render();
        });
        ((LinearLayout) islandControls).addView(islandPrev);
        ((LinearLayout) islandControls).addView(islandPlayPause);
        ((LinearLayout) islandControls).addView(islandStop);
        ((LinearLayout) islandControls).addView(islandNext);
        islandOpenBtn = islandControlButton(R.drawable.ic_open, "Open app", () -> {
            restartIslandCollapse();
            openTarget();
        });
        ((LinearLayout) islandControls).addView(islandOpenBtn);
        islandCycleBtn = islandControlButton(R.drawable.ic_sparkle, "Show next update", () -> {
            cycleIslandTab(1);
            restartIslandCollapse();
            render();
        });
        ((LinearLayout) islandControls).addView(islandCycleBtn);
        islandQuickBtn = islandControlButton(R.drawable.ic_nav_controls, "Quick Controls", () -> {
            restartIslandCollapse();
            openQuickControls();
        });
        ((LinearLayout) islandControls).addView(islandQuickBtn);
        islandReply = islandControlButton(R.drawable.ic_reply, "Reply", () -> showIslandReply());
        islandDismiss = islandControlButton(R.drawable.ic_win_close, "Dismiss notification", () -> {
            DynamicIslandService.dismissLatestNotification();
            restartIslandCollapse();
            render();
        });
        ((LinearLayout) islandControls).addView(islandReply);
        ((LinearLayout) islandControls).addView(islandDismiss);

        // Compact navigation row, shown only while the docked bottom bar is hidden.
        // The real Back/Home actions run in NavService (accessibility), never here.
        islandNavRow = new LinearLayout(this);
        islandNavRow.setOrientation(LinearLayout.HORIZONTAL);
        islandNavRow.setGravity(Gravity.CENTER);
        islandNavRow.setPadding(0, dp(6), 0, 0);
        islandNavRow.setVisibility(View.GONE);
        islandNavRow.addView(islandNavButton(R.drawable.ic_nav_back, "Back", NavService.NAV_BACK));
        islandNavRow.addView(islandNavButton(R.drawable.ic_nav_home, "Home", NavService.NAV_HOME));
        islandNavRow.addView(islandNavButton(R.drawable.ic_nav_recents, "Recent apps", NavService.NAV_RECENTS));
        island.addView(islandNavRow);

        islandReplyRow = new LinearLayout(this);
        islandReplyRow.setOrientation(LinearLayout.HORIZONTAL);
        islandReplyRow.setGravity(Gravity.CENTER_VERTICAL);
        islandReplyRow.setPadding(0, dp(8), 0, 0);
        islandReplyRow.setVisibility(View.GONE);
        islandReplyText = new EditText(this);
        islandReplyText.setHint("Write a reply");
        islandReplyText.setHintTextColor(0xFF9A9FA8);
        islandReplyText.setTextColor(0xFFFFFFFF);
        islandReplyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        islandReplyText.setSingleLine(true);
        islandReplyText.setBackground(NovaTheme.pill(this, 18, 0x24FFFFFF, 0x1FFFFFFF));
        islandReplyText.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams replyLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        replyLp.rightMargin = dp(6);
        islandReplyText.setLayoutParams(replyLp);
        islandReplyRow.addView(islandReplyText);
        islandReplyRow.addView(islandControlButton(R.drawable.ic_send, "Send reply", this::sendIslandReply));
        island.addView(islandReplyRow);

        islandSeekRow = new LinearLayout(this);
        islandSeekRow.setOrientation(LinearLayout.HORIZONTAL);
        islandSeekRow.setGravity(Gravity.CENTER_VERTICAL);
        islandSeekRow.setPadding(0, 0, 0, 0);
        islandSeekRow.setVisibility(View.GONE);
        islandSeek = new WavySeekBar(this);
        islandSeek.setMax(1000);
        try {
            islandSeek.setProgressTintList(
                    android.content.res.ColorStateList.valueOf(0xFFFFB224));
            islandSeek.setProgressBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        } catch (RuntimeException ignored) { }
        islandSeek.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        islandSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && lastSeekDurationMs > 0) {
                    setTextIfChanged(islandSeekCur,
                            fmtTime(Math.round(progress / 1000f * lastSeekDurationMs)));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { islandSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                islandSeeking = false;
                DynamicIslandService.seekToFraction(bar.getProgress() / 1000f);
                restartIslandCollapse();
                render();
                // Re-render once the player settles after the seek (buffering blip).
                handler.postDelayed(() -> { if (!islandSeeking) render(); }, 700L);
            }
        });
        islandSeekCur = islandSeekTimeLabel();
        islandSeekRow.addView(islandSeekCur);
        ((LinearLayout) islandSeekRow).addView(islandSeek);
        islandSeekDur = islandSeekTimeLabel();
        islandSeekRow.addView(islandSeekDur);
        island.addView(islandSeekRow);

        islandTabRow = new LinearLayout(this);
        islandTabRow.setOrientation(LinearLayout.VERTICAL);
        islandTabRow.setPadding(dp(4), dp(8), dp(4), 0);
        islandTabRow.setVisibility(View.GONE);
        tabStateView = islandLabel(15f, true);
        islandTabRow.addView(tabStateView);
        tabCodeView = islandLabel(12f, false);
        islandTabRow.addView(tabCodeView);
        tabStatsView = islandLabel(12f, false);
        islandTabRow.addView(tabStatsView);
        LinearLayout tabBtns = new LinearLayout(this);
        tabBtns.setOrientation(LinearLayout.HORIZONTAL);
        tabBtns.setGravity(Gravity.CENTER);
        tabBtns.setPadding(0, dp(6), 0, 0);
        tabBtns.addView(islandTextButton("Disconnect", () -> {
            TabCastService.stopNow(this);
            restartIslandCollapse();
            render();
        }));
        tabBtns.addView(islandTextButton("Open TabCast", this::openTabCastTool));
        islandTabRow.addView(tabBtns);
        island.addView(islandTabRow);

        islandTileRow = new LinearLayout(this);
        islandTileRow.setOrientation(LinearLayout.VERTICAL);
        islandTileRow.setPadding(dp(4), dp(8), dp(4), 0);
        islandTileRow.setVisibility(View.GONE);
        tileTitleView = islandLabel(15f, true);
        islandTileRow.addView(tileTitleView);
        tileDetailView = islandLabel(12f, false);
        islandTileRow.addView(tileDetailView);
        LinearLayout tileBtns = new LinearLayout(this);
        tileBtns.setOrientation(LinearLayout.HORIZONTAL);
        tileBtns.setGravity(Gravity.CENTER);
        tileBtns.setPadding(0, dp(6), 0, 0);
        tileActionView = islandTextButton("", () -> {
            Runnable a = pendingTileAction;
            if (a != null) a.run();
            restartIslandCollapse();
            render();
        });
        tileBtns.addView(tileActionView);
        tileSettingsView = islandTextButton("Settings", () -> {
            if (!pendingTileId.isEmpty()) qcTileOptions(pendingTileId);
            restartIslandCollapse();
        });
        tileBtns.addView(tileSettingsView);
        islandTileRow.addView(tileBtns);
        island.addView(islandTileRow);
        island.addView(islandControls);
        // Separate battery pill: its own island card cut off above the QC
        // sheet (percent + bolt), instead of the liquid wave filling the
        // background behind the tiles.
        islandBattRow = new LinearLayout(this);
        islandBattRow.setOrientation(LinearLayout.HORIZONTAL);
        islandBattRow.setGravity(Gravity.CENTER_VERTICAL);
        islandBattRow.setPadding(dp(14), dp(8), dp(14), dp(8));
        islandBattRow.setBackground(NovaTheme.pill(this, 22, 0xFF14161A, 0x1FFFFFFF));
        islandBattRow.setVisibility(View.GONE);
        android.widget.ImageView battIcon = new android.widget.ImageView(this);
        battIcon.setImageResource(R.drawable.ic_bolt);
        battIcon.setColorFilter(0xFF6FD39B);
        islandBattRow.addView(battIcon, new LinearLayout.LayoutParams(dp(16), dp(16)));
        battPctView = islandLabel(14f, true);
        LinearLayout.LayoutParams pctLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pctLp.leftMargin = dp(8);
        battPctView.setLayoutParams(pctLp);
        islandBattRow.addView(battPctView);
        battStateView = islandLabel(12f, false);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stLp.leftMargin = dp(8);
        battStateView.setLayoutParams(stLp);
        islandBattRow.addView(battStateView);
        LinearLayout.LayoutParams battLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        battLp.topMargin = dp(8);
        island.addView(islandBattRow, battLp);
        qcSection = buildQcSection();
        island.addView(qcSection);
        islandFavRow = new LinearLayout(this);
        islandFavRow.setOrientation(LinearLayout.HORIZONTAL);
        islandFavRow.setGravity(Gravity.CENTER);
        islandFavRow.setVisibility(View.GONE);
        island.addView(islandFavRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // Recording controls live inside the island while it is expanded; the separate
        // recording pill folds back into it.
        islandRecRow = new LinearLayout(this);
        islandRecRow.setOrientation(LinearLayout.HORIZONTAL);
        islandRecRow.setGravity(Gravity.CENTER_VERTICAL);
        islandRecRow.setPadding(dp(4), dp(6), dp(4), 0);
        islandRecRow.setVisibility(View.GONE);
        islandRecDot = new ImageView(this);
        islandRecDot.setImageResource(R.drawable.ic_record);
        islandRecDot.setColorFilter(0xFFFF4D4D);
        islandRecRow.addView(islandRecDot, new LinearLayout.LayoutParams(dp(14), dp(14)));
        islandRecTimer = new TextView(this);
        islandRecTimer.setTextColor(0xFFFFFFFF);
        islandRecTimer.setTextSize(13f);
        islandRecTimer.setTypeface(NovaType.strong());
        LinearLayout.LayoutParams recTimerLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        recTimerLp.leftMargin = dp(8);
        islandRecRow.addView(islandRecTimer, recTimerLp);
        islandRecPause = islandControlButton(R.drawable.ic_pause, "Pause recording", () -> {
            ScreenRecordService.togglePause(this);
            restartIslandCollapse();
        });
        islandRecRow.addView(islandRecPause);
        islandRecRow.addView(islandControlButton(R.drawable.ic_win_close, "Stop recording", () -> {
            ScreenRecordService.stop(this);
            restartIslandCollapse();
        }));
        island.addView(islandRecRow);

        islandCustomRow = new LinearLayout(this);
        islandCustomRow.setOrientation(LinearLayout.HORIZONTAL);
        islandCustomRow.setGravity(Gravity.CENTER);
        islandCustomRow.setPadding(0, dp(8), 0, 0);
        islandCustomRow.setVisibility(View.GONE);
        islandCustomScroll = new android.widget.HorizontalScrollView(this);
        islandCustomScroll.setHorizontalScrollBarEnabled(false);
        islandCustomRow.setVisibility(View.VISIBLE);
        islandCustomScroll.addView(islandCustomRow);
        android.widget.FrameLayout islandCustomWrap = new android.widget.FrameLayout(this);
        islandCustomWrap.addView(islandCustomScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        this.islandCustomWrap = islandCustomWrap;
        LinearLayout.LayoutParams customWrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        island.addView(islandCustomWrap, customWrapLp);

        final float[] islandDown = {0f, 0f};
        final long[] islandDownT = {0L};
        final Runnable[] islandHoldHide = new Runnable[1];
        island.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (qcMorphActive) return true;
            if (action == MotionEvent.ACTION_DOWN) {
                islandDown[0] = event.getRawX();
                islandDown[1] = event.getRawY();
                islandDownT[0] = event.getEventTime();
                islandVelY = 0f;
                islandCycled = false;
                islandLastMoveY = event.getRawY();
                islandLastMoveMs = event.getEventTime();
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
                        && !isIslandHidden() && !movieMode && !homeVisible) {
                    qcScrubbing = true;
                    qcSnapshot();
                    qcCancelTimers();
                    islandAnimGeneration++;
                    if (islandLayoutAnimator != null) {
                        islandLayoutAnimator.cancel();
                        islandLayoutAnimator = null;
                    }
                    morphing = true;
                    applyExpandedRows(false);
                    qcSheet.set(qcSheetEstimate());
                    qcSheetTopMargin = qcSheet.top;
                    qcDragTouch = true;
                    syncTouchWindow();
                }
                if (qcScrubbing) {
                    long nowMs = event.getEventTime();
                    if (islandLastMoveMs > 0 && nowMs > islandLastMoveMs) {
                        float inst = (event.getRawY() - islandLastMoveY)
                                / ((nowMs - islandLastMoveMs) / 1000f);
                        islandVelY = islandVelY * 0.55f + inst * 0.45f;
                    }
                    islandLastMoveMs = nowMs;
                    islandLastMoveY = event.getRawY();
                    qcScrubProgress = Math.max(0f, Math.min(1f, dyE / dp(150)));
                    qcApplyScrub(qcScrubProgress);
                    return true;
                }
                if (!islandCycled && Math.abs(dxE) > dp(60)
                        && Math.abs(dxE) > Math.abs(dyE) * 1.4f) {
                    islandCycled = true;
                    cycleIslandBySwipe(dxE < 0 ? 1 : -1);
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
                    float dyEnd = event.getRawY() - islandDown[1];
                    long dt = Math.max(1L, event.getEventTime() - islandDownT[0]);
                    float endProgress = Math.max(qcScrubProgress, Math.min(1f, dyEnd / dp(150)));
                    boolean flick = dyEnd > dp(14) && dyEnd / (float) dt > 0.35f;
                    float need = qcSavedMerged ? 0.12f : 0.3f;
                    if (action == MotionEvent.ACTION_CANCEL) {
                        flick = false;
                        endProgress = qcScrubProgress;
                    }
                    if ((action == MotionEvent.ACTION_UP || qcScrubProgress > 0.5f)
                            && (endProgress > need || flick || islandVelY > 700f)) {
                        qcScrubProgress = Math.max(qcScrubProgress, endProgress);
                        islandSettleMs = Motion.settleMs(1f - qcScrubProgress,
                                islandVelY / Math.max(1, dp(150)));
                        openQcFromIslandOverlay();
                    } else {
                        qcScrubbing = false;
                        qcDragTouch = false;
                        morphing = false;
                        if (islandIcon != null) islandIcon.setAlpha(1f);
                        animateIslandLayout();
                        handler.post(syncTouch);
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
                    openQuickControls();
                    return true;
                }
            }
            return false;
        });
        island.setOnClickListener(v -> {
            if (qcMorphActive) return;
            if (islandMerged) {
                setIslandMerged(false);
                render();
            } else if (islandExpanded && NoticeStack.isOpen()) {
                NoticeStack.close();
            } else if (islandExpanded && qcSection != null && qcSection.getVisibility() == View.VISIBLE) {
                setIslandExpanded(false);
                render();
            } else if (islandExpanded && !DynamicIslandService.noticeList().isEmpty()) {
                // Seek mode tapped again: one island per notification springs down.
                NoticeStack.open(this);
                handler.removeCallbacks(collapseIsland);
            } else {
                setIslandExpanded(!islandExpanded);
                render();
            }
        });
        Motion.applyPress(island);

        // Window root stays put while the island itself grows/shrinks; resizing the
        // window once per transition avoids a WindowManager relayout on every frame.
        islandHost = new FrameLayout(this);
        islandChildLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        islandChildLp.topMargin = restingTop(false);
        islandHost.addView(island, islandChildLp);
        island.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) {
                handler.removeCallbacks(syncTouch);
                handler.post(syncTouch);
            }
        });

        // Invisible touch window: forwards to the island, or restores it after a hide.
        restoreDetector = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override public void onLongPress(MotionEvent e) { setIslandHidden(false); }
                });
        islandTouch = new FrameLayout(this);
        final float[] touchDownRaw = {0f, 0f};
        final boolean[] touchDownExcluded = {false};
        islandTouch.setOnTouchListener((v, event) -> {
            if (isIslandHidden() && !homeVisible && !movieMode) {
                restoreDetector.onTouchEvent(event);
                return true;
            }
            if (island == null) return false;
            int act = event.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                touchDownRaw[0] = event.getRawX();
                touchDownRaw[1] = event.getRawY();
                boolean excl = false;
                android.graphics.Rect sr = screenRectOf(islandSeekRow);
                if (sr != null && sr.contains((int) event.getRawX(), (int) event.getRawY())) excl = true;
                android.graphics.Rect cr = screenRectOf(islandCustomWrap);
                if (!excl && cr != null && cr.contains((int) event.getRawX(), (int) event.getRawY())) excl = true;
                android.graphics.Rect rr = screenRectOf(islandReplyText);
                if (!excl && rr != null && rr.contains((int) event.getRawX(), (int) event.getRawY())) excl = true;
                touchDownExcluded[0] = excl;
            }
            if (act == MotionEvent.ACTION_UP) {
                float dx = event.getRawX() - touchDownRaw[0];
                float dy = event.getRawY() - touchDownRaw[1];
                if (!touchDownExcluded[0]) {
                if (Math.abs(dx) > dp(40) && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                    // Sideways swipe anywhere on the island — even starting on a
                    // clickable child (button/hero tile), which would otherwise
                    // swallow the gesture before the island listener sees UP.
                    // Cancel the child's press stream and cycle instead.
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    int[] cloc = new int[2];
                    island.getLocationOnScreen(cloc);
                    cancel.setLocation(event.getRawX() - cloc[0], event.getRawY() - cloc[1]);
                    island.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    cycleIslandBySwipe(dx < 0 ? 1 : -1);
                    return true;
                }
                if (dy < -dp(36) && -dy > Math.abs(dx) * 1.2f && !islandMerged) {
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    int[] cloc = new int[2];
                    island.getLocationOnScreen(cloc);
                    cancel.setLocation(event.getRawX() - cloc[0], event.getRawY() - cloc[1]);
                    island.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    collapseToBezel();
                    return true;
                }
                }
            }
            MotionEvent copy = MotionEvent.obtain(event);
            int[] loc = new int[2];
            island.getLocationOnScreen(loc);
            copy.setLocation(event.getRawX() - loc[0], event.getRawY() - loc[1]);
            island.dispatchTouchEvent(copy);
            copy.recycle();
            return true;
        });

        // Restore target after a long-press hide. It is invisible and only present while
        // the island is hidden, so it cannot steal touches from the normal island.
        islandRestore = new View(this);
        islandRestore.setBackgroundColor(0x00000000);
        islandRestore.setClickable(true);
        islandRestore.setFocusable(false);
        islandRestore.setContentDescription("Show the NOVA Dynamic Island");
        islandHost.addView(islandRestore, new FrameLayout.LayoutParams(
                dp(96), dp(30), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        islandRestore.setVisibility(View.GONE);
        islandRestore.setOnLongClickListener(v -> {
            setIslandHidden(false);
            return true;
        });

        // Keyboard rule: while the IME is up the island collapses so its controls
        // do not compete with typing; it returns when the IME closes.
        islandHost.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            if (!morphing) handler.post(syncTouch);
        });
        islandHost.getViewTreeObserver().addOnGlobalLayoutListener(this::checkKeyboardState);
        if (Build.VERSION.SDK_INT >= 30) {
            islandHost.setOnApplyWindowInsetsListener((v, insets) -> {
                checkKeyboardState(insets);
                return insets;
            });
        }
    }

    /** Collapses the floating island while the soft keyboard is visible. */
    private void checkKeyboardState() {
        checkKeyboardState(null);
    }

    private void checkKeyboardState(WindowInsets insets) {
        if (islandHost == null) return;
        android.graphics.Rect visible = new android.graphics.Rect();
        islandHost.getWindowVisibleDisplayFrame(visible);
        int screenH = getResources().getDisplayMetrics().heightPixels;
        boolean keyboard = screenH - visible.bottom > dp(140);
        if (!keyboard && Build.VERSION.SDK_INT >= 30) {
            if (insets == null) insets = islandHost.getRootWindowInsets();
            keyboard = insets != null && insets.isVisible(WindowInsets.Type.ime());
        }
        if (!keyboard) keyboard = imeWindowHeight() > dp(140);
        if (keyboard == keyboardShown) return;
        keyboardShown = keyboard;
        if (keyboard && getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean("island_keyboard_collapse", true)) {
            setIslandExpanded(false);
            setIslandMerged(false);
        }
    }

    /** Best-effort IME height for overlay windows that never get the IME insets. */
    private int imeWindowHeight() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm == null) return 0;
            java.lang.reflect.Method method = imm.getClass()
                    .getMethod("getInputMethodWindowVisibleHeight");
            Object value = method.invoke(imm);
            return value instanceof Integer ? (Integer) value : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private boolean isIslandHidden() {
        return getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean("island_hidden", false);
    }

    private void setIslandHidden(boolean hidden) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean("island_hidden", hidden).apply();
        islandExpanded = false;
        islandMerged = false;
        mergePending = false;
        morphing = false;
        handler.removeCallbacks(collapseIsland);
        handler.removeCallbacks(mergeIsland);
        if (islandLayoutAnimator != null) islandLayoutAnimator.cancel();
        morphing = false;
        if (island != null && islandChildLp != null) {
            islandChildLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            islandChildLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            islandChildLp.topMargin = restingTop(false);
            island.setLayoutParams(islandChildLp);
        }
        handler.post(syncTouch);
        if (islandLabels != null) {
            islandLabels.setAlpha(1f);
            islandLabels.setVisibility(View.VISIBLE);
        }
        Toast.makeText(this, hidden
                        ? "Island hidden · long-press the top edge to restore"
                        : "Dynamic Island restored",
                Toast.LENGTH_SHORT).show();
        render();
    }

    private TextView islandSeekTimeLabel() {
        TextView label = new TextView(this);
        label.setTextColor(0xFF9A9FA8);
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
        if (islandHeroLyrics != null) {
            islandHeroLyrics.animate().cancel();
            islandHeroLyrics.setTranslationY(0f);
            islandHeroLyrics.setAlpha(1f);
        }
        if (islandHeroPrev != null) {
            islandHeroPrev.animate().cancel();
            resetHeroView(islandHeroPrev);
        }
        if (islandHeroLine != null) {
            islandHeroLine.animate().cancel();
            resetHeroView(islandHeroLine);
        }
        if (islandHeroNext != null) {
            islandHeroNext.animate().cancel();
            resetHeroView(islandHeroNext);
        }
    }

    /** Rolls the lyric stack one slot: the incoming line rises from below
     *  (or above, going backward) growing into the current slot while the
     *  current line slides into the previous/next slot shrinking and
     *  fading to dim style; texts swap at the end with transforms reset. */
    private void rollHeroLyrics(boolean forward, String prev, String cur, String next) {
        final int gen = ++heroRollGen;
        final LinearLayout box = islandHeroLyrics;
        if (box == null || islandHeroPrev == null || islandHeroLine == null
                || islandHeroNext == null) return;
        float step = forward
                ? islandHeroNext.getTop() - islandHeroLine.getTop()
                : islandHeroLine.getTop() - islandHeroPrev.getTop();
        if (step <= 0) {
            setHeroText(islandHeroPrev, prev);
            setHeroText(islandHeroLine, cur);
            setHeroText(islandHeroNext, next);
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
                    setHeroText(islandHeroPrev, prev);
                    setHeroText(islandHeroLine, cur);
                    setHeroText(islandHeroNext, next);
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
        if (islandHeroArt == null) return;
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) spinning = false;
        if (spinning && !heroSpinning) {
            heroSpinning = true;
            if (heroSpinAnimator == null) {
                heroSpinAnimator = android.animation.ObjectAnimator.ofFloat(
                        islandHeroArt, "rotation", 0f, 360f);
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
        if (islandEqBars == null) return;
        if (playing && Motion.isPowerSaver()) playing = false;
        if (playing && !islandEqRunning) {
            islandEqRunning = true;
            if (startEqVisualizer()) {
                handler.removeCallbacks(eqPoll);
                handler.post(eqPoll);
                return;
            }
            if (islandEqAnimator == null) {
                islandEqAnimator = ValueAnimator.ofFloat(0f, 1f);
                islandEqAnimator.setDuration(440L);
                islandEqAnimator.setRepeatMode(ValueAnimator.REVERSE);
                islandEqAnimator.setRepeatCount(ValueAnimator.INFINITE);
                islandEqAnimator.addUpdateListener(a -> {
                    float f = (Float) a.getAnimatedValue();
                    for (int i = 0; i < islandEqBars.length; i++) {
                        double wave = Math.abs(Math.sin((f + i * 0.23f) * Math.PI));
                        islandEqBars[i].setScaleY(0.3f + 0.7f * (float) wave);
                    }
                });
            }
            islandEqAnimator.start();
        } else if (!playing && islandEqRunning) {
            islandEqRunning = false;
            handler.removeCallbacks(eqPoll);
            if (islandEqAnimator != null) islandEqAnimator.cancel();
            if (eqVisualizer != null) {
                try { eqVisualizer.setEnabled(false); }
                catch (RuntimeException ignored) { }
            }
            for (View bar : islandEqBars) bar.setScaleY(0.3f);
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
        handler.removeCallbacks(eqPoll);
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
        for (int i = 0; i < islandEqBars.length && i < eqLevels.length; i++) {
            eqLevels[i] += (targets[i] - eqLevels[i]) * 0.45f;
            islandEqBars[i].setScaleY(eqLevels[i]);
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

    private ImageView islandControlButton(int iconRes, String description, Runnable action) {
        ImageView button = new ImageView(this);
        button.setImageResource(iconRes);
        button.setColorFilter(0xFFFFFFFF);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(9), dp(9), dp(9), dp(9));
        button.setContentDescription(description);
        button.setBackground(NovaTheme.pill(this, 16, 0x1AFFFFFF, 0x1FFFFFFF));
        button.setClickable(true);
        Motion.applyPress(button);
        TouchFx.attach(button, 0xFFFFFFFF);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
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

    /** Forces the island open on the TabCast panel (QC tile on / tile hold). */
    static void showTabCastDetail(Context c) {
        IslandOverlayService s = instance;
        if (s == null) {
            if (c != null && c.getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getBoolean(KEY_OVERLAY_ON, false)) {
                start(c);
                new Handler(Looper.getMainLooper()).postDelayed(() -> showTabCastDetail(c), 700L);
            }
            return;
        }
        s.handler.post(() -> s.forceKind("tabcast", 25000L));
    }

    /** Forces the island open on the generic tile-detail panel (tile hold). */
    static void showTileDetail(Context c, String tileId, String title, int iconRes,
            java.util.function.Supplier<String> detail,
            java.util.function.Supplier<String> actionLabel, Runnable action) {
        pendingTileId = tileId == null ? "" : tileId;
        pendingTileTitle = title == null ? "" : title;
        pendingTileIcon = iconRes;
        pendingTileDetail = detail;
        pendingTileActionLabel = actionLabel;
        pendingTileAction = action;
        pendingTileUntilMs = System.currentTimeMillis() + 25000L;
        IslandOverlayService s = instance;
        if (s == null) {
            if (c != null && c.getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getBoolean(KEY_OVERLAY_ON, false)) {
                start(c);
                new Handler(Looper.getMainLooper()).postDelayed(() -> forceKindNow("tile"), 700L);
            }
            return;
        }
        s.handler.post(() -> s.forceKind("tile", 25000L));
    }

    private static void forceKindNow(String kind) {
        IslandOverlayService s = instance;
        if (s != null) s.handler.post(() -> s.forceKind(kind, 25000L));
    }

    /** Re-renders the TabCast panel when service state/stats change. */
    static void pokeTabCast() {
        IslandOverlayService s = instance;
        if (s != null && "tabcast".equals(s.islandKind)) {
            s.handler.post(() -> { if (s.island != null) s.render(); });
        }
    }

    private void forceKind(String kind, long ms) {
        forcedKind = kind;
        forcedKindUntilMs = System.currentTimeMillis() + ms;
        islandKind = kind;
        islandCycleDirty = false;
        if (islandMerged) setIslandMerged(false);
        setIslandExpanded(true);
        render();
    }

    /** Expands the floating island in place; it stays open while used, collapsing after 10s idle. */
    private void setIslandExpanded(boolean expanded) {
        islandExpanded = expanded;
        if (!expanded) NoticeStack.close();
        if (!expanded) {
            qcInlineShown = false;
            qcInlineMore = false;
        }
        handler.removeCallbacks(collapseIsland);
        if (expanded) {
            if (!qcInlineShown) handler.postDelayed(collapseIsland, 10000L);
            handler.removeCallbacks(mergeIsland);
            mergePending = false;
        } else {
            scheduleIslandMerge();
        }
        if (island == null || islandControls == null) return;
        if (!expanded) hideIslandReply();
        animateIslandLayout();
        if (expanded) {
            ViewGroup row = (ViewGroup) islandControls;
            for (int i = 0; i < row.getChildCount(); i++) {
                Motion.pop(row.getChildAt(i), 0.55f, i * 45L, 300L);
            }
            if (islandNavRow != null && islandNavRow.getVisibility() == View.VISIBLE) {
                for (int i = 0; i < islandNavRow.getChildCount(); i++) {
                    Motion.pop(islandNavRow.getChildAt(i), 0.55f, i * 45L, 300L);
                }
            }
            if (islandArt != null && islandArt.getVisibility() == View.VISIBLE) {
                Motion.pop(islandArt, 0.9f, 0L, 260L);
            } else if (islandIcon != null) {
                Motion.pop(islandIcon, 0.85f, 0L, 260L);
            }
        }
    }

    private android.graphics.Rect screenRectOf(View view) {
        if (view == null || !view.isShown() || view.getWidth() <= 0) return null;
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return new android.graphics.Rect(loc[0], loc[1],
                loc[0] + view.getWidth(), loc[1] + view.getHeight());
    }

    // ---- Inline Quick Controls: the whole QC lives in the expanded island ----

    private void ensureHostHeightForIsland() {
        if (islandLp == null || islandHost == null || islandHost.getParent() == null
                || wm == null || island == null) return;
        int need = Math.min(getResources().getDisplayMetrics().heightPixels,
                island.getBottom() + dp(16));
        if (need > islandLp.height) {
            islandLp.height = need;
            try { wm.updateViewLayout(islandHost, islandLp); } catch (RuntimeException ignored) { }
        }
    }

    private void findQcTorch() {
        qcCam = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        if (qcCam == null) return;
        try {
            for (String id : qcCam.getCameraIdList()) {
                CameraCharacteristics cc = qcCam.getCameraCharacteristics(id);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && facing != null
                        && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    qcTorchId = id;
                    break;
                }
            }
        } catch (CameraAccessException | RuntimeException ignored) { }
    }

    private static final String[][] QC_TILE_META = {
            {"wifi", "Wi-Fi"}, {"bluetooth", "Bluetooth"}, {"data", "Mobile data"},
            {"airplane", "Airplane"}, {"dark", "Dark mode"}, {"dnd", "Do not disturb"},
            {"optimizer", "Optimizer"}, {"battery", "Battery saver"},
            {"rotate", "Auto-rotate"}, {"auto_brightness", "Auto brightness"},
            {"flashlight", "Flashlight"}, {"screenshot", "Screenshot"},
            {"record", "Screen record"}, {"power", "Power menu"},
            {"notifications", "Notifications"}, {"island", "Dynamic Island"},
            {"settings", "NOVA settings"}, {"clock", "Date & time"}
    };

    private static int qcIconOf(String id) {
        switch (id) {
            case "wifi": return R.drawable.ic_wifi;
            case "bluetooth": return R.drawable.ic_bluetooth;
            case "data": return R.drawable.ic_data;
            case "airplane": return R.drawable.ic_airplane;
            case "dark": return R.drawable.ic_moon;
            case "dnd": return R.drawable.ic_bell;
            case "optimizer": return R.drawable.ic_app_optimizer;
            case "battery": return R.drawable.ic_battery;
            case "rotate": return R.drawable.ic_rotate;
            case "auto_brightness": return R.drawable.ic_sun;
            case "flashlight": return R.drawable.ic_flashlight;
            case "screenshot": return R.drawable.ic_capture;
            case "record": return R.drawable.ic_record;
            case "power": return R.drawable.ic_power;
            case "notifications": return R.drawable.ic_nav_controls;
            case "island": return R.drawable.ic_sparkle;
            case "settings": return R.drawable.ic_settings;
            case "clock": return R.drawable.ic_timer;
            default: return R.drawable.ic_sparkle;
        }
    }

    private static String qcTitleOf(String id) {
        for (String[] m : QC_TILE_META) if (m[0].equals(id)) return m[1];
        return id;
    }

    private java.util.List<String> qcVisibleOrder() {
        android.content.SharedPreferences prefs =
                getSharedPreferences(QuickControls.PREFS, MODE_PRIVATE);
        java.util.List<String> order = new ArrayList<>();
        String csv = prefs.getString(QuickControls.KEY_ORDER, "");
        if (csv != null && !csv.isEmpty()) {
            for (String part : csv.split(",")) {
                String id = part.trim();
                if (!id.isEmpty() && !order.contains(id)) order.add(id);
            }
        }
        for (String[] m : QC_TILE_META) if (!order.contains(m[0])) order.add(m[0]);
        java.util.Set<String> hidden = new java.util.LinkedHashSet<>();
        String hcsv = prefs.getString(QuickControls.KEY_HIDDEN, "");
        if (hcsv != null && !hcsv.isEmpty()) {
            for (String part : hcsv.split(",")) {
                String id = part.trim();
                if (!id.isEmpty()) hidden.add(id);
            }
        }
        java.util.List<String> visible = new ArrayList<>();
        for (String id : order) if (!hidden.contains(id)) visible.add(id);
        return visible;
    }

    private boolean qcLandscape() {
        return getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    private android.widget.ScrollView buildQcSection() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(4), dp(10), dp(4), dp(2));
        qcTilesBox = new LinearLayout(this);
        qcTilesBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(qcTilesBox);

        LinearLayout briRow = new LinearLayout(this);
        briRow.setOrientation(LinearLayout.HORIZONTAL);
        briRow.setGravity(Gravity.CENTER_VERTICAL);
        briRow.setPadding(dp(3), dp(6), dp(3), 0);
        TextView briLabel = qcSliderLabel("Brightness");
        briRow.addView(briLabel, new LinearLayout.LayoutParams(dp(64),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        qcBrightnessBar = new SeekBar(this);
        qcBrightnessBar.setMax(245);
        qcBrightnessBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        qcBrightnessBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                qcDetent(bar, progress, 245);
                qcSetBrightness(progress + 10, false);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { qcSliderDragging = true; qcLastDetent = -1; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                qcSliderDragging = false;
                if (!qcSetBrightness(bar.getProgress() + 10, true)) {
                    syncQcSliders();
                    qcRequestWriteSettings();
                }
            }
        });
        briRow.addView(qcBrightnessBar, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(briRow);

        qcVolumeRow = new LinearLayout(this);
        qcVolumeRow.setOrientation(LinearLayout.HORIZONTAL);
        qcVolumeRow.setGravity(Gravity.CENTER_VERTICAL);
        qcVolumeRow.setPadding(dp(3), dp(2), dp(3), 0);
        qcVolumeRow.setVisibility(View.GONE);
        TextView volLabel = qcSliderLabel("Volume");
        qcVolumeRow.addView(volLabel, new LinearLayout.LayoutParams(dp(64),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        qcVolumeBar = new SeekBar(this);
        qcVolumeBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        qcVolumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                qcDetent(bar, progress, Math.max(1, bar.getMax()));
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                try {
                    if (am != null) am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                } catch (RuntimeException ex) {
                    qcToast("Can't change volume");
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { qcSliderDragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) { qcSliderDragging = false; }
        });
        qcVolumeRow.addView(qcVolumeBar, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(qcVolumeRow);

        qcMoreBtn = new TextView(this);
        qcMoreBtn.setText("More");
        qcMoreBtn.setTextSize(11f);
        qcMoreBtn.setGravity(Gravity.CENTER);
        qcMoreBtn.setPadding(dp(18), dp(7), dp(18), dp(7));
        GradientDrawable moreBg = new GradientDrawable();
        moreBg.setCornerRadius(dp(20));
        moreBg.setColor(0x26FFFFFF);
        qcMoreBtn.setBackground(moreBg);
        qcMoreBtn.setTextColor(NovaTheme.TEXT);
        qcMoreBtn.setClickable(true);
        Motion.applyPress(qcMoreBtn);
        qcMoreBtn.setOnClickListener(v -> {
            qcInlineMore = !qcInlineMore;
            qcOrderKey = null;
            refreshQcTiles();
            animateIslandLayout();
            island.post(this::ensureHostHeightForIsland);
        });
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL);
        moreLp.topMargin = dp(8);
        box.addView(qcMoreBtn, moreLp);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setVisibility(View.GONE);
        scroll.addView(box);
        return scroll;
    }

    private TextView qcSliderLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(NovaTheme.DIM);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPadding(dp(4), 0, 0, 0);
        return label;
    }

    private void buildQcTiles(java.util.List<String> visible) {
        if (qcTilesBox == null) return;
        qcTilesBox.removeAllViews();
        qcTileRoots.clear();
        int limit = qcInlineMore ? visible.size() : Math.min(8, visible.size());
        int perRow = qcLandscape() ? 6 : 4;
        LinearLayout row = null;
        for (int i = 0; i < limit; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                qcTilesBox.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            String id = visible.get(i);
            LinearLayout tile = makeQcTile(id);
            qcTileRoots.put(id, tile);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(tile, lp);
        }
        if (row != null && limit % perRow != 0) {
            for (int i = limit % perRow; i < perRow; i++) {
                row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            }
        }
        if (qcMoreBtn != null) {
            qcMoreBtn.setVisibility(visible.size() > 8 ? View.VISIBLE : View.GONE);
        }
    }

    private LinearLayout makeQcTile(final String id) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        boolean land = qcLandscape();
        tile.setPadding(dp(land ? 3 : 4), dp(land ? 6 : 10), dp(land ? 3 : 4), dp(land ? 6 : 8));
        tile.setMinimumHeight(dp(land ? 50 : 76));
        int iconSz = dp(land ? 17 : 22);
        tile.setClickable(true);
        Motion.applyPress(tile);
        TouchFx.attach(tile, NovaTheme.ACCENT);
        tile.setOnClickListener(v -> qcRunTile(id));
        tile.setOnLongClickListener(v -> {
            TouchFx.tick(v, true);
            showTileDetailFor(id);
            return true;
        });

        FrameLayout iconWrap = new FrameLayout(this);
        ImageView icon = new ImageView(this);
        icon.setImageResource(qcIconOf(id));
        icon.setTag("icon");
        iconWrap.addView(icon, new FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER));
        android.widget.ProgressBar spin = new android.widget.ProgressBar(this);
        spin.setTag("spin");
        spin.setVisibility(View.GONE);
        iconWrap.addView(spin, new FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER));
        tile.addView(iconWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView label = new TextView(this);
        label.setTag("label");
        label.setText(qcTitleOf(id));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, land ? 9.5f : 11f);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView sub = new TextView(this);
        sub.setTag("sub");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, land ? 8f : 9f);
        sub.setGravity(Gravity.CENTER);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(sub, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return tile;
    }

    private void refreshQcTiles() {
        if (qcSection == null || qcTilesBox == null) return;
        java.util.List<String> visible = qcVisibleOrder();
        String key = TextUtils.join(",", visible) + "|" + qcInlineMore + "|" + qcLandscape();
        if (!key.equals(qcOrderKey)) {
            buildQcTiles(visible);
            qcOrderKey = key;
        }
        for (java.util.Map.Entry<String, LinearLayout> e : qcTileRoots.entrySet()) {
            restyleQcTile(e.getKey(), e.getValue());
        }
        if (qcMoreBtn != null) qcMoreBtn.setText(qcInlineMore ? "Less" : "More");
        if (qcVolumeRow != null) {
            qcVolumeRow.setVisibility(qcInlineMore ? View.VISIBLE : View.GONE);
        }
        if (!qcSliderDragging) syncQcSliders();
        if (qcSection != null) {
            ViewGroup.LayoutParams lp = qcSection.getLayoutParams();
            if (lp != null) {
                int want = qcLandscape()
                        ? dp(qcInlineMore ? 228 : 188)
                        : ViewGroup.LayoutParams.WRAP_CONTENT;
                if (lp.height != want) {
                    lp.height = want;
                    qcSection.setLayoutParams(lp);
                }
            }
        }
    }

    private void restyleQcTile(String id, LinearLayout root) {
        boolean active = qcTileActive(id);
        boolean unavail = qcTileUnavailable(id);
        boolean busy = qcBusy.contains(id);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(active ? NovaTheme.ACCENT : NovaTheme.TILE);
        root.setBackground(bg);
        TouchFx.onActive(root, active, NovaTheme.ACCENT);
        root.setAlpha(unavail ? 0.45f : 1f);
        root.setEnabled(!busy);
        ImageView icon = (ImageView) root.findViewWithTag("icon");
        android.widget.ProgressBar spin = (android.widget.ProgressBar) root.findViewWithTag("spin");
        TextView label = (TextView) root.findViewWithTag("label");
        TextView sub = (TextView) root.findViewWithTag("sub");
        if (icon != null) {
            icon.setColorFilter(active ? NovaTheme.BG : NovaTheme.TEXT);
            icon.setVisibility(busy ? View.GONE : View.VISIBLE);
        }
        if (spin != null) {
            spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(
                    active ? NovaTheme.BG : NovaTheme.TEXT));
            spin.setVisibility(busy ? View.VISIBLE : View.GONE);
        }
        if (label != null) label.setTextColor(active ? NovaTheme.BG : NovaTheme.TEXT);
        if (sub != null) {
            sub.setText(qcTileSub(id));
            sub.setTextColor(active ? 0xCC0B1B3A : NovaTheme.DIM);
        }
    }

    private void syncQcSliders() {
        try {
            if (qcBrightnessBar != null) {
                int cur = Settings.System.getInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, 128);
                qcBrightnessBar.setProgress(Math.max(0, Math.min(245, cur - 10)));
            }
        } catch (RuntimeException ignored) { }
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null && qcVolumeBar != null) {
                int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                qcVolumeBar.setMax(max);
                qcVolumeBar.setProgress(am.getStreamVolume(AudioManager.STREAM_MUSIC));
            }
        } catch (RuntimeException ignored) { }
    }

    // ---- QC tile state (mirrors QuickControls) ----

    private boolean qcShizukuReady() { return NovaShizuku.canUse(); }

    private boolean qcNavReady() {
        return getSharedPreferences(NavService.PREFS, MODE_PRIVATE)
                .getBoolean(NavService.KEY_SERVICE_READY, false);
    }

    private boolean qcWifiOn() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            return wm != null && wm.isWifiEnabled();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean qcBluetoothOn() {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            return adapter != null && adapter.isEnabled();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean qcMobileDataOn() {
        try {
            return Settings.Global.getInt(getContentResolver(), "mobile_data", 0) == 1;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean qcAirplaneOn() {
        try {
            return Settings.Global.getInt(getContentResolver(),
                    Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean qcRotationOn() {
        try {
            return Settings.System.getInt(getContentResolver(),
                    Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean qcAutoBrightnessOn() {
        try {
            return Settings.System.getInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean qcDarkOn() {
        int mode = getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    private boolean qcTileActive(String id) {
        switch (id) {
            case "wifi": return qcWifiOn();
            case "bluetooth": return qcBluetoothOn();
            case "data": return qcMobileDataOn();
            case "airplane": return qcAirplaneOn();
            case "dark": return qcDarkOn();
            case "dnd": return QuickControls.dnd(this);
            case "battery": return QuickControls.batterySaver(this);
            case "rotate": return qcRotationOn();
            case "auto_brightness": return qcAutoBrightnessOn();
            case "flashlight": return qcTorchOn;
            case "record": return ScreenRecordService.isRecording();
            case "tabcast": return TabCastService.isRunning();
            case "island": return !isIslandHidden();
            default: return false;
        }
    }

    private boolean qcTileUnavailable(String id) {
        switch (id) {
            case "flashlight": return qcTorchId == null;
            case "screenshot":
            case "power":
            case "notifications": return !qcNavReady();
            default: return false;
        }
    }

    private String qcTileSub(String id) {
        if (qcBusy.contains(id)) return "Working\u2026";
        switch (id) {
            case "wifi": return !qcShizukuReady() ? "Shortcut" : (qcWifiOn() ? "On" : "Off");
            case "bluetooth": return qcBluetoothOn() ? "On" : "Off";
            case "data": return !qcShizukuReady() ? "Shortcut" : (qcMobileDataOn() ? "On" : "Off");
            case "airplane": return !qcShizukuReady() ? "Shortcut" : (qcAirplaneOn() ? "On" : "Off");
            case "dark": return !qcShizukuReady() ? "Shortcut" : (qcDarkOn() ? "System on" : "System off");
            case "dnd": return QuickControls.dnd(this) ? "On \u00B7 NOVA" : "Off \u00B7 NOVA";
            case "battery": return QuickControls.batterySaver(this) ? "On \u00B7 NOVA" : "Off \u00B7 NOVA";
            case "rotate": return qcRotationOn() ? "On" : "Portrait";
            case "auto_brightness": return qcAutoBrightnessOn() ? "On" : "Off";
            case "flashlight": return qcTorchId == null ? "Unavailable" : (qcTorchOn ? "On" : "Off");
            case "screenshot": return qcNavReady() ? "" : "Needs nav";
            case "record":
                return ScreenRecordService.isRecording()
                        ? (ScreenRecordService.isPaused() ? "Paused" : ScreenRecordService.elapsedLabel() + " \u00B7 "
                                + ScreenRecordService.audioLabel(ScreenRecordService.audioMode()))
                        : "";
            case "power": return qcNavReady() ? "" : "Needs nav";
            case "notifications": return qcNavReady() ? "" : "Needs nav";
            case "tabcast": return TabCastService.isRunning() ? "On" : "Off";
            case "island": return isIslandHidden() ? "Hidden" : "Visible";
            case "settings": return Lite.ON ? "Setup" : "Launcher";
            case "optimizer": return "Open";
            case "clock": return "Open";
            default: return "";
        }
    }

    private void qcToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int qcLastDetent = -1;

    /** A light tick each time a slider crosses 0 / 25 / 50 / 75 / 100 percent. */
    private void qcDetent(View bar, int progress, int max) {
        int d = Math.round(progress * 4f / Math.max(1, max));
        if (d != qcLastDetent) {
            if (qcLastDetent != -1) TouchFx.tick(bar, d == 0 || d == 4);
            qcLastDetent = d;
        }
    }

    /** The first three tiles in your Quick Controls order, one tap away in the expanded island. */
    private void refreshFavs(boolean show) {
        if (islandFavRow == null) return;
        int before = islandFavRow.getVisibility();
        islandFavRow.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        java.util.List<String> all = qcVisibleOrder();
        java.util.List<String> favs = new java.util.ArrayList<>();
        for (String id : all) {
            if (favs.size() >= 3) break;
            if ("settings".equals(id) || "clock".equals(id)) continue;
            favs.add(id);
        }
        String key = TextUtils.join(",", favs) + "|" + qcLandscape();
        if (!key.equals(qcFavKey)) {
            qcFavKey = key;
            islandFavRow.removeAllViews();
            qcFavRoots.clear();
            for (String id : favs) {
                LinearLayout tile = makeQcTile(id);
                qcFavRoots.put(id, tile);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(3), dp(6), dp(3), dp(2));
                islandFavRow.addView(tile, lp);
            }
        }
        for (java.util.Map.Entry<String, LinearLayout> e : qcFavRoots.entrySet()) {
            restyleQcTile(e.getKey(), e.getValue());
        }
        if (before != View.VISIBLE) fadeInRow(islandFavRow, before);
    }

    private TextView islandLabel(float sp, boolean strong) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(strong ? 0xFFF2F3F5 : 0xFF9A9FA8);
        t.setTypeface(strong ? NovaType.strong() : Typeface.DEFAULT);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private TextView islandTextButton(String label, Runnable action) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        b.setTypeface(NovaType.strong());
        b.setTextColor(0xFFFFFFFF);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(38));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setBackground(NovaTheme.pill(this, 19, 0xFF23262C, 0x1FFFFFFF));
        b.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        b.setLayoutParams(lp);
        Motion.applyPressSoft(b);
        TouchFx.attach(b, NovaTheme.ACCENT);
        if (action != null) b.setOnClickListener(v -> action.run());
        return b;
    }

    private void openTabCastTool() {
        try {
            Intent i = new Intent(this, NovaAppActivity.class);
            i.putExtra(NovaAppActivity.EXTRA_TOOL, "tabcast");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (RuntimeException ignored) { }
        restartIslandCollapse();
    }

    private void updateBattRow() {
        if (islandBattRow == null || battPctView == null) return;
        setTextIfChanged(battPctView, batteryPercent >= 0 ? batteryPercent + "%" : "");
        setTextIfChanged(battStateView, charging ? "Charging" : "Plugged in");
    }

    private void updateTabCastRow() {
        if (islandTabRow == null) return;
        setTextIfChanged(tabStateView, TabCastService.stateText);
        String code = TabCastService.tabcastCode;
        String lan = TabCastService.lanEndpoint(this);
        String line = "";
        if (code != null && !code.isEmpty()) line = "Code " + code;
        if (lan != null) line += (line.isEmpty() ? "" : " \u00B7 ") + lan;
        if (line.isEmpty()) line = "Signaling: PeerJS cloud";
        setTextIfChanged(tabCodeView, line);
        String stats = TabCastService.tabcastStats;
        setTextIfChanged(tabStatsView, stats == null ? "" : stats);
    }

    private void updateTileRow() {
        if (islandTileRow == null) return;
        setTextIfChanged(tileTitleView, pendingTileTitle);
        String d = pendingTileDetail != null ? pendingTileDetail.get() : "";
        setTextIfChanged(tileDetailView, d == null ? "" : d);
        String label = pendingTileActionLabel != null ? pendingTileActionLabel.get() : "";
        if (tileActionView != null) setTextIfChanged(tileActionView, label == null ? "" : label);
        if (tileSettingsView != null) {
            tileSettingsView.setVisibility(
                    qcSettingsActionFor(pendingTileId) != null ? View.VISIBLE : View.GONE);
        }
    }

    private String qcSettingsActionFor(String id) {
        switch (id) {
            case "wifi": return Settings.ACTION_WIFI_SETTINGS;
            case "bluetooth": return Settings.ACTION_BLUETOOTH_SETTINGS;
            case "data": return Settings.ACTION_DATA_ROAMING_SETTINGS;
            case "airplane": return Settings.ACTION_AIRPLANE_MODE_SETTINGS;
            case "dark": case "rotate": case "auto_brightness":
                return Settings.ACTION_DISPLAY_SETTINGS;
            case "dnd": return Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS;
            case "battery": return Settings.ACTION_BATTERY_SAVER_SETTINGS;
            default: return null;
        }
    }

    /** Long-press a tile: island expands downward with its live state + working actions. */
    private void showTileDetailFor(String id) {
        showTileDetail(this, id, qcTitleOf(id), qcIconOf(id),
                () -> qcTileSub(id),
                () -> "tabcast".equals(id)
                        ? (TabCastService.isRunning() ? "Disconnect" : "Turn on")
                        : (qcTileActive(id) ? "Turn off" : "Turn on"),
                () -> {
                    qcRunTile(id);
                    qcRefreshLater();
                    if ("tabcast".equals(id) && TabCastService.isRunning()) {
                        showTabCastDetail(this);
                    }
                });
    }

    /** Long-press a tile: jump to that feature's own system settings page. */
    private void qcTileOptions(String id) {
        String action;
        switch (id) {
            case "wifi": action = Settings.ACTION_WIFI_SETTINGS; break;
            case "bluetooth": action = Settings.ACTION_BLUETOOTH_SETTINGS; break;
            case "data": action = Settings.ACTION_DATA_ROAMING_SETTINGS; break;
            case "airplane": action = Settings.ACTION_AIRPLANE_MODE_SETTINGS; break;
            case "dark": case "rotate": case "auto_brightness": action = Settings.ACTION_DISPLAY_SETTINGS; break;
            case "dnd": action = Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS; break;
            case "battery": action = Settings.ACTION_BATTERY_SAVER_SETTINGS; break;
            default: return;
        }
        qcStartSettings(action);
    }

    private void qcStartSettings(String action) {
        try {
            startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException ex) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException ex2) {
                qcToast("Can't open settings");
            }
        }
    }

    /** Writes brightness: system settings when allowed, else through Shizuku. */
    private boolean qcSetBrightness(int value, boolean force) {
        if (Settings.System.canWrite(this)) {
            try {
                Settings.System.putInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, value);
                return true;
            } catch (RuntimeException ignored) { }
        }
        return NovaShizuku.setBrightness(this, value, force);
    }

    private void qcRequestWriteSettings() {
        qcToast("Allow NOVA Launcher to modify system settings, then come back");
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException ex) {
            qcStartSettings(Settings.ACTION_SETTINGS);
        }
    }

    private void qcOpenInternetPanel() {
        qcStartSettings(Build.VERSION.SDK_INT >= 29
                ? Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                : Settings.ACTION_WIFI_SETTINGS);
    }

    private void qcRefreshLater() {
        refreshQcTiles();
        handler.postDelayed(this::refreshQcTiles, 1200L);
    }

    private void qcRunShell(final String id, String command) {
        qcBusy.add(id);
        refreshQcTiles();
        NovaShizuku.exec(this, command, (ok, output) -> {
            qcBusy.remove(id);
            if (!ok) qcToast("That control didn't work on this device");
            refreshQcTiles();
            handler.postDelayed(this::refreshQcTiles, 1200L);
        });
    }

    private void qcNavAction(final String action) {
        setIslandExpanded(false);
        handler.postDelayed(() -> NavService.sendCommand(this, action), 260L);
    }

    private void qcRunTile(String id) {
        if (qcBusy.contains(id)) return;
        if (qcTileUnavailable(id)) {
            if ("screenshot".equals(id) || "power".equals(id)) {
                qcToast("Enable NOVA Navigation in Accessibility settings first");
                qcStartSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            } else if ("flashlight".equals(id)) {
                qcToast("No flashlight found");
            }
            return;
        }
        switch (id) {
            case "wifi": {
                boolean on = qcWifiOn();
                boolean changed = false;
                try {
                    WifiManager wm = (WifiManager) getApplicationContext()
                            .getSystemService(Context.WIFI_SERVICE);
                    changed = wm != null && wm.setWifiEnabled(!on);
                } catch (RuntimeException ignored) { }
                if (changed) qcRefreshLater();
                else if (qcShizukuReady()) qcRunShell(id, "svc wifi " + (on ? "disable" : "enable"));
                else qcOpenInternetPanel();
                break;
            }
            case "bluetooth": {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null) { qcToast("No Bluetooth adapter"); break; }
                boolean on = adapter.isEnabled();
                boolean changed = false;
                try { changed = on ? adapter.disable() : adapter.enable(); }
                catch (RuntimeException ignored) { }
                if (changed) qcRefreshLater();
                else if (qcShizukuReady()) {
                    qcRunShell(id, "cmd bluetooth_manager " + (on ? "disable" : "enable"));
                } else qcStartSettings(Settings.ACTION_BLUETOOTH_SETTINGS);
                break;
            }
            case "data":
                if (qcShizukuReady()) {
                    qcRunShell(id, "svc data " + (qcMobileDataOn() ? "disable" : "enable"));
                } else qcOpenInternetPanel();
                break;
            case "airplane":
                if (!qcShizukuReady()) {
                    qcStartSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS);
                } else {
                    boolean on = qcAirplaneOn();
                    qcRunShell(id, "cmd connectivity airplane-mode " + (on ? "disable" : "enable")
                            + " || (settings put global airplane_mode_on " + (on ? 0 : 1)
                            + " && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state "
                            + (!on) + ")");
                }
                break;
            case "dark":
                if (!qcShizukuReady()) {
                    qcStartSettings(Settings.ACTION_DISPLAY_SETTINGS);
                } else {
                    qcRunShell(id, "cmd uimode night " + (qcDarkOn() ? "no" : "yes"));
                }
                break;
            case "dnd":
                QuickControls.setDnd(this, !QuickControls.dnd(this));
                refreshQcTiles();
                break;
            case "battery":
                QuickControls.setBatterySaver(this, !QuickControls.batterySaver(this));
                Motion.sync(this);
                refreshQcTiles();
                break;
            case "rotate":
                if (!Settings.System.canWrite(this)) { qcRequestWriteSettings(); break; }
                try {
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.ACCELEROMETER_ROTATION, qcRotationOn() ? 0 : 1);
                } catch (RuntimeException ex) {
                    qcToast("Can't change rotation");
                }
                refreshQcTiles();
                break;
            case "auto_brightness": {
                if (!Settings.System.canWrite(this)) { qcRequestWriteSettings(); break; }
                boolean on = qcAutoBrightnessOn();
                try {
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            on ? Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                                    : Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
                    if (on) {
                        int cur = Settings.System.getInt(getContentResolver(),
                                Settings.System.SCREEN_BRIGHTNESS, 128);
                        if (cur < 10) {
                            Settings.System.putInt(getContentResolver(),
                                    Settings.System.SCREEN_BRIGHTNESS, 128);
                        }
                    }
                } catch (RuntimeException ex) {
                    qcToast("Can't change auto brightness");
                }
                refreshQcTiles();
                break;
            }
            case "flashlight":
                if (qcTorchId == null || qcCam == null) { qcToast("No flashlight found"); break; }
                try {
                    qcCam.setTorchMode(qcTorchId, !qcTorchOn);
                } catch (Exception ex) {
                    qcToast("Can't use the flashlight right now");
                }
                break;
            case "screenshot": qcNavAction(NavService.NAV_SCREENSHOT); break;
            case "record":
                if (ScreenRecordService.isRecording()) {
                    ScreenRecordService.stop(this);
                    refreshQcTiles();
                } else {
                    // Consent + audio picker flow lives in QuickControlsActivity.
                    try {
                        startActivity(new Intent(this, QuickControlsActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (RuntimeException ignored) { }
                }
                break;
            case "power": qcNavAction(NavService.NAV_POWER); break;
            case "notifications": qcNavAction(NavService.NAV_NOTIFICATIONS); break;
            case "island": {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean("island_hidden", !isIslandHidden())
                        .apply();
                Intent intent = new Intent(QuickControls.ACTION_STATE);
                intent.setPackage(getPackageName());
                sendBroadcast(intent);
                refreshQcTiles();
                render();
                break;
            }
            case "settings":
                try {
                    startActivity(new Intent(this, LiteActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
                } catch (RuntimeException ignored) { }
                break;
            case "optimizer":
                if (Settings.canDrawOverlays(this)) {
                    FloatToolsService.openTool(this, "optimizer");
                } else {
                    try {
                        startActivity(new Intent(this, LiteActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
                    } catch (RuntimeException ignored) { }
                }
                break;
            case "clock":
                qcStartSettings(Settings.ACTION_DATE_SETTINGS);
                break;
            case "tabcast":
                if (TabCastService.isRunning()) {
                    TabCastService.stopNow(this);
                } else {
                    TabCastService.ensure(this);
                    showTabCastDetail(this);
                }
                qcRefreshLater();
                break;
            default:
                break;
        }
    }

    private void setIslandFocusable(boolean focusable) {
        if (islandLp == null || wm == null || island == null || islandHost == null) return;
        if (focusable) {
            islandLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            islandLp.flags |= WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        } else {
            islandLp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            islandLp.flags &= ~WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        }
        try { wm.updateViewLayout(islandHost, islandLp); } catch (RuntimeException ignored) { }
    }

    private void showIslandReply() {
        if (islandReplyRow == null || islandReplyText == null) return;
        islandReplyRow.setVisibility(View.VISIBLE);
        Motion.pop(islandReplyRow, 0.95f, 0L, 200L);
        restartIslandCollapse();
        setIslandFocusable(true);
        islandReplyText.requestFocus();
        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(islandReplyText, 0);
    }

    private void hideIslandReply() {
        if (islandReplyRow != null) islandReplyRow.setVisibility(View.GONE);
        if (islandReplyText != null) {
            islandReplyText.setText("");
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(islandReplyText.getWindowToken(), 0);
        }
        setIslandFocusable(false);
    }

    private void sendIslandReply() {
        String text = islandReplyText == null ? ""
                : islandReplyText.getText().toString().trim();
        boolean ok = DynamicIslandService.replyToLatest(text);
        hideIslandReply();
        restartIslandCollapse();
        render();
        Toast.makeText(this, ok ? "Reply sent" : "Couldn't send reply", Toast.LENGTH_SHORT).show();
    }

    /** Kind the island will show for this snapshot (same rule render() uses). */
    /** Tabs the island can show for this snapshot, in cycle order. */
    private ArrayList<String> islandKindOptions(DynamicIslandService.Snapshot state) {
        ArrayList<String> options = new ArrayList<>();
        if (!TextUtils.isEmpty(state.timerLabel)) options.add("timer");
        if (TabCastService.isRunning()) options.add("tabcast");
        if (System.currentTimeMillis() < pendingTileUntilMs) options.add("tile");
        if (!TextUtils.isEmpty(state.musicTitle)) options.add("music");
        if (charging) options.add("charging");
        if (!QuickControls.dnd(this) && !TextUtils.isEmpty(state.notificationTitle)) options.add("notification");
        if (options.isEmpty()) options.add("battery");
        return options;
    }

    private String resolveIslandKind(DynamicIslandService.Snapshot state) {
        ArrayList<String> options = islandKindOptions(state);
        if (forcedKind != null && System.currentTimeMillis() < forcedKindUntilMs
                && options.contains(forcedKind)) {
            islandKind = forcedKind;
            return islandKind;
        }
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
        if (islandControls != null) islandControls.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (qcSection != null) {
            int qcBefore = qcSection.getVisibility();
            qcSection.setVisibility(expanded && qcInlineShown ? View.VISIBLE : View.GONE);
            if (expanded && qcBefore != View.VISIBLE) {
                fadeInRow(qcSection, qcBefore);
                refreshQcTiles();
            }
        }
        refreshFavs(expanded && !qcInlineShown);
        if (islandRecRow != null) {
            int recBefore = islandRecRow.getVisibility();
            boolean showRec = expanded && ScreenRecordService.isRecording();
            islandRecRow.setVisibility(showRec ? View.VISIBLE : View.GONE);
            if (showRec) fadeInRow(islandRecRow, recBefore);
        }
        if (islandNavRow != null) islandNavRow.setVisibility(expanded && navSurfaceHidden() ? View.VISIBLE : View.GONE);
        if (islandMusicRow != null) {
            int musicRowBefore = islandMusicRow.getVisibility();
            islandMusicRow.setVisibility(expanded && music ? View.VISIBLE : View.GONE);
            if (expanded && music && musicRowBefore != View.VISIBLE) {
                fadeInRow(islandHeroTitle, musicRowBefore);
            }
        }
        if (islandSeekRow != null) islandSeekRow.setVisibility(expanded && musicSeek ? View.VISIBLE : View.GONE);
        if (islandCustomWrap != null) islandCustomWrap.setVisibility(expanded && showCustom ? View.VISIBLE : View.GONE);
        if (islandTabRow != null) {
            int tabBefore = islandTabRow.getVisibility();
            islandTabRow.setVisibility(expanded && "tabcast".equals(kind) ? View.VISIBLE : View.GONE);
            if (expanded && tabBefore != View.VISIBLE) fadeInRow(islandTabRow, tabBefore);
        }
        if (islandTileRow != null) {
            int tileBefore = islandTileRow.getVisibility();
            islandTileRow.setVisibility(expanded && "tile".equals(kind) ? View.VISIBLE : View.GONE);
            if (expanded && tileBefore != View.VISIBLE) fadeInRow(islandTileRow, tileBefore);
        }
        if (islandBattRow != null) {
            int battBefore = islandBattRow.getVisibility();
            boolean showBatt = expanded && charging && qcInlineShown;
            islandBattRow.setVisibility(showBatt ? View.VISIBLE : View.GONE);
            if (showBatt && battBefore != View.VISIBLE) fadeInRow(islandBattRow, battBefore);
        }
        // Stacked expanded cards: the charging wave shows whenever expanded
        // and plugged in, under the primary card (music etc.); it only
        // replaces the main row when charging itself is the primary kind.
        // Never behind Quick Controls: opening QC (inline or activity)
        // closes the liquid wave; the pill keeps showing the percent.
        boolean showWave = expanded && charging && !qcInlineShown && !qcActivityOpen;
        if (chargingWave != null) chargingWave.setVisibility(showWave ? View.VISIBLE : View.GONE);
        if (chargingWater != null) chargingWater.setActive(showWave);
        if (islandMainRow != null) islandMainRow.setVisibility(
                showWave && "charging".equals(kind) ? View.GONE : View.VISIBLE);
    }

    /** True when a re-render would show or hide an expanded row (seek bar, music, custom). */
    private boolean expandedRowsWouldChange() {
        DynamicIslandService.Snapshot state = DynamicIslandService.snapshot();
        String kind = resolveIslandKind(state);
        boolean music = "music".equals(kind);
        boolean seek = music && state.seekFraction >= 0;
        boolean custom = music && state.customActionLabels != null
                && !state.customActionLabels.isEmpty();
        return (islandRecRow != null && (islandRecRow.getVisibility() == View.VISIBLE)
                        != ScreenRecordService.isRecording())
                || (islandMusicRow != null && (islandMusicRow.getVisibility() == View.VISIBLE) != music)
                || (islandNavRow != null
                        && (islandNavRow.getVisibility() == View.VISIBLE) != navSurfaceHidden())
                || (islandSeekRow != null && (islandSeekRow.getVisibility() == View.VISIBLE) != seek)
                || (islandCustomWrap != null && (islandCustomWrap.getVisibility() == View.VISIBLE) != custom)
                || (islandTabRow != null && (islandTabRow.getVisibility() == View.VISIBLE)
                        != ("tabcast".equals(kind) && TabCastService.isRunning()))
                || (islandTileRow != null && (islandTileRow.getVisibility() == View.VISIBLE)
                        != ("tile".equals(kind) && System.currentTimeMillis() < pendingTileUntilMs))
                || (islandBattRow != null && (islandBattRow.getVisibility() == View.VISIBLE)
                        != (charging && qcInlineShown));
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
     * Single morph animator for the floating island: merge/unmerge and expand/collapse
     * share it, animating width, height, top margin and label alpha to one composed target.
     * Everything happens inside the fixed drawing window, so the window itself is never
     * resized (that was what made the pill jump sideways).
     */
    private void animateIslandLayout() {
        if (island == null || islandHost == null || islandChildLp == null || wm == null) return;
        if (islandLp != null && islandHost.getParent() != null) {
            int x = islandXOffset();
            if (islandLp.x != x) {
                islandLp.x = x;
                try { wm.updateViewLayout(islandHost, islandLp); } catch (RuntimeException ignored) { }
            }
        }
        final int generation = ++islandAnimGeneration;
        if (islandLayoutAnimator != null) {
            islandLayoutAnimator.cancel();
            islandLayoutAnimator = null;
        }

        final boolean merged = islandMerged;
        final boolean expanded = islandExpanded;
        final int startWidth = island.getWidth();
        final int startHeight = island.getHeight();
        final int startTop = islandChildLp.topMargin;
        final float startAlpha = islandLabels.getAlpha();

        int visControls = islandControls == null ? View.GONE : islandControls.getVisibility();
        int visNav = islandNavRow == null ? View.GONE : islandNavRow.getVisibility();
        int visMusic = islandMusicRow == null ? View.GONE : islandMusicRow.getVisibility();
        int visSeek = islandSeekRow == null ? View.GONE : islandSeekRow.getVisibility();
        int visCustom = islandCustomWrap == null ? View.GONE : islandCustomWrap.getVisibility();
        int visTab = islandTabRow == null ? View.GONE : islandTabRow.getVisibility();
        int visTile = islandTileRow == null ? View.GONE : islandTileRow.getVisibility();
        int visBatt = islandBattRow == null ? View.GONE : islandBattRow.getVisibility();
        applyExpandedRows(expanded);

        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int endWidth;
        int endHeight;
        int compactHeight = 0;
        if (merged) {
            // Measure the compact pill with the labels already gone.
            islandLabels.setVisibility(View.GONE);
            island.measure(View.MeasureSpec.makeMeasureSpec(screenWidth, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            endWidth = islandCircle() ? dp(38) : island.getMeasuredWidth();
            endHeight = mergedIslandSize();
            islandLabels.setVisibility(View.VISIBLE);
        } else {
            islandLabels.setVisibility(View.VISIBLE);
            // Compact pill is the base; the expanded island spans the screen
            // (seek bar to the bezels) and is capped at 20% of the screen height.
            applyExpandedRows(false);
            island.measure(View.MeasureSpec.makeMeasureSpec(screenWidth, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int compactWidth = island.getMeasuredWidth();
            compactHeight = island.getMeasuredHeight();
            applyExpandedRows(expanded);
            int maxExpandedW = screenWidth;
            if (getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE) {
                maxExpandedW = Math.min(screenWidth, dp(460) + dp(16));
            }
            island.measure(View.MeasureSpec.makeMeasureSpec(maxExpandedW, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            endWidth = expanded ? Math.max(compactWidth, maxExpandedW - dp(16)) : compactWidth;
            endHeight = expanded ? island.getMeasuredHeight() : compactHeight;
        }
        // Expand upward (seek/expanded grows toward the bezel instead of
        // dropping down over the status bar) when the pref is on: the
        // island's bottom stays fixed at the collapsed pill bottom, so
        // the expansion grows upward only.
        final int endTop;
        if (merged) {
            endTop = restingTop(merged);
        } else if (expanded && islandExpandUp()) {
            endTop = Math.max(0, restingTop(false) + compactHeight - endHeight);
        } else {
            endTop = restingTop(false);
        }
        final float endAlpha = merged ? 0f : 1f;

        if (!expanded) {
            // Keep the old rows on screen while the island shrinks; hide at the end.
            if (islandControls != null) islandControls.setVisibility(visControls);
            if (islandNavRow != null) islandNavRow.setVisibility(visNav);
            if (islandMusicRow != null) islandMusicRow.setVisibility(visMusic);
            if (islandSeekRow != null) islandSeekRow.setVisibility(visSeek);
            if (islandCustomWrap != null) islandCustomWrap.setVisibility(visCustom);
            if (islandTabRow != null) islandTabRow.setVisibility(visTab);
            if (islandTileRow != null) islandTileRow.setVisibility(visTile);
            if (islandBattRow != null) islandBattRow.setVisibility(visBatt);
        }

        if (startWidth <= 0 || startHeight <= 0 || endWidth <= 0 || endHeight <= 0) {
            finishIslandLayout(merged, expanded, endTop, endAlpha, endWidth, endHeight);
            return;
        }

        morphing = true;
        syncTouchWindow();
        island.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        islandMorphElevation = island.getElevation();
        island.setElevation(0f);
        islandChildLp.width = startWidth;
        islandChildLp.height = startHeight;
        island.setLayoutParams(islandChildLp);

        islandLayoutAnimator = ValueAnimator.ofFloat(0f, 1f);
        long settle = islandSettleMs;
        islandSettleMs = 0;
        final long morphMs = settle > 0 ? settle
                : Motion.potatoOn(this) ? 1L : merged ? 420L : expanded ? 520L : 380L;
        islandLayoutAnimator.setDuration(morphMs);
        // Spring: expand overshoots a touch and settles, collapse barely, merge none.
        islandLayoutAnimator.setInterpolator(new SpringInterpolator(
                merged ? 1f : expanded ? 0.62f : 0.82f, morphMs));
        islandLayoutAnimator.addUpdateListener(a -> {
            float f = (Float) a.getAnimatedValue();
            islandChildLp.width = startWidth + Math.round((endWidth - startWidth) * f);
            islandChildLp.height = startHeight + Math.round((endHeight - startHeight) * f);
            islandChildLp.topMargin = startTop + Math.round((endTop - startTop) * f);
            island.setLayoutParams(islandChildLp);
            islandLabels.setAlpha(startAlpha + (endAlpha - startAlpha) * f);
            // Rows share the same progress as the size, so content can never
            // appear before the pill has widened to make room for it.
            float rows = expanded ? f : 1f - f;
            if (islandControls != null) islandControls.setAlpha(rows);
            if (islandNavRow != null) islandNavRow.setAlpha(rows);
            if (islandMusicRow != null) islandMusicRow.setAlpha(rows);
            // The seek bar row does not fade with the morph.
            if (islandCustomWrap != null) islandCustomWrap.setAlpha(rows);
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

    /** Lands the island on wrap-content at its destination and re-aims the touch window. */
    /** In the 38dp bezel circle the 12dp side padding pushes the icon right; shift it back to the middle. */
    private void centerBezelContent(boolean merged) {
        float shiftIcon = 0f, shiftArt = 0f;
        if (merged && islandCircle()) {
            shiftIcon = -(dp(12) - (dp(38) - dp(22)) / 2f);
            shiftArt = -(dp(12) - (dp(38) - dp(30)) / 2f);
        }
        if (islandIcon != null) islandIcon.animate().translationX(shiftIcon).setDuration(220).start();
        if (islandArt != null) islandArt.animate().translationX(shiftArt).setDuration(220).start();
    }

    private void finishIslandLayout(boolean merged, boolean expanded, int endTop, float endAlpha, int endWidth, int endHeight) {
        if (island == null || islandChildLp == null) return;
        island.setLayerType(View.LAYER_TYPE_NONE, null);
        island.setElevation(islandMorphElevation);
        // Hide/restore the rows and labels *before* the final layout pass: applying
        // wrap-content while the old rows are still visible makes the island flash
        // back to its expanded size for one frame (the close flicker).
        if (!expanded) {
            applyExpandedRows(false);
            // Rows faded out with the morph; restore their alpha for later reveals.
            if (islandControls != null) islandControls.setAlpha(1f);
            if (islandNavRow != null) islandNavRow.setAlpha(1f);
            if (islandMusicRow != null) islandMusicRow.setAlpha(1f);
            if (islandCustomWrap != null) islandCustomWrap.setAlpha(1f);
        }
        if (islandLabels != null) {
            islandLabels.setAlpha(endAlpha);
            islandLabels.setVisibility(merged ? View.GONE : View.VISIBLE);
        }
        centerBezelContent(merged);
        islandChildLp.width = merged && islandCircle() ? dp(38)
                : expanded && !merged ? endWidth : ViewGroup.LayoutParams.WRAP_CONTENT;
        islandChildLp.height = merged ? mergedIslandSize()
                : expanded ? endHeight : ViewGroup.LayoutParams.WRAP_CONTENT;
        islandChildLp.topMargin = endTop;
        island.setLayoutParams(islandChildLp);
        morphing = false;
        handler.removeCallbacks(syncTouch);
        handler.post(syncTouch);
        if (island != null) island.post(this::ensureHostHeightForIsland);
    }

    /** Opens Quick Controls over the current app, via NavService when available. */
    // ---- island <-> Quick Controls morph (over other apps) ----

    private void qcSnapshot() {
        if (island == null) return;
        qcSavedMerged = islandMerged;
        qcSavedExpanded = islandExpanded;
        qcSavedW = island.getWidth();
        qcSavedH = island.getHeight();
        qcSavedTop = islandChildLp != null ? islandChildLp.topMargin : restingTop(islandMerged);
    }

    private void qcCancelTimers() {
        handler.removeCallbacks(collapseIsland);
        handler.removeCallbacks(mergeIsland);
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
        int top = restingTop(false);
        if (land) {
            int cw = Math.max(dp(300), Math.min(dp(460), screenW - dp(36)));
            int left = (screenW - cw) / 2;
            return new android.graphics.Rect(left, top, left + cw, top + dp(360));
        }
        return new android.graphics.Rect(dp(12), top, screenW - dp(12), top + dp(430));
    }

    private void qcApplyScrub(float p) {
        if (islandChildLp == null) return;
        islandChildLp.width = qcSavedW + Math.round((qcSheet.width() - qcSavedW) * p);
        islandChildLp.height = qcSavedH + Math.round((qcSheet.height() - qcSavedH) * p);
        islandChildLp.topMargin = qcSavedTop + Math.round((qcSheetTopMargin - qcSavedTop) * p);
        island.setLayoutParams(islandChildLp);
        if (islandLabels != null) {
            islandLabels.setAlpha(qcSavedMerged ? 0f : 1f - p);
        }
        if (islandIcon != null) islandIcon.setAlpha(1f - p);
    }

    /** Grows the fixed island host window (top-anchored, grow-only) so a
     *  morph to a taller-than-420dp sheet is never cropped by the window. */
    private void ensureHostHeightForSheet() {
        if (islandLp == null || islandHost == null || islandHost.getParent() == null || wm == null) return;
        int need = Math.min(getResources().getDisplayMetrics().heightPixels,
                qcSheet.bottom + dp(16));
        if (need > islandLp.height) {
            islandLp.height = need;
            try { wm.updateViewLayout(islandHost, islandLp); } catch (RuntimeException ignored) { }
        }
    }

    private void qcMorphToSheet(long dur, Runnable done) {
        if (islandChildLp == null || island == null) {
            if (done != null) done.run();
            return;
        }
        ensureHostHeightForSheet();
        final int generation = ++islandAnimGeneration;
        if (islandLayoutAnimator != null) islandLayoutAnimator.cancel();
        applyExpandedRows(false);
        morphing = true;
        final int startW = islandChildLp.width > 0 ? islandChildLp.width
                : Math.max(qcSavedW, island.getWidth());
        final int startH = islandChildLp.height > 0 ? islandChildLp.height
                : Math.max(qcSavedH, island.getHeight());
        final int startTop = islandChildLp.topMargin;
        final float startAlpha = islandLabels != null ? islandLabels.getAlpha() : 0f;
        islandChildLp.width = startW;
        islandChildLp.height = startH;
        island.setLayoutParams(islandChildLp);
        islandLayoutAnimator = ValueAnimator.ofFloat(0f, 1f);
        islandLayoutAnimator.setDuration(Motion.potatoOn(this) ? 1L : dur);
        islandLayoutAnimator.setInterpolator(new SpringInterpolator(1f, dur));
        islandLayoutAnimator.addUpdateListener(a -> {
            float f = (Float) a.getAnimatedValue();
            islandChildLp.width = startW + Math.round((qcSheet.width() - startW) * f);
            islandChildLp.height = startH + Math.round((qcSheet.height() - startH) * f);
            islandChildLp.topMargin = startTop + Math.round((qcSheetTopMargin - startTop) * f);
            island.setLayoutParams(islandChildLp);
            if (islandLabels != null) {
                islandLabels.setAlpha(startAlpha * (1f - f));
            }
            if (islandIcon != null) islandIcon.setAlpha(1f - f);
        });
        islandLayoutAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation != islandAnimGeneration) return;
                islandLayoutAnimator = null;
                morphing = false;
                handler.post(syncTouch);
                if (done != null) done.run();
            }
        });
        islandLayoutAnimator.start();
    }

    void qcFadeIslandOut() {
        if (island == null) return;
        qcCardShown = true;
        handler.removeCallbacks(qcOpenTimeout);
        island.animate().cancel();
        qcPhaseGen++;
        qcOpenPhase = true;
        island.setVisibility(View.GONE);
        island.setAlpha(1f);
        handler.post(syncTouch);
    }

    void qcRevealScrub(float p) {
        if (island == null || islandChildLp == null) return;
        ensureHostHeightForSheet();
        if (qcSpringbackPending) {
            qcSpringbackPending = false;
            qcPhaseGen++;
            island.animate().cancel();
        }
        if (!qcRevealed) {
            qcRevealed = true;
            qcPhaseGen++;
            qcOpenPhase = false;
            morphing = true;
            island.animate().cancel();
            islandChildLp.width = qcSheet.width();
            islandChildLp.height = qcSheet.height();
            islandChildLp.topMargin = qcSheetTopMargin;
            island.setLayoutParams(islandChildLp);
            island.setAlpha(0f);
            island.setVisibility(View.VISIBLE);
            if (islandLabels != null) islandLabels.setAlpha(0f);
            handler.post(syncTouch);
        }
        island.setAlpha(Math.min(1f, p * 1.4f));
        islandChildLp.width = qcSheet.width() + Math.round((qcSavedW - qcSheet.width()) * p);
        islandChildLp.height = qcSheet.height() + Math.round((qcSavedH - qcSheet.height()) * p);
        islandChildLp.topMargin = qcSheetTopMargin + Math.round((qcSavedTop - qcSheetTopMargin) * p);
        island.setLayoutParams(islandChildLp);
    }

    void qcHideIslandAgain() {
        if (island == null) return;
        island.animate().cancel();
        qcSpringbackPending = false;
        qcPhaseGen++;
        qcOpenPhase = true;
        qcRevealed = false;
        island.setVisibility(View.GONE);
        island.setAlpha(1f);
        handler.post(syncTouch);
    }

    void qcLandedClosed() {
        qcPhaseGen++;
        qcActivityOpen = false;
        qcSpringbackPending = false;
        handler.removeCallbacks(qcOpenTimeout);
        qcMorphActive = false;
        qcOpenPhase = false;
        qcRevealed = false;
        qcCardShown = false;
        qcDragTouch = false;
        morphing = false;
        if (island == null) return;
        island.animate().cancel();
        island.setAlpha(1f);
        if (islandIcon != null) islandIcon.setAlpha(1f);
        island.setVisibility(View.VISIBLE);
        // Force-restore synchronously: a generation-cancelled restore
        // animation (new morphs starting during close) previously left
        // the island stranded at sheet size with faded-out rows.
        if (islandLayoutAnimator != null) {
            islandLayoutAnimator.cancel();
            islandLayoutAnimator = null;
        }
        islandMerged = qcSavedMerged;
        islandExpanded = qcSavedExpanded;
        morphing = false;
        if (islandChildLp != null) {
            islandChildLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            islandChildLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            islandChildLp.topMargin = restingTop(islandMerged);
            island.setLayoutParams(islandChildLp);
        }
        applyExpandedRows(islandExpanded);
        if (islandLabels != null) {
            islandLabels.setAlpha(islandMerged ? 0f : 1f);
            islandLabels.setVisibility(islandMerged ? View.GONE : View.VISIBLE);
        }
        if (islandControls != null) islandControls.setAlpha(1f);
        if (islandNavRow != null) islandNavRow.setAlpha(1f);
        if (islandMusicRow != null) islandMusicRow.setAlpha(1f);
        if (islandSeekRow != null) islandSeekRow.setAlpha(1f);
        if (islandCustomWrap != null) islandCustomWrap.setAlpha(1f);
        animateIslandLayout();
        if (qcSavedExpanded) restartIslandCollapse();
        else if (!qcSavedMerged) scheduleIslandMerge();
        handler.post(syncTouch);
        handler.post(this::render);
    }

    private void openQcFromIslandOverlay() {
        if (island == null) return;
        qcScrubbing = false;
        qcDragTouch = false;
        if (islandExpanded && qcSection != null && qcSection.getVisibility() == View.VISIBLE) {
            qcInlineMore = !qcInlineMore;
            buildQcTiles(qcVisibleOrder());
            qcOrderKey = null;
            animateIslandLayout();
            if (island != null) island.post(this::ensureHostHeightForIsland);
            return;
        }
        qcInlineMore = false;
        qcInlineShown = true;
        // Opening from the bezel circle: leave the merged state first, or the
        // expand morph targets the circle again and the sheet squeezes back down.
        if (islandMerged) {
            islandMerged = false;
            handler.removeCallbacks(mergeIsland);
            mergePending = false;
        }
        setIslandExpanded(true);
        refreshQcTiles();
        if (island != null) island.post(this::ensureHostHeightForIsland);
    }

    private void openQuickControls() {
        if (qcMorphActive) return;
        if (chargingWave != null) chargingWave.setVisibility(View.GONE);
        if (chargingWater != null) chargingWater.setActive(false);
        if (isIslandHidden() || movieMode || island == null
                || island.getVisibility() != View.VISIBLE || homeVisible) {
            launchQcActivityPlain();
        } else {
            openQcFromIslandOverlay();
        }
    }

    private void launchQcActivityPlain() {
        android.content.SharedPreferences nav =
                getSharedPreferences(NavService.PREFS, MODE_PRIVATE);
        if (nav.getBoolean(NavService.KEY_SERVICE_READY, false)) {
            // NavService is system-bound, so it can launch over the foreground app
            // where this plain background service would be blocked.
            NavService.sendCommand(this, NavService.NAV_QUICK_CONTROLS);
            return;
        }
        try {
            startActivity(new Intent(this, QuickControlsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException ignored) { }
    }

    /** Swipe on the island: next/previous notification when there are several, else next update. */
    /** Moves to the next/previous tab relative to the tab currently shown,
     *  so every tab (charging, music, ...) is reachable in both directions
     *  even as the tab list changes. */
    private void cycleIslandTab(int delta) {
        ArrayList<String> options = islandKindOptions(DynamicIslandService.snapshot());
        if (options.size() <= 1) return;
        int index = options.indexOf(islandKind);
        if (index < 0) index = delta > 0 ? -1 : 0;
        int next = Math.floorMod(index + delta, options.size());
        islandKind = options.get(next);
        islandCycle = next;
        islandCycleDirty = false;
    }

    private void cycleIslandBySwipe(int delta) {
        DynamicIslandService.Snapshot snap = DynamicIslandService.snapshot();
        boolean hasNotice = snap != null && snap.notificationTitle != null
                && !snap.notificationTitle.isEmpty();
        if (hasNotice && !"notification".equals(islandKind)) {
            // First sideways swipe lands on the notification preview;
            // further swipes cycle through the remembered notifications,
            // and at either end fall through to cycling island tabs.
            ArrayList<String> options = islandKindOptions(snap);
            int idx = options.indexOf("notification");
            if (idx >= 0) {
                islandKind = "notification";
                islandCycle = idx;
                islandCycleDirty = false;
                restartIslandCollapse();
                render();
                return;
            }
        }
        if ("notification".equals(islandKind) && DynamicIslandService.cycleNotification(delta)) {
            restartIslandCollapse();
            render();
            return;
        }
        cycleIslandTab(delta);
        restartIslandCollapse();
        render();
    }

    private void restartIslandCollapse() {
        if (!islandExpanded) return;
        handler.removeCallbacks(collapseIsland);
        if (qcInlineShown) return;
        handler.postDelayed(collapseIsland, 10000L);
    }

    /** After ~5 idle seconds the floating island shrinks up into the camera bezel. */
    /** Swipe up: close whatever is open (seek, QC, notices) and tuck the island into the bezel. */
    private void collapseToBezel() {
        handler.removeCallbacks(collapseIsland);
        handler.removeCallbacks(mergeIsland);
        mergePending = false;
        NoticeStack.close();
        if (islandExpanded) {
            islandExpanded = false;
            qcInlineShown = false;
            qcInlineMore = false;
            hideIslandReply();
        }
        islandMerged = false; // force the merge path to run from the current size
        setIslandMerged(true);
    }

    private void scheduleIslandMerge() {
        if (islandExpanded || islandMerged || island == null) {
            handler.removeCallbacks(mergeIsland);
            mergePending = false;
            return;
        }
        // Content renders happen every few seconds; they must not postpone the merge.
        if (mergePending) return;
        mergePending = true;
        handler.postDelayed(mergeIsland, 4500L);
    }

    /** Stable identity of what the merged pill is showing; seek ticks are not identity changes. */
    private static String notificationKey(DynamicIslandService.Snapshot s) {
        return s.notificationTitle + "|" + s.notificationPackage + "|" + s.notificationCount;
    }

    private static String musicKey(DynamicIslandService.Snapshot s) {
        return s.musicTitle + "|" + s.musicDetail + "|" + s.musicPackage + "|" + s.musicPlaying;
    }

    private boolean mergedContentChanged() {
        DynamicIslandService.Snapshot s = DynamicIslandService.snapshot();
        return batteryPercent != mergedBattery || charging != mergedCharging
                || !notificationKey(s).equals(mergedNotificationKey)
                || !musicKey(s).equals(mergedMusicKey);
    }

    private void setIslandMerged(boolean merged) {
        if (island == null || islandLp == null || islandLabels == null || wm == null) return;
        if (merged == islandMerged && island.getHeight() > 0) {
            if (!merged) scheduleIslandMerge();
            return;
        }
        islandMerged = merged;
        handler.removeCallbacks(mergeIsland);
        if (merged) NoticeStack.close();
        mergePending = false;
        if (merged) {
            DynamicIslandService.Snapshot s = DynamicIslandService.snapshot();
            mergedNotificationKey = notificationKey(s);
            mergedMusicKey = musicKey(s);
            mergedBattery = batteryPercent;
            mergedCharging = charging;
        }
        animateIslandLayout();
        if (!merged) scheduleIslandMerge();
    }

    private void refreshCustomActions(java.util.List<String> labels) {
        String key = TextUtils.join("|", labels);
        if (key.equals(lastCustomKey)) return;
        lastCustomKey = key;
        islandCustomRow.removeAllViews();
        for (int i = 0; i < labels.size(); i++) {
            final int index = i;
            TextView pill = new TextView(this);
            pill.setText(labels.get(i));
            pill.setTextColor(0xFFFFFFFF);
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
                render();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            pill.setLayoutParams(lp);
            islandCustomRow.addView(pill);
        }
    }

    private String lastPeekKey = "";
    private boolean peekPrimed;

    /** A fresh notification pops a small card out of the island for a moment. */
    private void maybePeek() {
        DynamicIslandService.Snapshot s = DynamicIslandService.snapshot();
        if (s == null || TextUtils.isEmpty(s.notificationTitle)) return;
        String key = notificationKey(s);
        if (key.equals(lastPeekKey)) return;
        boolean first = !peekPrimed;
        peekPrimed = true;
        lastPeekKey = key;
        if (first || islandExpanded || qcInlineShown || QuickControls.dnd(this)
                || NoticeStack.isOpen() || Motion.isPowerSaver()) return;
        if (!islandMerged && "notification".equals(resolveIslandKind(s))) return;
        java.util.List<String[]> list = DynamicIslandService.noticeList();
        if (!list.isEmpty()) NoticeStack.peek(this, list.get(0));
    }

    private void render() {
        if (island == null) return;
        applyIslandSurface();
        if (qcMorphActive) {
            island.setVisibility(qcOpenPhase || qcCardShown ? View.GONE : View.VISIBLE);
            if (islandRestore != null) islandRestore.setVisibility(View.GONE);
            handler.post(syncTouch);
            return;
        }
        boolean hidden = isIslandHidden() || homeVisible || movieMode || qcActivityOpen;
        island.setVisibility(hidden ? View.GONE : View.VISIBLE);
        if (!hidden) island.setAlpha(1f);
        if (islandRestore != null) {
            islandRestore.setVisibility(isIslandHidden() && !homeVisible && !movieMode
                    ? View.VISIBLE : View.GONE);
        }
        handler.post(syncTouch);
        if (hidden) return;
        maybePeek();
        checkKeyboardState();
        if (!morphing && islandChildLp != null
                && islandChildLp.topMargin != restingTop(islandMerged)
                && !(islandExpanded && islandExpandUp() && !islandMerged)) {
            islandChildLp.topMargin = restingTop(islandMerged);
            island.setLayoutParams(islandChildLp);
        }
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
            setIconIfChanged(islandIcon, R.drawable.ic_record);
            islandIcon.setColorFilter(0xFFFF6B6B);
            setTextIfChanged(islandTitle, "Screen recording");
            String recDetail = ScreenRecordService.elapsedLabel() + " · "
                    + ScreenRecordService.audioLabel(ScreenRecordService.audioMode());
            setTextIfChanged(islandDetail, islandExpanded
                    ? appendStatus(recDetail, batteryStatus) : recDetail);
        } else if ("timer".equals(islandKind)) {
            setIconIfChanged(islandIcon, R.drawable.ic_timer);
            islandIcon.setColorFilter(0xFFFFB224);
            setTextIfChanged(islandTitle, state.timerLabel);
            String timerDetail = !TextUtils.isEmpty(state.pomodoroLabel)
                    ? state.pomodoroLabel + (state.timerRunning ? "" : " · paused")
                    : (state.timerRunning ? "Timer running" : "Timer paused");
            String compactTimerDetail = !TextUtils.isEmpty(state.pomodoroLabel)
                    ? ((state.pomodoroLabel.startsWith("Break") ? "Break" : "Focus")
                            + (state.timerRunning ? "" : " · paused"))
                    : (state.timerRunning ? "Running" : "Paused");
            setTextIfChanged(islandDetail, islandExpanded
                    ? appendStatus(timerDetail, batteryStatus) : compactTimerDetail);
        } else if ("music".equals(islandKind)) {
            setIconIfChanged(islandIcon, shownPlaying ? R.drawable.ic_note : R.drawable.ic_pause);
            islandIcon.setColorFilter(0xFFFFCB66);
            setTextIfChanged(islandTitle, state.musicTitle);
            String line = (shownPlaying ? "Now playing" : "Paused")
                    + (TextUtils.isEmpty(state.musicDetail) ? "" : " · " + state.musicDetail);
            // Music detail: no battery/charging suffix (per scope decision).
            setTextIfChanged(islandDetail, line);
            islandPackage = state.musicPackage;
            artToShow = state.musicArt;
            String heroLine = !TextUtils.isEmpty(state.musicLyrics) ? state.musicLyrics
                    : !TextUtils.isEmpty(state.musicMeta) ? state.musicMeta : state.musicDetail;
            setTextIfChanged(islandHeroTitle, state.musicTitle);
            String oldPrev = tagText(islandHeroPrev);
            String oldNext = tagText(islandHeroNext);
            String oldCur = tagText(islandHeroLine);
            boolean unchanged = oldCur.equals(heroLine)
                    && oldPrev.equals(state.musicPrevLyrics)
                    && oldNext.equals(state.musicNextLyrics);
            boolean forward = !TextUtils.isEmpty(oldNext) && heroLine.equals(oldNext);
            boolean backward = !TextUtils.isEmpty(oldPrev) && heroLine.equals(oldPrev);
            if (unchanged) {
                // Same lines (routine poll render): leave any roll running.
            } else if ((forward || backward)
                    && android.animation.ValueAnimator.areAnimatorsEnabled()
                    && islandHeroLine.getHeight() > 0) {
                rollHeroLyrics(forward, state.musicPrevLyrics, heroLine, state.musicNextLyrics);
            } else {
                cancelHeroRoll();
                setTextWithFade(islandHeroPrev, state.musicPrevLyrics);
                setTextWithFade(islandHeroLine, heroLine);
                setTextWithFade(islandHeroNext, state.musicNextLyrics);
            }
        } else if ("tabcast".equals(islandKind)) {
            setIconIfChanged(islandIcon, R.drawable.ic_radio);
            islandIcon.setColorFilter(0xFFFFB224);
            setTextIfChanged(islandTitle, "TabCast");
            setTextIfChanged(islandDetail, TabCastService.stateText);
            updateTabCastRow();
        } else if ("tile".equals(islandKind)) {
            if (pendingTileIcon != 0) setIconIfChanged(islandIcon, pendingTileIcon);
            islandIcon.setColorFilter(0xFFFFB224);
            setTextIfChanged(islandTitle, pendingTileTitle);
            String tileDetail = pendingTileDetail != null ? pendingTileDetail.get() : "";
            setTextIfChanged(islandDetail, tileDetail == null ? "" : tileDetail);
            updateTileRow();
        } else if ("charging".equals(islandKind)) {
            setIconIfChanged(islandIcon, R.drawable.ic_bolt);
            islandIcon.setColorFilter(0xFF6FD39B);
            setTextIfChanged(islandTitle, "Charging");
            setTextIfChanged(islandDetail, batteryPercent < 0 ? (islandExpanded ? "Power connected" : "")
                    : islandExpanded ? batteryPercent + "% · plugged in" : batteryPercent + "%");
        } else if ("notification".equals(islandKind)) {
            setIconIfChanged(islandIcon, R.drawable.ic_bell);
            islandIcon.setColorFilter(0xFFC9B79C);
            setTextIfChanged(islandTitle, state.notificationTitle);
            String detail = TextUtils.isEmpty(state.notificationDetail) ? "New notification" : state.notificationDetail;
            if (state.notificationCount > 1) detail += " · " + state.notificationCount + " notifications";
            setTextIfChanged(islandDetail, islandExpanded
                    ? appendStatus(detail, batteryStatus) : detail);
            islandPackage = state.notificationPackage;
        } else {
            setIconIfChanged(islandIcon, batteryPercent >= 0 ? R.drawable.ic_battery : R.drawable.ic_sparkle);
            islandIcon.setColorFilter(0xFFFFCB66);
            setTextIfChanged(islandTitle, batteryPercent >= 0 ? "Battery" : "NOVA");
            setTextIfChanged(islandDetail, batteryPercent >= 0
                    ? batteryPercent + "%" + (!islandExpanded ? "" : charging ? " · charging" : " remaining")
                    : "Tap for live updates");
        }

        if (islandBattRow != null && islandBattRow.getVisibility() == View.VISIBLE) updateBattRow();
        syncIconAnim("battery".equals(islandKind) && batteryLow() ? "battery_low" : islandKind);
        if ("battery".equals(islandKind) && batteryLow()) islandIcon.setColorFilter(0xFFFF7A59);
        updateChargingGlow(charging && "charging".equals(islandKind));

        applyArt(artToShow);

        if (islandControls != null) {
            boolean music = "music".equals(islandKind);
            islandControls.setVisibility(islandExpanded ? View.VISIBLE : View.GONE);
            if (islandPrev != null) islandPrev.setVisibility(music ? View.VISIBLE : View.GONE);
            if (islandNext != null) islandNext.setVisibility(music ? View.VISIBLE : View.GONE);
            int extraVis = music ? View.GONE : View.VISIBLE;
            if (islandOpenBtn != null) islandOpenBtn.setVisibility(extraVis);
            if (islandCycleBtn != null) islandCycleBtn.setVisibility(extraVis);
            if (islandQuickBtn != null) islandQuickBtn.setVisibility(extraVis);
            boolean timer = "timer".equals(islandKind);
            if (islandPlayPause != null) {
                islandPlayPause.setVisibility(music || timer ? View.VISIBLE : View.GONE);
                if (music) {
                    setIconIfChanged(islandPlayPause,
                            shownPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
                } else if (timer) {
                    setIconIfChanged(islandPlayPause,
                            state.timerRunning ? R.drawable.ic_pause : R.drawable.ic_play);
                }
            }
            if (islandStop != null) {
                islandStop.setVisibility(
                        timer || "recording".equals(islandKind) ? View.VISIBLE : View.GONE);
            }
            boolean notif = "notification".equals(islandKind);
            if (islandReply != null) {
                islandReply.setVisibility(notif && state.notificationCanReply ? View.VISIBLE : View.GONE);
            }
            if (islandDismiss != null) {
                islandDismiss.setVisibility(notif ? View.VISIBLE : View.GONE);
            }
            if (!notif && islandReplyRow != null
                    && islandReplyRow.getVisibility() == View.VISIBLE) {
                islandReplyRow.setVisibility(View.GONE);
                setIslandFocusable(false);
            }
            boolean musicSeek = music && state.seekFraction >= 0;
            if (islandExpanded && island != null && island.getHeight() > 0
                    && expandedRowsWouldChange()) {
                animateIslandLayout();
            } else {
                applyExpandedRows(islandExpanded);
            }
            if (islandSeek != null && musicSeek && !islandSeeking) {
                islandSeek.setProgress(Math.round(state.seekFraction * 1000));
            }
            if (musicSeek && state.musicDurationMs > 0) lastSeekDurationMs = state.musicDurationMs;
            if (!islandSeeking) {
                setTextIfChanged(islandSeekCur, fmtTime(state.musicPositionMs));
                setTextIfChanged(islandSeekDur, fmtTime(state.musicDurationMs));
            }
            if (islandCustomRow != null) {
                boolean showCustom = islandExpanded && music
                        && state.customActionLabels != null && !state.customActionLabels.isEmpty();
                if (showCustom) refreshCustomActions(state.customActionLabels);
            }
        }
        if (islandRecRow != null && islandRecRow.getVisibility() == View.VISIBLE) {
            setTextIfChanged(islandRecTimer, (ScreenRecordService.isPaused() ? "Paused " : "")
                    + ScreenRecordService.elapsedLabel());
            if (islandRecPause != null) {
                islandRecPause.setImageResource(ScreenRecordService.isPaused()
                        ? R.drawable.ic_play : R.drawable.ic_pause);
            }
        }
        syncEqualizer(islandExpanded && "music".equals(islandKind) && shownPlaying);
        syncHeroSpin(islandExpanded && "music".equals(islandKind) && shownPlaying);
        scheduleIslandMerge();
        if (islandExpanded && qcSection != null && qcSection.getVisibility() == View.VISIBLE) {
            refreshQcTiles();
        }
        if (island != null) island.post(this::ensureHostHeightForIsland);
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
    private void applyArt(android.graphics.Bitmap art) {
        if (art == lastShownArt) return;
        lastShownArt = art;
        applyAdaptiveTint(art);
        if (islandArt != null && art != null) {
            islandArt.setImageBitmap(art);
        }
        if (islandHeroArt != null && art != null) {
            islandHeroArt.setImageBitmap(art);
        }
        morphArtSwap(art != null);
    }

    /** Cross-fades the pill icon into the pill art and the hero placeholder
     *  into the disc (the icon slides down as the replacement fades in)
     *  instead of swapping them instantly. */
    private void morphArtSwap(boolean showArt) {
        int gen = ++artMorphGen;
        View icon = islandIcon;
        View art = islandArt;
        View heroIcon = islandHeroIcon;
        View heroArt = islandHeroArt;
        View dot = islandHeroDot;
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
        handler.postDelayed(settle, 300L);
    }

    private String appendStatus(String line, String status) {
        if (TextUtils.isEmpty(status)) return line;
        return TextUtils.isEmpty(line) ? status : line + " · " + status;
    }

    private void updateBattery(Intent intent) {
        if (intent == null) return;
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level >= 0 && scale > 0) batteryPercent = Math.round(level * 100f / scale);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean wasCharging = charging;
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        if (charging && !wasCharging && chargeSeen) onPlugIn();
        chargeSeen = true;
        batteryVoltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
        batteryTempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        try {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            batteryCurrentMa = bm != null
                    ? bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) / 1000 : 0;
        } catch (RuntimeException ignored) {
            batteryCurrentMa = 0;
        }
    }

    private void openTarget() {
        if (!TextUtils.isEmpty(islandPackage)) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(islandPackage);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { startActivity(launch); return; } catch (RuntimeException ignored) { }
            }
        }
        if ("charging".equals(islandKind) || "battery".equals(islandKind)) {
            try {
                startActivity(new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException ignored) { }
        }
    }

    private String voltsText() {
        if (batteryVoltageMv <= 0) return "-- V";
        return (batteryVoltageMv / 1000) + "." + ((batteryVoltageMv % 1000) / 100) + " V";
    }

    private String wattsText() {
        if (batteryVoltageMv <= 0 || batteryCurrentMa == 0) return "-- W";
        int milliwatts = (batteryVoltageMv * Math.abs(batteryCurrentMa)) / 1000;
        return (milliwatts / 1000) + "." + ((milliwatts % 1000) / 100) + " W";
    }

    private String tempText() {
        if (batteryTempTenths == Integer.MIN_VALUE) return "--\u00B0C";
        int tenths = batteryTempTenths;
        int whole = tenths / 10;
        int frac = Math.abs(tenths % 10);
        return whole + "." + frac + "\u00B0C";
    }

    /** Green charging ring that slowly fills around the island's edge from the
     *  top centre, both sides meeting at the bottom, then breathes. */
    private final class ChargeRingDrawable extends android.graphics.drawable.Drawable {
        private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path rect = new Path();
        private final Path seg = new Path();
        private android.graphics.PathMeasure measure;
        private float progress;
        private float pulse = 1f;
        private boolean active;
        private ValueAnimator fill, breathe;
        private int lastW = -1, lastH = -1;

        ChargeRingDrawable() {
            core.setStyle(Paint.Style.STROKE);
            core.setStrokeCap(Paint.Cap.BUTT);
            core.setColor(0xFF2FBE6B);
            halo.setStyle(Paint.Style.STROKE);
            halo.setStrokeCap(Paint.Cap.BUTT);
            halo.setColor(0xFF2FBE6B);
        }

        void setActive(boolean on) {
            if (on == active) return;
            active = on;
            if (fill != null) { fill.cancel(); fill = null; }
            if (breathe != null) { breathe.cancel(); breathe = null; }
            if (on && Motion.isPowerSaver()) {
                progress = 1f;
                pulse = 1f;
                invalidateSelf();
            } else if (on) {
                progress = 0f;
                fill = ValueAnimator.ofFloat(0f, 1f);
                fill.setDuration(4200L);
                fill.setInterpolator(new android.view.animation.DecelerateInterpolator(1.3f));
                fill.addUpdateListener(a -> { progress = (Float) a.getAnimatedValue(); invalidateSelf(); });
                fill.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator an) {
                        if (!active) return;
                        breathe = ValueAnimator.ofFloat(1f, 0.45f);
                        breathe.setDuration(1100L);
                        breathe.setRepeatMode(ValueAnimator.REVERSE);
                        breathe.setRepeatCount(26); // settles after about a minute
                        breathe.addUpdateListener(b -> { pulse = (Float) b.getAnimatedValue(); invalidateSelf(); });
                        breathe.start();
                    }
                });
                fill.start();
            } else {
                progress = 0f;
                invalidateSelf();
            }
        }

        @Override public void draw(Canvas canvas) {
            if (!active || progress <= 0f) return;
            android.graphics.Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            float inset = dp(2);
            if (measure == null || lastW != b.width() || lastH != b.height()) {
                lastW = b.width();
                lastH = b.height();
                float w = b.width() - inset * 2, h = b.height() - inset * 2;
                float r = Math.min(dp(26), Math.min(w, h) / 2f);
                rect.reset();
                // Start at top centre and run clockwise.
                rect.moveTo(b.left + inset + w / 2f, b.top + inset);
                rect.lineTo(b.left + inset + w - r, b.top + inset);
                rect.arcTo(new android.graphics.RectF(b.left + inset + w - 2 * r, b.top + inset,
                        b.left + inset + w, b.top + inset + 2 * r), -90, 90);
                rect.lineTo(b.left + inset + w, b.top + inset + h - r);
                rect.arcTo(new android.graphics.RectF(b.left + inset + w - 2 * r, b.top + inset + h - 2 * r,
                        b.left + inset + w, b.top + inset + h), 0, 90);
                rect.lineTo(b.left + inset + r, b.top + inset + h);
                rect.arcTo(new android.graphics.RectF(b.left + inset, b.top + inset + h - 2 * r,
                        b.left + inset + 2 * r, b.top + inset + h), 90, 90);
                rect.lineTo(b.left + inset, b.top + inset + r);
                rect.arcTo(new android.graphics.RectF(b.left + inset, b.top + inset,
                        b.left + inset + 2 * r, b.top + inset + 2 * r), 180, 90);
                rect.close();
                measure = new android.graphics.PathMeasure(rect, false);
            }
            float len = measure.getLength();
            float half = len * 0.5f * progress;
            core.setStrokeWidth(dp(2));
            halo.setStrokeWidth(dp(6));
            core.setAlpha(Math.round(255 * pulse));
            halo.setAlpha(Math.round(70 * pulse));
            if (progress >= 0.999f) {
                // Complete: one closed stroke, so nothing double-draws at top or bottom centre.
                canvas.drawPath(rect, halo);
                canvas.drawPath(rect, core);
            } else {
                seg.reset();
                measure.getSegment(0f, half, seg, true);
                canvas.drawPath(seg, halo);
                canvas.drawPath(seg, core);
                seg.reset();
                measure.getSegment(len - half, len, seg, true);
                canvas.drawPath(seg, halo);
                canvas.drawPath(seg, core);
            }
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** Charging water filling the whole island: a real 1-D shallow-water
     *  simulation (coupled height columns with velocity, springs and damping)
     *  driven by tilt/shake from the accelerometer, bubbles popping at the
     *  surface, and the island's own morph. Opaque layers only. */
    private final class ChargingWaterDrawable extends android.graphics.drawable.Drawable
            implements SensorEventListener {
        private static final int N = 56;
        private final float[][] hgt = new float[2][N];
        private final float[][] vel = new float[2][N];
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Path clip = new Path();
        private final float[] bx = new float[9], by = new float[9], bv = new float[9], br = new float[9];
        private ValueAnimator anim;
        private boolean active;
        private long lastNs;
        private float tilt, lastLat, tiltTarget;
        private float levelAnim = -1f;
        private int lastH;
        private LinearGradient backGrad, frontGrad, deepGrad;
        private int gradH = -1;
        private SensorManager sm;
        private float time;
        private boolean lastLow;

        void setActive(boolean on) {
            if (on == active) return;
            active = on;
            if (on) {
                for (int i = 0; i < bx.length; i++) respawn(i, true);
                lastNs = 0L;
                activeSince = 0L;
                anim = ValueAnimator.ofFloat(0f, 1f);
                anim.setDuration(1000L);
                anim.setRepeatCount(ValueAnimator.INFINITE);
                anim.setInterpolator(new android.view.animation.LinearInterpolator());
                anim.addUpdateListener(a -> { step(); invalidateSelf(); });
                anim.start();
                try {
                    sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
                    Sensor acc = sm != null ? sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) : null;
                    if (acc != null) sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME);
                } catch (RuntimeException ignored) { }
            } else {
                if (anim != null) { anim.cancel(); anim = null; }
                try { if (sm != null) sm.unregisterListener(this); } catch (RuntimeException ignored) { }
                invalidateSelf();
            }
        }

        private void respawn(int i, boolean anywhere) {
            int w = Math.max(1, getBounds().width());
            int h = Math.max(1, getBounds().height());
            bx[i] = (float) (Math.random() * w);
            by[i] = anywhere ? (float) (Math.random() * h) : h + dp(4);
            bv[i] = dp(26) + (float) Math.random() * dp(34);
            br[i] = dp(2) + (float) Math.random() * dp(2);
        }

        @Override public void onSensorChanged(SensorEvent e) {
            if (e.values == null || e.values.length < 2) return;
            int rot = 0;
            try {
                rot = ((android.view.WindowManager) getSystemService(Context.WINDOW_SERVICE))
                        .getDefaultDisplay().getRotation();
            } catch (RuntimeException ignored) { }
            float lat;
            switch (rot) {
                case android.view.Surface.ROTATION_90: lat = -e.values[1]; break;
                case android.view.Surface.ROTATION_180: lat = -e.values[0]; break;
                case android.view.Surface.ROTATION_270: lat = e.values[1]; break;
                default: lat = e.values[0];
            }
            tiltTarget = Math.max(-1f, Math.min(1f, -lat / 6f));
            float jerk = lat - lastLat;
            lastLat = lat;
            if (Math.abs(jerk) > 0.25f) {
                for (int l = 0; l < 2; l++) {
                    for (int i = 0; i < N; i++) {
                        float x = (i / (float) (N - 1)) - 0.5f;
                        vel[l][i] += jerk * x * dp(26) * (l == 0 ? 1f : 0.7f);
                    }
                }
            }
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

        @Override protected void onBoundsChange(android.graphics.Rect b) {
            if (lastH > 0 && b.height() != lastH) {
                // The island grew or shrank: the whole body of water jolts.
                float jolt = (b.height() - lastH) * 9f;
                for (int l = 0; l < 2; l++) {
                    for (int i = 0; i < N; i++) vel[l][i] -= jolt * (l == 0 ? 1f : 0.8f) / 20f;
                }
            }
            lastH = b.height();
        }

        private long activeSince;

        private void step() {
            long now = System.nanoTime();
            if (activeSince == 0L) activeSince = now;
            if (now - activeSince > 120_000_000_000L && anim != null) {
                // Idle for two minutes: the water settles and the sensor sleeps.
                anim.cancel();
                anim = null;
                try { if (sm != null) sm.unregisterListener(this); } catch (RuntimeException ignored) { }
                return;
            }
            float dt = lastNs == 0L ? 1f / 60f : Math.min(0.05f, (now - lastNs) / 1e9f);
            lastNs = now;
            time += dt;
            int w = Math.max(1, getBounds().width());
            float dx = w / (float) (N - 1);
            float c = dp(230);
            float k = (c / dx) * (c / dx);
            float max = dp(16);
            int sub = Math.max(1, Math.round(dt * 240f));
            float h2 = dt / sub;
            tilt += (tiltTarget - tilt) * Math.min(1f, dt * 6f);
            for (int s2 = 0; s2 < sub; s2++) {
                for (int l = 0; l < 2; l++) {
                    float[] hh = hgt[l], vv = vel[l];
                    float kb = l == 0 ? 9f : 6f;
                    float damp = l == 0 ? 1.5f : 1.2f;
                    for (int i = 0; i < N; i++) {
                        float left = hh[i == 0 ? 1 : i - 1];
                        float right = hh[i == N - 1 ? N - 2 : i + 1];
                        float x = (i / (float) (N - 1)) - 0.5f;
                        float target = tilt * x * dp(26);
                        float a = k * (left + right - 2f * hh[i]) + kb * (target - hh[i]) - damp * vv[i];
                        vv[i] += a * h2;
                    }
                    for (int i = 0; i < N; i++) {
                        hh[i] = Math.max(-max, Math.min(max, hh[i] + vv[i] * h2));
                    }
                }
            }
            // A little idle swell so a resting phone still looks alive.
            for (int l = 0; l < (Motion.isPowerSaver() ? 0 : 2); l++) {
                int i = (int) ((Math.sin(time * 1.7f + l) * 0.5f + 0.5f) * (N - 3)) + 1;
                vel[l][i] += (float) Math.sin(time * (batteryPercent <= 15 ? 6f : 3.1f) + l * 2f)
                        * dp(batteryPercent <= 15 ? 12 : 5) * dt * 20f;
            }
            float h = Math.max(1, getBounds().height());
            for (int i = 0; i < (Motion.isPowerSaver() ? 0 : bx.length); i++) {
                by[i] -= bv[i] * dt;
                bx[i] += (float) Math.sin(time * 3f + i) * dp(6) * dt;
                float surf = surfaceY(h) + sampleHeight(0, bx[i], w);
                if (by[i] < surf) {
                    int col = Math.max(1, Math.min(N - 2, Math.round(bx[i] / dx)));
                    vel[0][col] += dp(38);
                    vel[1][col] += dp(30);
                    respawn(i, false);
                }
            }
        }

        void splash() {
            for (int l = 0; l < 2; l++) {
                for (int i = N / 2 - 6; i <= N / 2 + 6; i++) {
                    vel[l][i] += dp(150) * (1f - Math.abs(i - N / 2) / 7f) * (l == 0 ? 1f : 0.8f);
                }
            }
        }

        private float sampleHeight(int layer, float x, int w) {
            float f = Math.max(0f, Math.min(N - 1f, x / Math.max(1f, w) * (N - 1)));
            int i = (int) f;
            int j = Math.min(N - 1, i + 1);
            float t = f - i;
            return hgt[layer][i] * (1f - t) + hgt[layer][j] * t;
        }

        private float surfaceY(float h) {
            float level = batteryPercent >= 0 ? batteryPercent / 100f : 0f;
            if (levelAnim < 0f) levelAnim = level;
            levelAnim += (level - levelAnim) * 0.04f;
            return h * (0.9f - levelAnim * 0.78f);
        }

        private void surface(Path p, int layer, float w, float h, float base, float off) {
            p.reset();
            float dx = w / (N - 1);
            p.moveTo(0, base + hgt[layer][0] + off);
            for (int i = 1; i < N; i++) {
                float x0 = (i - 1) * dx, x1 = i * dx;
                float y0 = base + hgt[layer][i - 1] + off, y1 = base + hgt[layer][i] + off;
                p.quadTo(x0, y0, (x0 + x1) / 2f, (y0 + y1) / 2f);
            }
            p.lineTo(w, base + hgt[layer][N - 1] + off);
            p.lineTo(w, h);
            p.lineTo(0, h);
            p.close();
        }

        @Override public void draw(Canvas canvas) {
            if (!active) return;
            android.graphics.Rect b = getBounds();
            float w = b.width(), h = b.height();
            if (w <= 0 || h <= 0) return;
            int save = canvas.save();
            canvas.translate(b.left, b.top);
            clip.reset();
            clip.addRoundRect(new android.graphics.RectF(0, 0, w, h), dp(26), dp(26), Path.Direction.CW);
            canvas.clipPath(clip);
            boolean lowNow = batteryPercent >= 0 && batteryPercent <= 15;
            if (lowNow != lastLow) { lastLow = lowNow; gradH = -1; }
            if (gradH != (int) h) {
                gradH = (int) h;
                boolean low = batteryPercent >= 0 && batteryPercent <= 15;
                deepGrad = new LinearGradient(0, 0, 0, h, low ? 0xFF5A3A0F : 0xFF0F5A34,
                        low ? 0xFF301C08 : 0xFF08301C, Shader.TileMode.CLAMP);
                backGrad = new LinearGradient(0, 0, 0, h, low ? 0xFF9E6A2E : 0xFF2E9E5F,
                        low ? 0xFF6B450C : 0xFF0C6B38, Shader.TileMode.CLAMP);
                frontGrad = new LinearGradient(0, 0, 0, h, low ? 0xFFCB9A4F : 0xFF4FCB86,
                        low ? 0xFF7A4A11 : 0xFF117A40, Shader.TileMode.CLAMP);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(deepGrad);
            canvas.drawRect(0, 0, w, h, paint);
            float base = surfaceY(h);
            paint.setShader(backGrad);
            surface(path, 1, w, h, base, dp(3));
            canvas.drawPath(path, paint);
            paint.setShader(frontGrad);
            surface(path, 0, w, h, base, 0f);
            canvas.drawPath(path, paint);
            paint.setShader(null);
            paint.setColor(0xFF9BE8BC);
            for (int i = 0; i < bx.length; i++) {
                if (by[i] > base + hgt[0][Math.max(0, Math.min(N - 1, Math.round(bx[i] / w * (N - 1))))]) {
                    canvas.drawCircle(bx[i], by[i], br[i], paint);
                }
            }
            canvas.restoreToCount(save);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** Expanded charging card: animated green liquid wave at the battery
     *  level, rising bubbles, big percent and V/W/temp stats. */
    private final class ChargingWaveView extends View {
        private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wavePath = new Path();
        private LinearGradient gradient;
        private int gradientW = -1;
        private int gradientH = -1;
        private float phase;
        private ValueAnimator waveAnim;
        private int gradLevel = Integer.MIN_VALUE;
        private int lastPct = -1;
        private long pulseStartMs;

        ChargingWaveView(Context context) {
            super(context);
        }

        private float dpf(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                    getResources().getDisplayMetrics());
        }

        private float spf(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                    getResources().getDisplayMetrics());
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (waveAnim == null) {
                waveAnim = ValueAnimator.ofFloat(0f, 1f);
                waveAnim.setDuration(2600L);
                waveAnim.setRepeatCount(ValueAnimator.INFINITE);
                waveAnim.setInterpolator(new android.view.animation.LinearInterpolator());
                waveAnim.addUpdateListener(a -> {
                    phase = (Float) a.getAnimatedValue();
                    if (getVisibility() == View.VISIBLE) invalidate();
                });
            }
            if (!waveAnim.isRunning()) waveAnim.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (waveAnim != null) {
                waveAnim.cancel();
                waveAnim = null;
            }
            super.onDetachedFromWindow();
        }

        private int rampColor(float f) {
            int red = 0xFFFF5A4E, amber = 0xFFFFB224, green = 0xFF6FE38B;
            int a = f < 0.5f ? red : amber;
            int b = f < 0.5f ? amber : green;
            float t = f < 0.5f ? f * 2f : (f - 0.5f) * 2f;
            int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
            int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
            return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16)
                    | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
        }

        private LinearGradient waveGradient(int w, int h) {
            int lvl = batteryPercent;
            if (gradient != null && gradientW == w && gradientH == h && gradLevel == lvl) {
                return gradient;
            }
            gradLevel = lvl;
            float f = lvl >= 0 ? lvl / 100f : 0.5f;
            gradient = new LinearGradient(0, 0, w, 0,
                    new int[]{rampColor(f), rampColor(Math.min(1f, f + 0.25f))},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
            gradientW = w;
            gradientH = h;
            return gradient;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            canvas.save();
            // Layered gradient waves; the surface rises with charge level
            // (red at low, amber mid, green near full, per island references).
            Path clip = new Path();
            clip.addRoundRect(0, 0, w, h, dpf(26), dpf(26), Path.Direction.CW);
            canvas.clipPath(clip);
            float level = batteryPercent >= 0 ? batteryPercent / 100f : 0.5f;
            float baseY = h * (1f - 0.62f * level);
            wavePaint.setStyle(Paint.Style.FILL);
            wavePaint.setShadowLayer(0f, 0f, 0f, 0);
            wavePaint.setShader(waveGradient(w, h));
            drawWave(canvas, w, h, baseY - dpf(7), phase, dpf(6), 52);
            drawWave(canvas, w, h, baseY - dpf(3), phase + 0.37f, dpf(5), 84);
            drawWave(canvas, w, h, baseY, phase + 0.71f, dpf(4), 150);
            int pct = batteryPercent;
            if (pct >= 0 && lastPct >= 0 && pct != lastPct) {
                pulseStartMs = System.currentTimeMillis();
            }
            if (pct >= 0) lastPct = pct;
            float pulse = pulseStartMs == 0 ? 0f
                    : 1f - (System.currentTimeMillis() - pulseStartMs) / 650f;
            if (pulse > 0f) {
                wavePaint.setShader(null);
                wavePaint.setStyle(Paint.Style.STROKE);
                wavePaint.setStrokeWidth(dpf(2));
                wavePaint.setAlpha(Math.max(0, Math.min(255, (int) (pulse * 255))));
                canvas.drawPath(wavePath, wavePaint);
                wavePaint.setAlpha(255);
                wavePaint.setStyle(Paint.Style.FILL);
            }
            wavePaint.setShader(null);
            wavePaint.setShadowLayer(dpf(4), 0f, dpf(2), 0x80000000);
            wavePaint.setColor(0xFFFFFFFF);
            wavePaint.setFakeBoldText(true);
            wavePaint.setTextSize(spf(13));
            canvas.drawText("Charging", dpf(16), dpf(24), wavePaint);
            wavePaint.setTextSize(spf(36));
            canvas.drawText(batteryPercent >= 0 ? batteryPercent + "%" : "--%", dpf(16), dpf(64), wavePaint);
            wavePaint.setFakeBoldText(false);
            wavePaint.setTextSize(spf(12));
            canvas.drawText("Charging", dpf(16), h - dpf(14), wavePaint);
            float statsX = w * 0.58f;
            wavePaint.setFakeBoldText(true);
            wavePaint.setTextSize(spf(14));
            drawBoltIcon(canvas, statsX, dpf(14));
            canvas.drawText(voltsText(), statsX + dpf(16), dpf(25), wavePaint);
            drawWaveIcon(canvas, statsX, dpf(33));
            canvas.drawText(wattsText(), statsX + dpf(16), dpf(45), wavePaint);
            drawThermoIcon(canvas, statsX, dpf(53));
            canvas.drawText(tempText(), statsX + dpf(16), dpf(65), wavePaint);
            canvas.restore();
        }

        private void drawWave(Canvas canvas, float w, float h, float surfaceY,
                              float ph, float amp, int alpha) {
            wavePath.reset();
            float wavelength = w / 2.2f;
            wavePath.moveTo(0, surfaceY + (float) Math.sin(ph * 6.283f) * amp);
            float step = wavelength / 4f;
            for (float x = step; x <= w; x += step) {
                float y = surfaceY
                        + (float) Math.sin((x / wavelength) * 6.283f + ph * 6.283f) * amp;
                wavePath.lineTo(x, y);
            }
            wavePath.lineTo(w, h);
            wavePath.lineTo(0, h);
            wavePath.close();
            wavePaint.setAlpha(alpha);
            canvas.drawPath(wavePath, wavePaint);
            wavePaint.setAlpha(255);
        }

        private void drawBoltIcon(Canvas canvas, float x, float y) {
            float s = dpf(13);
            Path bolt = new Path();
            bolt.moveTo(x + s * 0.55f, y);
            bolt.lineTo(x + s * 0.08f, y + s * 0.52f);
            bolt.lineTo(x + s * 0.38f, y + s * 0.52f);
            bolt.lineTo(x + s * 0.28f, y + s);
            bolt.lineTo(x + s * 0.82f, y + s * 0.42f);
            bolt.lineTo(x + s * 0.5f, y + s * 0.42f);
            bolt.close();
            wavePaint.setStyle(Paint.Style.FILL);
            canvas.drawPath(bolt, wavePaint);
        }

        private void drawWaveIcon(Canvas canvas, float x, float y) {
            float w = dpf(13);
            wavePaint.setStyle(Paint.Style.STROKE);
            wavePaint.setStrokeWidth(dpf(1.5f));
            Path p = new Path();
            p.moveTo(x, y + dpf(4));
            p.lineTo(x + w * 0.25f, y + dpf(4));
            p.lineTo(x + w * 0.4f, y);
            p.lineTo(x + w * 0.6f, y + dpf(8));
            p.lineTo(x + w * 0.75f, y + dpf(4));
            p.lineTo(x + w, y + dpf(4));
            canvas.drawPath(p, wavePaint);
            wavePaint.setStyle(Paint.Style.FILL);
        }

        private void drawThermoIcon(Canvas canvas, float x, float y) {
            float tubeW = dpf(5);
            wavePaint.setStyle(Paint.Style.STROKE);
            wavePaint.setStrokeWidth(dpf(1.5f));
            canvas.drawRoundRect(x + dpf(2), y, x + dpf(2) + tubeW, y + dpf(11),
                    tubeW / 2, tubeW / 2, wavePaint);
            wavePaint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x + dpf(2) + tubeW / 2, y + dpf(12), dpf(3.5f), wavePaint);
        }
    }

    /** Beckman-style wavy seek line: the played portion is an amber wave
     *  fill whose top edge ripples with a traveling phase; the track is a
     *  faint wave on the same phase, and the end dot rides the wave.
     *  All SeekBar touch/progress logic stays intact. */
    private final class WavySeekBar extends SeekBar {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint playPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wavePath = new Path();
        private float wavePhase;
        private ValueAnimator waveAnim;

        WavySeekBar(Context c) {
            super(c);
            trackPaint.setColor(0x44FFFFFF);
            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeWidth(dpf(1.5f));
            playPaint.setColor(0xFFFAB224);
            playPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(0xFFFFFFFF);
            dotPaint.setStyle(Paint.Style.FILL);
        }

        private float dpf(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                    getResources().getDisplayMetrics());
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (waveAnim == null) {
                waveAnim = ValueAnimator.ofFloat(0f, 1f);
                waveAnim.setDuration(2200L);
                waveAnim.setRepeatCount(ValueAnimator.INFINITE);
                waveAnim.setInterpolator(new android.view.animation.LinearInterpolator());
                waveAnim.addUpdateListener(a -> {
                    wavePhase = (Float) a.getAnimatedValue();
                    if (getVisibility() == View.VISIBLE) invalidate();
                });
            }
            if (!waveAnim.isRunning()) waveAnim.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (waveAnim != null) {
                waveAnim.cancel();
                waveAnim = null;
            }
            super.onDetachedFromWindow();
        }

        private float waveY(float x, float cy, float amp, float lam) {
            return cy + (float) Math.sin((x / lam) * (Math.PI * 2)
                    + wavePhase * (Math.PI * 2)) * amp;
        }

        @Override public void onDraw(Canvas c) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cy = h * 0.5f;
            float amp = h * 0.30f;
            float lam = Math.max(36f, w / 5f);
            float frac = getProgress() / 1000f;
            if (frac < 0f) frac = 0f;
            if (frac > 1f) frac = 1f;
            float ex = frac * w;
            float step = lam / 8f;
            wavePath.reset();
            wavePath.moveTo(0, waveY(0, cy, amp, lam));
            for (float x = step; x < w; x += step) {
                wavePath.lineTo(x, waveY(x, cy, amp, lam));
            }
            wavePath.lineTo(w, waveY(w, cy, amp, lam));
            c.drawPath(wavePath, trackPaint);
            wavePath.reset();
            wavePath.moveTo(0, h);
            wavePath.lineTo(0, waveY(0, cy, amp, lam));
            for (float x = step; x < ex; x += step) {
                wavePath.lineTo(x, waveY(x, cy, amp, lam));
            }
            wavePath.lineTo(ex, waveY(ex, cy, amp, lam));
            wavePath.lineTo(ex, h);
            wavePath.close();
            c.drawPath(wavePath, playPaint);
            int dr = Math.max(2, (int) (h * 0.16f));
            c.drawCircle(ex, waveY(ex, cy, amp, lam), dr, dotPaint);
        }
    }

    private void removeIsland() {
        if (islandLayoutAnimator != null) islandLayoutAnimator.cancel();
        handler.removeCallbacks(syncTouch);
        if (wm != null && islandTouch != null && islandTouch.getParent() != null) {
            try { wm.removeView(islandTouch); } catch (RuntimeException ignored) { }
        }
        if (wm != null && islandHost != null && islandHost.getParent() != null) {
            try { wm.removeView(islandHost); } catch (RuntimeException ignored) { }
        }
        island = null;
        islandHost = null;
        islandTouch = null;
        islandChildLp = null;
        morphing = false;
    }
}
