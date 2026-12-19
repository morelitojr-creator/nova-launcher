package com.novaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.util.TypedValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Recycled framework ListView app drawer. App icons are always decoded off the main thread. */
final class AppDrawerView extends FrameLayout {
    interface Listener {
        void onLaunch(AppCatalog.AppEntry entry, View anchor);
        void onDragStart(AppCatalog.AppEntry entry, View source, float rawX, float rawY);
        void onDragMove(float rawX, float rawY);
        void onDragEnd(float rawX, float rawY);
        void onMenu(AppCatalog.AppEntry entry, View anchor);
        void onDrawerSwipeStart();
        void onDrawerSwipeProgress(float progress);
        void onDrawerSwipeEnd(boolean close);
    }

    private final AppCatalog catalog;
    private final Listener listener;
    private final LinearLayout content;
    private final EditText search;
    private final ListView list;
    private final AppsAdapter adapter;
    private final ArrayList<AppCatalog.AppEntry> all = new ArrayList<>();
    private final ArrayList<AppCatalog.AppEntry> visible = new ArrayList<>();
    private boolean searchEnabled = true;
    private boolean dragging;
    private boolean swipeDownTracking;
    private float swipeStartX, swipeStartY;
    private AppCatalog.AppEntry pendingEntry;
    private View pendingSource;
    private float pendingStartX, pendingStartY;
    private AppCatalog.AppEntry draggingEntry;
    private View draggingSource;
    private float lastRawX, lastRawY;
    private int dragSlop;

    AppDrawerView(Context context, AppCatalog appCatalog, Listener callbacks) {
        super(context);
        catalog = appCatalog;
        listener = callbacks;
        dragSlop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        setBackground(NovaTheme.panel(context, 26));
        setClipToPadding(false);

        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(NovaTheme.dp(context, 16), NovaTheme.dp(context, 12),
                NovaTheme.dp(context, 16), NovaTheme.dp(context, 12));
        addView(content, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        View handle = new View(context);
        handle.setBackground(NovaTheme.pill(context, 3, NovaTheme.HANDLE, 0));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(
                NovaTheme.dp(context, 34), NovaTheme.dp(context, 4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = NovaTheme.dp(context, 12);
        content.addView(handle, handleLp);

        TextView title = new TextView(context);
        title.setText("Apps");
        title.setTextColor(NovaTheme.TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(NovaType.title());
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = NovaTheme.dp(context, 10);
        content.addView(title, titleLp);

        search = new EditText(context);
        search.setSingleLine(true);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        search.setTextColor(NovaTheme.TEXT);
        search.setHintTextColor(NovaTheme.DIM);
        search.setHint("Search apps");
        search.setPadding(NovaTheme.dp(context, 14), 0, NovaTheme.dp(context, 14), 0);
        search.setBackground(NovaTheme.pill(context, 14, NovaTheme.SURFACE, 0));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, NovaTheme.dp(context, 44));
        searchLp.bottomMargin = NovaTheme.dp(context, 8);
        content.addView(search, searchLp);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { filter(s); }
            @Override public void afterTextChanged(Editable s) { }
        });

        list = new ListView(context);
        list.setDivider(null);
        list.setCacheColorHint(android.graphics.Color.TRANSPARENT);
        list.setSelector(android.R.color.transparent);
        list.setFastScrollEnabled(true);
        list.setVerticalScrollBarEnabled(false);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= visible.size()) return;
            hideKeyboard();
            if (listener != null) listener.onLaunch(visible.get(position), view);
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= visible.size()) return true;
            pendingEntry = visible.get(position);
            pendingSource = view;
            pendingStartX = lastRawX;
            pendingStartY = lastRawY;
            pendingReadyAt = android.os.SystemClock.uptimeMillis() + 350L;
            dragging = false;
            hideKeyboard();
            return true;
        });
        adapter = new AppsAdapter();
        list.setAdapter(adapter);
        content.addView(list, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, 0, 1f));
        setSearchEnabled(true);
    }

    void setApps(List<AppCatalog.AppEntry> apps) {
        all.clear();
        if (apps != null) all.addAll(apps);
        filter(search.getText());
    }

    void setSearchEnabled(boolean enabled) {
        searchEnabled = enabled;
        if (!enabled && search.length() > 0) search.setText("");
        search.setVisibility(enabled ? View.VISIBLE : View.GONE);
    }

    void focusSearch() {
        if (!searchEnabled) return;
        search.requestFocus();
        InputMethodManager imm = (InputMethodManager) getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
    }

    void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void filter(CharSequence value) {
        String query = value == null ? "" : value.toString().trim().toLowerCase(Locale.ROOT);
        visible.clear();
        for (AppCatalog.AppEntry entry : all) {
            if (query.isEmpty() || entry.normalizedLabel.contains(query)) visible.add(entry);
        }
        adapter.notifyDataSetChanged();
        if (!query.isEmpty()) list.setSelection(0);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        lastRawX = event.getRawX();
        lastRawY = event.getRawY();
        int action = event.getActionMasked();
        if (swipeDownTracking) {
            if (action == MotionEvent.ACTION_MOVE) {
                float progress = Math.max(0f, Math.min(1f,
                        (lastRawY - swipeStartY) / Math.max(1f, getHeight() * LauncherPrefs.swipeClose(getContext()) / 100f)));
                if (listener != null) listener.onDrawerSwipeProgress(progress);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                float progress = Math.max(0f, Math.min(1f,
                        (lastRawY - swipeStartY) / Math.max(1f, getHeight() * LauncherPrefs.swipeClose(getContext()) / 100f)));
                swipeDownTracking = false;
                if (listener != null) listener.onDrawerSwipeEnd(action == MotionEvent.ACTION_UP && progress > 0.30f);
                return true;
            }
            return true;
        }
        if (pendingEntry != null && !dragging) {
            if (action == MotionEvent.ACTION_MOVE) {
                float dx = lastRawX - pendingStartX;
                float dy = lastRawY - pendingStartY;
                float need = dragSlop * 3f;
                if (android.os.SystemClock.uptimeMillis() >= pendingReadyAt
                        && dx * dx + dy * dy > need * need) {
                    dragging = true;
                    draggingEntry = pendingEntry;
                    draggingSource = pendingSource;
                    if (listener != null) {
                        listener.onDragStart(draggingEntry, draggingSource, pendingStartX, pendingStartY);
                        listener.onDragMove(lastRawX, lastRawY);
                    }
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                if (listener != null) listener.onMenu(pendingEntry, pendingSource);
                pendingEntry = null;
                pendingSource = null;
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                pendingEntry = null;
                pendingSource = null;
                return true;
            }
            return true;
        }
        if (dragging) {
            if (action == MotionEvent.ACTION_MOVE) {
                if (listener != null) listener.onDragMove(lastRawX, lastRawY);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                if (listener != null) listener.onDragEnd(lastRawX, lastRawY);
                pendingEntry = null;
                pendingSource = null;
                draggingEntry = null;
                draggingSource = null;
                return true;
            }
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            swipeStartX = lastRawX;
            swipeStartY = lastRawY;
        } else if (action == MotionEvent.ACTION_MOVE && swipeStartY > 0f) {
            float dy = lastRawY - swipeStartY;
            float dx = lastRawX - swipeStartX;
            if (dy > dragSlop * 1.4f && Math.abs(dy) > Math.abs(dx) * 1.2f
                    && list.getFirstVisiblePosition() == 0) {
                View first = list.getChildAt(0);
                if (first == null || first.getTop() >= 0) {
                    swipeDownTracking = true;
                    if (listener != null) listener.onDrawerSwipeStart();
                    if (listener != null) listener.onDrawerSwipeProgress(0f);
                    return true;
                }
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private long pendingReadyAt;

    private final class AppsAdapter extends BaseAdapter {
        @Override public int getCount() { return visible.size(); }
        @Override public Object getItem(int position) { return visible.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            DrawerRow row;
            if (convertView instanceof DrawerRow) row = (DrawerRow) convertView;
            else row = new DrawerRow(getContext());
            row.bind(visible.get(position));
            return row;
        }
    }

    private final class DrawerRow extends LinearLayout {
        private final ImageView icon;
        private final TextView name;
        private String boundKey;

        DrawerRow(Context context) {
            super(context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(NovaTheme.dp(context, 10), NovaTheme.dp(context, 4),
                    NovaTheme.dp(context, 10), NovaTheme.dp(context, 4));
            icon = new ImageView(context);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(icon, new LinearLayout.LayoutParams(NovaTheme.dp(context, 42), NovaTheme.dp(context, 42)));
            name = new TextView(context);
            name.setTextColor(NovaTheme.TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            name.setTypeface(NovaType.medium());
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0,
                    LayoutParams.WRAP_CONTENT, 1f);
            nameLp.leftMargin = NovaTheme.dp(context, 14);
            addView(name, nameLp);
            setMinimumHeight(NovaTheme.dp(context, 54));
            setClickable(false);
            setFocusable(false);
        }

        void bind(AppCatalog.AppEntry entry) {
            boundKey = entry.key();
            name.setText(entry.label);
            setContentDescription(entry.label);
            Bitmap cached = catalog.cachedIcon(boundKey);
            if (cached == null) icon.setImageResource(R.drawable.ic_launcher);
            else icon.setImageDrawable(new BitmapDrawable(getResources(), cached));
            if (cached == null) {
                String expected = boundKey;
                catalog.loadIcon(entry, bitmap -> {
                    if (expected.equals(boundKey)) icon.setImageDrawable(new BitmapDrawable(getResources(), bitmap));
                });
            }
        }
    }
}
