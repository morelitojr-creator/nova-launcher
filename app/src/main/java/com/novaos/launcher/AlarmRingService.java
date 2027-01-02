package com.novaos.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Rings (sound + vibration + ongoing notification with Stop) for alarms
 *  and finished timers until dismissed or a 65s safety timeout. */
public final class AlarmRingService extends Service {
    static final String ACTION_START = "com.novaos.launcher.CLOCK_RING_START";
    static final String ACTION_STOP = "com.novaos.launcher.CLOCK_RING_STOP";
    private static final String CHANNEL_ID = "nova_clock";
    private static final int NOTIFICATION_ID = 9104;

    private Ringtone ringtone;
    private int savedAlarmVol = -1;
    private boolean boostVolume;
    private Vibrator vibrator;
    private PowerManager.WakeLock wakeLock;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoStop = this::stopRingAndSelf;

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Clock alerts", NotificationManager.IMPORTANCE_DEFAULT);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopRingAndSelf();
            return START_NOT_STICKY;
        }
        String title = intent == null ? null : intent.getStringExtra("title");
        String subtitle = intent == null ? null : intent.getStringExtra("subtitle");
        String stopLabel = intent == null ? null : intent.getStringExtra("stopLabel");
        if (title == null || title.isEmpty()) title = "Alarm";
        if (subtitle == null) subtitle = "";
        if (stopLabel == null || stopLabel.isEmpty()) stopLabel = "Stop";
        String kind = intent == null ? null : intent.getStringExtra("kind");
        boostVolume = intent != null && intent.getBooleanExtra("maxVolume", false);

        Intent content;
        if ("alarm".equals(kind)) {
            content = new Intent(this, AlarmActivity.class);
            content.putExtra("alarm_id", intent.getIntExtra("alarm_id", -1));
            content.putExtra("alarm_label", intent.getStringExtra("alarm_label"));
            content.putExtra("trigger_at", intent.getLongExtra("trigger_at", 0));
        } else {
            content = new Intent(this, NovaAppActivity.class);
            content.putExtra(NovaAppActivity.EXTRA_TOOL, "timer");
        }
        content.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 0, content, PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stopIntent = new Intent(this, AlarmRingService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT);
        Notification note = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setContentIntent(contentPi)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, stopLabel, stopPi)
                .build();
        try {
            startForeground(NOTIFICATION_ID, note);
        } catch (RuntimeException ignored) { }
        startRing();
        IslandSignal.clock(this);
        handler.removeCallbacks(autoStop);
        handler.postDelayed(autoStop, 65000L);
        return START_STICKY;
    }

    private void startRing() {
        stopRing();
        if (boostVolume) {
            try {
                android.media.AudioManager am =
                        (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                if (am != null && savedAlarmVol < 0) {
                    savedAlarmVol = am.getStreamVolume(android.media.AudioManager.STREAM_ALARM);
                    am.setStreamVolume(android.media.AudioManager.STREAM_ALARM,
                            am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM), 0);
                }
            } catch (RuntimeException ignored) { }
        }
        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            if (uri != null) {
                ringtone = RingtoneManager.getRingtone(this, uri);
                if (ringtone != null) ringtone.play();
            }
        } catch (RuntimeException ignored) { }
        try {
            vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createWaveform(
                        new long[]{0, 600, 300, 600, 300, 600}, 0));
            }
        } catch (RuntimeException ignored) { }
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:alarmring");
                wakeLock.acquire(70000L);
            }
        } catch (RuntimeException ignored) { }
    }

    private void stopRing() {
        try {
            if (ringtone != null && ringtone.isPlaying()) ringtone.stop();
        } catch (RuntimeException ignored) { }
        ringtone = null;
        if (savedAlarmVol >= 0) {
            try {
                android.media.AudioManager am =
                        (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                if (am != null) {
                    am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, savedAlarmVol, 0);
                }
            } catch (RuntimeException ignored) { }
            savedAlarmVol = -1;
        }
        try {
            if (vibrator != null) vibrator.cancel();
        } catch (RuntimeException ignored) { }
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (RuntimeException ignored) { }
        wakeLock = null;
    }

    private void stopRingAndSelf() {
        handler.removeCallbacks(autoStop);
        stopRing();
        try {
            stopForeground(true);
        } catch (RuntimeException ignored) { }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(autoStop);
        stopRing();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
