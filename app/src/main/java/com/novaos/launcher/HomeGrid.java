package com.novaos.launcher;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/** A measured, allocation-light icon grid for one workspace page. */
final class HomeGrid extends ViewGroup {
    interface Listener extends LauncherIconView.Listener {
        void onEmptyMenu(View anchor);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int touchSlop;
    private final ArrayList<LauncherItem> items = new ArrayList<>();
    private final AppCatalog catalog;
    private LauncherPrefs.Settings settings;
    private Listener listener;
    private float downX, downY;
    private boolean longArmed;
    private boolean moved;
    private final Runnable emptyLongPress = () -> longArmed = true;
    private final int[] screenLocation = new int[2];

    HomeGrid(Context context, AppCatalog catalog, LauncherPrefs.Settings settings, Listener listener) {
        super(context);
        this.catalog = catalog;
        this.settings = settings;
        this.listener = listener;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setClipChildren(false);
        setClipToPadding(false);
        setClickable(true);
        setFocusable(true);
    }

    void setItems(List<LauncherItem> pageItems) {
        items.clear();
        removeAllViews();
        if (pageItems != null) {
            for (LauncherItem item : pageItems) items.add(new LauncherItem(item));
        }
        rebuildViews();
    }

    void setSettings(LauncherPrefs.Settings value) {
        settings = value;
        rebuildViews();
    }

    private void rebuildViews() {
        removeAllViews();
        for (LauncherItem item : items) {
            LauncherIconView tile = new LauncherIconView(getContext(), settings.iconSize, settings.showLabels);
            tile.bind(item, catalog, listener);
            addView(tile);
        }
        requestLayout();
    }

    List<LauncherItem> items() {
        ArrayList<LauncherItem> copy = new ArrayList<>(items.size());
        for (LauncherItem item : items) copy.add(new LauncherItem(item));
        return copy;
    }

    void addItem(LauncherItem item) {
        LauncherItem copy = new LauncherItem(item);
        items.add(copy);
        LauncherIconView tile = new LauncherIconView(getContext(), settings.iconSize, settings.showLabels);
        tile.bind(copy, catalog, listener);
        addView(tile);
        requestLayout();
        Motion.pop(tile, 0.82f, 0L, 220L);
    }

    void removeItem(String key) {
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).key().equals(key)) {
                items.remove(i);
                removeViewAt(i);
            }
        }
        requestLayout();
    }

    int cellAtRaw(float rawX, float rawY) {
        if (getWidth() <= 0 || getHeight() <= 0) return 0;
        getLocationOnScreen(screenLocation);
        float localX = Math.max(0f, Math.min(getWidth() - 1f, rawX - screenLocation[0]));
        float localY = Math.max(0f, Math.min(getHeight() - 1f, rawY - screenLocation[1]));
        int col = Math.min(settings.columns - 1,
                Math.max(0, (int) (localX * settings.columns / getWidth())));
        int row = Math.min(settings.rows - 1,
                Math.max(0, (int) (localY * settings.rows / getHeight())));
        return row * settings.columns + col;
    }

    boolean isFull() { return items.size() >= settings.columns * settings.rows; }

    void popItem(String key) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).key().equals(key) && getChildAt(i) instanceof LauncherIconView) {
                ((LauncherIconView) getChildAt(i)).animatePop();
                return;
            }
        }
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(width, height);
        int cellW = Math.max(1, width / settings.columns);
        int cellH = Math.max(1, height / settings.rows);
        int childW = Math.max(1, cellW - NovaTheme.dp(getContext(), 4));
        int childH = Math.max(1, cellH - NovaTheme.dp(getContext(), 4));
        float density = getResources().getDisplayMetrics().density;
        int availableDp = Math.max(22, Math.round(childH / density));
        boolean landscapeCompact = availableDp < settings.iconSize + 18;
        boolean labels = settings.showLabels && !landscapeCompact;
        int iconDp = Math.max(22, Math.min(settings.iconSize,
                availableDp - (labels ? 22 : 7)));
        int childWidthSpec = MeasureSpec.makeMeasureSpec(childW, MeasureSpec.EXACTLY);
        int childHeightSpec = MeasureSpec.makeMeasureSpec(childH, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child instanceof LauncherIconView) {
                ((LauncherIconView) child).configureForCell(iconDp, labels);
            }
            child.measure(childWidthSpec, childHeightSpec);
        }
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int width = right - left;
        int height = bottom - top;
        int cellW = Math.max(1, width / settings.columns);
        int cellH = Math.max(1, height / settings.rows);
        for (int i = 0; i < getChildCount(); i++) {
            LauncherItem item = items.get(i);
            int cell = Math.min(settings.columns * settings.rows - 1,
                    Math.max(0, item.cell));
            int col = cell % settings.columns;
            int row = cell / settings.columns;
            int childW = getChildAt(i).getMeasuredWidth();
            int childH = getChildAt(i).getMeasuredHeight();
            int x = col * cellW + (cellW - childW) / 2;
            int y = row * cellH + (cellH - childH) / 2;
            getChildAt(i).layout(x, y, x + childW, y + childH);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getRawX();
                downY = event.getRawY();
                longArmed = false;
                moved = false;
                handler.removeCallbacks(emptyLongPress);
                handler.postDelayed(emptyLongPress, 480L);
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                if (dx * dx + dy * dy > touchSlop * touchSlop) {
                    moved = true;
                    handler.removeCallbacks(emptyLongPress);
                }
                return true;
            case MotionEvent.ACTION_UP:
                handler.removeCallbacks(emptyLongPress);
                if (longArmed && !moved && listener != null) listener.onEmptyMenu(this);
                longArmed = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(emptyLongPress);
                longArmed = false;
                return true;
            default: return true;
        }
    }

    @Override protected void onDetachedFromWindow() {
        handler.removeCallbacks(emptyLongPress);
        super.onDetachedFromWindow();
    }
}
