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
    private View wallpaperDim;
    private LinearLayout homeContent;
    private View homeHeader;
    private android.webkit.WebView homeWebView;
    private boolean htmlHome = true;
    private boolean htmlHomeFailed;
    private boolean htmlSwipeLock;
    private float htmlSwipeDownX;
    private float htmlSwipeDownY;
    private boolean htmlDrawerSwipeFired;
    private final java.util.Map<String, String> homeIconCache = java.util.Collections.synchronizedMap(new java.util.HashMap<String, String>());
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

    private boolean prefHtmlHome() {
        return getSharedPreferences("nova_home", MODE_PRIVATE).getBoolean("html_home", true);
    }

    private void buildRoot() {
        root = new FrameLayout(this);
        root.setBackgroundColor(NovaTheme.BG);

        wallpaper = new ImageView(this);
        wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wallpaper.setBackground(WallpaperStore.background(this));
        root.addView(wallpaper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wallpaperDim = new View(this);
        wallpaperDim.setBackgroundColor(NovaTheme.WALLPAPER_SHADE);
        wallpaperDim.setAlpha(htmlHome && !htmlHomeFailed ? 0f : WallpaperStore.dim(this) / 100f);
        root.addView(wallpaperDim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        htmlHome = prefHtmlHome();
        homeContent = new LinearLayout(this);
        homeContent.setOrientation(LinearLayout.VERTICAL);
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        homeContent.setPadding(dp(16), dp(landscape ? 4 : 12), dp(16), dp(landscape ? 4 : 8));
        if (htmlHome) homeContent.setPadding(0, 0, 0, 0);
        root.addView(homeContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        homeContent.addView(homeHeader = LauncherHeader.create(this, this::openDrawer));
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

        dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(10), dp(2), dp(10), dp(2));
        LinearLayout.LayoutParams dockLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(landscape ? 46 : 52));
        dockLp.bottomMargin = dp(6);
        dockLp.leftMargin = dp(14);
        dockLp.rightMargin = dp(14);
        homeContent.addView(dock, dockLp);

        if (htmlHome) {
            homeWebView = new android.webkit.WebView(this);
            homeWebView.setBackgroundColor(0x00000000);
            android.webkit.WebSettings ws = homeWebView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(false);
            ws.setSupportZoom(false);
            ws.setBuiltInZoomControls(false);
            ws.setDisplayZoomControls(false);
            ws.setLoadWithOverviewMode(true);
            ws.setUseWideViewPort(true);
            homeWebView.setScrollbarFadingEnabled(false);
            homeWebView.addJavascriptInterface(new HomeBridge(), "Nova");
            homeWebView.setWebViewClient(new android.webkit.WebViewClient() {
                @Override public void onPageFinished(android.webkit.WebView v, String url) {
                    pushHomeState();
                }
                @Override public void onReceivedError(android.webkit.WebView v,
                        android.webkit.WebResourceRequest req, android.webkit.WebResourceError err) {
                    if (req != null && req.isForMainFrame()) fallbackToNativeHome();
                }
            });
            homeWebView.loadUrl("file:///android_asset/home.html");
            LinearLayout.LayoutParams webLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            homeContent.addView(homeWebView, 0, webLp);
            if (homeHeader != null) homeHeader.setVisibility(View.GONE);
            workspace.setVisibility(View.GONE);
            pageDots.setVisibility(View.GONE);
        }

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
            if (workspace != null) reloadWorkspace();
            if (dock != null) rebuildDock();
            pushHomeState();
        });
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
        for (LauncherItem item : favorites) {
            LauncherIconView tile = new LauncherIconView(this,
                    Math.max(26, Math.min(32, settings.iconSize - 14)), false);
            tile.bind(item, catalog, this);
            dock.addView(tile, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f));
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

    private void applyWallpaper() {
        if (wallpaper == null) return;
        wallpaper.setBackground(WallpaperStore.background(this));
        wallpaper.setImageDrawable(null);
        wallpaperDim.setAlpha(htmlHome && !htmlHomeFailed ? 0f : WallpaperStore.dim(this) / 100f);
        if (WallpaperStore.hasImage(this)) {
            WallpaperStore.loadImageAsync(this, bitmap -> {
                if (isFinishing() || wallpaper == null || bitmap == null) return;
                wallpaper.setImageDrawable(new BitmapDrawable(getResources(), bitmap));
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
        if (WallpaperStore.parallax(this) && wallpaper != null) {
            wallpaper.setTranslationX(-((scrollProgress - page) * dp(10)));
        } else if (wallpaper != null) wallpaper.setTranslationX(0f);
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
            drawer.setBackgroundColor(0xFF0E1013);
        }
    }

    private void closeDrawer() {
        if (!drawerVisible && drawer.getVisibility() != View.VISIBLE) return;
        drawerVisible = false;
        drawer.hideKeyboard();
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
        int duration = (int) Motion.scaledDuration(560L);
        if (!ValueAnimator.areAnimatorsEnabled()) {
            setDrawerProgress(target);
            if (target == 0f) drawer.setVisibility(View.GONE);
            return;
        }
        setHardwareLayer(drawer, true);
        setHardwareLayer(homeContent, true);
        ValueAnimator animator = ValueAnimator.ofFloat(drawerProgress, target);
        animator.setDuration(duration);
        animator.setInterpolator(new SpringInterpolator(0.78f, duration));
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
        drawerProgress = Math.max(0f, Math.min(1f, progress));
        if (drawer == null || homeContent == null) return;
        int height = drawer.getHeight() > 0 ? drawer.getHeight()
                : getResources().getDisplayMetrics().heightPixels;
        drawer.setTranslationY(height * (1f - drawerProgress));
        drawer.setAlpha(1f);
        homeContent.setAlpha(1f - 0.22f * drawerProgress);
        float scale = 1f - 0.035f * drawerProgress;
        homeContent.setScaleX(scale);
        homeContent.setScaleY(scale);
        drawerVisible = drawerProgress > 0.02f;
    }

    private void settleDrawer(boolean open) {
        drawerVisible = open;
        animateDrawerTo(open ? 1f : 0f, false);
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
        if (drawer != null) drawer.hideKeyboard();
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
        if (htmlHome && !htmlHomeFailed && drawer != null && drawer.getVisibility() != View.VISIBLE) {
            int act = event.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                htmlSwipeDownY = event.getRawY();
                htmlSwipeDownX = event.getRawX();
                htmlDrawerSwipeFired = false;
            } else if (act == MotionEvent.ACTION_MOVE && !htmlDrawerSwipeFired) {
                float dyUp = htmlSwipeDownY - event.getRawY();
                float dxAbs = Math.abs(event.getRawX() - htmlSwipeDownX);
                if (dyUp > dp(80) && dyUp > dxAbs) {
                    htmlDrawerSwipeFired = true;
                    // Cancel the in-flight touch so the page never sees it as a tap.
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    openDrawer();
                    return true;
                }
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                htmlDrawerSwipeFired = false;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override protected void onPause() {
        super.onPause();
        if (homeWebView != null && htmlHome && !htmlHomeFailed) {
            homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.pause()", null);
        }
    }

    private int lastIconPackVersion = -1;

    @Override protected void onResume() {
        super.onResume();
        NovaUpdater.check(this, false);
        CrashLog.showIfAny(this);
        if (prefHtmlHome() != htmlHome) {
            // HTML home toggled in Lite setup while this singleTask activity
            // already existed: rebuild in the newly selected mode.
            recreate();
            return;
        }
        // Native island should remain visible over the HTML home after the
        // HTML-island/QC revert. The static service flag is process-wide and
        // must be reset false here (otherwise a stale HTML-home true leaves
        // the overlay island hidden after a process restart/rebind).
        IslandOverlayService.setHomeVisible(false);
        if (homeWebView != null && htmlHome && !htmlHomeFailed) {
            if (Motion.potatoOn(this)) {
                homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.pause()", null);
            } else {
                homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.resume()", null);
            }
            pushHomeState();
        }
        if (FocusLock.active(this)) FocusLock.enter(this);
        GameMode.onHome(this);
        if (drawer != null && drawer.getVisibility() == View.GONE && drawerProgress > 0.02f) {
            setDrawerProgress(0f);
        }
        boolean iconsChanged = lastIconPackVersion != IconPacks.version(this);
        if (iconsChanged) {
            lastIconPackVersion = IconPacks.version(this);
            catalog.invalidatePackage(null);
            homeIconCache.clear();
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
        if (prefHtmlHome() != htmlHome) {
            recreate();
            return;
        }
        closeDrawerImmediately();
        if (workspace != null) workspace.goToPage(0, false);
        if (dragging) finishDrag(-1f, -1f);
        if (intent.getBooleanExtra("preview_drawer", false) && drawer != null) {
            drawer.post(this::openDrawer);
        }
    }

    @Override public void onBackPressed() {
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
    private void bridgeOpenApp(String pkg, String cls) {
        String label = pkg;
        if (catalog != null) {
            for (AppCatalog.AppEntry e : catalog.cachedApps()) {
                if (e.packageName.equals(pkg) && e.className.equals(cls)) { label = e.label; break; }
            }
        }
        launchItem(LauncherItem.app(pkg, cls, label), null);
    }

    private final class HomeBridge {
        @android.webkit.JavascriptInterface public void openApp(String pkg, String cls) {
            runOnUiThread(() -> bridgeOpenApp(pkg, cls));
        }
        @android.webkit.JavascriptInterface public void openDrawer() {
            runOnUiThread(() -> LauncherActivity.this.openDrawer());
        }
        @android.webkit.JavascriptInterface public void openSettings() {
            runOnUiThread(() -> startActivity(new Intent(LauncherActivity.this, LiteActivity.class)));
        }
        @android.webkit.JavascriptInterface public void itemMenu(String pkg, String cls, int x, int y) {
            runOnUiThread(() -> {
                String label = pkg;
                if (catalog != null) {
                    for (AppCatalog.AppEntry e : catalog.cachedApps()) {
                        if (e.packageName.equals(pkg) && e.className.equals(cls)) { label = e.label; break; }
                    }
                }
                showItemMenu(LauncherItem.app(pkg, cls, label), homeWebView);
            });
        }
        @android.webkit.JavascriptInterface public void holdMenu(double x, double y) {
            runOnUiThread(() -> {
                float d = getResources().getDisplayMetrics().density;
                int[] a = new int[2], b = new int[2];
                homeWebView.getLocationInWindow(a); root.getLocationInWindow(b);
                showHoldMenu((float) (a[0] - b[0] + x * d), (float) (a[1] - b[1] + y * d));
            });
        }
        @android.webkit.JavascriptInterface public void swipeLock(boolean lock) {
            htmlSwipeLock = lock;
        }
        @android.webkit.JavascriptInterface public void ready() {
            runOnUiThread(LauncherActivity.this::pushHomeState);
        }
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

    private void fallbackToNativeHome() {
        if (htmlHomeFailed) return;
        htmlHomeFailed = true;
        if (homeWebView != null) homeWebView.setVisibility(View.GONE);
        if (homeHeader != null) homeHeader.setVisibility(View.VISIBLE);
        if (workspace != null) workspace.setVisibility(View.VISIBLE);
        if (pageDots != null) pageDots.setVisibility(View.VISIBLE);
        applyWallpaper();
    }

    private void pushHomeState() {
        if (homeWebView == null || !htmlHome || htmlHomeFailed) return;
        String accent = String.format("#%06X", NovaTheme.ACCENT & 0xFFFFFF);
        homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.setAccent('" + accent + "')", null);
        homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.setWallpaperDim(" + WallpaperStore.dim(this) + ")", null);
        String hhmm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date());
        String date = new java.text.SimpleDateFormat("EEE, d MMM", java.util.Locale.US).format(new java.util.Date());
        homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.setClock('" + hhmm + "','" + date + "')", null);
        final java.util.List<AppCatalog.AppEntry> entries = catalog == null
                ? java.util.Collections.<AppCatalog.AppEntry>emptyList() : catalog.cachedApps();
        new Thread(() -> {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (AppCatalog.AppEntry e : entries) {
                if (!first) sb.append(",");
                first = false;
                sb.append("{\"label\":").append(org.json.JSONObject.quote(e.label))
                        .append(",\"pkg\":").append(org.json.JSONObject.quote(e.packageName))
                        .append(",\"cls\":").append(org.json.JSONObject.quote(e.className))
                        .append(",\"icon\":\"").append(homeIconDataUri(e)).append("\"}");
            }
            sb.append("]");
            final String json = sb.toString();
            runOnUiThread(() -> {
                if (homeWebView != null) {
                    homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.setApps(" + json + ")", null);
                }
            });
        }).start();
    }

    private String homeIconDataUri(AppCatalog.AppEntry e) {
        String key = e.key();
        String cached = homeIconCache.get(key);
        if (cached != null) return cached;
        Bitmap packIcon = IconPacks.apply(this, e.packageName, e.className, null);
        if (packIcon != null) {
            java.io.ByteArrayOutputStream po = new java.io.ByteArrayOutputStream();
            packIcon.compress(Bitmap.CompressFormat.PNG, 100, po);
            String puri = "data:image/png;base64,"
                    + android.util.Base64.encodeToString(po.toByteArray(), android.util.Base64.NO_WRAP);
            homeIconCache.put(key, puri);
            return puri;
        }
        int[] palette = {0xFF3E6B4F, 0xFF8A4B2F, 0xFF33506E, 0xFF6E5A33, 0xFF5B3A63,
                0xFF2F6B66, 0xFF6E3346, 0xFF4A5058};
        int color = palette[Math.abs((e.packageName + e.className).hashCode()) % palette.length];
        Bitmap bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bmp);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        canvas.drawRoundRect(new android.graphics.RectF(0, 0, 96, 96), 20, 20, p);
        String letter = e.label == null || e.label.isEmpty() ? "?"
                : e.label.substring(0, 1).toUpperCase(java.util.Locale.US);
        p.setColor(0xFFFFFFFF);
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextSize(44);
        canvas.drawText(letter, 48, 48 - (p.descent() + p.ascent()) / 2, p);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        bmp.recycle();
        String uri = "data:image/png;base64,"
                + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
        homeIconCache.put(key, uri);
        return uri;
    }

}
