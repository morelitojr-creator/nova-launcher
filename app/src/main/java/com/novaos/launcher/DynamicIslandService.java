package com.novaos.launcher;

import android.app.Notification;
import android.app.RemoteInput;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.media.session.MediaSessionManager;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Optional, user-enabled listener used only to show live media and notification previews in NOVA. */
public final class DynamicIslandService extends NotificationListenerService {
    public static final String ACTION_UPDATED = "com.novaos.launcher.DYNAMIC_ISLAND_UPDATED";
    private static volatile Snapshot latest = Snapshot.empty();

    private final Map<String, Notice> notices = new LinkedHashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSessionManager mediaSessionManager;
    private boolean mediaListenerRegistered;
    private String artKey = "";
    private Bitmap artCache;
    private final Map<MediaController, MediaController.Callback> mediaCallbacks = new LinkedHashMap<>();
    private boolean connected;
    private static volatile boolean serviceConnected;
    private static volatile MediaController activeController;
    private static volatile java.util.List<PlaybackState.CustomAction> activeCustomActions = new ArrayList<>();
    private static volatile long activeDurationMs;
    private static volatile DynamicIslandService instance;
    private static volatile Notification.Action replyAction;
    private static volatile String latestNoticeKey;

    private final MediaSessionManager.OnActiveSessionsChangedListener mediaListener = controllers -> {
        updateControllerCallbacks(controllers);
        publish();
    };

    /**
     * Media apps do not always fire session callbacks, and a listener enabled from adb can stay
     * unbound. Polling keeps the island honest: it also covers tracks that start after this
     * service connected.
     */
    private final Runnable refreshLoop = new Runnable() {
        @Override public void run() {
            if (!connected) return;
            publish();
            handler.postDelayed(this, 3000L);
        }
    };

    public static boolean isConnected() { return serviceConnected; }

    /** Re-requests a listener binding; used when access was granted outside the app. */
    public static void ensureConnected(Context context) {
        if (serviceConnected) return;
        try {
            requestRebind(new ComponentName(context, DynamicIslandService.class));
        } catch (RuntimeException ignored) { }
    }

    public static Snapshot snapshot() {
        return latest;
    }

    /** Transport controls for the expanded island; false when no session is active. */
    public static boolean playPause() {
        MediaController controller = activeController;
        if (controller == null) return false;
        try {
            PlaybackState playback = controller.getPlaybackState();
            boolean playing = playback != null && playback.getState() == PlaybackState.STATE_PLAYING;
            if (playing) controller.getTransportControls().pause();
            else controller.getTransportControls().play();
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean skipNext() {
        MediaController controller = activeController;
        if (controller == null) return false;
        try {
            controller.getTransportControls().skipToNext();
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Sends an inline reply to the currently shown notification, if it supports one. */
    public static boolean replyToLatest(String text) {
        Notification.Action action = replyAction;
        if (action == null || action.actionIntent == null || TextUtils.isEmpty(text)) return false;
        RemoteInput[] inputs = action.getRemoteInputs();
        if (inputs == null || inputs.length == 0) return false;
        try {
            Bundle results = new Bundle();
            for (RemoteInput input : inputs) {
                results.putCharSequence(input.getResultKey(), text);
            }
            android.content.Intent intent = new android.content.Intent();
            RemoteInput.addResultsToIntent(inputs, intent, results);
            action.actionIntent.send(instance, 0, intent, null, null, null, null);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Dismisses the currently shown notification from the shade. */
    public static boolean dismissLatestNotification() {
        DynamicIslandService listener = instance;
        if (listener == null || latestNoticeKey == null) return false;
        try {
            listener.cancelNotification(latestNoticeKey);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Seeks the active session to a 0..1 fraction of its duration. */
    public static boolean seekToFraction(float fraction) {
        MediaController controller = activeController;
        if (controller == null || activeDurationMs <= 0) return false;
        float clamped = Math.max(0f, Math.min(1f, fraction));
        try {
            controller.getTransportControls().seekTo((long) (clamped * activeDurationMs));
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Invokes one of the active session's custom actions (Like, Shuffle, ...) by index. */
    public static boolean invokeCustomAction(int index) {
        MediaController controller = activeController;
        java.util.List<PlaybackState.CustomAction> actions = activeCustomActions;
        if (controller == null || actions == null || index < 0 || index >= actions.size()) return false;
        try {
            controller.getTransportControls().sendCustomAction(actions.get(index), Bundle.EMPTY);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    // ---- Pomodoro cycles on top of the plain timer ----

    public static void startPomodoro(Context context) {
        timerPrefs(context).edit()
                .putBoolean("pomodoro_active", true)
                .putString("pomodoro_phase", "focus")
                .putInt("pomodoro_cycle", 1)
                .apply();
        setTimer(context, 25 * 60000L);
    }

    public static void cancelPomodoro(Context context) {
        timerPrefs(context).edit()
                .putBoolean("pomodoro_active", false)
                .putString("pomodoro_phase", "")
                .putInt("pomodoro_cycle", 0)
                .apply();
        cancelTimer(context);
    }

    public static String pomodoroLabel(Context context) {
        SharedPreferences prefs = timerPrefs(context);
        if (!prefs.getBoolean("pomodoro_active", false)) return "";
        String phase = prefs.getString("pomodoro_phase", "");
        int cycle = prefs.getInt("pomodoro_cycle", 1);
        if ("break".equals(phase)) return "Break · cycle " + cycle;
        if ("focus".equals(phase)) return "Focus · cycle " + cycle;
        return "";
    }

    public static boolean skipPrevious() {
        MediaController controller = activeController;
        if (controller == null) return false;
        try {
            controller.getTransportControls().skipToPrevious();
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    // ---- Live Timer (drives the island timer chip) ----

    private static SharedPreferences timerPrefs(Context context) {
        return context.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE);
    }

    private static void broadcastTimerChanged(Context context) {
        try {
            context.sendBroadcast(new android.content.Intent(ACTION_UPDATED)
                    .setPackage(context.getPackageName()));
        } catch (RuntimeException ignored) { }
    }

    public static void setTimer(Context context, long totalMs) {
        long now = SystemClock.elapsedRealtime();
        timerPrefs(context).edit()
                .putLong("timer_end", now + totalMs)
                .putLong("timer_remaining", totalMs)
                .putBoolean("timer_running", true)
                .apply();
        broadcastTimerChanged(context);
    }

    public static void pauseTimer(Context context) {
        long remaining = timerRemainingMs(context);
        timerPrefs(context).edit()
                .putLong("timer_remaining", remaining)
                .putLong("timer_end", 0)
                .putBoolean("timer_running", false)
                .apply();
        broadcastTimerChanged(context);
    }

    public static void resumeTimer(Context context) {
        long remaining = timerRemainingMs(context);
        if (remaining <= 0) return;
        timerPrefs(context).edit()
                .putLong("timer_end", SystemClock.elapsedRealtime() + remaining)
                .putBoolean("timer_running", true)
                .apply();
        broadcastTimerChanged(context);
    }

    public static void cancelTimer(Context context) {
        timerPrefs(context).edit()
                .putLong("timer_end", 0)
                .putLong("timer_remaining", 0)
                .putBoolean("timer_running", false)
                .apply();
        broadcastTimerChanged(context);
    }

    public static boolean timerRunning(Context context) {
        return timerPrefs(context).getBoolean("timer_running", false)
                && timerRemainingMs(context) > 0;
    }

    public static long timerRemainingMs(Context context) {
        SharedPreferences prefs = timerPrefs(context);
        if (prefs.getBoolean("timer_running", false)) {
            long end = prefs.getLong("timer_end", 0);
            if (end > 0) return Math.max(0, end - SystemClock.elapsedRealtime());
        }
        return prefs.getLong("timer_remaining", 0);
    }

    public static String timerLabel(Context context) {
        long ms = timerRemainingMs(context);
        if (ms <= 0) return "";
        long totalSeconds = (ms + 999) / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        return hours > 0
                ? String.format("%d:%02d:%02d", hours, minutes, seconds)
                : String.format("%d:%02d", minutes, seconds);
    }

    /** Handles a running timer crossing zero: advances Pomodoro phases or clears a plain timer. */
    private String finishTimerIfDue() {
        SharedPreferences prefs = timerPrefs(this);
        if (!prefs.getBoolean("timer_running", false)) return null;
        long end = prefs.getLong("timer_end", 0);
        if (end <= 0 || SystemClock.elapsedRealtime() < end) return null;
        if (prefs.getBoolean("pomodoro_active", false)) {
            boolean wasBreak = "break".equals(prefs.getString("pomodoro_phase", ""));
            int cycle = prefs.getInt("pomodoro_cycle", 1);
            String nextPhase = wasBreak ? "focus" : "break";
            if (wasBreak) cycle++;
            long nextMs = wasBreak ? 25 * 60000L : 5 * 60000L;
            long now = SystemClock.elapsedRealtime();
            prefs.edit()
                    .putString("pomodoro_phase", nextPhase)
                    .putInt("pomodoro_cycle", cycle)
                    .putLong("timer_end", now + nextMs)
                    .putLong("timer_remaining", nextMs)
                    .putBoolean("timer_running", true)
                    .apply();
            try {
                Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (vibrator != null) {
                    vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0, 180, 100, 180}, -1));
                }
            } catch (RuntimeException ignored) { }
            android.widget.Toast.makeText(this,
                    wasBreak ? "Break over — back to focus" : "Focus done — take a break",
                    android.widget.Toast.LENGTH_LONG).show();
            return timerLabel(this);
        }
        prefs.edit().putLong("timer_end", 0).putLong("timer_remaining", 0)
                .putBoolean("timer_running", false).apply();
        try {
            Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vibrator != null) {
                vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0, 250, 120, 250}, -1));
            }
        } catch (RuntimeException ignored) { }
        android.widget.Toast.makeText(this, "Timer done", android.widget.Toast.LENGTH_LONG).show();
        return timerLabel(this);
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
        connected = true;
        serviceConnected = true;
        handler.removeCallbacks(refreshLoop);
        handler.post(refreshLoop);
        notices.clear();
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) remember(sbn);
            }
        } catch (RuntimeException ignored) { }
        registerMediaListener();
        publish();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || getPackageName().equals(sbn.getPackageName())) return;
        remember(sbn);
        publish();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn != null) notices.remove(sbn.getKey());
        publish();
    }

    @Override
    public void onListenerDisconnected() {
        instance = null;
        replyAction = null;
        latestNoticeKey = null;
        connected = false;
        serviceConnected = false;
        handler.removeCallbacks(refreshLoop);
        unregisterMediaListener();
        notices.clear();
        latest = Snapshot.empty();
        sendUpdate();
        super.onListenerDisconnected();
    }

    private void remember(StatusBarNotification sbn) {
        Notification notification = sbn.getNotification();
        Bundle extras = notification == null ? null : notification.extras;
        if (extras == null) return;
        String title = clean(extras.getCharSequence(Notification.EXTRA_TITLE));
        String detail = clean(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        if (TextUtils.isEmpty(detail)) detail = clean(extras.getCharSequence(Notification.EXTRA_TEXT));
        if (TextUtils.isEmpty(detail)) detail = clean(extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT));
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(detail)) return;
        Notification.Action reply = null;
        if (notification != null && notification.actions != null) {
            for (Notification.Action candidate : notification.actions) {
                if (candidate != null && candidate.actionIntent != null
                        && candidate.getRemoteInputs() != null
                        && candidate.getRemoteInputs().length > 0) {
                    reply = candidate;
                    break;
                }
            }
        }
        notices.remove(sbn.getKey());
        notices.put(sbn.getKey(), new Notice(title, detail, sbn.getPackageName(), sbn.getKey(), reply));
        while (notices.size() > 40) {
            String oldest = notices.keySet().iterator().next();
            notices.remove(oldest);
        }
    }

    private String clean(CharSequence text) {
        if (text == null) return "";
        String value = text.toString().trim().replace('\n', ' ');
        return value.length() > 96 ? value.substring(0, 93) + "…" : value;
    }

    private void registerMediaListener() {
        mediaSessionManager = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
        if (mediaSessionManager == null || mediaListenerRegistered) return;
        try {
            mediaSessionManager.addOnActiveSessionsChangedListener(
                    mediaListener, new ComponentName(this, DynamicIslandService.class), handler);
            mediaListenerRegistered = true;
        } catch (RuntimeException ignored) { }
    }

    private void updateControllerCallbacks(List<MediaController> controllers) {
        List<MediaController> active = controllers == null ? new ArrayList<>() : controllers;
        for (MediaController controller : new ArrayList<>(mediaCallbacks.keySet())) {
            if (!active.contains(controller)) {
                try { controller.unregisterCallback(mediaCallbacks.remove(controller)); }
                catch (RuntimeException ignored) { }
            }
        }
        for (MediaController controller : active) {
            if (mediaCallbacks.containsKey(controller)) continue;
            MediaController.Callback callback = new MediaController.Callback() {
                @Override public void onPlaybackStateChanged(PlaybackState state) { publish(); }
                @Override public void onMetadataChanged(MediaMetadata metadata) { publish(); }
            };
            try {
                controller.registerCallback(callback, handler);
                mediaCallbacks.put(controller, callback);
            } catch (RuntimeException ignored) { }
        }
    }

    private void unregisterMediaListener() {
        if (mediaSessionManager != null && mediaListenerRegistered) {
            try { mediaSessionManager.removeOnActiveSessionsChangedListener(mediaListener); }
            catch (RuntimeException ignored) { }
        }
        for (Map.Entry<MediaController, MediaController.Callback> entry : mediaCallbacks.entrySet()) {
            try { entry.getKey().unregisterCallback(entry.getValue()); } catch (RuntimeException ignored) { }
        }
        mediaCallbacks.clear();
        mediaListenerRegistered = false;
    }

    private void publish() {
        MediaInfo media = findMedia();
        Notice notice = null;
        for (Notice item : notices.values()) notice = item;
        latestNoticeKey = notice == null ? null : notice.key;
        replyAction = notice == null ? null : notice.replyAction;
        finishTimerIfDue();
        String timerText = timerLabel(this);
        String pomoText = pomodoroLabel(this);
        java.util.List<String> customLabels = new ArrayList<>();
        if (media.customActions != null) {
            for (PlaybackState.CustomAction action : media.customActions) {
                if (action != null && action.getName() != null) {
                    customLabels.add(action.getName().toString());
                }
            }
        }
        Snapshot next = new Snapshot(
                media.title, media.detail, media.packageName, media.playing, media.albumArt,
                notice == null ? "" : notice.title,
                notice == null ? "" : notice.detail,
                notice == null ? "" : notice.packageName,
                notices.size(),
                notice != null && notice.replyAction != null,
                timerText,
                timerRunning(this),
                pomoText,
                media.seekFraction,
                customLabels);
        if (next.sameAs(latest)) return; // polling must not spam broadcasts
        latest = next;
        sendUpdate();
    }

    private MediaInfo findMedia() {
        if (mediaSessionManager == null) {
            activeController = null;
            return MediaInfo.empty();
        }
        try {
            List<MediaController> sessions = mediaSessionManager.getActiveSessions(
                    new ComponentName(this, DynamicIslandService.class));
            for (MediaController controller : sessions) {
                PlaybackState playback = controller.getPlaybackState();
                if (playback == null) continue;
                int state = playback.getState();
                boolean playing = state == PlaybackState.STATE_PLAYING;
                if (!playing && state != PlaybackState.STATE_PAUSED
                        && state != PlaybackState.STATE_BUFFERING
                        && state != PlaybackState.STATE_CONNECTING) continue;
                MediaMetadata metadata = controller.getMetadata();
                if (metadata == null) continue;
                String title = clean(metadata.getText(MediaMetadata.METADATA_KEY_TITLE));
                if (TextUtils.isEmpty(title)) {
                    CharSequence description = controller.getPackageName();
                    title = clean(description);
                }
                if (TextUtils.isEmpty(title)) continue;
                String artist = clean(metadata.getText(MediaMetadata.METADATA_KEY_ARTIST));
                if (TextUtils.isEmpty(artist)) artist = clean(metadata.getText(MediaMetadata.METADATA_KEY_ALBUM));
                Bitmap art = albumArt(metadata, title + "|" + artist + "|" + controller.getPackageName());
                activeController = controller;
                long duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
                activeDurationMs = duration;
                java.util.List<PlaybackState.CustomAction> customs = playback.getCustomActions();
                activeCustomActions = customs == null ? new ArrayList<>() : customs;
                float fraction = duration > 0 && playback.getPosition() >= 0
                        ? Math.max(0f, Math.min(1f, playback.getPosition() / (float) duration))
                        : -1f;
                return new MediaInfo(title, artist, controller.getPackageName(), playing, art,
                        fraction, customs);
            }
        } catch (RuntimeException ignored) { }
        activeController = null;
        activeDurationMs = 0;
        activeCustomActions = new ArrayList<>();
        return MediaInfo.empty();
    }

    /** Decodes album art once per track; polls reuse the cached bitmap. */
    private Bitmap albumArt(MediaMetadata metadata, String key) {
        if (key.equals(artKey)) return artCache;
        Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (art == null) {
            String uri = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
            if (TextUtils.isEmpty(uri)) uri = metadata.getString(MediaMetadata.METADATA_KEY_ART_URI);
            if (!TextUtils.isEmpty(uri)) {
                try (InputStream in = getContentResolver().openInputStream(Uri.parse(uri))) {
                    if (in != null) art = BitmapFactory.decodeStream(in);
                } catch (RuntimeException | java.io.IOException ignored) { }
            }
        }
        if (art != null && (art.getWidth() > 256 || art.getHeight() > 256)) {
            try { art = Bitmap.createScaledBitmap(art, 256, 256, true); }
            catch (RuntimeException ignored) { }
        }
        artKey = key;
        artCache = art;
        return art;
    }

    private void sendUpdate() {
        sendBroadcast(new android.content.Intent(ACTION_UPDATED).setPackage(getPackageName()));
    }

    public static final class Snapshot {
        public final String musicTitle;
        public final String musicDetail;
        public final String musicPackage;
        public final boolean musicPlaying;
        public final Bitmap musicArt;
        public final String notificationTitle;
        public final String notificationDetail;
        public final String notificationPackage;
        public final int notificationCount;
        public final boolean notificationCanReply;
        public final String timerLabel;
        public final boolean timerRunning;
        public final String pomodoroLabel;
        public final float seekFraction;
        public final java.util.List<String> customActionLabels;

        Snapshot(String musicTitle, String musicDetail, String musicPackage, boolean musicPlaying, Bitmap musicArt,
                 String notificationTitle, String notificationDetail, String notificationPackage, int notificationCount,
                 boolean notificationCanReply, String timerLabel, boolean timerRunning,
                 String pomodoroLabel, float seekFraction, java.util.List<String> customActionLabels) {
            this.musicTitle = musicTitle;
            this.musicDetail = musicDetail;
            this.musicPackage = musicPackage;
            this.musicPlaying = musicPlaying;
            this.musicArt = musicArt;
            this.notificationTitle = notificationTitle;
            this.notificationDetail = notificationDetail;
            this.notificationPackage = notificationPackage;
            this.notificationCount = notificationCount;
            this.notificationCanReply = notificationCanReply;
            this.timerLabel = timerLabel;
            this.timerRunning = timerRunning;
            this.pomodoroLabel = pomodoroLabel;
            this.seekFraction = seekFraction;
            this.customActionLabels = customActionLabels;
        }

        static Snapshot empty() {
            return new Snapshot("", "", null, false, null, "", "", null, 0, false, "", false, "", -1f, new ArrayList<>());
        }

        boolean sameAs(Snapshot other) {
            return other != null
                    && TextUtils.equals(musicTitle, other.musicTitle)
                    && TextUtils.equals(musicDetail, other.musicDetail)
                    && TextUtils.equals(musicPackage, other.musicPackage)
                    && musicPlaying == other.musicPlaying
                    && musicArt == other.musicArt
                    && TextUtils.equals(notificationTitle, other.notificationTitle)
                    && TextUtils.equals(notificationDetail, other.notificationDetail)
                    && TextUtils.equals(notificationPackage, other.notificationPackage)
                    && notificationCount == other.notificationCount
                    && notificationCanReply == other.notificationCanReply
                    && TextUtils.equals(timerLabel, other.timerLabel)
                    && timerRunning == other.timerRunning
                    && TextUtils.equals(pomodoroLabel, other.pomodoroLabel)
                    && seekFraction == other.seekFraction
                    && customActionLabels.equals(other.customActionLabels);
        }
    }

    private static final class Notice {
        final String title;
        final String detail;
        final String packageName;
        final String key;
        final Notification.Action replyAction;

        Notice(String title, String detail, String packageName, String key,
               Notification.Action replyAction) {
            this.title = title;
            this.detail = detail;
            this.packageName = packageName;
            this.key = key;
            this.replyAction = replyAction;
        }
    }

    private static final class MediaInfo {
        final String title;
        final String detail;
        final String packageName;
        final boolean playing;
        final Bitmap albumArt;
        final float seekFraction;
        final java.util.List<PlaybackState.CustomAction> customActions;

        MediaInfo(String title, String detail, String packageName, boolean playing, Bitmap albumArt,
                  float seekFraction, java.util.List<PlaybackState.CustomAction> customActions) {
            this.title = title;
            this.detail = detail;
            this.packageName = packageName;
            this.playing = playing;
            this.albumArt = albumArt;
            this.seekFraction = seekFraction;
            this.customActions = customActions;
        }

        static MediaInfo empty() {
            return new MediaInfo("", "", null, false, null, -1f, new ArrayList<>());
        }
    }
}
