package com.novaos.launcher;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Liquid app-action panel for home icons and drawer entries: springs out
 * from the app icon, rows for Open / Float / App info / Disable / Uninstall /
 * Remove from home, and shrinks back into the icon on dismiss.
 */
final class AppActionMenu extends FrameLayout {
    private View cardView;
    private boolean closing;

    private AppActionMenu(Activity activity) {
        super(activity);
        setBackgroundColor(0x4D000000);
        setClickable(true);
        setOnClickListener(v -> dismiss());
    }

    static void show(final Activity activity, final LauncherItem item, View anchor,
                     boolean locked, final LauncherMenus.ItemActions actions) {
        if (activity == null || item == null) return;
        final AppActionMenu menu = new AppActionMenu(activity);
        final LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        final android.content.SharedPreferences prefs =
                activity.getSharedPreferences(IslandOverlayService.PREFS, android.content.Context.MODE_PRIVATE);
        boolean solid = prefs.getBoolean("island_solid", true);
        card.setBackground(solid
                ? NovaTheme.pill(activity, 26, 0xFF000000, 0x22FFFFFF)
                : NovaTheme.panel(activity, 26));
        card.setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12), dp(activity, 12));
        card.setClickable(true);
        menu.cardView = card;

        // Header: icon + label
        LinearLayout head = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(activity, 4), dp(activity, 2), dp(activity, 4), dp(activity, 10));
        try {
            Drawable icon = activity.getPackageManager().getApplicationIcon(item.packageName);
            if (icon != null) {
                ImageView iv = new ImageView(activity);
                iv.setImageDrawable(icon);
                iv.setContentDescription(item.label);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(activity, 34), dp(activity, 34));
                ilp.rightMargin = dp(activity, 10);
                head.addView(iv, ilp);
            }
        } catch (Exception ignored) { }
        TextView name = new TextView(activity);
        name.setText(item.label);
        name.setTextSize(15f);
        name.setTypeface(NovaType.strong());
        name.setTextColor(NovaTheme.TEXT);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);

        final boolean tool = LauncherItem.APP.equals(item.type)
                && AppCatalog.TOOL_PKG.equals(item.packageName);
        addRow(activity, card, "Open", () -> { menu.dismiss(); actions.open(); });
        if (tool && !"setup".equals(item.className)) {
            addRow(activity, card, "Float", () -> { menu.dismiss(); actions.floatTool(); });
        }
        if (LauncherItem.APP.equals(item.type) && !tool) {
            addRow(activity, card, "App info", () -> {
                menu.dismiss();
                LauncherMenus.openAppInfo(activity, item.packageName);
            });
            final boolean enabled = appEnabled(activity, item.packageName);
            addRow(activity, card, enabled ? "Disable" : "Enable", () -> {
                menu.dismiss();
                LauncherMenus.setAppEnabled(activity, item.packageName, !enabled);
            });
            addRow(activity, card, "Uninstall", () -> {
                menu.dismiss();
                LauncherMenus.uninstallPackage(activity, item.packageName);
            });
        }
        if (!locked) {
            addRow(activity, card, "Remove from home", () -> { menu.dismiss(); actions.remove(); });
        }

        int[] loc = new int[2];
        float ax = dp(activity, 180), ay = dp(activity, 300);
        if (anchor != null) {
            anchor.getLocationOnScreen(loc);
            ax = loc[0] + anchor.getWidth() / 2f;
            ay = loc[1] + anchor.getHeight() / 2f;
        }
        final float touchX = ax, touchY = ay;
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                Math.min(screenW(activity) - dp(activity, 32), dp(activity, 260)),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        menu.addView(card, cardLp);

        ViewGroup host = (ViewGroup) activity.findViewById(android.R.id.content);
        if (host == null) return;
        host.addView(menu, new LayoutParams(-1, -1));

        card.setScaleX(0.6f);
        card.setScaleY(0.6f);
        card.setAlpha(0f);
        menu.setAlpha(0f);
        menu.animate().alpha(1f).setDuration(140).start();
        card.post(() -> {
            card.setPivotX(Math.max(0, Math.min(card.getWidth(), touchX - card.getLeft())));
            card.setPivotY(Math.max(0, Math.min(card.getHeight(), touchY - card.getTop())));
            card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(460)
                    .setInterpolator(new SpringInterpolator(0.55f, 460L)).start();
        });
        staggerRows(card);
    }

    private static void addRow(Activity activity, LinearLayout card, String label, Runnable run) {
        TextView row = new TextView(activity);
        row.setText(label);
        row.setTextSize(15f);
        row.setTypeface(NovaType.strong());
        row.setTextColor(NovaTheme.TEXT);
        row.setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12), dp(activity, 12));
        row.setClickable(true);
        row.setContentDescription(label);
        Motion.applyPressSoft(row);
        row.setOnClickListener(v -> run.run());
        card.addView(row, new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static void staggerRows(ViewGroup parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            Motion.revealRow(parent.getChildAt(i), Math.min(180L, i * 32L));
        }
    }

    private static boolean appEnabled(Activity activity, String pkg) {
        try {
            int state = activity.getPackageManager().getApplicationEnabledSetting(pkg);
            return state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                    || state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        } catch (Exception e) {
            return false;
        }
    }

    private void dismiss() {
        if (closing) return;
        closing = true;
        cancelAnims(this);
        long d = Motion.isPowerSaver() ? 100 : 240;
        animate().alpha(0f).setDuration(d).start();
        if (cardView != null) {
            cardView.animate().scaleX(0.25f).scaleY(0.25f).alpha(0f).setDuration(d)
                    .setInterpolator(new SpringInterpolator(0.8f, d))
                    .withEndAction(() -> {
                        if (getParent() instanceof ViewGroup) {
                            ((ViewGroup) getParent()).removeView(this);
                        }
                    }).start();
        } else if (getParent() instanceof ViewGroup) {
            ((ViewGroup) getParent()).removeView(this);
        }
    }

    private void cancelAnims(View v) {
        v.animate().cancel();
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) cancelAnims(g.getChildAt(i));
        }
    }

    private static int screenW(Activity a) {
        return a.getResources().getDisplayMetrics().widthPixels;
    }

    private static int dp(Activity a, float v) {
        return NovaTheme.dp(a, v);
    }
}
