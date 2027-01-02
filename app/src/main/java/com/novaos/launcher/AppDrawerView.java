package com.novaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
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
import android.widget.HorizontalScrollView;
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
    private LinearLayout body;
    private HorizontalScrollView pageScroll;
    private LinearLayout pageStrip;
    private boolean horizontalMode;
    private final AppsAdapter adapter;
    private final ArrayList<AppCatalog.AppEntry> all = new ArrayList<>();
    private final ArrayList<AppCatalog.AppEntry> visible = new ArrayList<>();
    private static final String[] CATEGORIES = {"All", "Games", "Social", "Media", "Work", "Other"};
    private int selectedCategory;
    private LinearLayout categoryRow;
    private final java.util.HashMap<String, Integer> categoryCache = new java.util.HashMap<>();
    private boolean searchEnabled = true;
    private boolean searchOpen;
    private boolean dragging;
    private boolean swipeDownTracking;
    private android.view.VelocityTracker swipeTracker;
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
        setBackgroundColor(0xFF000000);
        setClipToPadding(false);

        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(NovaTheme.dp(context, 14), NovaTheme.dp(context, 30),
                NovaTheme.dp(context, 6), NovaTheme.dp(context, 8));
        addView(content, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        title.setText("All apps");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTextColor(0xFFFFFFFF);
        title.setTypeface(NovaType.strong());
        header.addView(title, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        ImageView searchIcon = new ImageView(context);
        android.graphics.drawable.Drawable sg = context.getResources()
                .getDrawable(R.drawable.ic_search, context.getTheme()).mutate();
        sg.setTint(0xFFFFFFFF);
        searchIcon.setImageDrawable(sg);
        searchIcon.setPadding(NovaTheme.dp(context, 10), NovaTheme.dp(context, 10),
                NovaTheme.dp(context, 10), NovaTheme.dp(context, 10));
        searchIcon.setContentDescription("Search");
        searchIcon.setOnClickListener(v -> { searchOpen = !searchOpen; applySearchUi(); if (searchOpen) focusSearch(); });
        header.addView(searchIcon, new LinearLayout.LayoutParams(NovaTheme.dp(context, 44), NovaTheme.dp(context, 44)));
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        headerLp.leftMargin = NovaTheme.dp(context, 6);
        headerLp.bottomMargin = NovaTheme.dp(context, 4);
        content.addView(header, headerLp);

        search = new EditText(context);
        search.setSingleLine(true);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        search.setTextColor(NovaTheme.TEXT);
        search.setHintTextColor(NovaTheme.DIM);
        search.setHint("Search apps");
        search.setLetterSpacing(0f);
        search.setCompoundDrawablePadding(NovaTheme.dp(context, 8));
        android.graphics.drawable.Drawable glass = context.getResources()
                .getDrawable(R.drawable.ic_search, context.getTheme()).mutate();
        glass.setTint(NovaTheme.DIM);
        glass.setBounds(0, 0, NovaTheme.dp(context, 18), NovaTheme.dp(context, 18));
        search.setCompoundDrawables(glass, null, null, null);
        search.setPadding(NovaTheme.dp(context, 16), 0, NovaTheme.dp(context, 16), 0);
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setColor(0x26FFFFFF);
        searchBg.setCornerRadius(NovaTheme.dp(context, 20));
        search.setBackground(searchBg);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, NovaTheme.dp(context, 40));
        searchLp.bottomMargin = NovaTheme.dp(context, 8);
        content.addView(search, searchLp);
        buildCategoryChips(context);
        pendingFilter = () -> filter(search.getText());
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                // Debounce: rebuilding rows/pages per keystroke caused
                // multi-second lag spikes on this device.
                removeCallbacks(pendingFilter);
                postDelayed(pendingFilter, 120L);
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        list = new ListView(context);
        list.setDivider(null);
        list.setCacheColorHint(android.graphics.Color.TRANSPARENT);
        list.setSelector(android.R.color.transparent);
        list.setFastScrollEnabled(false);
        list.setVerticalScrollBarEnabled(false);
        adapter = new AppsAdapter();
        list.setAdapter(adapter);
        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.addView(list, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        rail = new LinearLayout(context);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER);
        rail.setOnTouchListener((v, ev) -> {
            if (letters.isEmpty()) return true;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_CANCEL) return true;
            float f = Math.max(0f, Math.min(0.999f, ev.getY() / Math.max(1, rail.getHeight())));
            int index = (int) (f * RAIL.length());
            jumpToLetter(RAIL.charAt(index));
            return true;
        });
        for (int i = 0; i < RAIL.length(); i++) {
            TextView t = new TextView(context);
            t.setText(String.valueOf(RAIL.charAt(i)));
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            t.setTypeface(NovaType.medium());
            t.setGravity(Gravity.CENTER);
            t.setTextColor(NovaTheme.DIM);
            rail.addView(t, new LinearLayout.LayoutParams(NovaTheme.dp(context, 18), 0, 1f));
        }
        body.addView(rail, new LinearLayout.LayoutParams(NovaTheme.dp(context, 20),
                LayoutParams.MATCH_PARENT));
        content.addView(body, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, 0, 1f));
        pageScroll = new SnapScrollView(context);
        pageScroll.setHorizontalScrollBarEnabled(false);
        pageScroll.setFillViewport(true);
        pageStrip = new LinearLayout(context);
        pageStrip.setOrientation(LinearLayout.HORIZONTAL);
        pageScroll.addView(pageStrip, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pageScroll.setVisibility(View.GONE);
        content.addView(pageScroll, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, 0, 1f));
        setSearchEnabled(true);
    }

    private void buildCategoryChips(Context context) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        categoryRow = new LinearLayout(context);
        categoryRow.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(categoryRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < CATEGORIES.length; i++) {
            final int category = i;
            TextView chip = new TextView(context);
            chip.setText(CATEGORIES[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setTypeface(NovaType.medium());
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(NovaTheme.dp(context, 14), 0, NovaTheme.dp(context, 14), 0);
            chip.setClickable(true);
            chip.setContentDescription("Filter apps: " + CATEGORIES[i]);
            chip.setOnClickListener(v -> {
                selectedCategory = category;
                styleCategoryChips();
                lastFilterSig = "";
                filter(search.getText());
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, NovaTheme.dp(context, 30));
            lp.rightMargin = NovaTheme.dp(context, 6);
            categoryRow.addView(chip, lp);
        }
        styleCategoryChips();
        LinearLayout.LayoutParams categoryLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        categoryLp.bottomMargin = NovaTheme.dp(context, 8);
        content.addView(scroll, categoryLp);
    }

    private void styleCategoryChips() {
        for (int i = 0; i < categoryRow.getChildCount(); i++) {
            TextView chip = (TextView) categoryRow.getChildAt(i);
            boolean active = i == selectedCategory;
            chip.setBackground(null);
            chip.setTextColor(active ? 0xFFFFFFFF : 0x80FFFFFF);
            chip.setTypeface(active ? NovaType.strong() : NovaType.medium());
            Motion.applyPressSoft(chip);
        }
    }

    /** App metadata first; package-name fallback keeps OEM apps grouped
     *  even when their ApplicationInfo category is unset. */
    private int categoryOf(AppCatalog.AppEntry entry) {
        Integer cached = categoryCache.get(entry.packageName);
        if (cached != null) return cached;
        int result = 5;
        try {
            int c = getContext().getPackageManager()
                    .getApplicationInfo(entry.packageName, 0).category;
            switch (c) {
                case android.content.pm.ApplicationInfo.CATEGORY_GAME: result = 1; break;
                case android.content.pm.ApplicationInfo.CATEGORY_SOCIAL: result = 2; break;
                case android.content.pm.ApplicationInfo.CATEGORY_AUDIO:
                case android.content.pm.ApplicationInfo.CATEGORY_VIDEO:
                case android.content.pm.ApplicationInfo.CATEGORY_IMAGE:
                case android.content.pm.ApplicationInfo.CATEGORY_NEWS: result = 3; break;
                case android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY: result = 4; break;
                default: result = fallbackCategory(entry);
            }
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException ignored) {
            result = fallbackCategory(entry);
        }
        categoryCache.put(entry.packageName, result);
        return result;
    }

    private int fallbackCategory(AppCatalog.AppEntry entry) {
        String s = (entry.packageName + " " + entry.normalizedLabel).toLowerCase(Locale.ROOT);
        if (containsAny(s, "game", "play games", "roblox", "minecraft", "pubg", "mobile legends")) return 1;
        if (containsAny(s, "social", "facebook", "instagram", "whatsapp", "telegram", "messenger", "discord", "tiktok", "reddit", "snapchat")) return 2;
        if (containsAny(s, "music", "audio", "video", "youtube", "spotify", "netflix", "gallery", "camera", "photos", "movie")) return 3;
        if (containsAny(s, "office", "docs", "sheets", "drive", "email", "calendar", "teams", "slack", "notes", "word", "excel")) return 4;
        return 5;
    }

    private static boolean containsAny(String text, String... words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    void setApps(List<AppCatalog.AppEntry> apps) {
        all.clear();
        categoryCache.clear();
        if (apps != null) all.addAll(apps);
        applyLayoutMode();
        filter(search.getText());
    }

    private void applyLayoutMode() {
        horizontalMode = LauncherPrefs.drawerLayout(getContext()) == 1;
        body.setVisibility(horizontalMode ? View.GONE : View.VISIBLE);
        pageScroll.setVisibility(horizontalMode ? View.VISIBLE : View.GONE);
        if (horizontalMode) pageScroll.scrollTo(0, 0);
    }

    private void buildPages() {
        pageStrip.removeAllViews();
        boolean landscape = getResources().getDisplayMetrics().widthPixels
                > getResources().getDisplayMetrics().heightPixels;
        int rowsPerPage = landscape ? 3 : 5;
        int perPage = Math.max(1, columns * rowsPerPage);
        int pageW = pageScroll.getWidth() > 0 ? pageScroll.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        for (int start = 0; start < visible.size() || start == 0; start += perPage) {
            LinearLayout page = new LinearLayout(getContext());
            page.setOrientation(LinearLayout.VERTICAL);
            int pad = NovaTheme.dp(getContext(), 6);
            page.setPadding(pad, pad, pad, pad);
            for (int row = 0; row < rowsPerPage; row++) {
                GridRow gridRow = new GridRow(getContext(), columns);
                ArrayList<AppCatalog.AppEntry> chunk = new ArrayList<>();
                for (int col = 0; col < columns; col++) {
                    int index = start + row * columns + col;
                    if (index < visible.size()) chunk.add(visible.get(index));
                }
                gridRow.bind(chunk);
                page.addView(gridRow, new LinearLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            }
            pageStrip.addView(page, new LinearLayout.LayoutParams(
                    pageW, LayoutParams.MATCH_PARENT));
            if (visible.isEmpty()) break;
        }
        pageScroll.scrollTo(0, 0);
    }

    void setSearchEnabled(boolean enabled) {
        searchEnabled = enabled;
        if (!enabled && search.length() > 0) search.setText("");
        applySearchUi();
    }

    /** Search box and category chips only show once the search icon is tapped. */
    private void applySearchUi() {
        boolean show = searchEnabled && searchOpen;
        search.setVisibility(show ? View.VISIBLE : View.GONE);
        if (categoryRow != null && categoryRow.getParent() instanceof View) {
            ((View) categoryRow.getParent()).setVisibility(show ? View.VISIBLE : View.GONE);
        }
    }

    void resetSearch() {
        if (search.length() > 0) search.setText("");
        if (selectedCategory != 0) { selectedCategory = 0; styleCategoryChips(); lastFilterSig = ""; filter(search.getText()); }
        searchOpen = false;
        applySearchUi();
    }

    void focusSearch() {
        if (!searchEnabled) return;
        searchOpen = true;
        applySearchUi();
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

    private Runnable pendingFilter;
    private String lastFilterSig = "";

    private void filter(CharSequence value) {
        String query = value == null ? "" : value.toString().trim().toLowerCase(Locale.ROOT);
        String sig = query + "|" + selectedCategory + "|" + all.size() + "|"
                + (all.isEmpty() ? "" : all.get(0).packageName + ">" + all.get(all.size() - 1).packageName);
        if (sig.equals(lastFilterSig)) return;
        lastFilterSig = sig;
        visible.clear();
        for (AppCatalog.AppEntry entry : all) {
            if (selectedCategory != 0 && categoryOf(entry) != selectedCategory) continue;
            if (query.isEmpty() || entry.normalizedLabel.contains(query)) visible.add(entry);
        }
        buildRows(query.isEmpty());
        adapter.notifyDataSetChanged();
        if (!query.isEmpty()) list.setSelection(0);
        if (horizontalMode) buildPages();
    }

    @Override protected void onDetachedFromWindow() {
        swipeDownTracking = false;
        dragging = false;
        draggingEntry = null;
        draggingSource = null;
        pendingEntry = null;
        pendingSource = null;
        super.onDetachedFromWindow();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        lastRawX = event.getRawX();
        lastRawY = event.getRawY();
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            // A new gesture supersedes any state a lost UP/CANCEL stranded:
            // swipe/pending/drag states must never survive into a new DOWN,
            // where they would consume every following touch.
            swipeDownTracking = false;
            dragging = false;
            draggingEntry = null;
            draggingSource = null;
            pendingEntry = null;
            pendingSource = null;
        }
        if (swipeDownTracking) {
            if (swipeTracker != null) swipeTracker.addMovement(event);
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
                float velY = 0f;
                if (swipeTracker != null) {
                    swipeTracker.computeCurrentVelocity(1000);
                    velY = swipeTracker.getYVelocity();
                    swipeTracker.recycle();
                    swipeTracker = null;
                }
                if (listener != null) listener.onDrawerSwipeEnd(action == MotionEvent.ACTION_UP
                        && (progress > 0.30f || velY > 700f));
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
            boolean atTop = horizontalMode
                    ? pageScroll.getScrollX() == 0
                    : list.getFirstVisiblePosition() == 0
                            && (list.getChildAt(0) == null || list.getChildAt(0).getTop() >= 0);
            if (dy > dragSlop * 1.4f && Math.abs(dy) > Math.abs(dx) * 1.2f && atTop) {
                swipeDownTracking = true;
                if (swipeTracker == null) swipeTracker = android.view.VelocityTracker.obtain();
                swipeTracker.clear();
                swipeTracker.addMovement(event);
                if (listener != null) listener.onDrawerSwipeStart();
                if (listener != null) listener.onDrawerSwipeProgress(0f);
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private long pendingReadyAt;

    private static final String RAIL = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private final LinearLayout rail;
    private final ArrayList<Object> rows = new ArrayList<>();
    private final java.util.HashMap<Character, Integer> letters = new java.util.HashMap<>();
    private int columns = 4;

    private static char letterOf(String label) {
        if (label == null || label.isEmpty()) return '#';
        char c = Character.toUpperCase(label.charAt(0));
        return c >= 'A' && c <= 'Z' ? c : '#';
    }

    private void buildRows(boolean sections) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        columns = dm.widthPixels > dm.heightPixels ? 6 : 4;
        rows.clear();
        letters.clear();
        char current = 0;
        ArrayList<AppCatalog.AppEntry> chunk = null;
        for (AppCatalog.AppEntry entry : visible) {
            char letter = letterOf(entry.label);
            if (sections && letter != current) {
                current = letter;
                chunk = null;
                letters.put(letter, rows.size());
                rows.add(Character.valueOf(letter));
            }
            if (chunk == null || chunk.size() >= columns) {
                chunk = new ArrayList<>();
                rows.add(chunk);
            }
            chunk.add(entry);
        }
        for (int i = 0; i < rail.getChildCount(); i++) {
            TextView t = (TextView) rail.getChildAt(i);
            boolean has = letters.containsKey(RAIL.charAt(i));
            t.setTextColor(has ? NovaTheme.TEXT : 0x55FFFFFF);
        }
        rail.setVisibility(sections ? View.VISIBLE : View.INVISIBLE);
    }

    private void jumpToLetter(char letter) {
        Integer position = letters.get(letter);
        if (position == null) {
            // Nearest following letter that exists.
            int from = RAIL.indexOf(letter);
            for (int i = from; i < RAIL.length() && position == null; i++) {
                position = letters.get(RAIL.charAt(i));
            }
        }
        if (position != null) list.setSelection(position);
    }

    private final class AppsAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) {
            return rows.get(position) instanceof Character ? 0 : 1;
        }

        @SuppressWarnings("unchecked")
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            Object item = rows.get(position);
            if (item instanceof Character) {
                TextView header = convertView instanceof TextView ? (TextView) convertView
                        : makeHeader(getContext());
                header.setText(String.valueOf(item));
                return header;
            }
            GridRow row = convertView instanceof GridRow && ((GridRow) convertView).cells.length == columns
                    ? (GridRow) convertView : new GridRow(getContext(), columns);
            row.bind((List<AppCatalog.AppEntry>) item);
            return row;
        }
    }

    private TextView makeHeader(Context context) {
        TextView header = new TextView(context);
        header.setTextColor(NovaTheme.ACCENT);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        header.setTypeface(NovaType.medium());
        header.setLetterSpacing(0.28f);
        header.setPadding(NovaTheme.dp(context, 8), NovaTheme.dp(context, 6),
                0, NovaTheme.dp(context, 0));
        return header;
    }

    /** Visible icons spring up in a stagger when the drawer opens. */
    void popVisible() {
        if (Motion.isPowerSaver() || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        int n = 0;
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            if (!(row instanceof GridRow)) continue;
            for (DrawerCell c : ((GridRow) row).cells) {
                if (c.getVisibility() != View.VISIBLE) continue;
                c.animate().cancel();
                c.setScaleX(0.6f); c.setScaleY(0.6f);
                c.setTranslationY(NovaTheme.dp(getContext(), 18));
                c.animate().scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(18L * n++)
                        .setDuration(520L).setInterpolator(new SpringInterpolator(0.45f, 520L)).start();
            }
        }
    }

    private final class GridRow extends LinearLayout {
        final DrawerCell[] cells;

        GridRow(Context context, int count) {
            super(context);
            setOrientation(HORIZONTAL);
            cells = new DrawerCell[count];
            for (int i = 0; i < count; i++) {
                cells[i] = new DrawerCell(context);
                addView(cells[i], new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            }
        }

        void bind(List<AppCatalog.AppEntry> entries) {
            for (int i = 0; i < cells.length; i++) {
                cells[i].bind(i < entries.size() ? entries.get(i) : null);
            }
        }
    }

    private final class DrawerCell extends LinearLayout {
        private final ImageView icon;
        private final TextView name;
        private String boundKey;
        private AppCatalog.AppEntry bound;

        DrawerCell(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setPadding(NovaTheme.dp(context, 2), NovaTheme.dp(context, 5),
                    NovaTheme.dp(context, 2), NovaTheme.dp(context, 3));
            icon = new ImageView(context);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(icon, new LinearLayout.LayoutParams(NovaTheme.dp(context, 50), NovaTheme.dp(context, 50)));
            name = new TextView(context);
            name.setTextColor(NovaTheme.TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            name.setTypeface(NovaType.medium());
            name.setSingleLine(true);
            name.setGravity(Gravity.CENTER);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            nameLp.topMargin = NovaTheme.dp(context, 5);
            addView(name, nameLp);
            setClickable(true);
            setOnTouchListener((v, e) -> {
                if (Motion.isPowerSaver() || !android.animation.ValueAnimator.areAnimatorsEnabled()) return false;
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    v.animate().cancel();
                    v.animate().scaleX(0.9f).scaleY(0.84f).setDuration(110L)
                            .setInterpolator(Motion.EASE_OUT).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    v.animate().cancel();
                    v.animate().scaleX(1f).scaleY(1f).setDuration(560L)
                            .setInterpolator(new SpringInterpolator(0.3f, 560L)).start();
                }
                return false;
            });
            setOnHoverListener((v, e) -> {
                if (Motion.isPowerSaver() || !android.animation.ValueAnimator.areAnimatorsEnabled()) return false;
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_HOVER_ENTER) {
                    v.animate().cancel();
                    v.animate().scaleX(1.1f).scaleY(1.1f).translationY(-NovaTheme.dp(getContext(), 3))
                            .setDuration(380L).setInterpolator(new SpringInterpolator(0.4f, 380L)).start();
                } else if (a == MotionEvent.ACTION_HOVER_EXIT) {
                    v.animate().cancel();
                    v.animate().scaleX(1f).scaleY(1f).translationY(0f)
                            .setDuration(420L).setInterpolator(new SpringInterpolator(0.4f, 420L)).start();
                }
                return false;
            });
            setOnClickListener(v -> {
                if (bound == null) return;
                hideKeyboard();
                if (listener != null) listener.onLaunch(bound, icon);
            });
            setOnLongClickListener(v -> {
                if (bound == null) return true;
                pendingEntry = bound;
                pendingSource = icon;
                pendingStartX = lastRawX;
                pendingStartY = lastRawY;
                pendingReadyAt = android.os.SystemClock.uptimeMillis() + 350L;
                dragging = false;
                hideKeyboard();
                return true;
            });
        }

        void bind(AppCatalog.AppEntry entry) {
            bound = entry;
            if (entry == null) {
                boundKey = null;
                setVisibility(View.INVISIBLE);
                return;
            }
            setVisibility(View.VISIBLE);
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
    /** Drawer grid pager with the same clean snap as home paging:
     *  flicks turn pages by velocity, drags past 12% turn by direction. */
    private static final class SnapScrollView extends HorizontalScrollView {
        private android.view.VelocityTracker tracker;
        private float downX;

        SnapScrollView(Context context) {
            super(context);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                if (tracker == null) tracker = android.view.VelocityTracker.obtain();
                tracker.clear();
                tracker.addMovement(event);
            } else if (tracker != null) {
                tracker.addMovement(event);
            }
            boolean result = super.onTouchEvent(event);
            if (action == MotionEvent.ACTION_UP) {
                int width = Math.max(1, getWidth());
                float velX = 0f;
                if (tracker != null) {
                    tracker.computeCurrentVelocity(1000);
                    velX = tracker.getXVelocity();
                }
                int maxPage = Math.max(0, (int) Math.ceil((float) getChildAt(0).getWidth() / width) - 1);
                int page = Math.round((float) getScrollX() / width);
                float drag = downX - event.getX();
                if (velX < -600f) {
                    page = (int) Math.floor((float) getScrollX() / width) + 1;
                } else if (velX > 600f) {
                    page = (int) Math.ceil((float) getScrollX() / width) - 1;
                } else if (drag > width * 0.12f) {
                    page = (int) Math.floor((float) getScrollX() / width) + 1;
                } else if (drag < -width * 0.12f) {
                    page = (int) Math.ceil((float) getScrollX() / width) - 1;
                }
                page = Math.max(0, Math.min(maxPage, page));
                smoothScrollTo(page * width, 0);
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (tracker != null) {
                    tracker.recycle();
                    tracker = null;
                }
            }
            return result;
        }

        @Override protected void onDetachedFromWindow() {
            if (tracker != null) {
                tracker.recycle();
                tracker = null;
            }
            super.onDetachedFromWindow();
        }
    }

}
