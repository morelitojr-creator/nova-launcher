package com.novaos.launcher;

import android.accessibilityservice.AccessibilityService;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.ImageView;
import android.widget.LinearLayout;

/**
 * The NOVA navigation bar: a small floating pill with Back, Home, Recents and Notifications.
 * It is drawn as an accessibility overlay and uses Android's own global actions. It never reads the screen.
 */
public class NavService extends AccessibilityService {

    private WindowManager wm;
    private View bar;

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null || bar != null) return;

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(6), dp(4), dp(6), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xEE141821);
        bg.setCornerRadius(dp(24));
        bg.setStroke(dp(1), 0x33FFFFFF);
        pill.setBackground(bg);

        add(pill, R.drawable.ic_nav_back, "Back", GLOBAL_ACTION_BACK);
        add(pill, R.drawable.ic_nav_home, "Home", GLOBAL_ACTION_HOME);
        add(pill, R.drawable.ic_nav_recents, "Recent apps", GLOBAL_ACTION_RECENTS);
        add(pill, R.drawable.ic_nav_controls, "Notifications and quick settings", GLOBAL_ACTION_NOTIFICATIONS);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(14);
        try {
            wm.addView(pill, lp);
            bar = pill;
        } catch (RuntimeException ignored) {
            bar = null;
        }
    }

    private void add(LinearLayout pill, int iconRes, String description, final int action) {
        ImageView b = new ImageView(this);
        b.setImageResource(iconRes);
        b.setContentDescription(description);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        b.setOnClickListener(v -> performGlobalAction(action));
        b.setOnTouchListener((v, ev) -> {            // simple press feedback
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) v.setAlpha(0.5f);
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) v.setAlpha(1f);
            return false;
        });
        pill.addView(b, new LinearLayout.LayoutParams(dp(52), dp(48)));
    }

    private void removeBar() {
        if (wm != null && bar != null) {
            try { wm.removeView(bar); } catch (RuntimeException ignored) { }
        }
        bar = null;
    }

    @Override public boolean onUnbind(android.content.Intent intent) { removeBar(); return super.onUnbind(intent); }
    @Override public void onDestroy() { removeBar(); super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }
}
