package com.novaos.launcher;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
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
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.GridView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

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

    private static final int BG = 0xFF0B0D12;
    private static final int SURFACE = 0xFF1A1F2B;
    private static final int TEXT = 0xFFE8EBF2;
    private static final int DIM = 0xFF98A2B6;
    private static final int ACCENT = 0xFF7AA2FF;

    private static class AppEntry {
        String label;
        String pkg;
        String cls;
        Drawable icon;
    }

    private final List<AppEntry> all = new ArrayList<>();
    private final List<AppEntry> shown = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable immersiveRetry = () -> {
        if (hasWindowFocus()) hideSystemBars();
    };

    private TextView batteryView;
    private EditText search;
    private GridView listView;
    private TextView navLink;
    private AppAdapter adapter;
    private NovaWorkspace novaWorkspace;
    private FrameLayout appDrawer;
    private FrameLayout appDrawerCard;
    private boolean receiversRegistered;

    // control panel
    private FrameLayout panel;
    private TextView tFlash, tWifi, tBt, tData, tRotate, tAir;
    private SeekBar brightness;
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

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            android.view.WindowManager.LayoutParams windowParams = getWindow().getAttributes();
            windowParams.layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(windowParams);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.nova_wallpaper);
        root.setPadding(dp(20), dp(12), dp(20), dp(14));
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        batteryView = new TextView(this);
        batteryView.setTextColor(DIM);
        batteryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        batteryView.setGravity(Gravity.CENTER);
        batteryView.setPadding(0, dp(18), 0, 0);
        root.addView(batteryView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // clock + date, centred like the web preview
        LinearLayout clockBox = new LinearLayout(this);
        clockBox.setOrientation(LinearLayout.VERTICAL);
        clockBox.setGravity(Gravity.CENTER);
        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(TEXT);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 64);
        clock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        clock.setGravity(Gravity.CENTER);
        clockBox.addView(clock);
        TextClock date = new TextClock(this);
        date.setFormat12Hour("EEEE, MMMM d");
        date.setFormat24Hour("EEEE, MMMM d");
        date.setTextColor(DIM);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        date.setGravity(Gravity.CENTER);
        clockBox.addView(date);
        navLink = createHomeButton("Set up navigation", () -> openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        nl.topMargin = dp(18);
        clockBox.addView(navLink, nl);
        root.addView(clockBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // dock: icon buttons in a glass pill at the bottom
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable dockBg = new GradientDrawable();
        dockBg.setColor(0xCC141821);
        dockBg.setCornerRadius(dp(28));
        dockBg.setStroke(dp(1), 0x55D7F2FF);
        dock.setBackground(dockBg);
        addDockIcon(dock, R.drawable.ic_launcher_grid, "Apps", this::openAppDrawer);
        addDockIcon(dock, R.drawable.ic_tools, "NOVA tools", () -> novaWorkspace.showWorkspace());
        addDockIcon(dock, R.drawable.ic_nav_controls, "Controls", this::openPanel);
        addDockIcon(dock, R.drawable.ic_settings, "Home settings", this::openHomeSettings);
        root.addView(dock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- search ----
        search = new EditText(this);
        search.setHint("Search apps");
        search.setHintTextColor(DIM);
        search.setTextColor(TEXT);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_GO);
        search.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable box = new GradientDrawable();
        box.setColor(0x26FFFFFF);
        box.setCornerRadius(dp(16));
        box.setStroke(dp(1), 0x33D7F2FF);
        search.setBackground(box);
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
        adapter = new AppAdapter();
        listView = new GridView(this);
        float widthDp = getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density;
        listView.setNumColumns(Math.max(3, (int) (widthDp / 88)));   // more columns in landscape
        listView.setVerticalSpacing(dp(8));
        listView.setHorizontalSpacing(dp(8));
        listView.setSelector(android.R.color.transparent);
        listView.setVerticalScrollBarEnabled(false);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((p, v, pos, id) -> launchFloating(shown.get(pos)));
        listView.setOnItemLongClickListener((p, v, pos, id) -> { showAppActions(shown.get(pos)); return true; });

        FrameLayout frame = new FrameLayout(this);
        frame.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildAppDrawer(frame, sp);
        novaWorkspace = new NovaWorkspace(this, this::dp);
        frame.addView(novaWorkspace, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildPanel(frame);
        setContentView(frame);
        hideSystemBars();
        scheduleImmersiveRetry();
        findTorch();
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
        scheduleImmersiveRetry();
        refreshTiles();   // e.g. coming back from a Settings screen
        navLink.setVisibility(isNavEnabled() ? View.GONE : View.VISIBLE);
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(immersiveRetry);
        if (receiversRegistered) {
            unregisterReceiver(batteryReceiver);
            unregisterReceiver(packageReceiver);
            receiversRegistered = false;
        }
        if (cam != null && torchId != null) {
            try { cam.unregisterTorchCallback(torchCb); } catch (RuntimeException ignored) { }
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        io.shutdown();
        super.onDestroy();
    }

    /** Home button pressed while we are already open: reset to the clean state. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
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
        if (appDrawer != null && appDrawer.getVisibility() == View.VISIBLE) { closeAppDrawer(); return; }
        if (novaWorkspace != null && novaWorkspace.getVisibility() == View.VISIBLE) { novaWorkspace.hideWorkspace(); return; }
        if (panel.getVisibility() == View.VISIBLE) { closePanel(); return; }
        if (search.length() > 0) search.setText("");
    }

    // ------------------------------------------------------------------ data

    private void updateBattery(Intent i) {
        if (i == null) return;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        if (level < 0 || scale <= 0) { batteryView.setText("Battery unknown"); return; }
        int pct = Math.round(level * 100f / scale);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
        batteryView.setText(pct + "%" + (charging ? " · charging" : ""));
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
        for (AppEntry e : all) {
            if (q.isEmpty() || e.label.toLowerCase(Locale.ROOT).contains(q)) shown.add(e);
        }
        adapter.notifyDataSetChanged();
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
        background.setStroke(dp(1), 0x667AA2FF);
        button.setBackground(background);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void addDockIcon(LinearLayout dock, int iconRes, String description, Runnable action) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setContentDescription(description);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setPadding(dp(13), dp(13), dp(13), dp(13));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x33FFFFFF);
        bg.setCornerRadius(dp(18));
        icon.setBackground(bg);
        icon.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(54), dp(54));
        lp.leftMargin = dp(6);
        lp.rightMargin = dp(6);
        dock.addView(icon, lp);
    }

    private void buildAppDrawer(FrameLayout host, LinearLayout.LayoutParams searchParams) {
        appDrawer = new FrameLayout(this);
        appDrawer.setVisibility(View.GONE);
        appDrawer.setBackgroundColor(0x66070A10);
        appDrawer.setOnClickListener(v -> closeAppDrawer());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(12));
        card.setBackground(makeCardBackground());
        card.setElevation(dp(18));
        card.setClickable(true);
        card.setOnClickListener(v -> { });

        LinearLayout titlebar = new LinearLayout(this);
        titlebar.setOrientation(LinearLayout.HORIZONTAL);
        titlebar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Apps");
        title.setTextColor(TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titlebar.addView(title, new LinearLayout.LayoutParams(0, dp(44), 1f));
        TextView close = new TextView(this);
        close.setText("×");
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 27);
        close.setTextColor(TEXT);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Close installed apps");
        titlebar.addView(close, new LinearLayout.LayoutParams(dp(42), dp(44)));
        close.setOnClickListener(v -> closeAppDrawer());
        card.addView(titlebar);
        TextView hint = new TextView(this);
        hint.setText("Tap to open floating · hold for sizes");
        hint.setTextColor(DIM);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setPadding(dp(2), dp(2), dp(2), dp(4));
        card.addView(hint);

        searchParams.topMargin = dp(6);
        searchParams.bottomMargin = dp(8);
        card.addView(search, searchParams);
        card.addView(listView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int width = Math.max(dp(280), Math.min(dp(360), metrics.widthPixels - dp(28)));
        int height = Math.max(dp(280), Math.min(dp(480), metrics.heightPixels - dp(150)));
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

    private GradientDrawable makeCardBackground() {
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xEE263246, 0xEA111722});
        background.setCornerRadius(dp(20));
        background.setStroke(dp(1), 0x88D7F2FF);
        return background;
    }

    private void openAppDrawer() {
        if (novaWorkspace != null) novaWorkspace.hideWorkspace();
        if (panel != null) closePanel();
        if (appDrawer != null) {
            appDrawer.setAlpha(0f);
            appDrawer.setVisibility(View.VISIBLE);
            appDrawer.animate().alpha(1f).setDuration(140).start();
            appDrawer.bringToFront();
            applyFilter();
        }
    }

    private void closeAppDrawer() {
        if (appDrawer != null) { appDrawer.animate().cancel(); appDrawer.setVisibility(View.GONE); appDrawer.setAlpha(1f); }
        if (search != null) search.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && search != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void showAppActions(AppEntry e) {
        new AlertDialog.Builder(this)
                .setTitle(e.label)
                .setItems(new CharSequence[]{"Open normally", "Try floating · small", "Try floating · medium", "Try floating · large", "App info"}, (dialog, which) -> {
                    if (which == 0) launch(e);
                    else if (which == 1) launchFloating(e, 0.68f, 0.50f, "small");
                    else if (which == 2) launchFloating(e, 0.82f, 0.62f, "medium");
                    else if (which == 3) launchFloating(e, 0.94f, 0.76f, "large");
                    else openAppInfo(e);
                })
                .show();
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
    private void launchFloating(AppEntry e, float widthFraction, float heightFraction, String sizeName) {
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(e.pkg, e.cls)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int availableWidth = Math.max(dp(240), dm.widthPixels - dp(24));
            int availableHeight = Math.max(dp(280), dm.heightPixels - dp(96));
            int width = Math.min(availableWidth, Math.max(dp(220), Math.round(availableWidth * widthFraction)));
            int height = Math.min(availableHeight, Math.max(dp(260), Math.round(availableHeight * heightFraction)));
            int left = dp(12);
            int top = Math.max(dp(24), dm.heightPixels - height - dp(88));
            ActivityOptions options = ActivityOptions.makeBasic();
            options.setLaunchBounds(new Rect(left, top, left + width, top + height));
            android.os.Bundle launchOptions = options.toBundle();
            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R) {
                // Android 11's hidden ActivityOptions key requests WINDOWING_MODE_FREEFORM (5).
                // This is best-effort; Vivo may ignore it or reject it.
                launchOptions.putInt("android.activity.windowingMode", 5);
            }
            Toast.makeText(this, "Requesting " + sizeName + " freeform window.", Toast.LENGTH_SHORT).show();
            startActivity(i, launchOptions);
            RecentApps.record(this, e.pkg);
        } catch (ActivityNotFoundException ex) {
            Toast.makeText(this, "This app could not be opened", Toast.LENGTH_LONG).show();
        } catch (RuntimeException ex) {
            Toast.makeText(this, "Freeform was rejected; opening normally", Toast.LENGTH_LONG).show();
            launch(e);
        }
    }

    private void openAppInfo(AppEntry e) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", e.pkg, null)));
        } catch (ActivityNotFoundException ex) {
            Toast.makeText(this, "Can't open app info", Toast.LENGTH_SHORT).show();
        }
    }

    private void openHomeSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
        } catch (ActivityNotFoundException ex) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            catch (ActivityNotFoundException ex2) { Toast.makeText(this, "Can't open settings", Toast.LENGTH_SHORT).show(); }
        }
    }

    // ---------------------------------------------------------- control panel

    private void buildPanel(FrameLayout frame) {
        panel = new FrameLayout(this);
        panel.setBackgroundColor(0x80070A10);
        panel.setVisibility(View.GONE);
        panel.setFitsSystemWindows(true);
        panel.setOnClickListener(v -> closePanel());   // tap outside the card closes it

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(14), dp(12), dp(6));
        card.setClickable(true);                        // taps inside the card must not close the panel
        GradientDrawable bg = new GradientDrawable();
        bg.setColors(new int[]{0xF2263246, 0xF2111722});
        bg.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        bg.setStroke(dp(1), 0x55D7F2FF);
        bg.setCornerRadii(new float[]{0, 0, 0, 0, dp(26), dp(26), dp(26), dp(26)});
        card.setBackground(bg);

        tFlash = tile(R.drawable.ic_flashlight, this::toggleTorch);
        tWifi = tile(R.drawable.ic_wifi, this::openInternetPanel);
        tBt = tile(R.drawable.ic_bluetooth, () -> openSettings(Settings.ACTION_BLUETOOTH_SETTINGS));
        tData = tile(R.drawable.ic_data, this::openInternetPanel);
        tRotate = tile(R.drawable.ic_rotate, this::toggleRotation);
        tAir = tile(R.drawable.ic_airplane, () -> openSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS));
        card.addView(tileRow(tFlash, tWifi, tBt));
        card.addView(tileRow(tData, tRotate, tAir));

        brightnessNote = new TextView(this);
        brightnessNote.setTextColor(DIM);
        brightnessNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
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

        // handle: tap it, or swipe up on it, to close
        TextView handle = new TextView(this);
        handle.setText("Tap to close");
        handle.setTextColor(DIM);
        handle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        handle.setGravity(Gravity.CENTER);
        handle.setPadding(0, dp(10), 0, dp(12));
        final float[] startY = new float[1];
        handle.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) { startY[0] = ev.getRawY(); return true; }
            if (ev.getActionMasked() == MotionEvent.ACTION_UP) { closePanel(); return true; }   // a tap or an upward swipe both close
            return true;
        });
        card.addView(handle);

        panel.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        frame.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private TextView tile(int iconRes, Runnable onClick) {
        TextView t = new TextView(this);
        t.setTag(iconRes);
        t.setCompoundDrawablePadding(dp(6));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(6), dp(14), dp(6), dp(14));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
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
        t.setText(title + "\n" + sub);
        t.setTextColor(active ? BG : TEXT);
        if (t.getTag() instanceof Integer) {
            Drawable icon = getResources().getDrawable((Integer) t.getTag(), getTheme()).mutate();
            icon.setTint(active ? BG : TEXT);
            t.setCompoundDrawablesWithIntrinsicBounds(null, icon, null, null);
        }
        GradientDrawable g = new GradientDrawable();
        g.setColor(active ? 0xEE7AA2FF : 0x26FFFFFF);
        g.setCornerRadius(dp(18));
        g.setStroke(dp(1), active ? 0xAAD7F2FF : 0x33D7F2FF);
        t.setBackground(g);
    }

    private void refreshTiles() {
        if (panel == null) return;
        styleTile(tFlash, "Flashlight", torchId == null ? "Not available" : (torchOn ? "On" : "Off"), torchOn);

        boolean wifi = false;
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            wifi = wm != null && wm.isWifiEnabled();
        } catch (RuntimeException ignored) { }
        styleTile(tWifi, "Wi-Fi", wifi ? "On · tap to change" : "Off · tap to change", wifi);

        boolean bt = false;
        try {
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            bt = ad != null && ad.isEnabled();
        } catch (RuntimeException ignored) { }
        styleTile(tBt, "Bluetooth", bt ? "On · tap to change" : "Off · tap to change", bt);

        styleTile(tData, "Mobile data", "Tap to change", false);

        boolean rot = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        styleTile(tRotate, "Auto-rotate", rot ? "On" : "Off (portrait)", rot);

        boolean air = Settings.Global.getInt(getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
        styleTile(tAir, "Airplane mode", air ? "On" : "Off", air);

        refreshBrightness();
    }

    private void refreshBrightness() {
        int cur = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        updatingSlider = true;
        brightness.setProgress(Math.max(0, Math.min(245, cur - 10)));
        updatingSlider = false;
        boolean can = Settings.System.canWrite(this);
        brightnessNote.setText(can ? "Brightness" : "Brightness (move the slider to allow NOVA Launcher to change it)");
    }

    private void openPanel() {
        refreshTiles();
        panel.setAlpha(0f);
        panel.setVisibility(View.VISIBLE);
        panel.animate().alpha(1f).setDuration(160).start();
        View card = panel.getChildAt(0);
        if (card != null) {
            card.setTranslationY(-dp(40));
            card.animate().translationY(0f).setDuration(180).start();
        }
    }

    private void closePanel() {
        if (panel == null || panel.getVisibility() != View.VISIBLE) return;
        panel.animate().cancel();
        panel.setVisibility(View.GONE);
        panel.setAlpha(1f);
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
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            Holder h;
            if (v == null) {
                LinearLayout row = new LinearLayout(HomeActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setGravity(Gravity.CENTER_HORIZONTAL);
                row.setPadding(dp(2), dp(10), dp(2), dp(10));
                GradientDrawable cell = new GradientDrawable();
                cell.setColor(0x14FFFFFF);
                cell.setCornerRadius(dp(16));
                row.setBackground(cell);
                h = new Holder();
                h.icon = new ImageView(HomeActivity.this);
                row.addView(h.icon, new LinearLayout.LayoutParams(dp(48), dp(48)));
                h.label = new TextView(HomeActivity.this);
                h.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                h.label.setTextColor(TEXT);
                h.label.setGravity(Gravity.CENTER);
                h.label.setSingleLine(true);
                h.label.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(6);
                row.addView(h.label, lp);
                row.setTag(h);
                v = row;
            } else {
                h = (Holder) v.getTag();
            }
            AppEntry e = shown.get(position);
            h.icon.setImageDrawable(e.icon);
            h.label.setText(e.label);
            return v;
        }
    }
}
