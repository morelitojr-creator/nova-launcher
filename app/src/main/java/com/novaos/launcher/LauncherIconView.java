package com.novaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.util.TypedValue;

/** Small home/dock icon tile with a long-hold drag gesture and a stationary context menu. */
final class LauncherIconView extends LinearLayout {
    interface Listener {
        void onOpen(LauncherItem item, View anchor);
        void onDragStart(LauncherItem item, View source, float rawX, float rawY);
        void onDragMove(float rawX, float rawY);
        void onDragEnd(float rawX, float rawY);
        void onMenu(LauncherItem item, View anchor);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ImageView icon;
    private final TextView label;
    private final int touchSlop;
    private LauncherItem item;
    private Listener listener;
    private int iconSize;
    private boolean showLabel = true;
    private boolean longArmed;
    private boolean dragging;
    private boolean moved;
    private float downX, downY;
    private final Runnable armLongPress = () -> {
        longArmed = true;
        // Held: from now on the finger belongs to this icon (no drawer swipe or page scroll).
        requestParentIntercept(false);
    };

    LauncherIconView(Context context, int iconSize, boolean showLabel) {
        super(context);
        this.iconSize = iconSize;
        this.showLabel = showLabel;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setOrientation(VERTICAL);
        setGravity(android.view.Gravity.CENTER);
        setPadding(NovaTheme.dp(context, 2), NovaTheme.dp(context, 4),
                NovaTheme.dp(context, 2), NovaTheme.dp(context, 3));
        setClickable(true);
        setFocusable(true);
        icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        addView(icon, new LinearLayout.LayoutParams(NovaTheme.dp(context, iconSize),
                NovaTheme.dp(context, iconSize)));
        label = new TextView(context);
        label.setTextColor(NovaTheme.TEXT);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        label.setTypeface(NovaType.medium());
        label.setGravity(android.view.Gravity.CENTER);
        label.setMaxLines(1);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = NovaTheme.dp(context, 3);
        addView(label, labelLp);
        setShowLabel(showLabel);
    }

    void bind(LauncherItem value, AppCatalog catalog, Listener callbacks) {
        item = new LauncherItem(value);
        listener = callbacks;
        label.setText(value.label);
        setContentDescription(value.label);
        icon.setImageDrawable(null);
        if (LauncherItem.SHORTCUT.equals(value.type)) {
            String expected = value.key();
            icon.setImageResource(com.novaos.launcher.R.drawable.ic_launcher);
            WallpaperStore.loadShortcutIconAsync(getContext(), value.iconFile, bitmap -> {
                if (bitmap != null && item != null && expected.equals(item.key())) {
                    icon.setImageDrawable(new BitmapDrawable(getResources(), bitmap));
                }
            });
        } else if (catalog != null) {
            AppCatalog.AppEntry entry = AppCatalog.findEntry(catalog.cachedApps(), value);
            if (entry != null) {
                String expected = value.key();
                catalog.loadIcon(entry, bitmap -> {
                    if (item != null && expected.equals(item.key())) {
                        icon.setImageDrawable(new BitmapDrawable(getResources(), bitmap));
                    }
                });
            } else icon.setImageResource(com.novaos.launcher.R.drawable.ic_launcher);
        }
    }

    void setIconBitmap(Bitmap bitmap) {
        if (bitmap != null) icon.setImageDrawable(new BitmapDrawable(getResources(), bitmap));
    }

    void setShowLabel(boolean show) {
        showLabel = show;
        label.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    void setIconSize(int size) {
        if (iconSize == size) return;
        iconSize = size;
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) icon.getLayoutParams();
        lp.width = NovaTheme.dp(getContext(), size);
        lp.height = NovaTheme.dp(getContext(), size);
        icon.setLayoutParams(lp);
    }

    void configureForCell(int size, boolean labels) {
        setIconSize(size);
        setShowLabel(labels);
    }

    LauncherItem getItem() { return item == null ? null : new LauncherItem(item); }

    Bitmap getIconBitmap() {
        Drawable drawable = icon.getDrawable();
        return drawable instanceof BitmapDrawable ? ((BitmapDrawable) drawable).getBitmap() : null;
    }

    void animatePop() { springIn(0L); }

    /** Solid spring entrance: rises from below with a squash-and-stretch landing. */
    void springIn(long delayMs) {
        if (Motion.isPowerSaver() || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        TouchFx.unclip(this);
        animate().cancel();
        setScaleX(0.6f); setScaleY(0.6f);
        setTranslationY(NovaTheme.dp(getContext(), 18));
        animate().scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(delayMs).setDuration(520L)
                .setInterpolator(new SpringInterpolator(0.45f, 520L)).start();
    }

    /** Liquid press: squashes wide and flat, releases with a bouncy opposite-axis wobble. */
    private void squish(boolean down) {
        if (Motion.isPowerSaver() || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        TouchFx.unclip(this);
        animate().cancel();
        if (down) {
            animate().scaleX(0.9f).scaleY(0.84f).translationY(NovaTheme.dp(getContext(), 1.5f))
                    .setStartDelay(0L).setDuration(110L)
                    .setInterpolator(Motion.EASE_OUT).start();
        } else {
            animate().scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(0L).setDuration(560L)
                    .setInterpolator(new SpringInterpolator(0.3f, 560L)).start();
        }
    }

    @Override public boolean onHoverEvent(MotionEvent event) {
        if (!Motion.isPowerSaver() && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            int a = event.getActionMasked();
            if (a == MotionEvent.ACTION_HOVER_ENTER) {
                TouchFx.unclip(this);
                animate().cancel();
                animate().scaleX(1.12f).scaleY(1.12f).translationY(-NovaTheme.dp(getContext(), 3))
                        .setDuration(380L).setInterpolator(new SpringInterpolator(0.4f, 380L)).start();
            } else if (a == MotionEvent.ACTION_HOVER_EXIT) {
                animate().cancel();
                animate().scaleX(1f).scaleY(1f).translationY(0f)
                        .setDuration(420L).setInterpolator(new SpringInterpolator(0.4f, 420L)).start();
            }
        }
        return super.onHoverEvent(event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getRawX();
                downY = event.getRawY();
                longArmed = false;
                dragging = false;
                moved = false;
                handler.removeCallbacks(armLongPress);
                handler.postDelayed(armLongPress, 420L);
                setPressed(true);
                squish(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                if (!dragging && !longArmed && Math.abs(dx) > touchSlop
                        && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                    // Horizontal page swipe: never let a slow swipe turn
                    // into an icon drag once the long-press arms.
                    requestParentIntercept(true);
                    handler.removeCallbacks(armLongPress);
                    return false;
                }
                if (!dragging && longArmed && dx * dx + dy * dy > touchSlop * touchSlop) {
                    dragging = true;
                    moved = true;
                    handler.removeCallbacks(armLongPress);
                    requestParentIntercept(false);
                    setPressed(false);
                    if (listener != null && item != null) {
                        listener.onDragStart(item, this, event.getRawX(), event.getRawY());
                    }
                }
                if (dragging && listener != null) listener.onDragMove(event.getRawX(), event.getRawY());
                return true;
            case MotionEvent.ACTION_UP:
                handler.removeCallbacks(armLongPress);
                setPressed(false);
                squish(false);
                if (dragging) {
                    if (listener != null) listener.onDragEnd(event.getRawX(), event.getRawY());
                } else if (longArmed) {
                    if (listener != null && item != null) listener.onMenu(item, this);
                } else if (!moved) {
                    performClick();
                }
                requestParentIntercept(true);
                dragging = false;
                longArmed = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(armLongPress);
                setPressed(false);
                squish(false);
                if (dragging && listener != null) listener.onDragEnd(event.getRawX(), event.getRawY());
                requestParentIntercept(true);
                dragging = false;
                longArmed = false;
                return true;
            default: return true;
        }
    }

    private void requestParentIntercept(boolean allow) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(!allow);
    }

    @Override public boolean performClick() {
        super.performClick();
        if (listener != null && item != null) listener.onOpen(item, this);
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        handler.removeCallbacks(armLongPress);
        super.onDetachedFromWindow();
    }
}
