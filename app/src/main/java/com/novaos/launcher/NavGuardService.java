package com.novaos.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.text.TextUtils;

/**
 * Quiet foreground service that keeps the NOVA process alive so Funtouch's power manager
 * cannot reap the accessibility navigation overlays or the over-apps island. It shows one
 * silent, minimised notification and stops itself when neither feature is in use.
 */
public final class NavGuardService extends Service {
    public static final String PREFS = "nova_launcher";
    public static final String KEY_KEEP_ALIVE = "keep_alive_on";
    private static final String CHANNEL = "nova_keep_alive";
    private static final int NOTIFICATION_ID = 4713;

    static boolean enabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_KEEP_ALIVE, true);
    }

    static void start(Context context) {
        if (!enabled(context)) return;
        Intent intent = new Intent(context, NavGuardService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (RuntimeException ignored) { }
    }

    static void stop(Context context) {
        try {
            context.stopService(new Intent(context, NavGuardService.class));
        } catch (RuntimeException ignored) { }
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "NOVA keep-alive",
                    NotificationManager.IMPORTANCE_MIN);
            channel.setShowBadge(false);
            channel.enableLights(false);
            channel.enableVibration(false);
            channel.setSound(null, null);
            manager.createNotificationChannel(channel);
        }
        if (!goForeground()) stopSelf();
    }

    private Notification buildNotification() {
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, LiteActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return builder
                .setSmallIcon(R.drawable.ic_sparkle)
                .setContentTitle("NOVA is running")
                .setContentText("Navigation and island stay available")
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setPriority(Notification.PRIORITY_MIN)
                .build();
    }

    private boolean goForeground() {
        try {
            startForeground(NOTIFICATION_ID, buildNotification());
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        // Every startForegroundService delivery needs a fresh startForeground()
        // within ~5s or the system kills the process
        // (RemoteServiceException). Failures stop the service cleanly instead.
        if (!goForeground()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean island = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false);
        if (!enabled(this) || (!island && !navigationEnabled())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private boolean navigationEnabled() {
        try {
            if (Settings.Secure.getInt(getContentResolver(), "accessibility_enabled", 0) == 0) return false;
            String enabled = Settings.Secure.getString(getContentResolver(), "enabled_accessibility_services");
            if (TextUtils.isEmpty(enabled)) return false;
            ComponentName nav = new ComponentName(this, NavService.class);
            for (String value : enabled.split(":")) {
                if (nav.equals(ComponentName.unflattenFromString(value))) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    @Override public void onDestroy() {
        try { stopForeground(true); } catch (RuntimeException ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
