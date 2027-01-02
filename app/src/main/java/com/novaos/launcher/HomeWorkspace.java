package com.novaos.launcher;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/** Horizontal, page-snapping home workspace with an upward finger-tracked drawer gesture. */
final class HomeWorkspace extends HorizontalScrollView {
    interface Listener extends HomeGrid.Listener {
        void onDrawerGestureStart();
        void onDrawerGestureProgress(float progress);
        void onDrawerGestureEnd(boolean open);
        void onPageChanged(int page, int pages, float scrollProgress);
    }

    private final LinearLayout strip;
    private final ArrayList<HomeGrid> pages = new ArrayList<>();
    private final AppCatalog catalog;
    private final Listener listener;
    private LauncherPrefs.Settings settings;
    private final int touchSlop;
    private float downX, downY;
    private android.view.VelocityTracker velocityTracker;
    private boolean drawerTracking;
    private float lastDrawerProgress;
    /** Backstop if the terminal UP/CANCEL never arrives (edge-gesture
     *  takeover, pointer switch): settle from the last scrub progress
     *  instead of stranding a half-open drawer over a scaled home. */
    private final Runnable drawerWatchdog = this::settleStrandedDrawer;

    private void settleStrandedDrawer() {
        if (drawerTracking) {
            drawerTracking = false;
            if (listener != null) listener.onDrawerGestureEnd(lastDrawerProgress > 0.4f);
        }
    }

    private void beginDrawerTracking() {
        drawerTracking = true;
        lastDrawerProgress = 0f;
        removeCallbacks(drawerWatchdog);
        postDelayed(drawerWatchdog, 2000L);
        if (listener != null) listener.onDrawerGestureStart();
    }

    private void endDrawerTracking(boolean open) {
        drawerTracking = false;
        removeCallbacks(drawerWatchdog);
        if (listener != null) listener.onDrawerGestureEnd(open);
    }
    private int currentPage;

    HomeWorkspace(Context context, AppCatalog catalog, LauncherPrefs.Settings settings, Listener listener) {
        super(context);
        this.catalog = catalog;
        this.settings = settings;
        this.listener = listener;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setFillViewport(true);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setClipToPadding(false);
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
        strip = new LinearLayout(context);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        addView(strip, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
    }

    void setLayoutItems(List<LauncherItem> allItems) {
        pages.clear();
        strip.removeAllViews();
        int maxPage = 0;
        if (allItems != null) for (LauncherItem item : allItems) maxPage = Math.max(maxPage, item.page);
        maxPage = Math.min(11, maxPage);
        for (int pageIndex = 0; pageIndex <= maxPage; pageIndex++) {
            HomeGrid grid = new HomeGrid(getContext(), catalog, settings, listener);
            ArrayList<LauncherItem> onPage = new ArrayList<>();
            if (allItems != null) for (LauncherItem item : allItems) {
                if (item.page == pageIndex) onPage.add(new LauncherItem(item));
            }
            grid.setItems(onPage);
            pages.add(grid);
            strip.addView(grid, new LinearLayout.LayoutParams(
                    Math.max(1, getWidth()), LayoutParams.MATCH_PARENT));
        }
        currentPage = Math.max(0, Math.min(currentPage, pages.size() - 1));
        post(() -> goToPage(currentPage, false));
    }

    void setSettingsOnly(LauncherPrefs.Settings value) { settings = value; }

    void updateSettings(LauncherPrefs.Settings value) {
        settings = value;
        setLayoutItems(allItems());
    }

    List<LauncherItem> allItems() {
        ArrayList<LauncherItem> out = new ArrayList<>();
        for (HomeGrid page : pages) out.addAll(page.items());
        return out;
    }

    int pageCount() { return pages.size(); }
    int currentPage() { return currentPage; }

    void ensurePage(int page) {
        int wanted = Math.max(0, Math.min(11, page));
        while (pages.size() <= wanted) {
            HomeGrid grid = new HomeGrid(getContext(), catalog, settings, listener);
            grid.setItems(null);
            pages.add(grid);
            strip.addView(grid, new LinearLayout.LayoutParams(
                    Math.max(1, getWidth()), LayoutParams.MATCH_PARENT));
            grid.setAlpha(0.98f);
        }
    }

    void goToPage(int page, boolean animate) {
        int target = Math.max(0, Math.min(pages.size() - 1, page));
        currentPage = target;
        int x = target * Math.max(1, getWidth());
        if (animate && android.animation.ValueAnimator.areAnimatorsEnabled()) smoothScrollTo(x, 0);
        else scrollTo(x, 0);
        // No instant reportPage() here: it pushed the final integer page to
        // listeners immediately, teleporting the wallpaper pan ahead of the
        // still-animating scroll (visible flicker). onScrollChanged already
        // reports continuous progress during the animation.
    }

    HomeGrid currentGrid() { return pages.isEmpty() ? null : pages.get(currentPage); }
    HomeGrid gridAt(int page) { return page >= 0 && page < pages.size() ? pages.get(page) : null; }

    void addItem(LauncherItem item, int page, int cell) {
        ensurePage(page);
        LauncherItem placed = new LauncherItem(item);
        placed.page = page;
        placed.cell = cell;
        HomeGrid target = pages.get(page);
        target.addItem(placed);
        currentPage = page;
        post(() -> goToPage(page, true));
    }

    void removeItem(String key) {
        for (HomeGrid page : pages) page.removeItem(key);
    }

    int pageForRawX(float rawX) {
        return currentPage;
    }

    int cellAtRaw(int page, float rawX, float rawY) {
        HomeGrid grid = gridAt(page);
        return grid == null ? 0 : grid.cellAtRaw(rawX, rawY);
    }

    private float lastReportedScroll = -1f;

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        for (int i = 0; i < pages.size(); i++) {
            android.view.ViewGroup.LayoutParams lp = pages.get(i).getLayoutParams();
            lp.width = Math.max(1, w);
            lp.height = LayoutParams.MATCH_PARENT;
            pages.get(i).setLayoutParams(lp);
        }
        scrollTo(currentPage * Math.max(1, w), 0);
    }

    @Override protected void onScrollChanged(int x, int y, int oldx, int oldy) {
        super.onScrollChanged(x, y, oldx, oldy);
        float width = Math.max(1f, getWidth());
        int page = Math.max(0, Math.min(pages.size() - 1, Math.round(x / width)));
        float fractional = x / width;
        currentPage = page;
        if (listener != null && Math.abs(fractional - lastReportedScroll) > 0.002f) {
            lastReportedScroll = fractional;
            listener.onPageChanged(page, pages.size(), fractional);
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (drawerTracking) {
                // Previous gesture never delivered its UP/CANCEL: settle it
                // from the last scrub progress instead of abandoning a
                // half-open drawer (the stranded zoomed-home state).
                endDrawerTracking(lastDrawerProgress > 0.4f);
            }
            downX = event.getRawX();
            downY = event.getRawY();
            drawerTracking = false;
            if (velocityTracker == null) {
                velocityTracker = android.view.VelocityTracker.obtain();
            }
            velocityTracker.clear();
            velocityTracker.addMovement(event);
        } else if (action == MotionEvent.ACTION_MOVE && !drawerTracking) {
            float dx = event.getRawX() - downX;
            float dy = event.getRawY() - downY;
            if (dy < -touchSlop && Math.abs(dy) > Math.abs(dx) * 1.2f) {
                beginDrawerTracking();
                return true;
            }
            if (velocityTracker != null) velocityTracker.addMovement(event);
            // Horizontal-dominant moves belong to paging even when the
            // touch started on an icon (whose long-press would otherwise
            // arm a drag before the scroll view's own intercept fires).
            if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                return true;
            }
        }
        return super.onInterceptTouchEvent(event);
    }

    @Override protected void onDetachedFromWindow() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
        // A detach mid-scrub (activity covered/destroyed) must not strand a
        // half-open drawer: settle closed like a cancelled gesture.
        if (drawerTracking) endDrawerTracking(false);
        super.onDetachedFromWindow();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        // Pages are created with the width at creation time (0 before first
        // layout -> 1px). Sync them to the real width on every layout so a
        // page can never stay a 1px sliver at the left edge: touches would
        // then miss the grid, land on this scroll view itself, and bypass
        // onInterceptTouchEvent (and with it the drawer gesture) entirely.
        int w = getWidth();
        if (w <= 0) return;
        for (HomeGrid page : pages) {
            ViewGroup.LayoutParams lp = page.getLayoutParams();
            if (lp == null || lp.width != w) {
                page.setLayoutParams(new LinearLayout.LayoutParams(w, LayoutParams.MATCH_PARENT));
            }
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!drawerTracking) {
            // Self-target touches (DOWN missed every child: padding, gaps,
            // a not-yet-laid-out page) never reach onInterceptTouchEvent.
            // Engage the drawer gesture from here too, before the scroll
            // view's own touch handling sees this MOVE.
            int selfAction = event.getActionMasked();
            if (selfAction == MotionEvent.ACTION_DOWN) {
                downX = event.getRawX();
                downY = event.getRawY();
            } else if (selfAction == MotionEvent.ACTION_MOVE) {
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                if (dy < -touchSlop && Math.abs(dy) > Math.abs(dx) * 1.2f) {
                    beginDrawerTracking();
                }
            }
        }
        if (drawerTracking) {
            int action = event.getActionMasked();
            if (velocityTracker != null) velocityTracker.addMovement(event);
            if (action == MotionEvent.ACTION_MOVE) {
                float progress = Math.max(0f, Math.min(1f,
                        (downY - event.getRawY()) / Math.max(1f, getHeight() * LauncherPrefs.swipeOpen(getContext()) / 100f)));
                lastDrawerProgress = progress;
                if (listener != null) listener.onDrawerGestureProgress(progress);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_OUTSIDE
                    || (action == MotionEvent.ACTION_POINTER_UP && event.getPointerCount() == 1)) {
                float progress = Math.max(0f, Math.min(1f,
                        (downY - event.getRawY()) / Math.max(1f, getHeight() * LauncherPrefs.swipeOpen(getContext()) / 100f)));
                float velY = 0f;
                if (velocityTracker != null) {
                    velocityTracker.computeCurrentVelocity(1000);
                    velY = velocityTracker.getYVelocity();
                }
                boolean open = action == MotionEvent.ACTION_UP
                        && (progress > 0.4f || velY < -700f);
                endDrawerTracking(open);
                return true;
            }
            return true;
        }
        boolean result = super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP && !drawerTracking) {
            int width = Math.max(1, getWidth());
            float velX = 0f;
            if (velocityTracker != null) {
                velocityTracker.computeCurrentVelocity(1000);
                velX = velocityTracker.getXVelocity();
            }
            int page = Math.round((float) getScrollX() / width);
            // Flicks turn the page by velocity; deliberate drags past ~12%
            // turn it by direction; anything else settles to nearest.
            float drag = downX - event.getRawX();
            if (velX < -600f) {
                page = (int) Math.floor((float) getScrollX() / width) + 1;
            } else if (velX > 600f) {
                page = (int) Math.ceil((float) getScrollX() / width) - 1;
            } else if (drag > width * 0.12f) {
                page = (int) Math.floor((float) getScrollX() / width) + 1;
            } else if (drag < -width * 0.12f) {
                page = (int) Math.ceil((float) getScrollX() / width) - 1;
            }
            page = Math.max(0, Math.min(pages.size() - 1, page));
            goToPage(page, true);
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP
                || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            if (velocityTracker != null) {
                velocityTracker.recycle();
                velocityTracker = null;
            }
        }
        return result;
    }
}
