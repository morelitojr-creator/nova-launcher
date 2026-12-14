package com.novaos.launcher;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;

/**
 * Hosts the Nova tools workspace surface in an overlay window so mini-app
 * windows float over any foreground app. The workspace view itself (all its
 * drag/resize/minimize windows) is transplanted between the home hierarchy
 * and the overlay window; closing the workspace transplants it back home.
 */
public final class FloatToolsService extends Service {
    static final String ACTION_OPEN_TOOL = "com.novaos.launcher.FLOAT_OPEN_TOOL";
    static final String EXTRA_TOOL = "tool";

    private static volatile boolean floating;

    private WindowManager wm;
    private NovaWorkspace ws;
    private ViewGroup homeParent;
    private ViewGroup.LayoutParams homeLp;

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
        return START_STICKY;
    }

    private boolean ensureFloating() {
        if (floating && ws != null) return true;
        if (wm == null) return false;
        ws = NovaWorkspace.current;
        if (ws == null) return false;
        if (ws.getParent() instanceof ViewGroup) {
            homeParent = (ViewGroup) ws.getParent();
            homeLp = ws.getLayoutParams();
            homeParent.removeView(ws);
        }
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                type, 0, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = 0;
        lp.y = 0;
        try {
            wm.addView(ws, lp);
        } catch (RuntimeException e) {
            // Could not float (no overlay permission etc.): put it back home.
            if (homeParent != null && ws.getParent() == null) {
                homeParent.addView(ws, homeLp);
            }
            ws = null;
            return false;
        }
        floating = true;
        ws.setOnHiddenListener(this::unfloat);
        return true;
    }

    private void unfloat() {
        if (!floating || ws == null) return;
        floating = false;
        try {
            wm.removeView(ws);
        } catch (RuntimeException ignored) { }
        ws.restoreHomeBackground();
        if (homeParent != null && ws.getParent() == null) {
            homeParent.addView(ws, homeLp);
        }
        ws.setVisibility(android.view.View.GONE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (floating && ws != null) {
            floating = false;
            try {
                wm.removeView(ws);
            } catch (RuntimeException ignored) { }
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
