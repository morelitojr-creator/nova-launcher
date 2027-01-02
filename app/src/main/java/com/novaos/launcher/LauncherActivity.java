package com.novaos.launcher;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;

import java.util.List;

/** Lightweight, framework-only NOVA home launcher. */
public final class LauncherActivity extends Activity implements
        HomeWorkspace.Listener, AppDrawerView.Listener {
    private static final int MAX_PAGES = 12;

    private FrameLayout root;
    private ImageView wallpaper;
    private float wallpaperPanHalf;
    private int lastPageCount = 1;
    private float lastPageProgress;
    private NovaSceneView sceneWall;
    private View immersiveTouch;
    private LinearLayout immersiveBar;
    private TextView immersivePoints;
    private float lastTouchX = -1f, lastTouchY = -1f;
    private boolean immersive;
    private String sceneWallId = "";
    private LinearLayout widgetStrip;
    private String widgetSig = "";
    private View wallpaperDim;
    private LinearLayout homeContent;
    private View homeHeader;
    private HomeWorkspace workspace;
    private LinearLayout dock;
    private LauncherPageIndicator pageDots;
    private AppDrawerView drawer;
    private View removeTarget;
    private View dragGhost;
    private TextView dragGhostLabel;
    private ImageView dragGhostIcon;
    private AppCatalog catalog;
    private LauncherShortcuts shortcuts;
    private LauncherPrefs.Settings settings;
    private ValueAnimator drawerAnimator;
    private float drawerVel;
    private long drawerVelMs;
    private long drawerSettleMs;
    private boolean homeMinimal;
    private float homeSwipeY;
    private boolean homeSwipeFired;
    private int drawerAnimGeneration;
    private float drawerProgress;
    private boolean drawerVisible;
    private boolean packageReceiverRegistered;
    private boolean dragging;
    private boolean dragFromHome;
    private boolean dragFromDock;
    private LauncherItem dragItem;
    private int lastDragEdge;
    private final int[] viewLocation = new int[2];
    private final int[] dockLocation = new int[2];
    private final int[] removeLocation = new int[2];
    private final int[] workspaceLocation = new int[2];
    private int lastLayoutVersion = -1;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private float pendingDropX, pendingDropY;
    private boolean pendingDropRemove, pendingDropDock, pendingDropWorkspace;
    private LauncherItem pendingDropItem;
    private boolean pendingDropFromHome, pendingDropFromDock;
    private int pendingEdgePage = -1;
    private String dragIconKey = "";
    private final Runnable edgePageTask = new Runnable() {
        @Override public void run() {
            int page = pendingEdgePage;
            pendingEdgePage = -1;
            if (!dragging || workspace == null || page < 0) return;
            workspace.ensurePage(page);
            workspace.goToPage(page, true);
            int next = workspace.currentPage() + lastDragEdge;
            if (lastDragEdge != 0 && next >= 0 && next < MAX_PAGES) {
                pendingEdgePage = next;
                mainHandler.postDelayed(this, 620L);
            }
        }
    };
    private final Runnable applyDropTask = new Runnable() {
        @Override public void run() { commitPendingDrop(); }
    };
    private final AppCatalog.IconCallback dragIconCallback = bitmap -> {
        if (dragging && dragGhostIcon != null && bitmap != null && dragItem != null
                && dragIconKey.equals(dragItem.key())) dragGhostIcon.setImageBitmap(bitmap);
    };

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || catalog == null) return;
            Uri data = intent.getData();
            String pkg = data == null ? null : data.getSchemeSpecificPart();
            String action = intent.getAction();
            boolean replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);
            if (Intent.ACTION_PACKAGE_REMOVED.equals(action) && !replacing && pkg != null) {
                LauncherPrefs.removePackage(LauncherActivity.this, pkg);
                RecentApps.remove(LauncherActivity.this, pkg);
                reloadWorkspace();
                rebuildDock();
            }
            catalog.invalidatePackage(pkg);
            refreshApps();
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NovaTheme.immersive(this);
        NovaTheme.refresh(this);
        NovaType.init(this);
        configureWindow();
        PerfBoost.revive(this);
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> PerfBoost.autoCompile(this), 8000L);
        catalog = new AppCatalog(this);
        shortcuts = new LauncherShortcuts(this, new LauncherShortcuts.Listener() {
            @Override public boolean isLocked() { return settings != null && settings.locked; }
            @Override public int currentPage() { return workspace == null ? 0 : workspace.currentPage(); }
            @Override public int nextCell() {
                HomeGrid grid = workspace == null ? null : workspace.currentGrid();
                return grid == null ? 0 : grid.items().size();
            }
            @Override public void onShortcutCreated(LauncherItem item, int page, int cell) {
                LauncherPrefs.addHome(LauncherActivity.this, item, page, cell);
                reloadWorkspace();
            }
        });
        settings = LauncherPrefs.settings(this);
        buildRoot();
        registerPackageReceiver();
        refreshApps();
        reloadWorkspace();
        rebuildDock();
        applyWallpaper();
        if (getIntent().getBooleanExtra("preview_drawer", false) && drawer != null) {
            drawer.post(this::openDrawer);
        }
    }

    private static final int IMMERSIVE_FLAGS = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE_FLAGS);
    }

    private void configureWindow() {
        Window window = getWindow();
        window.setStatusBarColor(NovaTheme.BG);
        window.setNavigationBarColor(NovaTheme.BG);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        View decor = window.getDecorView();
        decor.setSystemUiVisibility(IMMERSIVE_FLAGS);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attrs);
        }
    }

    private int lastPopPage = 0;

    /** Icons trail the page scroll by column so the grid feels like it drags through liquid. */
    private void liquidLag(int page, float progress) {
        if (workspace == null || Motion.isPowerSaver()) return;
        int cols = Math.max(1, settings != null ? settings.columns : 4);
        for (int p = Math.max(0, page - 1); p <= page + 1; p++) {
            HomeGrid g = workspace.gridAt(p);
            if (g == null) continue;
            float off = progress - p; // -1..1
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (!(c instanceof LauncherIconView)) continue;
                float lag = (i % cols) / (float) Math.max(1, cols - 1) - 0.5f;
                c.setTranslationX(Math.abs(off) < 0.015f ? 0f : -off * dp(16) * (1f + lag));
                c.setScaleX(1f - Math.min(0.1f, Math.abs(off) * 0.2f));
            }
        }
    }

    private void buildRoot() {
        root = new FrameLayout(this);
        root.setBackgroundColor(NovaTheme.BG);

        wallpaper = new ImageView(this);
        wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wallpaper.setBackground(WallpaperStore.background(this));
        // Panning redraws nothing per frame when the wallpaper texture lives
        // in its own hardware layer (translation becomes compositor-only).
        wallpaper.setLayerType(WallpaperStore.parallax(this)
                ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE, null);
        // Full-width view; pan overscan comes from a slight scale in
        // applyWallpaper. Pivot is re-centered on every layout change so
        // the scale always extends symmetrically (a corner pivot was the
        // black-edge bug: scale only grew rightward).
        root.addView(wallpaper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wallpaper.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            v.setPivotX((r - l) / 2f);
            v.setPivotY((b - t) / 2f);
        });
        wallpaperDim = new View(this);
        wallpaperDim.setBackgroundColor(NovaTheme.WALLPAPER_SHADE);
        wallpaperDim.setAlpha(WallpaperStore.dim(this) / 100f);
        root.addView(wallpaperDim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        homeContent = new LinearLayout(this);
        homeContent.setOrientation(LinearLayout.VERTICAL);
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        homeContent.setPadding(dp(16), dp(landscape ? 4 : 12), dp(16), dp(landscape ? 4 : 8));
        root.addView(homeContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        homeMinimal = getSharedPreferences("nova_home", MODE_PRIVATE)
                .getBoolean("home_minimal", false);
        if (!homeMinimal) {
            homeContent.addView(homeHeader = LauncherHeader.create(this, this::openDrawer,
                    () -> showHomeMenu(homeHeader)));
            android.widget.HorizontalScrollView widgetScroll = new android.widget.HorizontalScrollView(this);
            widgetScroll.setHorizontalScrollBarEnabled(false);
            widgetScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            widgetStrip = new LinearLayout(this);
            widgetStrip.setOrientation(LinearLayout.HORIZONTAL);
            widgetStrip.setGravity(Gravity.CENTER_VERTICAL);
            widgetScroll.addView(widgetStrip, new android.widget.HorizontalScrollView.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            widgetScroll.setVisibility(View.GONE);
            widgetScroll.setTag("widgetScroll");
            homeContent.addView(widgetScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            workspace = new HomeWorkspace(this, catalog, settings, this);
            LinearLayout.LayoutParams workspaceLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            workspaceLp.topMargin = dp(8);
            homeContent.addView(workspace, workspaceLp);

            pageDots = new LauncherPageIndicator(this);
            LinearLayout.LayoutParams dotsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(landscape ? 14 : 18));
            dotsLp.topMargin = dp(2);
            dotsLp.bottomMargin = dp(2);
            homeContent.addView(pageDots, dotsLp);
        }

        dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(10), dp(5), dp(10), dp(5));
        dock.setBackground(null);
        dock.setLongClickable(true);
        dock.setOnLongClickListener(v -> { enterImmersive(); return true; });
        LinearLayout.LayoutParams dockLp = new LinearLayout.LayoutParams(
                landscape ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                dp(landscape ? 44 : 62));
        if (landscape) dockLp.gravity = Gravity.CENTER_HORIZONTAL;
        dockLp.bottomMargin = dp(6);
        dockLp.leftMargin = dp(14);
        dockLp.rightMargin = dp(14);
        if (homeMinimal) {
            // Keep the dock pinned to the bottom edge in minimal home.
            homeContent.addView(new View(this), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        homeContent.addView(dock, dockLp);


        removeTarget = LauncherHeader.createRemoveTarget(this);
        FrameLayout.LayoutParams removeLp = new FrameLayout.LayoutParams(
                dp(220), dp(60), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        removeLp.topMargin = dp(24);
        removeTarget.setVisibility(View.GONE);
        root.addView(removeTarget, removeLp);

        drawer = new AppDrawerView(this, catalog, this);
        FrameLayout.LayoutParams drawerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.BOTTOM);
        drawer.setVisibility(View.GONE);
        drawer.setTranslationY(getResources().getDisplayMetrics().heightPixels);
        root.addView(drawer, drawerLp);
        buildDragGhost();
        setContentView(root);
        BootSplash.show(this);
        getWindow().getDecorView().postDelayed(() -> BootSplash.finish(this), 900L);
    }

    private void registerPackageReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addDataScheme("package");
        registerReceiver(packageReceiver, filter);
        packageReceiverRegistered = true;
    }

    private void refreshApps() {
        if (catalog == null) return;
        catalog.refresh(apps -> {
            if (drawer != null) drawer.setApps(apps);
            boolean seeded = seedHomeIfFirstRun(apps);
            if (workspace != null) reloadWorkspace();
            if (seeded && workspace != null) workspace.goToPage(0, false);
            if (dock != null) rebuildDock();
        });
    }

    /** First-run placement, like the old HTML home: every app onto the
     *  paged grid (alphabetical, up to the 120-item store cap) and the
     *  first four into the dock. Runs once only; clearing the home later
     *  is respected (flag stays set). */
    private boolean seedHomeIfFirstRun(java.util.List<AppCatalog.AppEntry> apps) {
        if (apps == null || apps.isEmpty()) return false;
        android.content.SharedPreferences p = getSharedPreferences("nova_home", MODE_PRIVATE);
        if (p.getBoolean("home_seeded_v1", false)) return false;
        java.util.ArrayList<AppCatalog.AppEntry> sorted = new java.util.ArrayList<>(apps);
        java.util.Collections.sort(sorted, (a, b) -> a.label.compareToIgnoreCase(b.label));
        if (LauncherPrefs.homeItems(this).isEmpty()) {
            LauncherPrefs.Settings s = LauncherPrefs.settings(this);
            int capacity = Math.max(1, s.columns * s.rows);
            int placed = 0;
            for (AppCatalog.AppEntry e : sorted) {
                if (AppCatalog.TOOL_PKG.equals(e.packageName)) continue;
                if (LauncherPrefs.addHome(this,
                        LauncherItem.app(e.packageName, e.className, e.label),
                        placed / capacity, placed % capacity)) {
                    placed++;
                }
            }
        }
        if (LauncherPrefs.dockItems(this).isEmpty()) {
            int docked = 0;
            for (AppCatalog.AppEntry e : sorted) {
                if (docked >= 4) break;
                if (AppCatalog.TOOL_PKG.equals(e.packageName)) continue;
                LauncherPrefs.addDock(this, LauncherItem.app(e.packageName, e.className, e.label));
                docked++;
            }
        }
        p.edit().putBoolean("home_seeded_v1", true).apply();
        return true;
    }

    private void reloadWorkspace() {
        if (workspace == null) return;
        settings = LauncherPrefs.settings(this);
        workspace.setSettingsOnly(settings);
        workspace.setLayoutItems(LauncherPrefs.homeItems(this));
        lastLayoutVersion = LauncherPrefs.layoutVersion(this);
        updateDots(workspace.currentPage(), workspace.pageCount());
    }

    private void rebuildDock() {
        if (dock == null) return;
        dock.removeAllViews();
        settings = LauncherPrefs.settings(this);
        dock.setVisibility(settings.showDock ? View.VISIBLE : View.GONE);
        List<LauncherItem> favorites = LauncherPrefs.dockItems(this);
        int count = favorites.size();
        // An empty dock is just the drawer button: no capsule behind it.
        dock.setBackground(null);
        for (LauncherItem item : favorites) {
            LauncherIconView tile = new LauncherIconView(this,
                    Math.max(36, Math.min(42, settings.iconSize - 4)), false);
            tile.bind(item, catalog, this);
            boolean land = getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            dock.addView(tile, land
                    ? new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.MATCH_PARENT)
                    : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        ImageView drawerButton = new ImageView(this);
        drawerButton.setImageResource(R.drawable.ic_launcher_grid);
        drawerButton.setColorFilter(NovaTheme.TEXT);
        drawerButton.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        drawerButton.setPadding(dp(11), dp(11), dp(11), dp(11));
        drawerButton.setContentDescription("All apps");
                drawerButton.setClickable(true);
        Motion.applyPress(drawerButton);
        drawerButton.setOnClickListener(v -> openDrawer());
        drawerButton.setOnLongClickListener(v -> { enterImmersive(); return true; });
        LinearLayout.LayoutParams buttonLp = new LinearLayout.LayoutParams(
                dp(44), ViewGroup.LayoutParams.MATCH_PARENT);
        buttonLp.leftMargin = count > 0 ? dp(4) : 0;
        dock.addView(drawerButton, buttonLp);
        if (removeTarget != null) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) removeTarget.getLayoutParams();
            lp.topMargin = dp(24);
            removeTarget.setLayoutParams(lp);
        }
    }

    /** Horizontal pan room from the bitmap's real overflow at cover scale,
     *  computed from the VIEW's size (display metrics overestimate when
     *  nav/cutout insets shrink the view — that overshoot opened black
     *  gaps). Zoom 1.06 gives the overflow; 8px margin absorbs rounding. */
    private void updateWallpaperPan(android.graphics.drawable.Drawable d) {
        if (d != null) updateWallpaperPan(d.getIntrinsicWidth(), d.getIntrinsicHeight());
    }

    private static final float WALL_ZOOM = 1.04f;

    private void updateWallpaperPan(int bmpW, int bmpH) {
        if (bmpW <= 0 || bmpH <= 0) {
            wallpaperPanHalf = 0f;
            return;
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float viewW = wallpaper != null && wallpaper.getWidth() > 0
                ? wallpaper.getWidth() : dm.widthPixels;
        float viewH = wallpaper != null && wallpaper.getHeight() > 0
                ? wallpaper.getHeight() : dm.heightPixels;
        // The whole view is translated, so the only room to pan is the overscan
        // from the view scale (CENTER_CROP crop room is inside the view and does
        // not help). Using more than that exposed black edges on the first and
        // last page.
        float zoom = WallpaperStore.parallax(this) ? WALL_ZOOM : 1f;
        wallpaperPanHalf = Math.max(0f, viewW * (zoom - 1f) / 2f - 2f);
        applyWallpaperPan();
    }

    private void applyWallpaperPan() {
        if (wallpaper == null) return;
        float t = lastPageCount > 1
                ? Math.max(0f, Math.min(1f, lastPageProgress / (lastPageCount - 1))) : 0.5f;
        wallpaper.setTranslationX(WallpaperStore.parallax(this)
                ? wallpaperPanHalf * (1f - 2f * t) : 0f);
    }

    private void applyWallpaper() {
        if (wallpaper == null) return;
        float wallScale = WallpaperStore.parallax(this) ? WALL_ZOOM : 1f;
        wallpaper.setScaleX(wallScale);
        wallpaper.setScaleY(wallScale);
        wallpaperPanHalf = 0f;
        wallpaper.setLayerType(WallpaperStore.parallax(this)
                ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE, null);
        wallpaper.setBackground(WallpaperStore.background(this));
        wallpaper.setImageDrawable(null);
        wallpaperDim.setAlpha(WallpaperStore.dim(this) / 100f);
        if ("system".equals(WallpaperStore.mode(this))) {
            WallpaperStore.loadSystemAsync(this, d -> {
                if (isFinishing() || wallpaper == null || d == null) return;
                wallpaper.setImageDrawable(d);
                updateWallpaperPan(d);
            });
            return;
        }
        if (WallpaperStore.hasImage(this)) {
            WallpaperStore.loadImageAsync(this, bitmap -> {
                if (isFinishing() || wallpaper == null || bitmap == null) return;
                wallpaper.setImageDrawable(new BitmapDrawable(getResources(), bitmap));
                updateWallpaperPan(bitmap.getWidth(), bitmap.getHeight());
            });
        }
    }

    private int dp(float value) { return NovaTheme.dp(this, value); }

    @Override public void onOpen(LauncherItem item, View anchor) { launchItem(item, anchor); }

    @Override public void onDragStart(LauncherItem item, View source, float rawX, float rawY) {
        if (settings.locked || dragging) return;
        dragItem = item;
        dragFromDock = source != null && source.getParent() == dock;
        dragFromHome = !dragFromDock;
        startDragVisual(rawX, rawY, source instanceof LauncherIconView
                ? ((LauncherIconView) source).getIconBitmap() : null);
        if (drawerVisible) {
            drawer.hideKeyboard();
            finishDrawerForDrag();
        }
    }

    @Override public void onDragMove(float rawX, float rawY) {
        updateDragVisual(rawX, rawY);
    }

    @Override public void onDragEnd(float rawX, float rawY) {
        finishDrag(rawX, rawY);
    }

    @Override public void onMenu(LauncherItem item, View anchor) { showItemMenu(item, anchor); }

    @Override public void onEmptyMenu(View anchor) { showHomeMenu(anchor); }

    @Override public void onDrawerGestureStart() { beginDrawerGesture(); }

    @Override public void onDrawerGestureProgress(float progress) { setDrawerProgress(progress); }

    @Override public void onDrawerGestureEnd(boolean open) { settleDrawer(open); }

    @Override public void onPageChanged(int page, int pages, float scrollProgress) {
        updateDots(page, pages);
        liquidLag(page, scrollProgress);
        if (page != lastPopPage && Math.abs(scrollProgress - page) < 0.02f) {
            lastPopPage = page;
            HomeGrid g = workspace != null ? workspace.gridAt(page) : null;
            if (g != null) for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                
            }
        }
        lastPageCount = pages;
        lastPageProgress = scrollProgress;
        applyWallpaperPan();
    }

    private void beginDrawerGesture() {
        if (drawer.getVisibility() == View.GONE && drawerProgress > 0.02f) {
            setDrawerProgress(0f);
        }
        if (drawerVisible) return;
        prepareDrawer();
        drawerProgress = 0f;
        drawer.setVisibility(View.VISIBLE);
        drawer.bringToFront();
        setDrawerProgress(0f);
    }

    private void openDrawer() {
        if (drawer.getVisibility() == View.GONE && drawerProgress > 0.02f) {
            setDrawerProgress(0f);
        }
        if (drawerVisible && drawer.getVisibility() == View.VISIBLE) return;
        drawer.resetSearch();
        prepareDrawer();
        if (drawer.getVisibility() != View.VISIBLE) {
            drawer.setVisibility(View.VISIBLE);
            drawer.bringToFront();
        }
        drawerVisible = true;
        animateDrawerTo(1f, false);
        drawer.post(drawer::popVisible);
    }

    private void prepareDrawer() {
        if (drawer == null) return;
        drawer.setApps(catalog.cachedApps());
        drawer.setSearchEnabled(LauncherPrefs.settings(this).drawerSearch);
        if (WallpaperStore.blurDrawer(this)) {
            FrostedGlass.capture(root);
            drawer.setBackground(NovaTheme.sheet(this, 0));
        } else {
            drawer.setBackgroundColor(0xFF000000);
        }
        android.graphics.drawable.Drawable drawerBg = drawer.getBackground();
        if (drawerBg != null) {
            // Like Smart Launcher: the wallpaper stays faintly visible behind the grid.
            drawerBg.setAlpha(Math.min(215, Math.round(WallpaperStore.drawerOpacity(this) * 2.55f)));
        }
    }

    private void closeDrawer() {
        if (!drawerVisible && drawer.getVisibility() != View.VISIBLE) return;
        drawerVisible = false;
        drawer.hideKeyboard();
        drawer.resetSearch();
        animateDrawerTo(0f, false);
    }

    private void finishDrawerForDrag() {
        drawerVisible = false;
        animateDrawerTo(0f, false);
    }

    private void animateDrawerTo(float target, boolean keepDrag) {
        final int generation = ++drawerAnimGeneration;
        if (drawerAnimator != null) drawerAnimator.cancel();
        if (drawer == null) return;
        if (target > 0f && drawer.getVisibility() != View.VISIBLE) {
            drawer.setVisibility(View.VISIBLE);
            drawer.bringToFront();
        }
        long settleMs = drawerSettleMs;
        drawerSettleMs = 0;
        int duration = settleMs > 0
                ? (int) settleMs
                : (int) Motion.scaledDuration(320L);
        if (!ValueAnimator.areAnimatorsEnabled()) {
            setDrawerProgress(target);
            if (target == 0f) drawer.setVisibility(View.GONE);
            return;
        }
        setHardwareLayer(drawer, true);
        setHardwareLayer(homeContent, true);
        ValueAnimator animator = ValueAnimator.ofFloat(drawerProgress, target);
        animator.setDuration(duration);
        animator.setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f));
        animator.addUpdateListener(value -> setDrawerProgress((Float) value.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                // A cancelled animator still fires onAnimationEnd: a stale
                // closing animator must not hide the drawer (or clear the
                // hardware layers / reference) out from under the opening
                // animator that replaced it. That desync (progress 1,
                // drawer GONE, drawerVisible stuck true) stranded the home
                // scaled-down with every reopen early-returning.
                if (generation != drawerAnimGeneration) return;
                if (target == 0f && !keepDrag) drawer.setVisibility(View.GONE);
                setHardwareLayer(drawer, false);
                setHardwareLayer(homeContent, false);
                drawerAnimator = null;
            }
            @Override public void onAnimationCancel(Animator animation) {
                setHardwareLayer(drawer, false);
                setHardwareLayer(homeContent, false);
                // External cancel (stop/detach) with no replacement animator:
                // settle at the target instead of stranding a scaled-down,
                // faded home. Replacements bump the generation before
                // cancelling, so their cancel skips this.
                if (generation == drawerAnimGeneration) {
                    setDrawerProgress(target);
                    if (target == 0f && !keepDrag) drawer.setVisibility(View.GONE);
                    drawerAnimator = null;
                }
            }
        });
        drawerAnimator = animator;
        animator.start();
    }

    private void setDrawerProgress(float progress) {
        float clamped = Math.max(0f, Math.min(1f, progress));
        long now = android.os.SystemClock.uptimeMillis();
        if (drawerVelMs > 0 && now > drawerVelMs) {
            float inst = (clamped - drawerProgress) / ((now - drawerVelMs) / 1000f);
            drawerVel = drawerVel * 0.55f + inst * 0.45f;
        }
        drawerVelMs = now;
        drawerProgress = clamped;
        if (drawer == null || homeContent == null) return;
        int height = drawer.getHeight() > 0 ? drawer.getHeight()
                : getResources().getDisplayMetrics().heightPixels;
        // Smart Launcher style: a crossfade, not a sheet. The drawer fades in with a tiny rise,
        // the home fades out, nothing scales.
        float fadeIn = Math.max(0f, Math.min(1f, (drawerProgress - 0.05f) / 0.75f));
        drawer.setTranslationY(dp(26) * (1f - drawerProgress));
        drawer.setAlpha(fadeIn);
        homeContent.setAlpha(1f);
        homeContent.setScaleX(1f);
        homeContent.setScaleY(1f);
        drawerVisible = drawerProgress > 0.02f;
        // Home chrome (clock, grid, dots) fades out seamlessly as the
        // drawer rises (fully gone by halfway) and returns as it closes.
        float chromeAlpha = Math.max(0f, 1f - drawerProgress * 1.8f);
        int chromeVis = drawerProgress >= 0.56f ? View.GONE : View.VISIBLE;
        if (homeHeader != null) {
            homeHeader.setAlpha(chromeAlpha);
            homeHeader.setVisibility(chromeVis);
        }
        if (workspace != null) {
            workspace.setAlpha(chromeAlpha);
            workspace.setVisibility(chromeVis);
        }
        if (pageDots != null) {
            pageDots.setAlpha(chromeAlpha);
            pageDots.setVisibility(chromeVis);
        }
        if (dock != null && settings != null && settings.showDock) {
            dock.setAlpha(chromeAlpha);
            dock.setVisibility(chromeVis);
        }
    }

    private void settleDrawer(boolean open) {
        drawerVisible = open;
        float target = open ? 1f : 0f;
        float dist = Math.abs(target - drawerProgress);
        // Carry the gesture's momentum: fast flings finish fast instead
        // of stopping at release and crawling the rest of the way.
        drawerSettleMs = Motion.settleMs(dist, drawerVel);
        drawerVel = 0f;
        animateDrawerTo(target, false);
    }

    private void setHardwareLayer(View view, boolean enabled) {
        if (view == null) return;
        view.setLayerType(enabled ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE, null);
    }

    private void buildDragGhost() {
        LinearLayout ghost = new LinearLayout(this);
        ghost.setOrientation(LinearLayout.VERTICAL);
        ghost.setGravity(Gravity.CENTER);
        ghost.setPadding(dp(8), dp(6), dp(8), dp(6));
        ghost.setBackground(NovaTheme.pill(this, 16, NovaTheme.SURFACE, 0));
        dragGhostIcon = new ImageView(this);
        dragGhostIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ghost.addView(dragGhostIcon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        dragGhostLabel = new TextView(this);
        dragGhostLabel.setTextColor(NovaTheme.TEXT);
        dragGhostLabel.setTextSize(10);
        dragGhostLabel.setSingleLine(true);
        dragGhostLabel.setMaxWidth(dp(90));
        dragGhostLabel.setEllipsize(TextUtils.TruncateAt.END);
        ghost.addView(dragGhostLabel);
        dragGhost = ghost;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(88), dp(82));
        ghost.setVisibility(View.GONE);
        root.addView(ghost, lp);
    }

    private void startDragVisual(float rawX, float rawY, Bitmap sourceIconBitmap) {
        dragging = true;
        lastDragEdge = 0;
        dragIconKey = dragItem.key();
        dragGhostLabel.setText(dragItem.label);
        dragGhostIcon.setImageResource(R.drawable.ic_launcher);
        if (LauncherItem.SHORTCUT.equals(dragItem.type)) {
            if (sourceIconBitmap != null) dragGhostIcon.setImageBitmap(sourceIconBitmap);
        }
        if (LauncherItem.APP.equals(dragItem.type)) {
            AppCatalog.AppEntry entry = AppCatalog.findEntry(catalog.cachedApps(), dragItem);
            if (entry != null) catalog.loadIcon(entry, dragIconCallback);
        }
        dragGhost.setVisibility(View.VISIBLE);
        dragGhost.bringToFront();
        removeTarget.setVisibility(dragFromHome || dragFromDock ? View.VISIBLE : View.GONE);
        Motion.pop(dragGhost, 0.9f, 0L, 150L);
        updateDragVisual(rawX, rawY);
    }

    private void updateDragVisual(float rawX, float rawY) {
        if (!dragging || dragGhost == null) return;
        root.getLocationOnScreen(viewLocation);
        float x = rawX - viewLocation[0] - dp(44);
        float y = rawY - viewLocation[1] - dp(44);
        dragGhost.setX(Math.max(0f, Math.min(root.getWidth() - dragGhost.getWidth(), x)));
        dragGhost.setY(Math.max(0f, Math.min(root.getHeight() - dragGhost.getHeight(), y)));
        if (workspace != null && !drawerVisible) {
            workspace.getLocationOnScreen(workspaceLocation);
            float localX = rawX - workspaceLocation[0];
            int edge = localX < dp(34) ? -1 : localX > workspace.getWidth() - dp(34) ? 1 : 0;
            if (edge != 0 && edge != lastDragEdge) {
                int next = Math.max(0, Math.min(MAX_PAGES - 1, workspace.currentPage() + edge));
                if (next != workspace.currentPage()) {
                    pendingEdgePage = next;
                    mainHandler.removeCallbacks(edgePageTask);
                    mainHandler.post(edgePageTask);
                }
            } else if (edge == 0) {
                pendingEdgePage = -1;
                mainHandler.removeCallbacks(edgePageTask);
            }
            lastDragEdge = edge;
        }
    }

    private void finishDrag(float rawX, float rawY) {
        if (!dragging || dragItem == null) return;
        pendingDropX = rawX;
        pendingDropY = rawY;
        pendingDropItem = dragItem;
        pendingDropFromHome = dragFromHome;
        pendingDropFromDock = dragFromDock;
        pendingDropRemove = (dragFromHome || dragFromDock) && isInside(removeTarget, rawX, rawY);
        pendingDropDock = !pendingDropRemove && settings.showDock
                && dock.getVisibility() == View.VISIBLE && isInside(dock, rawX, rawY);
        pendingDropWorkspace = !pendingDropRemove && !pendingDropDock
                && workspace != null && isInside(workspace, rawX, rawY);
        dragging = false;
        dragItem = null;
        dragFromHome = false;
        dragFromDock = false;
        removeTarget.setVisibility(View.GONE);
        if (dragGhost != null) {
            dragGhost.animate().cancel();
            dragGhost.setVisibility(View.GONE);
            dragGhost.setScaleX(1f);
            dragGhost.setScaleY(1f);
            dragGhost.setAlpha(1f);
        }
        mainHandler.removeCallbacks(edgePageTask);
        pendingEdgePage = -1;
        lastDragEdge = 0;
        mainHandler.removeCallbacks(applyDropTask);
        mainHandler.post(applyDropTask);
    }

    private void commitPendingDrop() {
        LauncherItem item = pendingDropItem;
        if (item == null) return;
        int placedPage = -1;
        boolean placedInDock = false;
        if (pendingDropRemove) {
            if (pendingDropFromDock) LauncherPrefs.removeDock(this, item.key());
            else LauncherPrefs.removeHome(this, item.key());
        } else if (pendingDropDock) {
            if (pendingDropFromDock) {
                placedInDock = true;
                LauncherPrefs.moveDock(this, item.key(), dockTarget(pendingDropX));
            } else {
                List<LauncherItem> favorites = LauncherPrefs.dockItems(this);
                boolean alreadyDocked = false;
                for (LauncherItem favorite : favorites) {
                    if (favorite.key().equals(item.key())) { alreadyDocked = true; break; }
                }
                if (alreadyDocked || favorites.size() < 5) {
                    placedInDock = true;
                    if (pendingDropFromHome) LauncherPrefs.removeHome(this, item.key());
                    LauncherPrefs.addDock(this, item);
                }
            }
        } else if (pendingDropWorkspace && workspace != null) {
            int page = workspace.pageForRawX(pendingDropX);
            workspace.ensurePage(page);
            int cell = workspace.cellAtRaw(page, pendingDropX, pendingDropY);
            if (pendingDropFromHome) {
                LauncherPrefs.moveHome(this, item.key(), page, cell);
                placedPage = page;
            } else {
                boolean added = LauncherPrefs.addHome(this, item, page, cell);
                if (added) {
                    if (pendingDropFromDock) LauncherPrefs.removeDock(this, item.key());
                    placedPage = findHomePage(item.key());
                    if (placedPage >= 0) workspace.ensurePage(placedPage);
                }
            }
        }
        pendingDropItem = null;
        pendingDropRemove = pendingDropDock = pendingDropWorkspace = false;
        pendingDropFromHome = pendingDropFromDock = false;
        reloadWorkspace();
        rebuildDock();
        if (placedPage >= 0 && workspace.gridAt(placedPage) != null) {
            workspace.gridAt(placedPage).popItem(item.key());
        } else if (placedInDock) {
            animateDockItem(item.key());
        }
    }

    private int findHomePage(String key) {
        for (LauncherItem saved : LauncherPrefs.homeItems(this)) {
            if (saved.key().equals(key)) return saved.page;
        }
        return -1;
    }

    private void animateDockItem(String key) {
        for (int i = 0; i < dock.getChildCount() - 1; i++) {
            View child = dock.getChildAt(i);
            if (child instanceof LauncherIconView) {
                LauncherItem dockItem = ((LauncherIconView) child).getItem();
                if (dockItem != null && dockItem.key().equals(key)) {
                    ((LauncherIconView) child).animatePop();
                    return;
                }
            }
        }
    }

    private int dockTarget(float rawX) {
        dock.getLocationOnScreen(dockLocation);
        float local = rawX - dockLocation[0];
        int count = dock.getChildCount() - 1;
        if (count <= 0) return 0;
        return Math.max(0, Math.min(count - 1, Math.round(local / Math.max(1f, dock.getWidth()) * count)));
    }

    private boolean isInside(View view, float rawX, float rawY) {
        if (view == null || view.getVisibility() != View.VISIBLE) return false;
        view.getLocationOnScreen(viewLocation);
        return rawX >= viewLocation[0] && rawX <= viewLocation[0] + view.getWidth()
                && rawY >= viewLocation[1] && rawY <= viewLocation[1] + view.getHeight();
    }

    private void launchItem(LauncherItem item, View anchor) {
        if (item == null) return;
        try {
            Intent launch;
            if (LauncherItem.APP.equals(item.type) && AppCatalog.TOOL_PKG.equals(item.packageName)) {
                closeDrawerImmediately();
                if ("setup".equals(item.className)) {
                    startActivity(new Intent(this, LiteActivity.class));
                } else {
                    // Normal tap = fullscreen like a real app. Floating is opt-in (hold > Float).
                    Intent tool = new Intent(this, NovaAppActivity.class);
                    tool.putExtra(NovaAppActivity.EXTRA_TOOL, item.className);
                    RecentApps.record(this, AppCatalog.TOOL_RECENT + item.className);
                    startActivity(tool);
                }
                return;
            }
            if (LauncherItem.APP.equals(item.type) && SmartFreeze.has(this, item.packageName)) {
                RecentApps.record(this, item.packageName);
                closeDrawerImmediately();
                SmartFreeze.launch(this, item.packageName);
                return;
            }
            if (LauncherItem.SHORTCUT.equals(item.type)) {
                launch = Intent.parseUri(item.intentUri, 0);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            } else {
                launch = new Intent(Intent.ACTION_MAIN);
                launch.addCategory(Intent.CATEGORY_LAUNCHER);
                launch.setComponent(new ComponentName(item.packageName, item.className));
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                RecentApps.record(this, item.packageName);
            }
            Bundle options = null;
            if (anchor != null && ValueAnimator.areAnimatorsEnabled()) {
                int[] loc = new int[2];
                anchor.getLocationInWindow(loc);
                options = ActivityOptions.makeScaleUpAnimation(anchor, loc[0], loc[1],
                        Math.max(1, anchor.getWidth()), Math.max(1, anchor.getHeight())).toBundle();
            }
            closeDrawerImmediately();
            if (options == null) startActivity(launch);
            else startActivity(launch, options);
            if (anchor != null) Motion.pop(anchor, 0.94f, 0L, 170L);
        } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException e) {
            Toast.makeText(this, "Can't open " + item.label, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Can't open " + item.label, Toast.LENGTH_SHORT).show();
        }
    }

    private void showItemMenu(LauncherItem item, View anchor) {
        LauncherMenus.showItemMenu(this, item, anchor, settings.locked, new LauncherMenus.ItemActions() {
            @Override public void open() { launchItem(item, anchor); }
            @Override public void floatTool() {
                closeDrawerImmediately();
                FloatToolsService.openTool(LauncherActivity.this, item.className);
            }
            @Override public void remove() {
                LauncherPrefs.removeHome(LauncherActivity.this, item.key());
                LauncherPrefs.removeDock(LauncherActivity.this, item.key());
                reloadWorkspace();
                rebuildDock();
            }
        });
    }

    private void showHomeMenu(View anchor) {
        LauncherMenus.showHomeMenu(this, anchor, settings.locked,
                () -> startActivity(new Intent(this, WallpaperActivity.class)),
                () -> startActivity(new Intent(this, HomeSettingsActivity.class)),
                this::startShortcutPicker);
    }

    private void startShortcutPicker() {
        if (shortcuts != null) shortcuts.start();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (shortcuts != null) shortcuts.onActivityResult(requestCode, resultCode, data);
    }

    private void updateDots(int selected, int count) {
        if (pageDots != null) pageDots.setPage(selected, count);
    }

    @Override public void onLaunch(AppCatalog.AppEntry entry, View anchor) {
        if (entry == null) return;
        LauncherItem item = entry.toLauncherItem();
        launchItem(item, anchor);
    }

    @Override public void onDragStart(AppCatalog.AppEntry entry, View source, float rawX, float rawY) {
        if (settings.locked || entry == null) return;
        dragItem = entry.toLauncherItem();
        dragFromHome = false;
        dragFromDock = false;
        startDragVisual(rawX, rawY, null);
        if (drawerVisible) finishDrawerForDrag();
    }

    @Override public void onMenu(AppCatalog.AppEntry entry, View anchor) {
        if (entry == null) return;
        LauncherItem item = entry.toLauncherItem();
        showItemMenu(item, anchor);
    }

    @Override public void onDrawerSwipeStart() {
        if (drawerAnimator != null) drawerAnimator.cancel();
    }

    @Override public void onDrawerSwipeProgress(float progress) {
        setDrawerProgress(1f - progress);
    }

    @Override public void onDrawerSwipeEnd(boolean close) {
        if (close && drawer != null) drawer.hideKeyboard();
        settleDrawer(!close);
    }

    private void closeDrawerImmediately() {
        if (drawerAnimator != null) drawerAnimator.cancel();
        if (drawer != null) { drawer.hideKeyboard(); drawer.resetSearch(); }
        // Route through setDrawerProgress so home chrome (clock/grid/dots)
        // fading is restored too; setting progress directly stranded it hidden.
        setDrawerProgress(0f);
        drawerVisible = false;
        drawerProgress = 0f;
        if (drawer != null) {
            drawer.setTranslationY(drawer.getHeight() > 0 ? drawer.getHeight()
                    : getResources().getDisplayMetrics().heightPixels);
            drawer.setVisibility(View.GONE);
        }
        if (homeContent != null) {
            homeContent.setAlpha(1f);
            homeContent.setScaleX(1f);
            homeContent.setScaleY(1f);
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        // Self-heal a stranded drawer state: a GONE drawer with progress > 0
        // means an animator was cancelled/stalled mid-flight, leaving home
        // scaled down and faded behind an invisible drawer. Resetting here
        // (before dispatch) keeps the tap itself working.
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                && drawer != null && drawer.getVisibility() == View.GONE
                && drawerProgress > 0.02f) {
            setDrawerProgress(0f);
        }
        if (homeMinimal && !drawerVisible) {
            int act = event.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                homeSwipeY = event.getRawY();
                homeSwipeFired = false;
            } else if (act == MotionEvent.ACTION_MOVE && !homeSwipeFired
                    && homeSwipeY - event.getRawY() > dp(70)) {
                homeSwipeFired = true;
                openDrawer();
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override protected void onPause() { super.onPause(); }

    private int lastIconPackVersion = -1;

    /** Rebuilds the widget strip and scene wallpaper only when the choices changed. */
    private void syncScenes() {
        if (root == null) return;
        String wantWall = SceneStore.activeWallpaper(this);
        if (!wantWall.equals(sceneWallId)) {
            if (sceneWall != null) { root.removeView(sceneWall); sceneWall = null; }
            sceneWallId = wantWall;
            NovaScene scene = wantWall.isEmpty() ? null : SceneStore.load(this, wantWall);
            if (scene != null) {
                sceneWall = new NovaSceneView(this, scene);
                root.addView(sceneWall, 1, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
        }
        if (widgetStrip == null) return;
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        java.util.List<String> ids = SceneStore.widgets(this);
        String sig = landscape ? "" : ids.toString();
        if (sig.equals(widgetSig)) return;
        widgetSig = sig;
        widgetStrip.removeAllViews();
        for (String id : ids) {
            if (landscape) break;
            NovaScene scene = SceneStore.load(this, id);
            if (scene == null) continue;
            NovaSceneView v = new NovaSceneView(this, scene);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(scene.wDp), dp(scene.hDp));
            lp.rightMargin = dp(10);
            widgetStrip.addView(v, lp);
        }
        View scrollParent = (View) widgetStrip.getParent();
        scrollParent.setVisibility(widgetStrip.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    @Override protected void onResume() {
        syncScenes();
        super.onResume();
        NovaUpdater.check(this, false);
        if (getSharedPreferences("nova_home", MODE_PRIVATE)
                .getBoolean("home_minimal", false) != homeMinimal) {
            recreate();
            return;
        }
        CrashLog.showIfAny(this);
        // Native island is shown over the native home surface.
        IslandOverlayService.setHomeVisible(false);
        if (FocusLock.active(this)) FocusLock.enter(this);
        GameMode.onHome(this);
        if (drawer != null && drawer.getVisibility() == View.GONE && drawerProgress > 0.02f) {
            setDrawerProgress(0f);
        }
        boolean iconsChanged = lastIconPackVersion != IconPacks.version(this);
        if (iconsChanged) {
            lastIconPackVersion = IconPacks.version(this);
            catalog.invalidatePackage(null);
            refreshApps();
        }
        LauncherPrefs.Settings fresh = LauncherPrefs.settings(this);
        boolean workspaceChanged = settings == null || settings.columns != fresh.columns
                || settings.rows != fresh.rows || settings.iconSize != fresh.iconSize
                || settings.showLabels != fresh.showLabels;
        boolean dockChanged = settings == null || settings.iconSize != fresh.iconSize
                || settings.showDock != fresh.showDock;
        boolean layoutChanged = iconsChanged || lastLayoutVersion != LauncherPrefs.layoutVersion(this);
        settings = fresh;
        Motion.sync(this);
        if (workspace != null && (workspaceChanged || layoutChanged)) reloadWorkspace();
        if (dock != null && (dockChanged || layoutChanged)) rebuildDock();
        if (drawer != null) drawer.setSearchEnabled(settings.drawerSearch);
        applyWallpaper();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        exitImmersive();
        closeDrawerImmediately();
        if (workspace != null) workspace.goToPage(0, false);
        if (dragging) finishDrag(-1f, -1f);
        if (intent.getBooleanExtra("preview_drawer", false) && drawer != null) {
            drawer.post(this::openDrawer);
        }
    }

    // ---------------------------------------------------------------- immersive mode

    private void collectIcons(View v, java.util.List<View> out) {
        if (v instanceof LauncherIconView) { out.add(v); return; }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectIcons(g.getChildAt(i), out);
        }
    }

    /** Hold the dock: icons spread out to the sides like a fluid, chrome slides away, wallpaper is yours. */
    private void enterImmersive() {
        if (immersive || root == null || drawerVisible) return;
        immersive = true;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        boolean fast = Motion.isPowerSaver() || !android.animation.ValueAnimator.areAnimatorsEnabled();
        int[] origin = new int[2];
        if (dock != null) dock.getLocationOnScreen(origin);
        float ox = origin[0] + (dock != null ? dock.getWidth() / 2f : screenW / 2f);
        float oy = origin[1];
        java.util.List<View> icons = new java.util.ArrayList<>();
        if (workspace != null) collectIcons(workspace, icons);
        int[] loc = new int[2];
        for (View icon : icons) {
            if (icon.getWidth() == 0 || !icon.isShown()) continue;
            icon.getLocationOnScreen(loc);
            float cx = loc[0] + icon.getWidth() / 2f, cy = loc[1] + icon.getHeight() / 2f;
            float dist = (float) Math.hypot(cx - ox, cy - oy) / screenH;
            float dir = cx < screenW / 2f ? -1f : 1f;
            icon.animate().cancel();
            icon.animate().translationX(dir * (screenW * 0.7f + Math.abs(cx - screenW / 2f)))
                    .alpha(0f).scaleX(0.6f).scaleY(0.6f)
                    .setStartDelay(fast ? 0 : Math.round(dist * 240f))
                    .setDuration(fast ? 1 : 420)
                    .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                    .start();
        }
        fadeAway(homeHeader, -dp(60), fast);
        if (workspace != null && workspace.getParent() != null) {
            fadeAway(homeContent.findViewWithTag("widgetScroll"), -dp(40), fast);
            fadeAway(pageDots, 0, fast);
        }
        fadeAway(dock, dp(80), fast);

        immersiveTouch = new View(this);
        final android.view.GestureDetector gd = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDoubleTap(MotionEvent e) { exitImmersive(); return true; }
                });
        immersiveTouch.setOnTouchListener((v, ev) -> {
            gd.onTouchEvent(ev);
            lastTouchX = ev.getX();
            lastTouchY = ev.getY();
            int a = ev.getActionMasked();
            if (sceneWall != null) {
                sceneWall.feedTouch(ev.getX(), ev.getY(),
                        a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE);
            }
            return true;
        });
        root.addView(immersiveTouch, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (sceneWall != null) sceneWall.setInteractive(true);
    }

    private TextView immersiveButton(String label, android.view.View.OnClickListener action) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(14);
        b.setTypeface(NovaType.strong());
        b.setTextColor(NovaTheme.TEXT);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(40));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setBackground(NovaTheme.pill(this, 20, 0xFF23262C, 0));
        b.setClickable(action != null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        b.setLayoutParams(lp);
        Motion.applyPressSoft(b);
        if (action != null) b.setOnClickListener(action);
        return b;
    }

    private void showFishShop() {
        int pts = getSharedPreferences("nova_home", MODE_PRIVATE).getInt("fish_points", 0);
        new android.app.AlertDialog.Builder(this)
                .setTitle("Shop \u00B7 " + pts + " pts")
                .setItems(new CharSequence[]{"Egg \u2014 50 pts", "Food pack \u2014 20 pts"},
                        (d, which) -> {
                            int cost = which == 0 ? 50 : 20;
                            android.content.SharedPreferences pr =
                                    getSharedPreferences("nova_home", MODE_PRIVATE);
                            int balance = pr.getInt("fish_points", 0);
                            if (balance < cost || sceneWall == null) {
                                refreshImmersivePoints();
                                return;
                            }
                            pr.edit().putInt("fish_points", balance - cost).apply();
                            if (which == 0) {
                                sceneWall.layEgg(sceneWall.getWidth() * 0.5f,
                                        sceneWall.getHeight() * 0.82f);
                            } else {
                                sceneWall.feed(sceneWall.getWidth() * 0.3f, sceneWall.getHeight() * 0.35f);
                                sceneWall.feed(sceneWall.getWidth() * 0.62f, sceneWall.getHeight() * 0.3f);
                                sceneWall.feed(sceneWall.getWidth() * 0.48f, sceneWall.getHeight() * 0.5f);
                            }
                            refreshImmersivePoints();
                        })
                .show();
    }

    private void refreshImmersivePoints() {
        if (immersivePoints == null) return;
        int pts = getSharedPreferences("nova_home", MODE_PRIVATE).getInt("fish_points", 0);
        immersivePoints.setText("\u2605 " + pts);
        immersivePoints.setTextColor(NovaTheme.ACCENT);
    }

    private void fadeAway(View v, int dy, boolean fast) {
        if (v == null) return;
        v.animate().cancel();
        v.animate().alpha(0f).translationY(dy).setStartDelay(0)
                .setDuration(fast ? 1 : 320).start();
    }

    private void bringBack(View v, boolean fast) {
        if (v == null) return;
        v.animate().cancel();
        v.animate().alpha(1f).translationY(0f).translationX(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(0).setDuration(fast ? 1 : 320)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f)).start();
    }

    private void exitImmersive() {
        if (!immersive) return;
        immersive = false;
        boolean fast = Motion.isPowerSaver() || !android.animation.ValueAnimator.areAnimatorsEnabled();
        if (immersiveTouch != null) { root.removeView(immersiveTouch); immersiveTouch = null; }
        if (immersiveBar != null) { root.removeView(immersiveBar); immersiveBar = null; immersivePoints = null; }
        if (sceneWall != null) { sceneWall.feedTouch(0, 0, false); sceneWall.setInteractive(false); }
        java.util.List<View> icons = new java.util.ArrayList<>();
        if (workspace != null) collectIcons(workspace, icons);
        for (View icon : icons) bringBack(icon, fast);
        bringBack(homeHeader, fast);
        bringBack(homeContent.findViewWithTag("widgetScroll"), fast);
        bringBack(pageDots, fast);
        bringBack(dock, fast);
    }

    @Override public void onBackPressed() {
        if (immersive) { exitImmersive(); return; }
        if (holdMenu != null && holdMenu.getParent() != null) { holdMenu.dismiss(); return; }
        if (drawerVisible || drawer.getVisibility() == View.VISIBLE) {
            closeDrawer();
            return;
        }
        if (workspace != null && workspace.currentPage() != 0) {
            workspace.goToPage(0, true);
            return;
        }
    }

    @Override protected void onDestroy() {
        IslandOverlayService.setHomeVisible(false);
        mainHandler.removeCallbacks(edgePageTask);
        mainHandler.removeCallbacks(applyDropTask);
        if (drawerAnimator != null) drawerAnimator.cancel();
        if (packageReceiverRegistered) {
            try { unregisterReceiver(packageReceiver); } catch (RuntimeException ignored) { }
            packageReceiverRegistered = false;
        }
        if (catalog != null) catalog.close();
        super.onDestroy();
    }
    private HoldMenu holdMenu;
    private boolean holdPending;

    private void showHoldMenu(float x, float y) {
        if (!getSharedPreferences("nova_launcher", MODE_PRIVATE).getBoolean("hold_anywhere", true)) return;
        if (holdPending || (holdMenu != null && holdMenu.getParent() != null && !holdMenu.isClosing())) return;
        final RippleWave glow = RippleWave.play(root, x, y, 0xFF9FD0FF, false, true);
        try { root.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); } catch (Exception ignored) { }
        holdMenu = new HoldMenu(this, new HoldMenu.Host() {
            @Override public void launchTool(String id) {
                launchItem(LauncherItem.app(AppCatalog.TOOL_PKG, id, AppCatalog.toolLabel(id)), null);
            }
            @Override public void feature(String id) {
                switch (id) {
                    case "qc": NavService.sendCommand(LauncherActivity.this, NavService.NAV_QUICK_CONTROLS); break;
                    case "recents": NavService.sendCommand(LauncherActivity.this, NavService.NAV_RECENTS); break;
                    case "shot": root.postDelayed(() -> NavService.sendCommand(LauncherActivity.this, NavService.NAV_SCREENSHOT), 350); break;
                    case "record": startActivity(new Intent(LauncherActivity.this, LiteActivity.class)); break;
                    case "game": GameMode.setEnabled(LauncherActivity.this, !GameMode.enabled(LauncherActivity.this)); break;
                    case "settings": startActivity(new Intent(LauncherActivity.this, LiteActivity.class)); break;
                    case "iconpack": startActivity(new Intent(LauncherActivity.this, HomeSettingsActivity.class).putExtra("pick_pack", true)); break;
                    default: break;
                }
            }
        }, x, y);
        holdMenu.onClose = () -> { if (glow != null) glow.release(); };
        // let the screen be captured for the refraction first, then pop the menu out of the wave
        holdPending = true;
        final HoldMenu hm = holdMenu;
        root.postDelayed(() -> {
            holdPending = false;
            root.addView(hm, new FrameLayout.LayoutParams(-1, -1));
            hm.bringToFront();
        }, 150);
    }


}
