package com.novaos.launcher;

import android.app.Notification;
import android.content.ComponentName;
import android.media.MediaMetadata;
import android.media.session.MediaSessionManager;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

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
    private final Map<MediaController, MediaController.Callback> mediaCallbacks = new LinkedHashMap<>();

    private final MediaSessionManager.OnActiveSessionsChangedListener mediaListener = controllers -> {
        updateControllerCallbacks(controllers);
        publish();
    };

    public static Snapshot snapshot() {
        return latest;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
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
        notices.remove(sbn.getKey());
        notices.put(sbn.getKey(), new Notice(title, detail, sbn.getPackageName()));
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
        latest = new Snapshot(
                media.title, media.detail, media.packageName, media.playing,
                notice == null ? "" : notice.title,
                notice == null ? "" : notice.detail,
                notice == null ? "" : notice.packageName,
                notices.size());
        sendUpdate();
    }

    private MediaInfo findMedia() {
        if (mediaSessionManager == null) return MediaInfo.empty();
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
                return new MediaInfo(title, artist, controller.getPackageName(), playing);
            }
        } catch (RuntimeException ignored) { }
        return MediaInfo.empty();
    }

    private void sendUpdate() {
        sendBroadcast(new android.content.Intent(ACTION_UPDATED).setPackage(getPackageName()));
    }

    public static final class Snapshot {
        public final String musicTitle;
        public final String musicDetail;
        public final String musicPackage;
        public final boolean musicPlaying;
        public final String notificationTitle;
        public final String notificationDetail;
        public final String notificationPackage;
        public final int notificationCount;

        Snapshot(String musicTitle, String musicDetail, String musicPackage, boolean musicPlaying,
                 String notificationTitle, String notificationDetail, String notificationPackage, int notificationCount) {
            this.musicTitle = musicTitle;
            this.musicDetail = musicDetail;
            this.musicPackage = musicPackage;
            this.musicPlaying = musicPlaying;
            this.notificationTitle = notificationTitle;
            this.notificationDetail = notificationDetail;
            this.notificationPackage = notificationPackage;
            this.notificationCount = notificationCount;
        }

        static Snapshot empty() {
            return new Snapshot("", "", null, false, "", "", null, 0);
        }
    }

    private static final class Notice {
        final String title;
        final String detail;
        final String packageName;

        Notice(String title, String detail, String packageName) {
            this.title = title;
            this.detail = detail;
            this.packageName = packageName;
        }
    }

    private static final class MediaInfo {
        final String title;
        final String detail;
        final String packageName;
        final boolean playing;

        MediaInfo(String title, String detail, String packageName, boolean playing) {
            this.title = title;
            this.detail = detail;
            this.packageName = packageName;
            this.playing = playing;
        }

        static MediaInfo empty() { return new MediaInfo("", "", null, false); }
    }
}
