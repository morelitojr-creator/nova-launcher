package com.novaos.launcher;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.IBinder;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Hosts the Nova tools workspace surface in an overlay window so mini-app
 * windows float over any foreground app. Bare mode: the surface window itself
 * is NOT touchable (visual only, no chrome) and each floating window/bubble
 * gets its own small touchable overlay that forwards events into the
 * workspace, so touches outside the windows pass through to the app beneath.
 * Closing/hiding the workspace transplants it back into the home hierarchy.
 */
public final class FloatToolsService extends Service {
    static final String ACTION_OPEN_TOOL = "com.novaos.launcher.FLOAT_OPEN_TOOL";
    static final String EXTRA_TOOL = "tool";

    private static volatile boolean floating;

    private WindowManager wm;
    private NovaWorkspace ws;
    private ViewGroup homeParent;
    private ViewGroup.LayoutParams homeLp;
    private final Map<String, android.view.View> touchViews = new HashMap<>();
    private final Map<String, WindowManager.LayoutParams> touchLps = new HashMap<>();
    private boolean hadWindows;

    static boolean isFloating() { return floating; }

    static void openTool(Context context, String toolId) {
        Intent i = new Intent(context, FloatToolsService.class);
        i.setAction(ACTION_OPEN_TOOL);
        i.putExtra(EXTRA_TOOL, toolId);
        try {
            context.startService(i);
        } catch (RuntimeException ignored) { }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !ACTION_OPEN_TOOL.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String toolId = intent.getStringExtra(EXTRA_TOOL);
        if (!ensureFloating()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        ws.showInOverlay();
        if (toolId != null) ws.launchTool(toolId);
        syncTouchWindows();
        return START_STICKY;
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private boolean ensureFloating() {
        if (floating && ws != null) return true;
        if (wm == null) return false;
        ws = NovaWorkspace.current;
        if (ws == null) return false;
        android.util.Log.d("NovaFloat", "ensure parent=" + ws.getParent()
                + " lp=" + (ws.getLayoutParams() == null ? "null" : ws.getLayoutParams().getClass().getSimpleName()));
        if (ws.getParent() instanceof ViewGroup) {
            homeParent = (ViewGroup) ws.getParent();
            homeLp = ws.getLayoutParams();
            homeParent.removeView(ws);
        }
        android.util.Log.d("NovaFloat", "captured homeLp=" + (homeLp == null ? "null" : homeLp.getClass().getSimpleName()));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = 0;
        lp.y = 0;
        try {
            wm.addView(ws, lp);
        } catch (RuntimeException e) {
            if (homeParent != null && ws.getParent() == null) {
                homeParent.addView(ws, homeLp);
            }
            ws = null;
            return false;
        }
        floating = true;
        hadWindows = false;
        ws.setWindowsChangedListener(this::syncTouchWindows);
        ws.setOnHiddenListener(this::unfloat);
        ws.setBareMode(true);
        return true;
    }

    private WindowManager.LayoutParams touchLpFor(Rect r) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                Math.max(1, r.width()), Math.max(1, r.height()),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = r.left;
        lp.y = r.top;
        return lp;
    }

    private void syncTouchWindows() {
        if (!floating || ws == null || wm == null) return;
        Map<String, Rect> rects = ws.floatTouchRects();
        if (rects.isEmpty()) {
            removeAllTouchViews();
            if (hadWindows) unfloat();
            return;
        }
        hadWindows = true;
        for (String key : new ArrayList<>(touchViews.keySet())) {
            if (!rects.containsKey(key)) {
                removeTouchView(key);
            }
        }
        final NovaWorkspace target = ws;
        for (Map.Entry<String, Rect> e : rects.entrySet()) {
            String key = e.getKey();
            Rect r = e.getValue();
            if (r.width() <= 0 || r.height() <= 0) continue;
            android.view.View tv = touchViews.get(key);
            WindowManager.LayoutParams lp = touchLps.get(key);
            if (tv == null) {
                tv = new FrameLayout(this);
                tv.setBackgroundColor(0x00000000);
                tv.setOnTouchListener((v, event) -> {
                    if (target == null) return true;
                    MotionEvent copy = MotionEvent.obtain(event);
                    int[] loc = new int[2];
                    target.getLocationOnScreen(loc);
                    copy.setLocation(event.getRawX() - loc[0], event.getRawY() - loc[1]);
                    target.dispatchTouchEvent(copy);
                    copy.recycle();
                    return true;
                });
                lp = touchLpFor(r);
                try {
                    wm.addView(tv, lp);
                } catch (RuntimeException ignored) {
                    continue;
                }
                touchViews.put(key, tv);
                touchLps.put(key, lp);
            } else if (lp == null || lp.x != r.left || lp.y != r.top
                    || lp.width != r.width() || lp.height != r.height()) {
                lp = touchLpFor(r);
                touchLps.put(key, lp);
                try {
                    wm.updateViewLayout(tv, lp);
                } catch (RuntimeException ignored) { }
            }
        }
    }

    private void removeTouchView(String key) {
        android.view.View tv = touchViews.remove(key);
        touchLps.remove(key);
        if (tv != null) {
            try {
                wm.removeView(tv);
            } catch (RuntimeException ignored) { }
        }
    }

    private void removeAllTouchViews() {
        for (String key : new ArrayList<>(touchViews.keySet())) {
            removeTouchView(key);
        }
    }

    private void unfloat() {
        if (!floating || ws == null) return;
        floating = false;
        hadWindows = false;
        removeAllTouchViews();
        ws.setWindowsChangedListener(null);
        ws.setOnHiddenListener(null);
        try {
            wm.removeView(ws);
        } catch (RuntimeException ignored) { }
        ws.setBareMode(false);
        ws.restoreHomeBackground();
        android.util.Log.d("NovaFloat", "unfloat parent=" + ws.getParent()
                + " lp=" + (ws.getLayoutParams() == null ? "null" : ws.getLayoutParams().getClass().getSimpleName())
                + " homeLp=" + (homeLp == null ? "null" : homeLp.getClass().getSimpleName()));
        if (homeParent != null && ws.getParent() == null) {
            homeParent.addView(ws, homeLp);
        }
        android.util.Log.d("NovaFloat", "after re-add lp=" + (ws.getLayoutParams() == null ? "null" : ws.getLayoutParams().getClass().getSimpleName()));
        ws.setVisibility(android.view.View.GONE);
        ws = null;
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (floating && ws != null) {
            floating = false;
            removeAllTouchViews();
            ws.setWindowsChangedListener(null);
            ws.setOnHiddenListener(null);
            try {
                wm.removeView(ws);
            } catch (RuntimeException ignored) { }
            ws.setBareMode(false);
            ws.restoreHomeBackground();
            if (homeParent != null && ws.getParent() == null) {
                homeParent.addView(ws, homeLp);
            }
        }
        ws = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
