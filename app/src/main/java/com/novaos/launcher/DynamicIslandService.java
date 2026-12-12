package com.novaos.launcher;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.media.session.MediaSessionManager;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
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

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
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
        Snapshot next = new Snapshot(
                media.title, media.detail, media.packageName, media.playing, media.albumArt,
                notice == null ? "" : notice.title,
                notice == null ? "" : notice.detail,
                notice == null ? "" : notice.packageName,
                notices.size());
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
                return new MediaInfo(title, artist, controller.getPackageName(), playing, art);
            }
        } catch (RuntimeException ignored) { }
        activeController = null;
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

        Snapshot(String musicTitle, String musicDetail, String musicPackage, boolean musicPlaying, Bitmap musicArt,
                 String notificationTitle, String notificationDetail, String notificationPackage, int notificationCount) {
            this.musicTitle = musicTitle;
            this.musicDetail = musicDetail;
            this.musicPackage = musicPackage;
            this.musicPlaying = musicPlaying;
            this.musicArt = musicArt;
            this.notificationTitle = notificationTitle;
            this.notificationDetail = notificationDetail;
            this.notificationPackage = notificationPackage;
            this.notificationCount = notificationCount;
        }

        static Snapshot empty() {
            return new Snapshot("", "", null, false, null, "", "", null, 0);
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
                    && notificationCount == other.notificationCount;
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
        final Bitmap albumArt;

        MediaInfo(String title, String detail, String packageName, boolean playing, Bitmap albumArt) {
            this.title = title;
            this.detail = detail;
            this.packageName = packageName;
            this.playing = playing;
            this.albumArt = albumArt;
        }

        static MediaInfo empty() { return new MediaInfo("", "", null, false, null); }
    }
}
