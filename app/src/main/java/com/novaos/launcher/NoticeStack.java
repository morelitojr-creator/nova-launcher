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
    private boolean attached;
    private int lastX = Integer.MIN_VALUE, lastY = Integer.MIN_VALUE;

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
        int shown = Math.min(list.size(), 20);
        int cardH = dp(64), gap = dp(8);
        int content = shown * (cardH + gap) + gap;
        int top = b.bottom + dp(2);
        int maxH = Math.max(dp(140), screenH - top - dp(24));
        int h = Math.min(content, Math.min(maxH, (cardH + gap) * 5 + gap + dp(30)));

        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setPadding(0, gap, 0, 0);
        scroll.addView(column, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        PackageManager pm = context.getPackageManager();
        for (int i = 0; i < shown; i++) {
            View card = buildCard(list.get(i), pm, cardH);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, cardH);
            clp.bottomMargin = gap;
            column.addView(card, clp);
        }

        lp = new WindowManager.LayoutParams(w, h, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = b.left + (b.width() - w) / 2;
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

    private View buildCard(final String[] n, PackageManager pm, int cardH) {
        final FrameLayout card = new FrameLayout(context);
        card.setBackground(NovaTheme.pill(context, 26, NovaTheme.SURFACE, 0));
        card.setElevation(dp(6));
        card.setTag(n[0]);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), 0, dp(52), 0);
        ImageView icon = new ImageView(context);
        try {
            Drawable d = pm.getApplicationIcon(n[3]);
            icon.setImageDrawable(d);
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
        x.setOnClickListener(v -> dismissCard(card, n[0]));
        FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(dp(36), dp(36),
                Gravity.CENTER_VERTICAL | Gravity.END);
        xlp.rightMargin = dp(12);
        card.addView(x, xlp);

        card.setClickable(true);
        Motion.applyPressSoft(card);
        card.setContentDescription("Open " + (TextUtils.isEmpty(n[1]) ? n[3] : n[1]));
        card.setOnClickListener(v -> {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(n[3]);
            fold();
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { context.startActivity(launch); } catch (RuntimeException ignored) { }
            }
        });
        return card;
    }

    /** Cards pour out of the island top to bottom: each stretches, overshoots and settles. */
    private void springDown() {
        final int n = column.getChildCount();
        final int cardH = dp(64), gap = dp(8);
        for (int i = 0; i < n; i++) {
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
        }
    }

    private void dismissCard(final View card, String key) {
        DynamicIslandService.dismissNotice(key);
        card.animate().cancel();
        card.animate().translationX(card.getWidth()).setDuration(200L)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.4f))
                .withEndAction(() -> {
                    if (!attached) return;
                    column.removeView(card);
                    if (column.getChildCount() == 0) { detach(); return; }
                    int h = Math.min(lp.height, column.getChildCount() * dp(72) + dp(8));
                    if (h != lp.height) {
                        lp.height = h;
                        try { wm.updateViewLayout(scroll, lp); } catch (RuntimeException ignored) { }
                    }
                }).start();
    }

    private void fold() {
        if (!attached || closing) return;
        closing = true;
        MAIN.removeCallbacks(poll);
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
            if (b == null || !IslandOverlayService.islandIsExpanded()) {
                fold();
                return;
            }
            int x = b.left + (b.width() - lp.width) / 2;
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
