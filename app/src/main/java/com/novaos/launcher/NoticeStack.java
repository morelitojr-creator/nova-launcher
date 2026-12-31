package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * One small island per remembered notification, stacked under the Dynamic Island.
 * They spring down from the island one after another (top to bottom), scroll
 * vertically, and fold back up into the island when closed. Solid surfaces only:
 * no blur, no transparency.
 */
final class NoticeStack {
    private static NoticeStack current;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static boolean isOpen() { return current != null && !current.closing; }

    static void open(Context context) {
        if (current != null) return;
        Context app = context.getApplicationContext();
        if (!Settings.canDrawOverlays(app)) return;
        List<String[]> list = DynamicIslandService.noticeList();
        if (list.isEmpty()) return;
        NoticeStack stack = new NoticeStack(app);
        if (stack.attach(list)) current = stack;
    }

    /** One notification slides out of the island, waits a moment, then folds back in. */
    static void peek(Context context, String[] notice) {
        if (current != null) return;
        Context app = context.getApplicationContext();
        if (!Settings.canDrawOverlays(app)) return;
        NoticeStack stack = new NoticeStack(app);
        stack.peeking = true;
        java.util.List<String[]> one = new java.util.ArrayList<>();
        one.add(notice);
        if (stack.attach(one)) {
            current = stack;
            TouchFx.tick(stack.column.getChildAt(0), false);
            MAIN.postDelayed(stack.autoFold, 3000L);
        }
    }

    static void close() {
        NoticeStack stack = current;
        if (stack != null) stack.fold();
    }

    static void closeNow() {
        NoticeStack stack = current;
        if (stack != null) stack.detach();
    }

    private final Context context;
    private final WindowManager wm;
    private ScrollView scroll;
    private LinearLayout column;
    private WindowManager.LayoutParams lp;
    private boolean closing;
    private boolean peeking;
    private final Runnable autoFold = this::fold;
    private boolean attached;
    private int lastX = Integer.MIN_VALUE, lastY = Integer.MIN_VALUE;
    private int maxWindowH;

    private LinearLayout.LayoutParams cardLp(int cardH, int gap) {
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, cardH);
        clp.bottomMargin = gap;
        return clp;
    }

    private int windowHeight() {
        int n = column == null ? 0 : column.getChildCount();
        int content = n * (dp(64) + dp(8)) + dp(8);
        return Math.min(content, Math.min(maxWindowH, (dp(64) + dp(8)) * 5 + dp(38))) + dp(18);
    }

    private void resizeWindow() {
        if (!attached || lp == null) return;
        int h = windowHeight();
        if (h != lp.height) {
            lp.height = h;
            try { wm.updateViewLayout(scroll, lp); } catch (RuntimeException ignored) { }
        }
    }

    private NoticeStack(Context c) {
        context = c;
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                context.getResources().getDisplayMetrics()));
    }

    private boolean attach(List<String[]> list) {
        if (wm == null) return false;
        Rect b = IslandOverlayService.islandBounds();
        if (b == null) return false;
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int screenH = context.getResources().getDisplayMetrics().heightPixels;
        int w = Math.max(dp(280), Math.min(dp(420), Math.max(b.width(), dp(300))));
        w = Math.min(w, screenW - dp(16));
        int cardH = dp(64), gap = dp(8);
        int top = b.bottom + dp(2);
        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setPadding(dp(14), gap, dp(14), dp(18));
        scroll.addView(column, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Notifications from the same app share one card; tap it to spread them out.
        java.util.LinkedHashMap<String, java.util.List<String[]>> groups = new java.util.LinkedHashMap<>();
        int count = 0;
        for (String[] n : list) {
            if (count++ >= 30) break;
            java.util.List<String[]> g = groups.get(n[3]);
            if (g == null) { g = new java.util.ArrayList<>(); groups.put(n[3], g); }
            g.add(n);
        }
        PackageManager pm = context.getPackageManager();
        if (!peeking) column.addView(buildStatusCard(cardH), cardLp(cardH - dp(14), gap));
        for (java.util.List<String[]> g : groups.values()) {
            column.addView(buildCard(g, pm, cardH), cardLp(cardH, gap));
        }
        maxWindowH = Math.max(dp(140), screenH - top - dp(24));
        int h = windowHeight();

        lp = new WindowManager.LayoutParams(w + dp(28), h, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = b.left + (b.width() - w) / 2 - dp(14);
        lp.y = top;
        lastX = lp.x;
        lastY = lp.y;
        try {
            wm.addView(scroll, lp);
        } catch (RuntimeException e) {
            return false;
        }
        attached = true;
        springDown();
        MAIN.postDelayed(poll, 120L);
        return true;
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    /** Time and battery at the top of the stack. */
    private View buildStatusCard(int cardH) {
        FrameLayout card = new FrameLayout(context);
        card.setBackground(NovaTheme.pill(context, 24, NovaTheme.SURFACE, 0));
        card.setElevation(dp(6));
        card.setTag(new String[0]);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), 0, dp(18), 0);
        TextView time = new TextView(context);
        time.setText(new java.text.SimpleDateFormat("h:mm", java.util.Locale.getDefault())
                .format(new java.util.Date()));
        time.setTextColor(NovaTheme.TEXT);
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        time.setTypeface(NovaType.strong());
        row.addView(time);
        TextView date = new TextView(context);
        date.setText(new java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault())
                .format(new java.util.Date()));
        date.setTextColor(NovaTheme.DIM);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        date.setPadding(dp(10), 0, 0, 0);
        row.addView(date, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        android.content.Intent bat = context.registerReceiver(null,
                new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat != null) {
            int level = bat.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = bat.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
            int status = bat.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
            boolean chg = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                    || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
            ImageView ic = new ImageView(context);
            ic.setImageResource(chg ? R.drawable.ic_bolt : R.drawable.ic_battery);
            ic.setColorFilter(chg ? 0xFF6FD39B : NovaTheme.TEXT);
            row.addView(ic, new LinearLayout.LayoutParams(dp(18), dp(18)));
            TextView pct = new TextView(context);
            pct.setText(level < 0 ? "" : Math.round(level * 100f / Math.max(1, scale)) + "%");
            pct.setTextColor(NovaTheme.TEXT);
            pct.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            pct.setTypeface(NovaType.strong());
            pct.setPadding(dp(6), 0, 0, 0);
            row.addView(pct);
        }
        card.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return card;
    }

    private View buildCard(final java.util.List<String[]> items, PackageManager pm, int cardH) {
        final String[] n = items.get(0);
        final boolean group = items.size() > 1;
        final String[] keys = new String[items.size()];
        for (int i = 0; i < keys.length; i++) keys[i] = items.get(i)[0];
        final FrameLayout card = new FrameLayout(context);
        card.setBackground(NovaTheme.pill(context, 26, NovaTheme.SURFACE, 0));
        card.setElevation(dp(6));
        card.setTag(keys);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), 0, dp(group ? 92 : 52), 0);
        ImageView icon = new ImageView(context);
        try {
            icon.setImageDrawable(pm.getApplicationIcon(n[3]));
        } catch (PackageManager.NameNotFoundException ignored) {
            icon.setImageResource(R.drawable.ic_bell);
        }
        row.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(12), 0, 0, 0);
        TextView title = new TextView(context);
        title.setText(TextUtils.isEmpty(n[1]) ? "" : n[1]);
        title.setTextColor(NovaTheme.TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setTypeface(NovaType.strong());
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(title);
        TextView detail = new TextView(context);
        detail.setText(TextUtils.isEmpty(n[2]) ? "" : n[2]);
        detail.setTextColor(NovaTheme.DIM);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        detail.setMaxLines(2);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(detail);
        row.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView x = new ImageView(context);
        x.setImageResource(R.drawable.ic_win_close);
        x.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        x.setPadding(dp(9), dp(9), dp(9), dp(9));
        x.setBackground(NovaTheme.pill(context, 18, 0xFF2A2C32, 0));
        x.setContentDescription("Dismiss");
        Motion.applyPress(x);
        x.setOnClickListener(v -> dismissCard(card, keys, true));
        FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(dp(36), dp(36),
                Gravity.CENTER_VERTICAL | Gravity.END);
        xlp.rightMargin = dp(12);
        card.addView(x, xlp);

        if (group) {
            TextView badge = new TextView(context);
            badge.setText(String.valueOf(items.size()));
            badge.setGravity(Gravity.CENTER);
            badge.setTextColor(NovaTheme.BG);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            badge.setTypeface(NovaType.strong());
            badge.setBackground(NovaTheme.pill(context, 14, NovaTheme.ACCENT, 0));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(30), dp(26),
                    Gravity.CENTER_VERTICAL | Gravity.END);
            blp.rightMargin = dp(54);
            card.addView(badge, blp);
        }

        card.setClickable(true);
        Motion.applyPressSoft(card);
        card.setContentDescription((group ? "Expand " : "Open ")
                + (TextUtils.isEmpty(n[1]) ? n[3] : n[1]));
        card.setOnClickListener(v -> {
            if (group) {
                toggleGroup(card, items, pm, cardH);
                return;
            }
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(n[3]);
            fold();
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { context.startActivity(launch); } catch (RuntimeException ignored) { }
            }
        });
        attachSwipe(card, keys);
        return card;
    }

    /** Drag a card sideways to throw it away; the cards below slide up into the gap. */
    private void attachSwipe(final View card, final String[] keys) {
        final float slop = dp(10);
        final float[] down = new float[2];
        final boolean[] dragging = {false};
        card.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawX();
                    down[1] = e.getRawY();
                    dragging[0] = false;
                    return false;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - down[0], dy = e.getRawY() - down[1];
                    if (!dragging[0] && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                        dragging[0] = true;
                        v.setPressed(false);
                        v.cancelLongPress();
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (dragging[0]) {
                        v.animate().cancel();
                        v.setTranslationX(dx);
                        v.setScaleY(1f - Math.min(0.12f, Math.abs(dx) / v.getWidth() * 0.2f));
                        return true;
                    }
                    return false;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (!dragging[0]) return false;
                    float dx = e.getRawX() - down[0];
                    if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                            && Math.abs(dx) > v.getWidth() * 0.38f) {
                        TouchFx.tick(v, true);
                        dismissCard(v, keys, false);
                    } else {
                        v.animate().translationX(0f).scaleY(1f).setDuration(420L)
                                .setInterpolator(new SpringInterpolator(0.45f, 420L)).start();
                    }
                    dragging[0] = false;
                    return true;
                default:
                    return false;
            }
        });
    }

    private void toggleGroup(final FrameLayout head, final java.util.List<String[]> items,
                             PackageManager pm, int cardH) {
        int at = column.indexOfChild(head);
        if (at < 0) return;
        TouchFx.tick(head, false);
        if (childrenShown(at)) {
            while (at + 1 < column.getChildCount()
                    && "child".equals(column.getChildAt(at + 1).getTransitionName())) {
                column.removeViewAt(at + 1);
            }
            resizeWindow();
            return;
        }
        int gap = dp(8);
        for (int i = 0; i < items.size(); i++) {
            java.util.List<String[]> one = new java.util.ArrayList<>();
            one.add(items.get(i));
            View c = buildCard(one, pm, cardH);
            c.setTransitionName("child");
            column.addView(c, at + 1 + i, cardLp(cardH, gap));
            c.setPivotY(0f);
            c.setScaleY(0.2f);
            c.setScaleX(0.8f);
            c.setTranslationY(-(cardH));
            c.animate().scaleX(1f).scaleY(1f).translationY(0f)
                    .setStartDelay(i * 55L).setDuration(520L)
                    .setInterpolator(new SpringInterpolator(0.5f, 520L)).start();
            final View cc = c;
            MAIN.postDelayed(() -> { if (attached) TouchFx.tick(cc, false); }, i * 55L + 220L);
        }
        resizeWindow();
    }

    private boolean childrenShown(int headIndex) {
        return headIndex + 1 < column.getChildCount()
                && "child".equals(column.getChildAt(headIndex + 1).getTransitionName());
    }

    /** Cards pour out of the island top to bottom: each stretches, overshoots and settles. */
    private void springDown() {
        final int n = column.getChildCount();
        final int cardH = dp(64), gap = dp(8);
        for (int i = 0; i < n; i++) {
            final int i0 = i;
            final View c = column.getChildAt(i);
            c.setPivotX(c.getWidth() > 0 ? c.getWidth() / 2f : dp(150));
            c.setPivotY(0f);
            c.setTranslationY(-(i * (cardH + gap) + cardH + gap));
            c.setScaleX(0.55f);
            c.setScaleY(1.5f);
            c.animate().translationY(0f).scaleX(1f).scaleY(1f)
                    .setStartDelay(i * 75L)
                    .setDuration(620L)
                    .setInterpolator(new SpringInterpolator(0.5f, 620L))
                    .start();
            final View landed = c;
            MAIN.postDelayed(() -> { if (attached && !closing) TouchFx.tick(landed, i0 == n - 1); },
                    i * 75L + 230L);
        }
    }

    private void dismissCard(final View card, String[] keys, boolean tap) {
        for (String k : keys) DynamicIslandService.dismissNotice(k);
        if (tap) TouchFx.tick(card, false);
        card.animate().cancel();
        final boolean right = card.getTranslationX() >= 0f;
        card.animate().translationX(right ? card.getWidth() * 1.2f : -card.getWidth() * 1.2f)
                .setDuration(190L)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.4f))
                .withEndAction(() -> collapseSlot(card)).start();
    }

    /** The empty slot closes smoothly so the cards below slide up into it. */
    private void collapseSlot(final View card) {
        if (!attached) return;
        final LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) card.getLayoutParams();
        final int h0 = clp.height, m0 = clp.bottomMargin;
        card.setVisibility(View.INVISIBLE);
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(1f, 0f);
        a.setDuration(240L);
        a.setInterpolator(new android.view.animation.DecelerateInterpolator(1.3f));
        a.addUpdateListener(an -> {
            float f = (Float) an.getAnimatedValue();
            clp.height = Math.max(1, Math.round(h0 * f));
            clp.bottomMargin = Math.round(m0 * f);
            card.setLayoutParams(clp);
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                if (!attached) return;
                int at = column.indexOfChild(card);
                column.removeView(card);
                // A dismissed group header takes its spread-out children with it.
                while (at >= 0 && at < column.getChildCount()
                        && "child".equals(column.getChildAt(at).getTransitionName())
                        && !"child".equals(card.getTransitionName())) {
                    column.removeViewAt(at);
                }
                if (column.getChildCount() == 0) { detach(); return; }
                resizeWindow();
            }
        });
        a.start();
    }

    private void fold() {
        if (!attached || closing) return;
        closing = true;
        MAIN.removeCallbacks(poll);
        MAIN.removeCallbacks(autoFold);
        final int n = column.getChildCount();
        final int cardH = dp(64), gap = dp(8);
        scroll.scrollTo(0, 0);
        long total = 0L;
        for (int i = 0; i < n; i++) {
            final View c = column.getChildAt(i);
            c.animate().cancel();
            c.setPivotY(0f);
            long delay = (n - 1 - i) * 40L;
            total = Math.max(total, delay + 260L);
            c.animate().translationY(-(i * (cardH + gap) + cardH + gap))
                    .scaleX(0.55f).scaleY(1.25f)
                    .setStartDelay(delay)
                    .setDuration(260L)
                    .setInterpolator(new android.view.animation.AccelerateInterpolator(1.5f))
                    .start();
        }
        MAIN.postDelayed(this::detach, total + 40L);
    }

    private void detach() {
        MAIN.removeCallbacks(poll);
        if (!attached) { if (current == this) current = null; return; }
        attached = false;
        try { wm.removeView(scroll); } catch (RuntimeException ignored) { }
        if (current == this) current = null;
    }

    /** Follows the island as it grows, shrinks or leaves. */
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!attached || closing) return;
            Rect b = IslandOverlayService.islandBounds();
            if (b == null || (!peeking && !IslandOverlayService.islandIsExpanded())) {
                fold();
                return;
            }
            int x = b.left + (b.width() - (lp.width - dp(28))) / 2 - dp(14);
            int y = b.bottom + dp(2);
            if (x != lastX || y != lastY) {
                lastX = x;
                lastY = y;
                lp.x = x;
                lp.y = y;
                try { wm.updateViewLayout(scroll, lp); } catch (RuntimeException ignored) { }
            }
            MAIN.postDelayed(this, 80L);
        }
    };
}
