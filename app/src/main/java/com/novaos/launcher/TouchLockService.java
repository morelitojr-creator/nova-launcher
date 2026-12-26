package com.novaos.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * Shower/touch lock: a fullscreen touch-swallowing overlay (for videos and
 * showers, where stray droplets register as taps). The screen never sleeps
 * while it is on. Unlock by swiping in from any edge, or via the
 * notification's Stop action.
 */
public final class TouchLockService extends Service {
    private static final String CHANNEL_ID = "nova_touch_lock";
    private static final int NOTIFICATION_ID = 9107;
    private static final String ACTION_STOP = "com.novaos.launcher.TOUCH_LOCK_STOP";

    private static TouchLockService instance;

    private WindowManager wm;
    private FrameLayout root;
    private PowerManager.WakeLock wakeLock;

    static boolean isRunning() { return instance != null; }

    static void start(android.content.Context context) {
        if (instance != null) return;
        Intent i = new Intent(context, TouchLockService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(i);
            } else {
                context.startService(i);
            }
        } catch (RuntimeException ignored) {
            try { context.startService(i); } catch (RuntimeException ignored2) { }
        }
    }

    static void stop(android.content.Context context) {
        try { context.stopService(new Intent(context, TouchLockService.class)); }
        catch (RuntimeException ignored) { }
        if (instance != null) instance.unlock(false);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Touch lock", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(channel);
        }
        startForegroundWithNotification();
        attachOverlay();
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:touchlock");
                wakeLock.acquire();
            }
        } catch (RuntimeException ignored) { }
    }

    private void startForegroundWithNotification() {
        Intent stopIntent = new Intent(this, TouchLockService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification note = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_touch_lock)
                .setContentTitle("Touch lock on")
                .setContentText("Swipe in from any edge to unlock")
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Unlock", stopPi)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, note);
            }
        } catch (RuntimeException ignored) {
            try { startForeground(NOTIFICATION_ID, note); } catch (RuntimeException ignored2) { }
        }
    }

    private void attachOverlay() {
        if (wm == null) return;
        root = new FrameLayout(this);
        root.setClickable(true);
        root.setFocusable(true);
        final android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        final float w = dm.widthPixels, h = dm.heightPixels;
        final float edge = dp(28), unlockDist = dp(56);
        final float[] downX = {0f}, downY = {0f};
        final boolean[] fromEdge = {false};
        root.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX[0] = e.getRawX();
                    downY[0] = e.getRawY();
                    fromEdge[0] = downX[0] < edge || downX[0] > w - edge
                            || downY[0] < edge || downY[0] > h - edge;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (fromEdge[0]) {
                        float dx = e.getRawX() - downX[0];
                        float dy = e.getRawY() - downY[0];
                        boolean inward = (downX[0] < edge && dx > unlockDist)
                                || (downX[0] > w - edge && dx < -unlockDist)
                                || (downY[0] < edge && dy > unlockDist)
                                || (downY[0] > h - edge && dy < -unlockDist);
                        if (inward) unlock(true);
                    }
                    return true;
                default:
                    return true;
            }
        });
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_touch_lock);
        icon.setColorFilter(0xFFFFFFFF);
        icon.setAlpha(0.16f);
        root.addView(icon, new FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        try {
            wm.addView(root, lp);
        } catch (RuntimeException ignored) { }
    }

    private void unlock(boolean animate) {
        if (root != null && animate) {
            root.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(180)
                    .withEndAction(this::stopSelf).start();
        } else {
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            unlock(true);
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        try {
            if (wm != null && root != null) wm.removeView(root);
        } catch (RuntimeException ignored) { }
        root = null;
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (RuntimeException ignored) { }
        wakeLock = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private int dp(float v) { return NovaTheme.dp(this, v); }
}
