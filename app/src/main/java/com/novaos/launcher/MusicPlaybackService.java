package com.novaos.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebView;

import java.util.List;

/** Keeps music playing after the Music pane closes. The pane hands its
 *  MediaPlayer / embed WebView / session over intact (same process); this
 *  foreground service keeps the process alive, hosts the embed WebView in a
 *  1x1 non-focusable window so page-visibility stays "visible", and owns
 *  transport from the notification. Reopening the pane adopts everything
 *  back. The visual surface is never focusable, so it cannot steal the
 *  IME binding from the app underneath. */
public final class MusicPlaybackService extends Service {
    static final String ACTION_TAKEOVER = "com.novaos.launcher.MUSIC_TAKEOVER";
    static final String ACTION_TOGGLE = "com.novaos.launcher.MUSIC_TOGGLE";
    static final String ACTION_STOP = "com.novaos.launcher.MUSIC_STOP";
    private static final String CHANNEL_ID = "nova_music";
    private static final int NOTIFICATION_ID = 9103;

    private static final String EMBED_TOGGLE_JS =
            "(function(){var v=document.querySelector('video'); if(!v) return 'none';"
                    + " if(v.paused){v.play(); return 'play';} v.pause(); return 'pause';})()";
    private static final String EMBED_PLAY_JS =
            "(function(){var v=document.querySelector('video'); if(v){v.play();}"
                    + "else{var b=document.querySelector('.ytp-play-button'); if(b)b.click();}})()";
    private static final String EMBED_PAUSE_JS =
            "(function(){var v=document.querySelector('video'); if(v){v.pause();}"
                    + "else{var b=document.querySelector('.ytp-play-button'); if(b)b.click();}})()";

    static MediaPlayer heldPlayer;
    static WebView heldEmbedView;
    static MediaSession heldSession;
    static boolean heldEmbedActive;
    static boolean heldPlaying;
    static String heldTitle = "";
    static String heldSubtitle = "";
    static int heldIndex = -1;
    static List<NovaMusicPane.Track> heldQueue;

    private static MusicPlaybackService instance;
    private WindowManager wm;

    static boolean hasActive() {
        return heldPlayer != null || heldEmbedView != null;
    }

    /** Releases everything held without touching a pane that may have adopted
     *  it back (fields are cleared first, so pane-owned refs stay valid). */
    static void clearHeldAndRelease() {
        MediaPlayer p = heldPlayer;
        WebView w = heldEmbedView;
        MediaSession s = heldSession;
        heldPlayer = null;
        heldEmbedView = null;
        heldSession = null;
        heldEmbedActive = false;
        heldPlaying = false;
        heldTitle = "";
        heldSubtitle = "";
        if (p != null) {
            try { p.release(); } catch (RuntimeException ignored) { }
        }
        if (s != null) {
            try { s.setActive(false); s.release(); } catch (RuntimeException ignored) { }
        }
        if (w != null) {
            if (instance != null && instance.wm != null) {
                try { instance.wm.removeView(w); } catch (RuntimeException ignored) { }
            }
            try { w.destroy(); } catch (RuntimeException ignored) { }
        }
        if (instance != null) {
            instance.stopForeground(true);
            instance.stopSelf();
        }
    }

    /** Hands held playback back to a freshly opened pane. The caller adopts
     *  the static refs into its own fields first; this only detaches the
     *  embed from the service window and stops the service. */
    static void releaseToPane() {
        WebView w = heldEmbedView;
        if (w != null && instance != null && instance.wm != null) {
            try { instance.wm.removeView(w); } catch (RuntimeException ignored) { }
        }
        heldPlayer = null;
        heldEmbedView = null;
        heldSession = null;
        heldEmbedActive = false;
        heldPlaying = false;
        if (instance != null) {
            instance.stopForeground(true);
            instance.stopSelf();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            clearHeldAndRelease();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(action)) {
            togglePlayback();
            return START_STICKY;
        }
        // TAKEOVER (or bare start with held playback)
        attachEmbedIfNeeded();
        ensureSession();
        updateSession(heldPlaying);
        Notification note = buildNotification(heldPlaying);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, note,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, note);
        }
        return START_STICKY;
    }

    private void attachEmbedIfNeeded() {
        if (heldEmbedView == null || wm == null) return;
        if (heldEmbedView.getParent() != null) return;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                android.graphics.PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        try {
            wm.addView(heldEmbedView, lp);
        } catch (RuntimeException ignored) { }
    }

    private void ensureSession() {
        if (heldSession != null) {
            heldSession.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { setPlaying(true); }
                @Override public void onPause() { setPlaying(false); }
                @Override public void onStop() { clearHeldAndRelease(); }
            });
            return;
        }
        heldSession = new MediaSession(this, "NovaMusic");
        heldSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { setPlaying(true); }
            @Override public void onPause() { setPlaying(false); }
            @Override public void onStop() { clearHeldAndRelease(); }
        });
        heldSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        heldSession.setActive(true);
    }

    private boolean isPlayingNow() {
        if (heldEmbedActive) return heldPlaying;
        if (heldPlayer != null) {
            try { return heldPlayer.isPlaying(); } catch (RuntimeException ignored) { }
        }
        return heldPlaying;
    }

    private void setPlaying(boolean play) {
        if (heldEmbedActive && heldEmbedView != null) {
            heldEmbedView.evaluateJavascript(play ? EMBED_PLAY_JS : EMBED_PAUSE_JS, null);
        } else if (heldPlayer != null) {
            try {
                if (play) heldPlayer.start(); else heldPlayer.pause();
            } catch (RuntimeException ignored) { }
        }
        heldPlaying = play;
        updateSession(play);
        refreshNotification(play);
    }

    private void togglePlayback() {
        if (heldEmbedActive && heldEmbedView != null) {
            heldEmbedView.evaluateJavascript(EMBED_TOGGLE_JS, value -> {
                boolean play = value != null && value.contains("play");
                heldPlaying = play;
                updateSession(play);
                refreshNotification(play);
            });
            return;
        }
        setPlaying(!isPlayingNow());
    }

    private void updateSession(boolean playing) {
        MediaSession session = heldSession;
        if (session == null) return;
        try {
            long duration = 0;
            long position = 0;
            if (heldPlayer != null && !heldEmbedActive) {
                try {
                    duration = Math.max(0, heldPlayer.getDuration());
                    position = Math.max(0, heldPlayer.getCurrentPosition());
                } catch (RuntimeException ignored) { }
            }
            android.media.MediaMetadata.Builder meta = new android.media.MediaMetadata.Builder()
                    .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,
                            heldTitle == null ? "" : heldTitle)
                    .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,
                            heldSubtitle == null ? "" : heldSubtitle);
            if (duration > 0) {
                meta.putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, duration);
            }
            session.setMetadata(meta.build());
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_STOP)
                    .setState(playing ? PlaybackState.STATE_PLAYING
                                    : PlaybackState.STATE_PAUSED,
                            position, playing ? 1f : 0f,
                            android.os.SystemClock.uptimeMillis())
                    .build());
            session.setActive(true);
        } catch (RuntimeException ignored) { }
    }

    private Notification buildNotification(boolean playing) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Music", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(channel);
        }
        Intent open = new Intent(this, NovaAppActivity.class);
        open.putExtra(NovaAppActivity.EXTRA_TOOL, "music");
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT);
        Intent toggleIntent = new Intent(this, MusicPlaybackService.class).setAction(ACTION_TOGGLE);
        PendingIntent togglePi = PendingIntent.getService(
                this, 1, toggleIntent, PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stopIntent = new Intent(this, MusicPlaybackService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(playing ? android.R.drawable.ic_media_pause
                        : android.R.drawable.ic_media_play)
                .setContentTitle(heldTitle == null || heldTitle.isEmpty()
                        ? "NOVA Music" : heldTitle)
                .setContentText(heldSubtitle == null ? "" : heldSubtitle)
                .setContentIntent(content)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(playing ? android.R.drawable.ic_media_pause
                                : android.R.drawable.ic_media_play,
                        playing ? "Pause" : "Play", togglePi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi)
                .build();
    }

    private void refreshNotification(boolean playing) {
        NotificationManager nm =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification(playing));
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
