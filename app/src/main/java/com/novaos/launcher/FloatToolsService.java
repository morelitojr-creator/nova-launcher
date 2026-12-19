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
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Hosts a dedicated Nova tools workspace instance in an overlay window so
 * mini-app windows float over any foreground app. The home instance is never
 * touched (transplanting live views between hierarchies crashed during
 * layout/accessibility traversals). Bare mode: the surface window itself is
 * NOT touchable (visual only, no chrome) and each floating window/bubble gets
 * its own small touchable overlay forwarding events into the workspace, so
 * touches outside the windows pass through to the app beneath.
 */
public final class FloatToolsService extends Service {
    static final String ACTION_OPEN_TOOL = "com.novaos.launcher.FLOAT_OPEN_TOOL";
    static final String EXTRA_TOOL = "tool";

    private static volatile boolean floating;

    private WindowManager wm;
    private NovaWorkspace ws;
    private final Map<String, android.view.View> touchViews = new HashMap<>();
    private final Map<String, WindowManager.LayoutParams> touchLps = new HashMap<>();
    private boolean hadWindows;
    private boolean surfaceFocusable;
    private int touchRetryAttempts;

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
        Context ctx = HomeActivity.currentActivity;
        if (ctx == null) ctx = new android.view.ContextThemeWrapper(this, R.style.Theme_Nova);
        final Context viewContext = ctx;
        ws = new NovaWorkspace(viewContext, v -> NovaTheme.dp(viewContext, v));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = 0;
        lp.y = 0;
        try {
            wm.addView(ws, lp);
        } catch (RuntimeException e) {
            ws = null;
            return false;
        }
        floating = true;
        hadWindows = false;
        surfaceFocusable = false;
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

    /** The visual surface is NOT_FOCUSABLE so it can never steal the IME
     *  binding from the app underneath (that left every editor keyboard-less
     *  while a bubble existed). It is made focusable only while a touch lands
     *  on an editor inside a floating window, so typing there still works. */
    private void setSurfaceFocusable(boolean focusable) {
        if (ws == null || surfaceFocusable == focusable) return;
        surfaceFocusable = focusable;
        android.view.ViewGroup.LayoutParams lp = ws.getLayoutParams();
        if (!(lp instanceof WindowManager.LayoutParams)) return;
        WindowManager.LayoutParams wlp = (WindowManager.LayoutParams) lp;
        if (focusable) {
            wlp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        } else {
            wlp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        }
        try { wm.updateViewLayout(ws, wlp); } catch (RuntimeException ignored) { }
    }

    private boolean hitIsEditor(android.view.View root, float rawX, float rawY) {
        if (root == null || root.getVisibility() != android.view.View.VISIBLE) return false;
        if (root instanceof android.widget.EditText) {
            int[] loc = new int[2];
            root.getLocationOnScreen(loc);
            return rawX >= loc[0] && rawX < loc[0] + root.getWidth()
                    && rawY >= loc[1] && rawY < loc[1] + root.getHeight();
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hitIsEditor(group.getChildAt(i), rawX, rawY)) return true;
            }
        }
        return false;
    }

    private void syncTouchWindows() {
        setSurfaceFocusable(false);
        boolean anyInvalid = false;
        if (!floating || ws == null || wm == null) return;
        if (!ws.hasWindows()) {
            removeAllTouchViews();
            if (hadWindows) unfloat();
            return;
        }
        Map<String, Rect> rects = ws.floatTouchRects();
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
            if (r.width() <= 0 || r.height() <= 0) {
                anyInvalid = true;
                if (touchRetryAttempts < 10) {
                    touchRetryAttempts++;
                    target.postDelayed(this::syncTouchWindows, 50L);
                }
                continue;
            }
            android.view.View tv = touchViews.get(key);
            WindowManager.LayoutParams lp = touchLps.get(key);
            if (tv == null) {
                tv = new FrameLayout(this);
                tv.setBackgroundColor(0x00000000);
                tv.setOnTouchListener((v, event) -> {
                    if (target == null) return true;
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        setSurfaceFocusable(hitIsEditor(target,
                                event.getRawX(), event.getRawY()));
                    }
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
        if (!anyInvalid) touchRetryAttempts = 0;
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
        }
        ws = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
