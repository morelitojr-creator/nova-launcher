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
    private boolean htmlPageFinished;
    private volatile boolean htmlQcOpen;
    private boolean pendingQcHtml;
    private QuickControls qcHtmlHelper;
    private int pendingRecordAudio = ScreenRecordService.AUDIO_NONE;
    private static final int REQUEST_SCREEN_RECORD = 4103;
    private static final int REQUEST_RECORD_AUDIO = 4104;
    private final android.content.BroadcastReceiver islandStateReceiver =
            new android.content.BroadcastReceiver() {
                @Override public void onReceive(android.content.Context c, android.content.Intent i) {
                    pushIslandState();
                    pushQcState();
                }
            };
    private float htmlSwipeDownX;
    private float htmlSwipeDownY;
    private boolean htmlDrawerSwipeFired;
    private final java.util.Map<String, String> homeIconCache = new java.util.HashMap<String, String>();
    private String lastIslandArtKey;
    private String lastIslandArtUri;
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
        pendingQcHtml = getIntent().getBooleanExtra("open_qc_html", false);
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

        htmlHome = getSharedPreferences("nova_home", MODE_PRIVATE).getBoolean("html_home", true);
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
        dockLp.bottomMargin = dp(2);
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
                    htmlPageFinished = true;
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
    }

    private void registerPackageReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addDataScheme("package");
        registerReceiver(packageReceiver, filter);
        IntentFilter islandFilter = new IntentFilter(DynamicIslandService.ACTION_UPDATED);
        islandFilter.addAction(QuickControls.ACTION_STATE);
        registerReceiver(islandStateReceiver, islandFilter);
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
    }

    private void prepareDrawer() {
        if (drawer == null) return;
        drawer.setApps(catalog.cachedApps());
        drawer.setSearchEnabled(LauncherPrefs.settings(this).drawerSearch);
        if (WallpaperStore.blurDrawer(this)) {
            FrostedGlass.capture(root);
            drawer.setBackground(NovaTheme.sheet(this, 0));
        } else {
            drawer.setBackgroundColor(0xF0101114);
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

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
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

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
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
        if (htmlHome && !htmlHomeFailed && !htmlQcOpen && drawer != null && drawer.getVisibility() != View.VISIBLE) {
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

    @Override protected void onResume() {
        super.onResume();
        CrashLog.showIfAny(this);
        IslandOverlayService.setHomeVisible(htmlHome && !htmlHomeFailed);
        if (homeWebView != null && htmlHome && !htmlHomeFailed) {
            homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.resume()", null);
            pushHomeState();
        }
        if (FocusLock.active(this)) FocusLock.enter(this);
        GameMode.onHome(this);
        if (drawer != null && drawer.getVisibility() == View.GONE && drawerProgress > 0.02f) {
            setDrawerProgress(0f);
        }
        LauncherPrefs.Settings fresh = LauncherPrefs.settings(this);
        boolean workspaceChanged = settings == null || settings.columns != fresh.columns
                || settings.rows != fresh.rows || settings.iconSize != fresh.iconSize
                || settings.showLabels != fresh.showLabels;
        boolean dockChanged = settings == null || settings.iconSize != fresh.iconSize
                || settings.showDock != fresh.showDock;
        boolean layoutChanged = lastLayoutVersion != LauncherPrefs.layoutVersion(this);
        settings = fresh;
        Motion.setPowerSaver(QuickControls.batterySaver(this));
        if (workspace != null && (workspaceChanged || layoutChanged)) reloadWorkspace();
        if (dock != null && (dockChanged || layoutChanged)) rebuildDock();
        if (drawer != null) drawer.setSearchEnabled(settings.drawerSearch);
        applyWallpaper();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra("open_qc_html", false)) pendingQcHtml = true;
        closeDrawerImmediately();
        if (pendingQcHtml && htmlPageFinished) pushHomeState();
        if (workspace != null) workspace.goToPage(0, false);
        if (dragging) finishDrag(-1f, -1f);
        if (intent.getBooleanExtra("preview_drawer", false) && drawer != null) {
            drawer.post(this::openDrawer);
        }
    }

    @Override public void onBackPressed() {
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
        @android.webkit.JavascriptInterface public void swipeLock(boolean lock) {
            htmlSwipeLock = lock;
        }
        @android.webkit.JavascriptInterface public void playPause() {
            DynamicIslandService.playPause();
        }
        @android.webkit.JavascriptInterface public void next() {
            DynamicIslandService.skipNext();
        }
        @android.webkit.JavascriptInterface public void prev() {
            DynamicIslandService.skipPrevious();
        }
        @android.webkit.JavascriptInterface public void seekTo(float fraction) {
            DynamicIslandService.seekToFraction(fraction);
        }
        @android.webkit.JavascriptInterface public void cycleIsland(int dir) {
            runOnUiThread(() -> {
                IslandOverlayService.cycleIslandPublic(dir);
                pushIslandState();
            });
        }
        @android.webkit.JavascriptInterface public void hideIsland() {
            runOnUiThread(() -> {
                IslandOverlayService.hideIslandPublic();
                pushIslandState();
            });
        }
        @android.webkit.JavascriptInterface public void timerToggle() {
            if (DynamicIslandService.timerRunning(LauncherActivity.this)) {
                DynamicIslandService.pauseTimer(LauncherActivity.this);
            } else {
                DynamicIslandService.resumeTimer(LauncherActivity.this);
            }
        }
        @android.webkit.JavascriptInterface public void customAction(int index) {
            DynamicIslandService.invokeCustomAction(index);
        }
        @android.webkit.JavascriptInterface public void dismissNotification() {
            DynamicIslandService.dismissLatestNotification();
        }
        @android.webkit.JavascriptInterface public void reply(String text) {
            if (text != null && !text.isEmpty()) DynamicIslandService.replyToLatest(text);
        }
        @android.webkit.JavascriptInterface public void openPackage(String pkg) {
            runOnUiThread(() -> {
                if (pkg == null || pkg.isEmpty()) return;
                Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch == null) return;
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { startActivity(launch); } catch (RuntimeException ignored) { }
            });
        }
        @android.webkit.JavascriptInterface public void openQc() {
            runOnUiThread(() -> {
                if (homeWebView != null) {
                    homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.openQcFromJava()", null);
                }
            });
        }
        @android.webkit.JavascriptInterface public void qcReady() {
            runOnUiThread(LauncherActivity.this::pushQcState);
        }
        @android.webkit.JavascriptInterface public void qcOpenState(boolean open) {
            runOnUiThread(() -> htmlQcOpen = open);
        }
        @android.webkit.JavascriptInterface public void qcToggle(String id) {
            runOnUiThread(() -> {
                if (id == null) return;
                qcHelper().htmlRunTile(id);
                pushQcState();
                mainHandler.postDelayed(LauncherActivity.this::pushQcState, 450L);
                mainHandler.postDelayed(LauncherActivity.this::pushQcState, 1300L);
            });
        }
        @android.webkit.JavascriptInterface public void qcSlider(String id, float frac) {
            runOnUiThread(() -> {
                if ("volume".equals(id)) qcHelper().htmlSetVolume(frac);
                else qcHelper().htmlSetBrightness(frac);
                pushQcState();
            });
        }
        @android.webkit.JavascriptInterface public void qcExpanded(boolean expanded) {
            runOnUiThread(() -> {
                qcHelper().htmlSetExpanded(expanded);
                pushQcState();
            });
        }
        @android.webkit.JavascriptInterface public void stopIsland() {
            if (ScreenRecordService.isRecording()) ScreenRecordService.stop(LauncherActivity.this);
            else DynamicIslandService.cancelPomodoro(LauncherActivity.this);
        }
        @android.webkit.JavascriptInterface public void ready() {
            runOnUiThread(LauncherActivity.this::pushHomeState);
        }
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

    /** Mirrors the native island snapshot into the HTML island (home only). */
    private void pushIslandState() {
        if (homeWebView == null || !htmlHome || htmlHomeFailed) return;
        DynamicIslandService.Snapshot st = DynamicIslandService.snapshot();
        String kind = "battery";
        String title = "NOVA";
        String detail = "";
        boolean charging = false;
        int percent = -1;
        int voltageMv = -1;
        int tempTenths = Integer.MIN_VALUE;
        int currentMa = 0;
        try {
            Intent bi = registerReceiver(null,
                    new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bi != null) {
                int lvl = bi.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
                int sc = bi.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1);
                if (lvl >= 0 && sc > 0) percent = Math.round(lvl * 100f / sc);
                voltageMv = bi.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, -1);
                tempTenths = bi.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                try {
                    android.os.BatteryManager bm = (android.os.BatteryManager)
                            getSystemService(android.os.BatteryManager.class);
                    if (bm != null) {
                        currentMa = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) / 1000;
                    }
                } catch (RuntimeException ignored) { }
                int status = bi.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
                charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                        || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
            }
        } catch (RuntimeException ignored) { }
        java.util.ArrayList<String> available = new java.util.ArrayList<String>();
        if (ScreenRecordService.isRecording()) available.add("recording");
        if (st.timerLabel != null && !st.timerLabel.isEmpty()) available.add("timer");
        if (st.musicTitle != null && !st.musicTitle.isEmpty()) available.add("music");
        if (charging) available.add("charging");
        if (st.notificationTitle != null && !st.notificationTitle.isEmpty()
                && !QuickControls.dnd(this)) available.add("notification");
        if (percent >= 0) available.add("battery");
        if (available.isEmpty()) available.add("battery");
        String nativeKind = IslandOverlayService.currentKindPublic();
        kind = (nativeKind != null && available.contains(nativeKind))
                ? nativeKind : available.get(0);
        if ("recording".equals(kind)) {
            title = "Screen recording";
        } else if ("timer".equals(kind)) {
            title = st.timerLabel;
            detail = st.pomodoroLabel != null ? st.pomodoroLabel : "Timer";
        } else if ("music".equals(kind)) {
            title = st.musicTitle;
            detail = st.musicPlaying ? "Now playing" : "Paused";
        } else if ("charging".equals(kind)) {
            title = "Charging";
            detail = percent >= 0 ? percent + "% \u00B7 plugged in" : "Plugged in";
        } else if ("notification".equals(kind)) {
            title = st.notificationTitle;
            detail = st.notificationDetail != null ? st.notificationDetail : "";
        } else {
            title = "Battery"; detail = percent >= 0 ? percent + "%" : "";
        }
        String artUri = "";
        if (st.musicArt != null && st.musicTitle != null) {
            String artKey = st.musicTitle + "|" + st.musicDurationMs;
            if (!artKey.equals(lastIslandArtKey)) {
                try {
                    android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(
                            st.musicArt, 96, 96, true);
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, bos);
                    lastIslandArtUri = "data:image/png;base64,"
                            + android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP);
                    lastIslandArtKey = artKey;
                    if (scaled != st.musicArt) scaled.recycle();
                } catch (RuntimeException ignored) { }
            }
            artUri = lastIslandArtUri == null ? "" : lastIslandArtUri;
        }
        String volts = "-- V";
        String watts = "-- W";
        String temp = "--\u00B0C";
        if (voltageMv > 0) {
            volts = (voltageMv / 1000) + "." + ((voltageMv % 1000) / 100) + " V";
            if (currentMa != 0) {
                int mw = (voltageMv * Math.abs(currentMa)) / 1000;
                watts = (mw / 1000) + "." + ((mw % 1000) / 100) + " W";
            }
        }
        if (tempTenths != Integer.MIN_VALUE) {
            temp = (tempTenths / 10) + "." + Math.abs(tempTenths % 10) + "\u00B0C";
        }
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            org.json.JSONArray orderArr = new org.json.JSONArray();
            org.json.JSONObject kindsObj = new org.json.JSONObject();
            for (String k : available) {
                orderArr.put(k);
                org.json.JSONObject kd = new org.json.JSONObject();
                kd.put("kind", k);
                if ("recording".equals(k)) {
                    kd.put("title", "Screen recording");
                } else if ("timer".equals(k)) {
                    kd.put("title", st.timerLabel);
                    kd.put("detail", st.pomodoroLabel != null ? st.pomodoroLabel : "Timer");
                    kd.put("timerRunning", st.timerRunning);
                } else if ("music".equals(k)) {
                    kd.put("title", st.musicTitle);
                    kd.put("detail", st.musicPlaying ? "Now playing" : "Paused");
                    kd.put("playing", st.musicPlaying);
                    kd.put("seek", st.seekFraction);
                    kd.put("posMs", st.musicPositionMs);
                    kd.put("durMs", st.musicDurationMs);
                    kd.put("pkg", st.musicPackage == null ? "" : st.musicPackage);
                    kd.put("art", artUri);
                    kd.put("prevLine", st.musicPrevLyrics == null ? "" : st.musicPrevLyrics);
                    kd.put("line", st.musicLyrics == null ? "" : st.musicLyrics);
                    kd.put("nextLine", st.musicNextLyrics == null ? "" : st.musicNextLyrics);
                    org.json.JSONArray kc = new org.json.JSONArray();
                    if (st.customActionLabels != null) {
                        for (String label : st.customActionLabels) kc.put(label);
                    }
                    kd.put("custom", kc);
                } else if ("charging".equals(k)) {
                    kd.put("title", "Charging");
                    kd.put("detail", percent >= 0 ? percent + "% \u00B7 plugged in" : "Plugged in");
                    kd.put("percent", percent);
                    kd.put("charging", true);
                    kd.put("volts", volts);
                    kd.put("watts", watts);
                    kd.put("temp", temp);
                } else if ("notification".equals(k)) {
                    kd.put("title", st.notificationTitle);
                    kd.put("detail", st.notificationDetail != null ? st.notificationDetail : "");
                    kd.put("canReply", st.notificationCanReply);
                } else {
                    kd.put("title", "Battery");
                    kd.put("detail", percent >= 0 ? percent + "%" : "");
                    kd.put("percent", percent);
                }
                kindsObj.put(k, kd);
            }
            o.put("order", orderArr);
            o.put("kinds", kindsObj);
            o.put("kind", kind);
            o.put("title", title);
            o.put("detail", detail == null ? "" : detail);
            o.put("playing", st.musicPlaying);
            o.put("seek", st.seekFraction);
            o.put("percent", percent);
            o.put("charging", charging);
            o.put("hidden", IslandOverlayService.isIslandHiddenStatic());
            o.put("timerRunning", st.timerRunning);
            o.put("art", artUri);
            o.put("prevLine", st.musicPrevLyrics == null ? "" : st.musicPrevLyrics);
            o.put("line", st.musicLyrics == null ? "" : st.musicLyrics);
            o.put("nextLine", st.musicNextLyrics == null ? "" : st.musicNextLyrics);
            o.put("posMs", st.musicPositionMs);
            o.put("durMs", st.musicDurationMs);
            o.put("pkg", st.musicPackage == null ? "" : st.musicPackage);
            o.put("canReply", st.notificationCanReply);
            o.put("volts", volts);
            o.put("watts", watts);
            o.put("temp", temp);
            org.json.JSONArray custom = new org.json.JSONArray();
            if (st.customActionLabels != null) {
                for (String label : st.customActionLabels) custom.put(label);
            }
            o.put("custom", custom);
        } catch (Exception ignored) { }
        homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.setIsland(" + o.toString() + ")", null);
    }

    /** Detached QuickControls instance backing the HTML QC panel: same
     *  handlers/state as the native panel, no views ever built. */
    private QuickControls qcHelper() {
        if (qcHtmlHelper == null) {
            qcHtmlHelper = new QuickControls(this, new FrameLayout(this), new QuickControls.Actions() {
                @Override public void openSettings(String action) {
                    LauncherActivity.this.openQcSettings(action);
                }
                @Override public void requestWriteSettings() {
                    Toast.makeText(LauncherActivity.this,
                            "Allow NOVA Launcher to modify system settings, then come back",
                            Toast.LENGTH_LONG).show();
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (ActivityNotFoundException ex) {
                        LauncherActivity.this.openQcSettings(Settings.ACTION_SETTINGS);
                    }
                }
                @Override public void openNovaSettings() {
                    Intent intent = new Intent(LauncherActivity.this, LiteActivity.class);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(intent);
                }
                @Override public void openOptimizer() {
                    if (Settings.canDrawOverlays(LauncherActivity.this)) {
                        FloatToolsService.openTool(LauncherActivity.this, "optimizer");
                    } else {
                        openNovaSettings();
                    }
                }
                @Override public void powerStateChanged() {
                    Motion.setPowerSaver(QuickControls.batterySaver(LauncherActivity.this));
                }
                @Override public void startScreenRecord(int audioMode) {
                    LauncherActivity.this.beginScreenRecord(audioMode);
                }
            });
            qcHtmlHelper.htmlInit();
        }
        return qcHtmlHelper;
    }

    private void openQcSettings(String action) {
        try {
            startActivity(new Intent(action));
        } catch (ActivityNotFoundException | SecurityException ex) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            catch (ActivityNotFoundException ex2) {
                Toast.makeText(this, "Can't open settings", Toast.LENGTH_SHORT).show();
            }
        }
    }

    /** Screen-record flow for the HTML QC tile (mic permission, then projection consent). */
    private void beginScreenRecord(int audioMode) {
        if (ScreenRecordService.isRecording()) {
            ScreenRecordService.stop(this);
            return;
        }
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

    /** Pushes the full QC tile/slider snapshot to the HTML panel. */
    private void pushQcState() {
        if (homeWebView == null || !htmlHome || htmlHomeFailed) return;
        try {
            QuickControls qc = qcHelper();
            org.json.JSONArray tiles = new org.json.JSONArray();
            for (String id : qc.htmlVisibleOrder()) {
                org.json.JSONObject t = new org.json.JSONObject();
                t.put("id", id);
                t.put("title", qc.htmlTitle(id));
                t.put("sub", qc.htmlSub(id));
                t.put("active", qc.htmlActive(id));
                t.put("busy", qc.htmlBusy(id));
                t.put("unavail", qc.htmlUnavailable(id));
                tiles.put(t);
            }
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("tiles", tiles);
            o.put("brightness", qc.htmlBrightness());
            o.put("volume", qc.htmlVolume());
            o.put("expanded", qc.htmlExpanded());
            homeWebView.evaluateJavascript(
                    "window.NovaHome&&NovaHome.setQc(" + o.toString() + ")", null);
        } catch (Exception ignored) { }
    }

    private void pushHomeState() {
        if (homeWebView == null || !htmlHome || htmlHomeFailed) return;
        pushIslandState();
        if (pendingQcHtml && htmlPageFinished) {
            pendingQcHtml = false;
            homeWebView.evaluateJavascript("window.NovaHome&&NovaHome.openQcFromJava()", null);
        }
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
