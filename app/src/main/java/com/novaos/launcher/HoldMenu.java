package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** Transparent hold-menu: recents on top, then every NOVA tool and feature. Spring pop from the touch point. */
final class HoldMenu extends FrameLayout {
    interface Host { void launchTool(String id); void feature(String id); }

    private final Host host;
    private final LinearLayout panel;
    private View cardView;
    private final float touchX, touchY;
    private boolean closing;
    Runnable onClose;
    Runnable onRemoved;
    private static final Object[][] FEATURES = {
        {"Controls", "qc", R.drawable.ic_nav_controls},
        {"Recents", "recents", R.drawable.ic_nav_recents},
        {"Screenshot", "shot", R.drawable.ic_capture},
        {"Record", "record", R.drawable.ic_record},
        {"Game mode", "game", R.drawable.ic_bolt},
        {"Lite settings", "settings", R.drawable.ic_settings},
        {"Touch lock", "touchlock", R.drawable.ic_touch_lock},
        {"Free memory", "freeram", R.drawable.ic_bolt},
        {"Icon pack", "iconpack", R.drawable.ic_sparkle},
    };

    HoldMenu(Context c, final Host host, float px, float py) {
        super(c);
        this.host = host;
        setBackgroundColor(0x4D000000);
        setClickable(true);
        setOnClickListener(v -> dismiss());
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        boolean land = m.widthPixels > m.heightPixels;
        int pw = Math.min(m.widthPixels - dp(24), dp(land ? 460 : 360));
        int ph = Math.min(m.heightPixels - dp(40), dp(land ? 300 : 560));

        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(OVER_SCROLL_NEVER);
        panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14), dp(14), dp(14), dp(14));
        sv.addView(panel, new ViewGroup.LayoutParams(-1, -2));
        FrameLayout card = new FrameLayout(c);
        card.setBackground(NovaTheme.pill(c, 26, 0xB31B1C20, 0x22FFFFFF));
        card.addView(sv, new LayoutParams(-1, -1));
        LayoutParams clp = new LayoutParams(pw, LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        // cap height
        card.setMinimumHeight(0);
        addView(card, clp);
        final int maxH = ph;
        card.post(() -> {
            if (card.getHeight() > maxH) { ViewGroup.LayoutParams l = card.getLayoutParams(); l.height = maxH; card.setLayoutParams(l); }
        });

        buildRecents(c);
        label(c, "TOOLS");
        Object[][] tools = AppCatalog.toolList();
        int cols = land ? 6 : 4;
        grid(c, cols, tools.length, i -> tile(c, (String) tools[i][0], (Integer) tools[i][2],
                () -> { dismiss(); host.launchTool((String) tools[i][1]); }));
        label(c, "FEATURES");
        grid(c, cols, FEATURES.length, i -> tile(c, (String) FEATURES[i][0], (Integer) FEATURES[i][2],
                () -> { dismiss(); host.feature((String) FEATURES[i][1]); }));

        // spring pop from the touch point (pivot resolved post-layout so
        // both axes track the finger; pre-layout pivotY is 0 = top edge)
        cardView = card;
        touchX = px; touchY = py;
        card.setScaleX(0.6f); card.setScaleY(0.6f); card.setAlpha(1f);
        card.setTranslationY(dp(30));
        final long d = Motion.isPowerSaver() ? 160 : 460;
        card.post(() -> {
            card.setPivotX(Math.max(0, Math.min(card.getWidth(), touchX - card.getLeft())));
            card.setPivotY(Math.max(0, Math.min(card.getHeight(), touchY - card.getTop())));
            card.animate().scaleX(1f).scaleY(1f).translationY(0f).setDuration(d)
                    .setInterpolator(new SpringInterpolator(0.55f, d)).start();
        });
        setAlpha(0f);
        animate().alpha(1f).setDuration(140).start();
        stagger(panel, 0);
    }

    private void stagger(ViewGroup g, int depth) {
        int n = 0;
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            if (v instanceof LinearLayout && ((LinearLayout) v).getOrientation() == LinearLayout.HORIZONTAL && v.getTag() == "row") {
                stagger((ViewGroup) v, depth + 1);
            } else if (v.getTag() == "tile") {
                v.setScaleX(0.3f); v.setScaleY(0.3f);
                long d = Motion.isPowerSaver() ? 120 : 420;
                v.animate().scaleX(1f).scaleY(1f).setStartDelay(60 + (depth * 3 + n++) * 24L).setDuration(d)
                        .setInterpolator(new SpringInterpolator(0.5f, d)).start();
            } else if (v instanceof ViewGroup) {
                stagger((ViewGroup) v, depth);
            }
        }
    }

    private interface Maker { View make(int i); }

    private void grid(Context c, int cols, int count, Maker mk) {
        LinearLayout row = null;
        for (int i = 0; i < count; i++) {
            if (i % cols == 0) {
                row = new LinearLayout(c);
                row.setTag("row");
                row.setOrientation(LinearLayout.HORIZONTAL);
                panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            row.addView(mk.make(i), new LinearLayout.LayoutParams(0, -2, 1f));
        }
        if (row != null) for (int k = row.getChildCount(); k < cols; k++) {
            row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        }
    }

    private void label(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(10.5f);
        t.setLetterSpacing(0.14f);
        t.setTypeface(NovaType.strong());
        t.setTextColor(NovaTheme.ACCENT);
        t.setPadding(dp(4), dp(12), 0, dp(6));
        panel.addView(t);
    }

    private View tile(Context c, String name, int icon, final Runnable run) {
        LinearLayout t = new LinearLayout(c);
        t.setTag("tile");
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(2), dp(8), dp(2), dp(8));
        ImageView iv = new ImageView(c);
        iv.setImageResource(icon);
        iv.setColorFilter(0xFFF2F3F5);
        iv.setPadding(dp(10), dp(10), dp(10), dp(10));
        iv.setBackground(NovaTheme.pill(c, 16, 0x802E3036, 0x14FFFFFF));
        t.addView(iv, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView tv = new TextView(c);
        tv.setText(name);
        tv.setTextSize(10.5f);
        tv.setTypeface(NovaType.medium());
        tv.setTextColor(0xFFF2F3F5);
        tv.setSingleLine();
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(4), 0, 0);
        t.addView(tv);
        t.setContentDescription(name);
        t.setOnClickListener(v -> run.run());
        Motion.applyPress(t);
        return t;
    }

    private void buildRecents(Context c) {
        List<String> rec = RecentApps.get(c);
        if (rec.isEmpty()) return;
        label(c, "RECENT");
        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout row = new LinearLayout(c);
        PackageManager pm = c.getPackageManager();
        int n = 0;
        for (final String p : rec) {
            if (n >= 10) break;
            View tile = null;
            if (p.startsWith(AppCatalog.TOOL_RECENT)) {
                final String id = p.substring(AppCatalog.TOOL_RECENT.length());
                tile = recentTile(c, AppCatalog.toolLabel(id), c.getDrawable(AppCatalog.toolIconRes(id)), true,
                        () -> { dismiss(); host.launchTool(id); });
            } else {
                try {
                    Drawable ic = pm.getApplicationIcon(p);
                    android.graphics.Bitmap themed = IconPacks.apply(c, p, "", null);
                    if (themed != null) ic = new android.graphics.drawable.BitmapDrawable(c.getResources(), themed);
                    CharSequence lb = pm.getApplicationLabel(pm.getApplicationInfo(p, 0));
                    tile = recentTile(c, String.valueOf(lb), ic, false, () -> {
                        dismiss();
                        Intent li = pm.getLaunchIntentForPackage(p);
                        if (li != null) { li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); c.startActivity(li); RecentApps.record(c, p); }
                    });
                } catch (Exception ignored) { }
            }
            if (tile != null) { row.addView(tile, new LinearLayout.LayoutParams(dp(64), -2)); n++; }
        }
        hs.addView(row);
        panel.addView(hs, new LinearLayout.LayoutParams(-1, -2));
    }

    private View recentTile(Context c, String name, Drawable ic, boolean tint, Runnable run) {
        LinearLayout t = new LinearLayout(c);
        t.setTag("tile");
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(2), dp(4), dp(2), dp(4));
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(ic);
        if (tint) { iv.setColorFilter(0xFFF2F3F5); iv.setPadding(dp(10), dp(10), dp(10), dp(10)); iv.setBackground(NovaTheme.pill(c, 16, 0x802E3036, 0x14FFFFFF)); }
        t.addView(iv, new LinearLayout.LayoutParams(dp(46), dp(46)));
        TextView tv = new TextView(c);
        tv.setText(name);
        tv.setTextSize(10f);
        tv.setTypeface(NovaType.medium());
        tv.setTextColor(0xFFC9CCD2);
        tv.setSingleLine();
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(3), 0, 0);
        t.addView(tv, new LinearLayout.LayoutParams(dp(60), -2));
        t.setContentDescription(name);
        t.setOnClickListener(v -> run.run());
        Motion.applyPress(t);
        return t;
    }

    void dismiss() {
        if (closing) return;
        closing = true;
        cancelAnims(this);
        long d = Motion.isPowerSaver() ? 100 : 260;
        View card = cardView != null ? cardView : getChildAt(0);
        // Shrink back into the touched point (same pivot as the pop),
        // dim fades with it, and only then release the glow + detach:
        // no pop-in/out mismatch between menu and shockwave layers.
        animate().alpha(0f).setDuration(d).start();
        if (card != null) {
            card.animate().scaleX(0.22f).scaleY(0.22f).alpha(0f).translationY(dp(10))
                    .setDuration(d)
                    .setInterpolator(new SpringInterpolator(0.8f, d))
                    .withEndAction(this::finishDismiss)
                    .start();
        } else {
            finishDismiss();
        }
    }

    private void finishDismiss() {
        if (onClose != null) onClose.run();
        if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
        else if (onRemoved != null) onRemoved.run();
    }

    private void cancelAnims(View v) {
        v.animate().cancel();
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) cancelAnims(g.getChildAt(i));
        }
    }

    boolean isClosing() { return closing; }

    private int dp(float v) { return NovaTheme.dp(getContext(), v); }
}
