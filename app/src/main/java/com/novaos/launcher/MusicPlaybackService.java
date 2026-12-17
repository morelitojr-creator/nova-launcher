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
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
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
    static final String ACTION_NEXT = "com.novaos.launcher.MUSIC_NEXT";
    static final String ACTION_PREV = "com.novaos.launcher.MUSIC_PREV";
    private static final String CHANNEL_ID = "nova_music";
    private static final int NOTIFICATION_ID = 9103;

    private static final String EMBED_TOGGLE_JS =
            "(function(){var v=document.querySelector('video'); if(!v) return 'none';"
                    + " if(v.paused){v.play(); return 'play';} v.pause(); return 'pause';})()";
    private static final String EMBED_PLAY_JS =
            "(function(){var v=document.querySelector('video');"
                    + "if(v){try{var p=v.play(); if(p&&p.catch)p.catch(function(){"
                    + "var b=document.querySelector('.ytp-play-button'); if(b)b.click();});}"
                    + "catch(e){var b2=document.querySelector('.ytp-play-button'); if(b2)b2.click();}}"
                    + "else{var b3=document.querySelector('.ytp-play-button'); if(b3)b3.click();}})()";
    private static final String EMBED_QUERY_JS =
            "(function(){var v=document.querySelector('video'); if(!v) return 'none';"
                    + "try{if(v.playbackRate!==__NOVA_SPEED__)v.playbackRate=__NOVA_SPEED__;}"
                    + "catch(e){}"
                    + "var id='',ti='',au=''; try{var mp=document.getElementById('movie_player');"
                    + " if(mp&&mp.getVideoData){var d=mp.getVideoData(); if(d){id=d.video_id||'';ti=d.title||'';au=d.author||'';}}}catch(e){}"
                    + " if(!id){var m=location.href.match(/[?&]v=([A-Za-z0-9_-]{11})/); if(m)id=m[1];}"
                    + " return (v.paused?'1':'0')+'|'+v.currentTime"
                    + "+'|'+(isFinite(v.duration)?v.duration:0)+'|'+id+'|'+encodeURIComponent(ti)"
                    + "+'|'+encodeURIComponent(au)+'|'+(v.ended?'1':'0');})()";
    private static final String EMBED_PAUSE_JS =
            "(function(){var v=document.querySelector('video'); if(v){v.pause();}"
                    + "else{var b=document.querySelector('.ytp-play-button'); if(b)b.click();}})()";

    static MediaPlayer heldPlayer;
    static WebView heldEmbedView;
    static android.view.WindowManager heldEmbedWM;
    static android.view.WindowManager.LayoutParams heldEmbedLp;
    static MediaSession heldSession;
    static android.graphics.Bitmap heldArt;
    static boolean heldEmbedActive;
    static boolean heldPlaying;
    static float heldSpeed = 1f;
    static String heldTitle = "";
    static String heldSubtitle = "";
    static int heldIndex = -1;
    static List<NovaMusicPane.Track> heldQueue;
    static String heldVideoId = "";
    static int heldRepeatMode = 0;
    static boolean heldShuffle = false;
    static long heldSyncAtMs = 0;

    private static MusicPlaybackService instance;
    private WindowManager wm;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean intentSynced;
    private long embedPosMs;
    private long embedDurMs;
    private long lastResumePosMs = -1;
    private boolean lastNotifiedPlaying;
    private boolean notifiedInit;
    private String pendingVideoId = "";
    private long pendingAtMs = 0;
    private String endedHandledFor = "";
    private String lastMismatchVid = "";
    private long lastMismatchSinceMs = 0;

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
        heldArt = null;
        heldEmbedWM = null;
        heldEmbedLp = null;
        heldEmbedActive = false;
        heldPlaying = false;
        heldTitle = "";
        heldSubtitle = "";
        heldVideoId = "";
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
            instance.stopEmbedTick();
            instance.stopForeground(true);
            instance.stopSelf();
        }
    }

    /** Hands held playback back to a freshly opened pane. The caller adopts
     *  the static refs into its own fields first; this only detaches the
     *  embed from the service window and stops the service. */
    static void releaseToPane() {
        // The embed keeps its own overlay window for its whole life; the
        // adopting pane re-sizes it over its placeholder. Never remove it.
        heldPlayer = null;
        heldEmbedView = null;
        heldSession = null;
        heldArt = null;
        heldEmbedWM = null;
        heldEmbedLp = null;
        heldEmbedActive = false;
        heldPlaying = false;
        if (instance != null) {
            instance.stopEmbedTick();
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
        if (ACTION_NEXT.equals(action)) {
            skipToNext();
            return START_STICKY;
        }
        if (ACTION_PREV.equals(action)) {
            skipToPrevious();
            return START_STICKY;
        }
        // TAKEOVER (or bare start with held playback)
        attachEmbedIfNeeded();
        ensureSession();
        updateSession(heldPlaying);
        pendingVideoId = "";
        endedHandledFor = "";
        lastMismatchVid = "";
        intentSynced = false;
        lastResumePosMs = -1;
        if (heldEmbedActive) startEmbedTick();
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
                @Override public void onSkipToNext() { skipToNext(); }
                @Override public void onSkipToPrevious() { skipToPrevious(); }
                @Override public void onSeekTo(long pos) { seekHeldTo(pos); }
            });
            return;
        }
        heldSession = new MediaSession(this, "NovaMusic");
        heldSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { setPlaying(true); }
            @Override public void onPause() { setPlaying(false); }
            @Override public void onStop() { clearHeldAndRelease(); }
            @Override public void onSkipToNext() { skipToNext(); }
            @Override public void onSkipToPrevious() { skipToPrevious(); }
            @Override public void onSeekTo(long pos) { seekHeldTo(pos); }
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

    /** Polls the embed's real state each second: Chromium pauses the
     *  <video> when the pane's window detaches/hides during takeover, so
     *  a playing-intent stream must be resumed, and the true paused
     *  state/position published to the session and notification. */
    private final Runnable embedTick = new Runnable() {
        @Override public void run() {
            if (!heldEmbedActive || heldEmbedView == null) return;
            String query = EMBED_QUERY_JS.replace("__NOVA_SPEED__",
                    String.valueOf(heldSpeed));
            heldEmbedView.evaluateJavascript(query, value -> {
                if (value == null || heldEmbedView == null) return;
                String result = value.replace("\"", "").trim();
                if (result.isEmpty() || "none".equals(result)) return;
                String[] parts = result.split("\\|", -1);
                boolean paused = parts.length > 0 && "1".equals(parts[0]);
                try {
                    embedPosMs = parts.length > 1
                            ? (long) (Double.parseDouble(parts[1]) * 1000) : 0;
                    embedDurMs = parts.length > 2
                            ? (long) (Double.parseDouble(parts[2]) * 1000) : 0;
                } catch (RuntimeException ignored) { }
                String vid = parts.length > 3 ? parts[3].trim() : "";
                String pTitle = parts.length > 4 ? dec(parts[4]) : "";
                String pAuthor = parts.length > 5 ? dec(parts[5]) : "";
                boolean ended = parts.length > 6 && "1".equals(parts[6]);
                long now = android.os.SystemClock.uptimeMillis();
                if (!pendingVideoId.isEmpty()) {
                    if (vid.equals(pendingVideoId)) {
                        pendingVideoId = "";
                        lastMismatchVid = "";
                    } else if (now - pendingAtMs > 15000) {
                        pendingVideoId = "";
                    }
                }
                if (pendingVideoId.isEmpty() && !vid.isEmpty()) {
                    if (ended && vid.equals(heldVideoId)) {
                        if (!vid.equals(endedHandledFor)) {
                            endedHandledFor = vid;
                            handleEndedInBackground();
                        }
                    } else if (!vid.equals(heldVideoId)) {
                        // Grace right after the pane synced a new track:
                        // the page may still be loading it.
                        if (now - heldSyncAtMs >= 4000) {
                            if (!vid.equals(lastMismatchVid)) {
                                lastMismatchVid = vid;
                                lastMismatchSinceMs = now;
                            } else if (now - lastMismatchSinceMs >= 1500) {
                                lastMismatchVid = "";
                                endedHandledFor = "";
                                adoptPageTrack(vid, pTitle, pAuthor, !paused);
                            }
                        }
                    } else {
                        lastMismatchVid = "";
                        if (!ended) endedHandledFor = "";
                    }
                }
                if (!intentSynced) {
                    intentSynced = true;
                    NovaMusicPane.dbg("bg embed sync paused=" + paused
                            + " t=" + embedPosMs / 1000);
                } else if (paused && heldPlaying && !ended && pendingVideoId.isEmpty()) {
                    if (embedPosMs != lastResumePosMs) {
                        lastResumePosMs = embedPosMs;
                        NovaMusicPane.dbg("bg embed paused t=" + embedPosMs / 1000
                                + ", resuming");
                    }
                    heldEmbedView.evaluateJavascript(EMBED_PLAY_JS, null);
                }
                boolean actual = !paused;
                updateSession(actual);
                if (!notifiedInit || actual != lastNotifiedPlaying) {
                    notifiedInit = true;
                    lastNotifiedPlaying = actual;
                    refreshNotification(actual);
                }
            });
            handler.postDelayed(this, 1000L);
        }
    };

    private static String dec(String s) {
        if (s == null) return "";
        try { return java.net.URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    /** Background counterpart of the pane's handleTrackEnded: the pane is
     *  detached here, so the service advances the held statics (which the
     *  island/notification read) and loads the next track itself. */
    private void handleEndedInBackground() {
        if (heldEmbedView == null) return;
        if (heldRepeatMode == 2) {
            heldEmbedView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');"
                            + " if(v){try{v.currentTime=0;}catch(e){} v.play();}})()", null);
            return;
        }
        if (heldQueue == null || heldQueue.isEmpty()) {
            heldPlaying = false;
            updateSession(false);
            refreshNotification(false);
            return;
        }
        int next = -1;
        if (heldShuffle && heldQueue.size() > 1) {
            next = (int) (Math.random() * heldQueue.size());
            if (next == heldIndex) next = (next + 1) % heldQueue.size();
        } else if (heldIndex + 1 < heldQueue.size()) {
            next = heldIndex + 1;
        } else if (heldRepeatMode == 1) {
            next = 0;
        }
        if (next < 0) {
            heldPlaying = false;
            updateSession(false);
            refreshNotification(false);
            return;
        }
        loadHeldTrack(next);
    }

    private void loadHeldTrack(int idx) {
        NovaMusicPane.Track t = heldQueue.get(idx);
        heldIndex = idx;
        heldTitle = t.title == null ? "" : t.title;
        heldSubtitle = t.subtitle == null ? "" : t.subtitle;
        heldVideoId = t.videoId == null ? "" : t.videoId;
        heldArt = null;
        heldPlaying = true;
        pendingVideoId = heldVideoId;
        pendingAtMs = android.os.SystemClock.uptimeMillis();
        if (heldEmbedView != null && t.videoId != null) {
            heldEmbedView.loadUrl("https://music.youtube.com/watch?v=" + t.videoId);
        }
        updateSession(true);
        refreshNotification(true);
        NovaMusicPane.dbg("bg advance -> " + heldTitle);
    }

    /** Seek from the island bar / lock screen while the pane may be detached. */
    private void seekHeldTo(long posMs) {
        if (posMs < 0) posMs = 0;
        if (heldEmbedActive && heldEmbedView != null) {
            embedPosMs = posMs;
            heldEmbedView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');"
                            + "if(v){try{v.currentTime=" + (posMs / 1000d) + ";}catch(e){}}})()", null);
        } else if (heldPlayer != null) {
            try { heldPlayer.seekTo((int) posMs); } catch (RuntimeException ignored) { }
        }
        updateSession(heldPlaying);
    }

    /** Skip from the notification / headset while the pane is detached.
     *  Only the embed queue can be advanced from here. */
    private void skipToNext() {
        if (!heldEmbedActive || heldEmbedView == null) return;
        if (heldQueue == null || heldQueue.isEmpty()) return;
        int next = -1;
        if (heldShuffle && heldQueue.size() > 1) {
            next = (int) (Math.random() * heldQueue.size());
            if (next == heldIndex) next = (next + 1) % heldQueue.size();
        } else if (heldIndex + 1 < heldQueue.size()) {
            next = heldIndex + 1;
        } else if (heldRepeatMode == 1) {
            next = 0;
        }
        if (next >= 0) loadHeldTrack(next);
    }

    private void skipToPrevious() {
        if (!heldEmbedActive || heldEmbedView == null) return;
        if (heldQueue == null || heldQueue.isEmpty()) return;
        int idx = embedPosMs > 3000 ? heldIndex : heldIndex - 1;
        if (idx < 0) idx = 0;
        loadHeldTrack(idx);
    }

    /** The page auto-advanced (YouTube autoplay) to a video our statics do
     *  not know: adopt what is actually playing so island/notification and
     *  a reopened pane show the heard song, not the previous one. */
    private void adoptPageTrack(String vid, String title, String author, boolean playing) {
        if (heldRepeatMode == 2 && heldVideoId != null && !heldVideoId.isEmpty()) {
            pendingVideoId = heldVideoId;
            pendingAtMs = android.os.SystemClock.uptimeMillis();
            if (heldEmbedView != null) {
                heldEmbedView.loadUrl("https://music.youtube.com/watch?v=" + heldVideoId);
            }
            NovaMusicPane.dbg("bg repeat-one reload " + heldVideoId);
            return;
        }
        if (heldShuffle && heldQueue != null && heldQueue.size() > 1) {
            int next = (int) (Math.random() * heldQueue.size());
            if (next == heldIndex) next = (next + 1) % heldQueue.size();
            loadHeldTrack(next);
            return;
        }
        int found = -1;
        if (heldQueue != null) {
            for (int i = 0; i < heldQueue.size(); i++) {
                if (vid.equals(heldQueue.get(i).videoId)) { found = i; break; }
            }
        }
        NovaMusicPane.Track t;
        if (found >= 0) {
            t = heldQueue.get(found);
            heldIndex = found;
        } else {
            t = new NovaMusicPane.Track();
            t.videoId = vid;
            t.title = title == null || title.isEmpty() ? vid : title;
            t.subtitle = author == null ? "" : author;
            if (heldQueue == null) heldQueue = new java.util.ArrayList<>();
            heldQueue.add(t);
            heldIndex = heldQueue.size() - 1;
        }
        heldTitle = t.title == null ? "" : t.title;
        heldSubtitle = t.subtitle == null ? "" : t.subtitle;
        heldVideoId = vid;
        heldArt = null;
        updateSession(playing);
        refreshNotification(playing);
        NovaMusicPane.dbg("bg page advance -> " + heldTitle);
    }

    private void startEmbedTick() {
        handler.removeCallbacks(embedTick);
        handler.post(embedTick);
    }

    private void stopEmbedTick() {
        handler.removeCallbacks(embedTick);
    }

    /** Same trim the pane applies (artistOf): "Artist \u2022 Title \u2022 3:43" -> "Artist". */
    private static String artistOfSubtitle(String subtitle) {
        if (subtitle == null) return "";
        int cut = subtitle.indexOf(" \u00b7 ");
        int cut2 = subtitle.indexOf(" \u2022 ");
        int use = cut < 0 ? cut2 : cut2 < 0 ? cut : Math.min(cut, cut2);
        String r = (use > 0 ? subtitle.substring(0, use) : subtitle).trim();
        while (!r.isEmpty() && (r.charAt(0) == '\u00b7' || r.charAt(0) == '\u2022')) {
            r = r.substring(1).trim();
        }
        if (r.matches("\\d+:\\d{2}(:\\d{2})?")) return "";
        return r;
    }

    private void updateSession(boolean playing) {
        MediaSession session = heldSession;
        if (session == null) return;
        try {
            long duration = 0;
            long position = 0;
            if (heldEmbedActive) {
                duration = embedDurMs;
                position = embedPosMs;
            } else if (heldPlayer != null) {
                try {
                    duration = Math.max(0, heldPlayer.getDuration());
                    position = Math.max(0, heldPlayer.getCurrentPosition());
                } catch (RuntimeException ignored) { }
            }
            android.media.MediaMetadata.Builder meta = new android.media.MediaMetadata.Builder()
                    .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,
                            heldTitle == null ? "" : heldTitle)
                    .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,
                            artistOfSubtitle(heldSubtitle));
            if (heldArt != null) {
                meta.putBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART, heldArt);
            }
            if (duration > 0) {
                meta.putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, duration);
            }
            session.setMetadata(meta.build());
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_STOP
                            | PlaybackState.ACTION_SKIP_TO_NEXT
                            | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                            | PlaybackState.ACTION_SEEK_TO)
                    .setState(playing ? PlaybackState.STATE_PLAYING
                                    : PlaybackState.STATE_PAUSED,
                            position, playing ? 1f : 0f,
                            android.os.SystemClock.elapsedRealtime())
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
        Intent nextIntent = new Intent(this, MusicPlaybackService.class).setAction(ACTION_NEXT);
        PendingIntent nextPi = PendingIntent.getService(
                this, 4, nextIntent, PendingIntent.FLAG_UPDATE_CURRENT);
        Intent prevIntent = new Intent(this, MusicPlaybackService.class).setAction(ACTION_PREV);
        PendingIntent prevPi = PendingIntent.getService(
                this, 3, prevIntent, PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(playing ? android.R.drawable.ic_media_pause
                        : android.R.drawable.ic_media_play)
                .setContentTitle(heldTitle == null || heldTitle.isEmpty()
                        ? "NOVA Music" : heldTitle)
                .setContentText(heldSubtitle == null ? "" : heldSubtitle)
                .setContentIntent(content)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (heldArt != null && !heldArt.isRecycled()) b.setLargeIcon(heldArt);
        boolean canSkip = heldEmbedActive && heldQueue != null && heldQueue.size() > 1;
        if (canSkip) {
            b.addAction(android.R.drawable.ic_media_previous, "Previous", prevPi);
        }
        b.addAction(playing ? android.R.drawable.ic_media_pause
                        : android.R.drawable.ic_media_play,
                playing ? "Pause" : "Play", togglePi);
        if (canSkip) {
            b.addAction(android.R.drawable.ic_media_next, "Next", nextPi);
        }
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi);
        if (canSkip && heldSession != null) {
            try {
                b.setStyle(new Notification.MediaStyle()
                        .setMediaSession(heldSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
            } catch (RuntimeException ignored) { }
        }
        return b.build();
    }

    private void refreshNotification(boolean playing) {
        NotificationManager nm =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification(playing));
    }

    @Override
    public void onDestroy() {
        stopEmbedTick();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
