package com.novaos.launcher;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.animation.ValueAnimator;

/**
 * The recording companion pill: a second, small Dynamic Island that
 * belongs to the main island. It springs out of the island (same
 * SpringInterpolator vocabulary as the island morph: expand zeta .62,
 * collapse zeta .82) and docks just under the island's right edge
 * while a screen recording runs. When the main island merges into
 * the bezel, the companion stays docked under the circle (it is the
 * recording control surface exactly when the island has collapsed
 * away); island moves (position pref, rotation) re-dock it.
 * IslandOverlayService drives it via
 * onAnchorChanged() from render/layout/state changes.
 *
 * Modular controls: the buttons are an Action registry below — add a
 * feature by adding one Action entry (icon, label, onTap).
 *
 * Owned by ScreenRecordService (shown on recording start, hidden on
 * every stop/failure path). Falls back to no pill when the user has
 * not granted "display over other apps" (island/notification still
 * control the recording, honestly).
 */
final class RecordPillOverlay {

    /** Where the main island currently is / what state it is in. */
    interface Anchor {
        Rect islandRect();
        boolean islandMerged();
        boolean islandVisible();
    }

    /** One pill control. Add features by adding entries to ACTIONS. */
    interface Action {
        int icon();
        String label();
        void onTap(Context ctx);
    }

    private static final Action PAUSE_ACTION = new Action() {
        @Override public int icon() {
            return ScreenRecordService.isPaused() ? R.drawable.ic_play : R.drawable.ic_pause;
        }
        @Override public String label() {
            return ScreenRecordService.isPaused() ? "Resume recording" : "Pause recording";
        }
        @Override public void onTap(Context ctx) { ScreenRecordService.togglePause(ctx); }
    };

    private static final Action STOP_ACTION = new Action() {
        @Override public int icon() { return R.drawable.ic_stop; }
        @Override public String label() { return "Stop recording"; }
        @Override public void onTap(Context ctx) { ScreenRecordService.stop(ctx); }
    };

    private static final Action[] ACTIONS = {PAUSE_ACTION, STOP_ACTION};

    /** The live pill, if any (the island service notifies it directly). */
    private static RecordPillOverlay active;

    static RecordPillOverlay active() { return active; }

    private WindowManager wm;
    private View root;
    private LinearLayout actionsBox;
    private TextView timerView;
    private WindowManager.LayoutParams lp;
    private Anchor anchor;
    private Context appCtx;
    private boolean wanted;
    private boolean attached;
    private boolean docked;
    private ValueAnimator anim;
    private int lastDockX = Integer.MIN_VALUE, lastDockY = Integer.MIN_VALUE;

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                appCtx.getResources().getDisplayMetrics());
    }

    void show(Context ctx, Anchor anchor) {
        if (ctx == null) return;
        this.anchor = anchor;
        wanted = true;
        active = this;
        if (attached) { onAnchorChanged(); return; }
        if (!android.provider.Settings.canDrawOverlays(ctx)) return;
        appCtx = ctx.getApplicationContext();
        wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;
        Context viewCtx = new android.view.ContextThemeWrapper(appCtx, R.style.Theme_Nova);
        root = buildRoot(viewCtx);
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        placeAtIslandStart();
        try {
            wm.addView(root, lp);
        } catch (RuntimeException ignored) {
            root = null;
            return;
        }
        attached = true;
        rebuildButtons();
        updateTimer(ScreenRecordService.isPaused() ? "Paused" : ScreenRecordService.elapsedLabel());
        root.post(() -> {
            if (attached && wanted) springOut();
        });
    }

    /** Recording stopped: spring back into the island if it is showing
     *  collapsed into it, otherwise remove immediately. */
    void hide() {
        wanted = false;
        if (active == this) active = null;
        if (!attached) return;
        if (anchor != null && anchor.islandVisible()) {
            springToIsland(260L, 0.82f, true);
        } else {
            hideNow();
        }
    }

    /** Immediate removal (service teardown paths). */
    void hideNow() {
        wanted = false;
        if (active == this) active = null;
        detachWindow();
    }

    /** Detach from the window without forgetting we still want to show
     *  (merge-back / island-hidden transitions re-emerge later). */
    private void detachWindow() {
        if (anim != null) { anim.cancel(); anim = null; }
        if (attached && root != null && wm != null) {
            try { wm.removeView(root); } catch (RuntimeException ignored) { }
        }
        attached = false;
        docked = false;
        lastDockX = Integer.MIN_VALUE;
        lastDockY = Integer.MIN_VALUE;
    }

    boolean isShowing() { return attached && wanted; }

    void updateTimer(String text) {
        if (timerView != null) timerView.setText(text);
    }

    /** Rebuilds the action buttons (pause icon flips with paused state). */
    void refreshActions() {
        if (attached) rebuildButtons();
    }

    /** Called by the island service on render/layout/state changes. */
    void onAnchorChanged() {
        if (!wanted || anchor == null) return;
        if (!anchor.islandVisible()) {
            detachWindow();
            return;
        }
        // Merged island: the companion stays docked under the bezel circle
        // (it is the recording control surface exactly when the main island
        // has collapsed away) — dockPos() already follows the circle rect.
        if (!attached) {
            if (appCtx != null) show(appCtx, anchor);
            return;
        }
        if (docked && (anim == null || !anim.isRunning())) {
            int[] dock = dockPos();
            if (dock != null && (dock[0] != lastDockX || dock[1] != lastDockY)) {
                lp.x = dock[0];
                lp.y = dock[1];
                lastDockX = dock[0];
                lastDockY = dock[1];
                try { wm.updateViewLayout(root, lp); } catch (RuntimeException ignored) { }
            }
        }
    }

    private void placeAtIslandStart() {
        Rect ir = anchor != null ? anchor.islandRect() : null;
        if (ir != null && root != null) {
            root.setAlpha(0f);
            root.setScaleX(0.7f);
            root.setScaleY(0.7f);
            lp.x = ir.left;
            lp.y = ir.top;
        }
    }

    /** Dock spot: just under the island's right edge, clamped on screen. */
    private int[] dockPos() {
        if (anchor == null || root == null) return null;
        Rect ir = anchor.islandRect();
        if (ir == null || ir.width() <= 0) return null;
        int pw = root.getWidth() > 0 ? root.getWidth() : dp(160);
        int ph = root.getHeight() > 0 ? root.getHeight() : dp(48);
        int screenW = appCtx.getResources().getDisplayMetrics().widthPixels;
        int screenH = appCtx.getResources().getDisplayMetrics().heightPixels;
        int x = Math.max(dp(6), Math.min(screenW - pw - dp(6), ir.right - pw));
        int y = Math.min(ir.bottom + dp(10), Math.max(dp(6), screenH - ph - dp(6)));
        return new int[]{x, y};
    }

    private void springOut() {
        int[] dock = dockPos();
        if (dock == null || root == null) return;
        Rect ir = anchor.islandRect();
        int startX = ir.left + Math.max(0, (ir.width() - root.getWidth()) / 2);
        int startY = ir.top + Math.max(0, (ir.height() - root.getHeight()) / 2);
        lp.x = startX;
        lp.y = startY;
        lastDockX = dock[0];
        lastDockY = dock[1];
        docked = true;
        animateLp(startX, startY, dock[0], dock[1], 520L, 0.62f, 1f, 1f);
    }

    private void springToIsland(long durationMs, float zeta, boolean detachAfter) {
        if (root == null || anchor == null) { if (detachAfter) detachWindow(); return; }
        Rect ir = anchor.islandRect();
        int targetX = ir.left + Math.max(0, (ir.width() - root.getWidth()) / 2);
        int targetY = ir.top + Math.max(0, (ir.height() - root.getHeight()) / 2);
        docked = false;
        animateLp(lp.x, lp.y, targetX, targetY, durationMs, zeta, 0.7f, 0f,
                detachAfter ? this::detachWindow : null);
    }

    private void animateLp(int fromX, int fromY, int toX, int toY,
                           long durationMs, float zeta, float endScale, float endAlpha) {
        animateLp(fromX, fromY, toX, toY, durationMs, zeta, endScale, endAlpha, null);
    }

    private void animateLp(int fromX, int fromY, int toX, int toY,
                           long durationMs, float zeta, float endScale, float endAlpha,
                           Runnable onDone) {
        if (anim != null) anim.cancel();
        float startScale = root.getScaleX();
        float startAlpha = root.getAlpha();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(durationMs);
        anim.setInterpolator(new SpringInterpolator(zeta, durationMs));
        anim.addUpdateListener(a -> {
            if (root == null || lp == null) { a.cancel(); return; }
            float f = (Float) a.getAnimatedValue();
            lp.x = fromX + Math.round((toX - fromX) * f);
            lp.y = fromY + Math.round((toY - fromY) * f);
            float s = startScale + (endScale - startScale) * f;
            root.setScaleX(s);
            root.setScaleY(s);
            root.setAlpha(startAlpha + (endAlpha - startAlpha) * f);
            try { wm.updateViewLayout(root, lp); } catch (RuntimeException ignored) { }
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (root != null) {
                    root.setScaleX(endScale);
                    root.setScaleY(endScale);
                    root.setAlpha(endAlpha);
                }
                anim = null;
                if (onDone != null) onDone.run();
            }
        });
        anim.start();
    }

    private void rebuildButtons() {
        if (actionsBox == null || appCtx == null) return;
        actionsBox.removeAllViews();
        int actionIndex = 0;
        for (Action a : ACTIONS) {
            ImageButton b = new ImageButton(new android.view.ContextThemeWrapper(
                    appCtx, R.style.Theme_Nova));
            b.setImageResource(a.icon());
            b.setColorFilter(0xFFFFFFFF);
            b.setContentDescription(a.label());
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(0x26FFFFFF);
            b.setBackground(bg);
            b.setOnClickListener(v -> a.onTap(appCtx));
            Motion.applyPress(b);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(34), dp(34));
            if (actionIndex++ > 0) blp.leftMargin = dp(8);
            actionsBox.addView(b, blp);
        }
    }

    private View buildRoot(Context viewCtx) {
        // Horizontal Dynamic-Island pill: [red dot] [timer] | [pause] [stop]
        LinearLayout box = new LinearLayout(viewCtx);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(12), dp(7), dp(8), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(22));
        bg.setColor(0xF212161C);
        bg.setStroke(dp(1), 0x33FFFFFF);
        box.setBackground(bg);
        box.setElevation(dp(10));
        box.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(22));
            }
        });

        View dot = new View(viewCtx);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(0xFFFF5252);
        dot.setBackground(dotBg);
        box.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));

        timerView = new TextView(viewCtx);
        timerView.setTextColor(0xFFFFFFFF);
        timerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        timerView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        timerView.setGravity(Gravity.CENTER);
        timerView.setMinWidth(dp(42));
        LinearLayout.LayoutParams timerLp = new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT);
        timerLp.leftMargin = dp(6);
        box.addView(timerView, timerLp);

        View divider = new View(viewCtx);
        divider.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(1, dp(24));
        divLp.leftMargin = dp(10);
        box.addView(divider, divLp);

        actionsBox = new LinearLayout(viewCtx);
        actionsBox.setOrientation(LinearLayout.HORIZONTAL);
        actionsBox.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT);
        actionsLp.leftMargin = dp(8);
        box.addView(actionsBox, actionsLp);
        return box;
    }
}
