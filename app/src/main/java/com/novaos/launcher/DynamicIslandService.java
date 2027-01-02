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
    private String selectedNoticeKey;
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
    // Anti-flicker: players briefly report BUFFERING (some report PAUSED right after
    // a seek) while still playing. Holding the last stable state for the same track
    // stops the island icon flipping note <-> pause bars during those transients.
    private String stableSessionKey = "";
    private boolean stablePlaying;
    private static volatile long lastSeekAtMs;
    private static volatile String lastSeekKey = "";
    private static volatile boolean lastSeekWasPlaying;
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
            // The NOVA battery-saver profile halves the polling rate; potato quarters it.
            long delay = Motion.potatoOn(DynamicIslandService.this) ? 12000L
                    : QuickControls.batterySaver(DynamicIslandService.this) ? 6000L : 3000L;
            handler.postDelayed(this, delay);
        }
    };

    public static boolean isConnected() { return serviceConnected; }

    /** Re-publishes the snapshot after a NOVA state change (e.g. Do-not-disturb). */
    static void refreshNow() {
        DynamicIslandService service = instance;
        if (service != null) service.handler.post(service::publish);
    }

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

    /** Re-resolves the active controller from live sessions before control dispatch. */
    private static MediaController resolveActiveController() {
        DynamicIslandService service = instance;
        if (service != null && isConnected()) {
            MediaController before = activeController;
            try { service.findMedia(); } catch (RuntimeException ignored) { }
            if (activeController == null && before != null) {
                activeController = before;
            }
        }
        return activeController;
    }

    /** Transport controls for the expanded island; false when no session is active. */
    public static boolean playPause() {
        MediaController controller = resolveActiveController();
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
        MediaController controller = resolveActiveController();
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

    /** Remembered notifications, newest first: {key, title, detail, package}. */
    public static java.util.List<String[]> noticeList() {
        java.util.List<String[]> out = new ArrayList<>();
        DynamicIslandService service = instance;
        if (service == null || QuickControls.dnd(service)) return out;
        try {
            for (Notice n : service.notices.values()) {
                out.add(0, new String[]{n.key, n.title, n.detail, n.packageName});
            }
        } catch (RuntimeException ignored) { }
        return out;
    }

    /** Removes one notification from the shade (and from the island's memory). */
    public static void dismissNotice(String key) {
        DynamicIslandService service = instance;
        if (service == null || key == null) return;
        try { service.cancelNotification(key); } catch (RuntimeException ignored) { }
        service.notices.remove(key);
        service.publish();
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

    /**
     * Moves the island's notification preview to the next/previous remembered
     * notification. Returns false when there is nothing to cycle between.
     */
    public static boolean cycleNotification(int delta) {
        DynamicIslandService service = instance;
        if (service == null || service.notices.size() < 2
                || QuickControls.dnd(service)) return false;
        // At the first/last notice in the swipe direction, refuse so the
        // caller falls through to cycling island tabs (no notification trap).
        java.util.List<String> currentKeys = new ArrayList<>(service.notices.keySet());
        int currentIndex = currentKeys.indexOf(service.selectedNoticeKey);
        if (currentIndex < 0) currentIndex = currentKeys.size() - 1;
        if (delta > 0 && currentIndex >= currentKeys.size() - 1) return false;
        if (delta < 0 && currentIndex <= 0) return false;
        service.handler.post(() -> {
            java.util.List<String> keys = new ArrayList<>(service.notices.keySet());
            if (keys.size() < 2) return;
            int index = keys.indexOf(service.selectedNoticeKey);
            if (index < 0) index = keys.size() - 1;
            int next = Math.floorMod(index + delta, keys.size());
            service.selectedNoticeKey = keys.get(next);
            service.publish();
        });
        return true;
    }

    /** Seeks the active session to a 0..1 fraction of its duration. */
    public static boolean seekToFraction(float fraction) {
        MediaController controller = resolveActiveController();
        if (controller == null || activeDurationMs <= 0) return false;
        float clamped = Math.max(0f, Math.min(1f, fraction));
        lastSeekAtMs = SystemClock.elapsedRealtime();
        lastSeekWasPlaying = latest.musicPlaying;
        lastSeekKey = (controller.getPackageName() == null ? "" : controller.getPackageName())
                + "|" + latest.musicTitle;
        try {
            controller.getTransportControls().seekTo((long) (clamped * activeDurationMs));
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Invokes one of the active session's custom actions (Like, Shuffle, ...) by index. */
    public static boolean invokeCustomAction(int index) {
        MediaController controller = resolveActiveController();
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
        MediaController controller = resolveActiveController();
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
        refreshNow();
    }

    public static void setTimer(Context context, long totalMs) {
        long now = System.currentTimeMillis();
        timerPrefs(context).edit()
                .putLong("timer_end", now + totalMs)
                .putLong("timer_remaining", totalMs)
                .putBoolean("timer_running", true)
                .apply();
        broadcastTimerChanged(context);
        IslandSignal.clock(context);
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
                .putLong("timer_end", System.currentTimeMillis() + remaining)
                .putBoolean("timer_running", true)
                .apply();
        broadcastTimerChanged(context);
        IslandSignal.clock(context);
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
            if (end > 0) return Math.max(0, end - System.currentTimeMillis());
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

    private static String formatCountdown(long ms) {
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
        if (end <= 0 || System.currentTimeMillis() < end) return null;
        if (prefs.getBoolean("pomodoro_active", false)) {
            boolean wasBreak = "break".equals(prefs.getString("pomodoro_phase", ""));
            int cycle = prefs.getInt("pomodoro_cycle", 1);
            String nextPhase = wasBreak ? "focus" : "break";
            if (wasBreak) cycle++;
            long nextMs = wasBreak ? 25 * 60000L : 5 * 60000L;
            long now = System.currentTimeMillis();
            prefs.edit()
                    .putString("pomodoro_phase", nextPhase)
                    .putInt("pomodoro_cycle", cycle)
                    .putLong("timer_end", now + nextMs)
                    .putLong("timer_remaining", nextMs)
                    .putBoolean("timer_running", true)
                    .apply();
            try {
                Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (vibrator != null && !QuickControls.dnd(this)) {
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
            if (vibrator != null && !QuickControls.dnd(this)) {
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
        selectedNoticeKey = null;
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
        StatsStore.addNotificationsFor(this, sbn.getPackageName(), System.currentTimeMillis());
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
        selectedNoticeKey = null;
        latest = Snapshot.empty();
        sendUpdate();
        super.onListenerDisconnected();
    }

    private void remember(StatusBarNotification sbn) {
        Notification notification = sbn.getNotification();
        Bundle extras = notification == null ? null : notification.extras;
        if (extras == null) return;
        // NOVA Do-not-disturb suppresses previews; alarms and calls stay.
        if (QuickControls.dnd(this) && !isCritical(notification)) return;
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
        selectedNoticeKey = sbn.getKey();
        while (notices.size() > 40) {
            String oldest = notices.keySet().iterator().next();
            notices.remove(oldest);
        }
    }

    private static boolean isCritical(Notification notification) {
        if (notification == null) return false;
        String category = notification.category;
        return Notification.CATEGORY_ALARM.equals(category)
                || Notification.CATEGORY_CALL.equals(category);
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

    private long lastPlayMs;
    private boolean wasPlaying;

    private void publish() {
        MediaInfo media = findMedia();
        ensureIslandLyrics(media);
        boolean quiet = QuickControls.dnd(this);
        Notice notice = null;
        if (!quiet) {
            if (selectedNoticeKey != null) notice = notices.get(selectedNoticeKey);
            if (notice == null) {
                for (Notice item : notices.values()) notice = item;
                selectedNoticeKey = notice == null ? null : notice.key;
            }
        }
        latestNoticeKey = notice == null ? null : notice.key;
        replyAction = notice == null ? null : notice.replyAction;
        finishTimerIfDue();
        String timerText = timerLabel(this);
        String pomoText = pomodoroLabel(this);
        boolean timerIsRunning = timerRunning(this);
        if (timerText.isEmpty() && pomoText.isEmpty() && FocusLock.active(this)) {
            // Focus lock-in in progress: the island timer kind carries its
            // remaining time (only when no real timer/pomodoro is running).
            timerText = formatCountdown(FocusLock.remainingMs(this));
            timerIsRunning = FocusLock.counting();
        }
        java.util.List<String> customLabels = new ArrayList<>();
        if (media.customActions != null) {
            for (PlaybackState.CustomAction action : media.customActions) {
                if (action != null && action.getName() != null) {
                    customLabels.add(action.getName().toString());
                }
            }
        }
        long nowMs = System.currentTimeMillis();
        if (media.playing && wasPlaying && lastPlayMs > 0) {
            long delta = Math.min(nowMs - lastPlayMs, 10000L);
            if (delta > 0) StatsStore.addMusicSec(this, nowMs, delta / 1000L);
        }
        wasPlaying = media.playing;
        lastPlayMs = media.playing ? nowMs : 0L;
        Snapshot next = new Snapshot(
                media.title, media.detail, media.packageName, media.playing, media.albumArt,
                notice == null ? "" : notice.title,
                notice == null ? "" : notice.detail,
                notice == null ? "" : notice.packageName,
                notice == null ? 0 : notices.size(),
                notice != null && notice.replyAction != null,
                timerText,
                timerIsRunning,
                pomoText,
                media.seekFraction,
                customLabels,
                media.meta, media.lyrics, media.positionMs, media.durationMs,
                media.prevLyrics, media.nextLyrics);
        if (next.sameAs(latest)) return; // polling must not spam broadcasts
        latest = next;
        sendUpdate();
    }

    private MediaInfo findMedia() {
        if (mediaSessionManager == null) {
            activeController = null;
            return MediaInfo.empty();
        }
        // Prefer a playing session over a paused one: with several players open the
        // first listed session is not always the live one, and picking a stale paused
        // session made the island flip between tracks/states.
        MediaController fallbackController = null;
        MediaMetadata fallbackMetadata = null;
        String fallbackTitle = "";
        String fallbackArtist = "";
        boolean fallbackPlaying = false;
        long fallbackDuration = 0;
        long fallbackPosition = -1;
        java.util.List<PlaybackState.CustomAction> fallbackCustoms = null;
        MediaController heldController = null;
        MediaMetadata heldMetadata = null;
        String heldTitle = "";
        String heldArtist = "";
        long heldDuration = 0;
        long heldPosition = -1;
        java.util.List<PlaybackState.CustomAction> heldCustoms = null;
        String heldSessionKey = null;
        try {
            List<MediaController> sessions = mediaSessionManager.getActiveSessions(
                    new ComponentName(this, DynamicIslandService.class));
            for (MediaController controller : sessions) {
                PlaybackState playback = controller.getPlaybackState();
                if (playback == null) continue;
                int state = playback.getState();
                if (state != PlaybackState.STATE_PLAYING && state != PlaybackState.STATE_PAUSED
                        && state != PlaybackState.STATE_BUFFERING
                        && state != PlaybackState.STATE_CONNECTING) continue;
                MediaMetadata metadata = controller.getMetadata();
                if (metadata == null) continue;
                String title = clean(metadata.getText(MediaMetadata.METADATA_KEY_TITLE));
                if (TextUtils.isEmpty(title)) {
                    title = clean(controller.getPackageName());
                }
                if (TextUtils.isEmpty(title)) continue;
                String artist = clean(metadata.getText(MediaMetadata.METADATA_KEY_ARTIST));
                if (TextUtils.isEmpty(artist)) artist = clean(metadata.getText(MediaMetadata.METADATA_KEY_ALBUM));
                long duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
                java.util.List<PlaybackState.CustomAction> customs = playback.getCustomActions();
                String sessionKey = controller.getPackageName() + "|" + title;
                boolean playing = resolvePlaying(state, playback, sessionKey);

                // getPosition() is frozen at the last update time; roll it forward.
                long position = playback.getPosition();
                if (position >= 0 && playback.getPlaybackSpeed() > 0) {
                    long since = SystemClock.elapsedRealtime() - playback.getLastPositionUpdateTime();
                    if (since > 0 && since < 30000) position += (long) (since * playback.getPlaybackSpeed());
                }
                if (position < 0) position = -1;
                if (duration > 0 && position > duration) position = duration;

                if (playing) {
                    // A session with a different track key is the new track:
                    // adopt it right away instead of waiting for the old
                    // session to stop, so the island does not show the
                    // previous song while the next one plays.
                    if (stableSessionKey == null || !sessionKey.equals(stableSessionKey)) {
                        chooseController(controller, duration, customs, sessionKey, true);
                        return buildInfo(controller, metadata, title, artist, true,
                                duration, position, customs);
                    }
                    // Same track as the stable one: hold it while scanning
                    // for a track change. Adopt a newer controller
                    // instance for the same track so control dispatch
                    // reaches the live session.
                    if (heldSessionKey == null || heldController != controller) {
                        heldSessionKey = sessionKey;
                        heldController = controller;
                        heldMetadata = metadata;
                        heldTitle = title;
                        heldArtist = artist;
                        heldDuration = duration;
                        heldPosition = position;
                        heldCustoms = customs;
                    }
                }
                if (fallbackController == null) {
                    fallbackController = controller;
                    fallbackMetadata = metadata;
                    fallbackTitle = title;
                    fallbackArtist = artist;
                    fallbackPlaying = playing;
                    fallbackDuration = duration;
                    fallbackPosition = position;
                    fallbackCustoms = customs;
                }
            }
        } catch (RuntimeException ignored) { }
        if (heldController != null) {
            chooseController(heldController, heldDuration, heldCustoms,
                    heldSessionKey, true);
            return buildInfo(heldController, heldMetadata, heldTitle, heldArtist,
                    true, heldDuration, heldPosition, heldCustoms);
        }
        if (fallbackController != null) {
            chooseController(fallbackController, fallbackDuration, fallbackCustoms,
                    fallbackController.getPackageName() + "|" + fallbackTitle, fallbackPlaying);
            return buildInfo(fallbackController, fallbackMetadata, fallbackTitle, fallbackArtist,
                    fallbackPlaying, fallbackDuration, fallbackPosition, fallbackCustoms);
        }
        activeController = null;
        activeDurationMs = 0;
        activeCustomActions = new ArrayList<>();
        return MediaInfo.empty();
    }

    private MediaInfo buildInfo(MediaController controller, MediaMetadata metadata,
                                String title, String artist, boolean playing,
                                long duration, long position,
                                java.util.List<PlaybackState.CustomAction> customs) {
        Bitmap art = albumArt(metadata, title + "|" + artist + "|" + controller.getPackageName());
        float fraction = duration > 0 && position >= 0
                ? Math.max(0f, Math.min(1f, position / (float) duration))
                : -1f;
        String[] lyr = trackLyrics(metadata, title, artist, position);
        return new MediaInfo(title, artist, controller.getPackageName(), playing, art,
                fraction, customs, trackMeta(metadata),
                lyr[1], lyr[0], lyr[2], position, duration);
    }

    /**
     * Players briefly report BUFFERING after a seek/track change (a few report PAUSED
     * for a moment right after our own seek) while still playing. Holding the last
     * stable state through those transients stops the island icon flicking between
     * the music note and the pause bars.
     */
    private boolean resolvePlaying(int state, PlaybackState playback, String sessionKey) {
        if (state == PlaybackState.STATE_PLAYING) return true;
        if (state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_CONNECTING) {
            if (sessionKey.equals(stableSessionKey)) return stablePlaying;
            return playback != null && playback.getPlaybackSpeed() > 0;
        }
        if (stablePlaying && lastSeekWasPlaying && sessionKey.equals(lastSeekKey)
                && SystemClock.elapsedRealtime() - lastSeekAtMs < 2500) {
            return true;
        }
        return false;
    }

    private void chooseController(MediaController controller, long duration,
                                  java.util.List<PlaybackState.CustomAction> customs,
                                  String sessionKey, boolean playing) {
        activeController = controller;
        activeDurationMs = duration;
        activeCustomActions = customs == null ? new ArrayList<>() : customs;
        stableSessionKey = sessionKey;
        stablePlaying = playing;
    }

    /** "Album · year · genre" for the expanded island's second line, whichever exist. */
    private String trackMeta(MediaMetadata metadata) {
        StringBuilder sb = new StringBuilder();
        appendMeta(sb, clean(metadata.getText(MediaMetadata.METADATA_KEY_ALBUM)));
        String date = clean(metadata.getText(MediaMetadata.METADATA_KEY_DATE));
        if (date.length() >= 4 && Character.isDigit(date.charAt(0))
                && Character.isDigit(date.charAt(3))) {
            appendMeta(sb, date.substring(0, 4));
        }
        appendMeta(sb, clean(metadata.getText(MediaMetadata.METADATA_KEY_GENRE)));
        return sb.toString();
    }

    private void appendMeta(StringBuilder sb, String value) {
        if (TextUtils.isEmpty(value)) return;
        if (sb.length() > 0) sb.append(" · ");
        sb.append(value);
    }

    /**
     * The line to show under the title in the expanded island: the pane's synced
     * lyric line at the current position when it has one, else the first line the
     * player published itself (lyrics key, then display description/subtitle);
     * the island falls back to album meta when empty.
     */
    /** Returns {previous, current, next} lyric lines ("" when unknown). */
    private String[] trackLyrics(MediaMetadata metadata, String title, String artist,
                                 long positionMs) {
        java.util.List<String> lines = NovaMusicPane.islandLyricLines;
        java.util.List<Long> times = NovaMusicPane.islandLyricTimes;
        // times.get(0) < 0 means unsynced lyrics (pane shows the whole block);
        // there is no "current" line, so fall through to the player's own text.
        if (lines != null && !lines.isEmpty() && times != null && !times.isEmpty()
                && times.get(0) >= 0
                && NovaMusicPane.lyricCacheKey(title, artist)
                        .equals(NovaMusicPane.islandLyricKey)) {
            int idx = -1;
            for (int i = 0; i < times.size(); i++) {
                long t = times.get(i);
                if (t < 0) { idx = i; continue; }
                if (t <= positionMs) idx = i; else break;
            }
            if (idx >= 0 && idx < lines.size()) {
                String line = lines.get(idx);
                if (line != null && !line.isEmpty()) {
                    String prev = idx > 0 ? truncLyric(lines.get(idx - 1)) : "";
                    String next = idx + 1 < lines.size() ? truncLyric(lines.get(idx + 1)) : "";
                    return new String[]{prev, truncLyric(line), next};
                }
            }
        }
        String[] keys = {"android.media.metadata.LYRICS", "lyrics",
                MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION,
                MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE};
        for (String key : keys) {
            CharSequence raw = metadata.getText(key);
            if (raw == null) continue;
            String value = raw.toString().trim();
            if (value.isEmpty()) continue;
            int nl = value.indexOf('\n');
            if (nl >= 0) value = value.substring(0, nl).trim();
            if (value.isEmpty()) continue;
            return new String[]{"", truncLyric(value), ""};
        }
        return new String[]{"", "", ""};
    }

    private String truncLyric(String line) {
        if (line == null) return "";
        return line.length() > 90 ? line.substring(0, 87) + "\u2026" : line;
    }

    /** The pane only publishes its lyric lines while it is attached, so the
     *  island loads the pane's offline cache for the current track (once) and
     *  republishes when it lands. */
    private void ensureIslandLyrics(MediaInfo media) {
        if (media == null || TextUtils.isEmpty(media.title)) return;
        final String key = NovaMusicPane.lyricCacheKey(media.title, media.detail);
        if (key.equals(NovaMusicPane.islandLyricKey)) {
            lyricWantedKey = key;
            return;
        }
        if (key.equals(lyricWantedKey)) return;
        lyricWantedKey = key;
        final String title = media.title;
        final String artist = media.detail;
        LYRIC_IO.execute(() -> {
            NovaMusicPane.LyricData data = NovaMusicPane.readLyricCache(this, title, artist);
            if (data == null) {
                data = NovaMusicPane.fetchLyricsFromNetwork(title, artist);
                if (data != null && !data.lines.isEmpty()) {
                    NovaMusicPane.writeLyricCache(this, title, artist, data.times, data.lines);
                    NovaMusicPane.dbg("island lyrics fetched title=" + title
                            + " lines=" + data.lines.size());
                }
            }
            if (data == null || data.lines.isEmpty()) return;
            final NovaMusicPane.LyricData ready = data;
            handler.post(() -> {
                if (!key.equals(lyricWantedKey)) return; // track changed meanwhile
                NovaMusicPane.islandLyricLines = new ArrayList<>(ready.lines);
                NovaMusicPane.islandLyricTimes = new ArrayList<>(ready.times);
                NovaMusicPane.islandLyricKey = key;
                NovaMusicPane.dbg("island lyrics from cache title=" + title
                        + " lines=" + ready.lines.size());
                publish();
            });
        });
    }

    private String lyricWantedKey = "";
    private static final java.util.concurrent.ExecutorService LYRIC_IO =
            java.util.concurrent.Executors.newSingleThreadExecutor();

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
        public final String musicMeta;
        public final String musicLyrics;
        public final long musicPositionMs;
        public final long musicDurationMs;
        public final String musicPrevLyrics;
        public final String musicNextLyrics;

        Snapshot(String musicTitle, String musicDetail, String musicPackage, boolean musicPlaying, Bitmap musicArt,
                 String notificationTitle, String notificationDetail, String notificationPackage, int notificationCount,
                 boolean notificationCanReply, String timerLabel, boolean timerRunning,
                 String pomodoroLabel, float seekFraction, java.util.List<String> customActionLabels,
                 String musicMeta, String musicLyrics, long musicPositionMs, long musicDurationMs,
                 String musicPrevLyrics, String musicNextLyrics) {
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
            this.musicMeta = musicMeta;
            this.musicLyrics = musicLyrics;
            this.musicPositionMs = musicPositionMs;
            this.musicDurationMs = musicDurationMs;
            this.musicPrevLyrics = musicPrevLyrics;
            this.musicNextLyrics = musicNextLyrics;
        }

        static Snapshot empty() {
            return new Snapshot("", "", null, false, null, "", "", null, 0, false, "", false, "", -1f, new ArrayList<>(), "", "", -1, -1, "", "");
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
                    && customActionLabels.equals(other.customActionLabels)
                    && TextUtils.equals(musicMeta, other.musicMeta)
                    && TextUtils.equals(musicLyrics, other.musicLyrics)
                    && musicPositionMs == other.musicPositionMs
                    && musicDurationMs == other.musicDurationMs
                    && TextUtils.equals(musicPrevLyrics, other.musicPrevLyrics)
                    && TextUtils.equals(musicNextLyrics, other.musicNextLyrics);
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
        final String meta;
        final String lyrics;
        final String prevLyrics;
        final String nextLyrics;
        final long positionMs;
        final long durationMs;

        MediaInfo(String title, String detail, String packageName, boolean playing, Bitmap albumArt,
                  float seekFraction, java.util.List<PlaybackState.CustomAction> customActions,
                  String meta, String lyrics, String prevLyrics, String nextLyrics,
                  long positionMs, long durationMs) {
            this.title = title;
            this.detail = detail;
            this.packageName = packageName;
            this.playing = playing;
            this.albumArt = albumArt;
            this.seekFraction = seekFraction;
            this.customActions = customActions;
            this.meta = meta;
            this.lyrics = lyrics;
            this.prevLyrics = prevLyrics;
            this.nextLyrics = nextLyrics;
            this.positionMs = positionMs;
            this.durationMs = durationMs;
        }

        static MediaInfo empty() {
            return new MediaInfo("", "", null, false, null, -1f, new ArrayList<>(), "", "", "", "", -1, -1);
        }
    }
}
