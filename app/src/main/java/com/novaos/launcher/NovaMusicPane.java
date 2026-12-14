package com.novaos.launcher;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Nova Music (lite, Meld-style):   
 * searches YouTube Music, plays matching audio in-window on a best-effort
 * basis (YouTube stream extraction breaks whenever Google changes it; the
 * fallback opens the track in YouTube Music), and plays on-device songs.
 */
final class NovaMusicPane extends NovaToolPane {
    static final int REQUEST_MUSIC = 7210;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final String WEB_KEY = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WZGdHA8wo";
    private static final String ANDROID_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";
    private static final String UA_ANDROID =
            "com.google.android.youtube/19.09.37 (Linux; U; Android 13) gzip";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final EditText queryInput;
    private final TextView status;
    private final LinearLayout list;
    private final TextView playPause;
    private final TextView nowPlaying;
    private final LinearLayout playerBar;
    private int searchGen;
    private boolean lastFetchOk;
    private String lastQuery = "";
    private boolean localMode;

    private MediaPlayer player;
    private String failedVideoId;
    private android.media.session.MediaSession mediaSession;
    private final java.util.Map<String, String> streamCache = new java.util.HashMap<>();
    private String currentTitle = "";
    private final List<Track> queue = new ArrayList<>();
    private int queueIndex = -1;

    private static final class Track {
        String title;
        String subtitle;
        String videoId;   // YouTube only
        Uri localUri;     // on-device only
    }

    NovaMusicPane(Context context) {
        super(context);

        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(12), dp(10), dp(12), dp(10));
        addView(page, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout toolbar = row();
        queryInput = new EditText(context);
        queryInput.setSingleLine(true);
        queryInput.setHint("Search songs");
        queryInput.setTextColor(NovaTheme.TEXT);
        queryInput.setHintTextColor(NovaTheme.DIM);
        queryInput.setTextSize(14f);
        queryInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        queryInput.setBackground(cell(12));
        queryInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        toolbar.addView(queryInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = deskButton("Search", true);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        goLp.leftMargin = dp(8);
        toolbar.addView(go, goLp);
        page.addView(toolbar);
        go.setOnClickListener(v -> search());
        queryInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                search();
                return true;
            }
            return false;
        });

        LinearLayout tabs = row();
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        tabsLp.topMargin = dp(8);
        page.addView(tabs, tabsLp);
        TextView ytTab = deskButton("YouTube", true);
        TextView localTab = deskButton("On device", false);
        LinearLayout.LayoutParams ytLp = new LinearLayout.LayoutParams(0, -1, 1f);
        ytLp.rightMargin = dp(4);
        tabs.addView(ytTab, ytLp);
        LinearLayout.LayoutParams localLp = new LinearLayout.LayoutParams(0, -1, 1f);
        localLp.leftMargin = dp(4);
        tabs.addView(localTab, localLp);
        ytTab.setOnClickListener(v -> {
            localMode = false;
            restyleTabs(ytTab, localTab);
            String q = queryInput.getText().toString().trim();
            if (!q.isEmpty()) search();
        });
        localTab.setOnClickListener(v -> {
            localMode = true;
            restyleTabs(localTab, ytTab);
            loadLocal();
        });

        status = text("YouTube Music search. Tap a song to play it here.", 11f, NovaTheme.DIM);
        status.setPadding(dp(4), dp(8), dp(4), dp(4));
        page.addView(status);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(2), 0, dp(10));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        playerBar = new LinearLayout(context);
        playerBar.setOrientation(LinearLayout.HORIZONTAL);
        playerBar.setGravity(Gravity.CENTER_VERTICAL);
        playerBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        playerBar.setBackground(cell(14));
        playerBar.setVisibility(GONE);
        nowPlaying = text("", 12.5f, NovaTheme.TEXT);
        nowPlaying.setTypeface(NovaType.strong());
        nowPlaying.setSingleLine(true);
        nowPlaying.setEllipsize(TextUtils.TruncateAt.END);
        playerBar.addView(nowPlaying, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        playPause = deskButton("Pause", true);
        playPause.setOnClickListener(v -> togglePlay());
        playerBar.addView(playPause, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        page.addView(playerBar);

        mediaSession = new android.media.session.MediaSession(context, "NovaMusic");
        mediaSession.setCallback(new android.media.session.MediaSession.Callback() {
            @Override public void onPlay() {
                if (player != null && !player.isPlaying()) {
                    try { player.start(); } catch (RuntimeException ignored) { }
                    playPause.setText("Pause");
                    publishSession(true);
                } else if (player == null && queueIndex >= 0) {
                    playAt(queueIndex);
                }
            }
            @Override public void onPause() {
                if (player != null && player.isPlaying()) {
                    try { player.pause(); } catch (RuntimeException ignored) { }
                    playPause.setText("Play");
                    publishSession(false);
                }
            }
            @Override public void onSkipToNext() {
                if (queueIndex + 1 < queue.size()) playAt(queueIndex + 1);
            }
            @Override public void onSkipToPrevious() {
                if (queueIndex > 0) playAt(queueIndex - 1);
            }
            @Override public void onStop() {
                stopPlayer();
                playPause.setText("Play");
                publishSession(false);
            }
        });
        mediaSession.setFlags(android.media.session.MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | android.media.session.MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
    }

    private void publishSession(boolean playing) {
        if (mediaSession == null) return;
        try {
            String artist = "";
            if (queueIndex >= 0 && queueIndex < queue.size()) {
                String sub = queue.get(queueIndex).subtitle;
                if (sub != null) {
                    int cut = sub.indexOf(" \u00b7 ");
                    artist = cut > 0 ? sub.substring(0, cut) : sub;
                }
            }
            long duration = 0;
            long position = 0;
            try {
                if (player != null) {
                    duration = Math.max(0, player.getDuration());
                    position = Math.max(0, player.getCurrentPosition());
                }
            } catch (RuntimeException ignored) { }
            android.media.MediaMetadata.Builder meta = new android.media.MediaMetadata.Builder()
                    .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, currentTitle)
                    .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, artist);
            if (duration > 0) {
                meta.putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, duration);
            }
            mediaSession.setMetadata(meta.build());
            mediaSession.setPlaybackState(new android.media.session.PlaybackState.Builder()
                    .setActions(android.media.session.PlaybackState.ACTION_PLAY
                            | android.media.session.PlaybackState.ACTION_PAUSE
                            | android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT
                            | android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS
                            | android.media.session.PlaybackState.ACTION_STOP)
                    .setState(playing ? android.media.session.PlaybackState.STATE_PLAYING
                                    : android.media.session.PlaybackState.STATE_PAUSED,
                            position, playing ? 1f : 0f,
                            android.os.SystemClock.uptimeMillis())
                    .build());
            mediaSession.setActive(true);
        } catch (RuntimeException ignored) { }
    }

    private void restyleTabs(TextView active, TextView inactive) {
        active.setBackground(accent(10));
        active.setTextColor(NovaTheme.BG);
        inactive.setBackground(cell(10));
        inactive.setTextColor(NovaTheme.TEXT);
    }

    private void search() {
        String query = queryInput.getText().toString().trim();
        if (query.isEmpty()) return;
        lastQuery = query;
        final int gen = ++searchGen;
        status.setText("Searching\u2026");
        list.removeAllViews();
        IO.execute(() -> {
            List<Track> found = searchYouTube(query);
            main.post(() -> {
                if (gen == searchGen && isAttachedToWindow()) showTracks(found, false);
            });
        });
    }

    private void loadLocal() {
        if (context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            status.setText("Music access needed for on-device songs.");
            list.removeAllViews();
            TextView grant = deskButton("Grant music access", true);
            grant.setOnClickListener(v -> requestMusicPermission());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
            lp.topMargin = dp(10);
            list.addView(grant, lp);
            return;
        }
        status.setText("Loading songs\u2026");
        final int gen = ++searchGen;
        IO.execute(() -> {
            List<Track> found = queryLocal();
            main.post(() -> {
                if (gen == searchGen && isAttachedToWindow()) showTracks(found, true);
            });
        });
    }

    void onMusicPermission(boolean granted) {
        if (localMode) loadLocal();
    }

    private void requestMusicPermission() {
        if (context instanceof Activity) {
            ((Activity) context).requestPermissions(
                    new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQUEST_MUSIC);
        } else {
            toast("Open Music from the NOVA window to grant access");
        }
    }

    private List<Track> queryLocal() {
        List<Track> out = new ArrayList<>();
        try (Cursor c = context.getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
                        MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION},
                MediaStore.Audio.Media.DURATION + ">0",
                null, MediaStore.Audio.Media.TITLE + " ASC")) {
            if (c == null) return out;
            int iId = c.getColumnIndex(MediaStore.Audio.Media._ID);
            int iTitle = c.getColumnIndex(MediaStore.Audio.Media.TITLE);
            int iArtist = c.getColumnIndex(MediaStore.Audio.Media.ARTIST);
            int iDur = c.getColumnIndex(MediaStore.Audio.Media.DURATION);
            while (c.moveToNext() && out.size() < 200) {
                Track t = new Track();
                long id = iId >= 0 ? c.getLong(iId) : -1;
                if (id < 0) continue;
                t.localUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                t.title = iTitle >= 0 ? c.getString(iTitle) : "Unknown";
                String artist = iArtist >= 0 ? c.getString(iArtist) : null;
                long dur = iDur >= 0 && !c.isNull(iDur) ? c.getLong(iDur) : 0;
                t.subtitle = (artist == null || artist.isEmpty() ? "" : artist + " · ")
                        + formatDuration(dur);
                out.add(t);
            }
        } catch (RuntimeException ignored) { }
        return out;
    }

    private static String formatDuration(long ms) {
        long sec = ms / 1000;
        return String.format(Locale.US, "%d:%02d", sec / 60, sec % 60);
    }

    private void showTracks(List<Track> tracks, boolean local) {
        list.removeAllViews();
        queue.clear();
        queue.addAll(tracks);
        queueIndex = -1;
        if (tracks.isEmpty()) {
            status.setText(local ? "No songs found on this device."
                    : lastFetchOk ? "No results for \u201c" + lastQuery + "\u201d"
                            : "No connection \u2014 check your network");
            return;
        }
        status.setText(local ? tracks.size() + " songs on this device"
                : tracks.size() + " songs · YouTube Music");
        for (int i = 0; i < tracks.size(); i++) {
            final int index = i;
            Track track = tracks.get(i);
            LinearLayout rowItem = new LinearLayout(context);
            rowItem.setOrientation(LinearLayout.HORIZONTAL);
            rowItem.setGravity(Gravity.CENTER_VERTICAL);
            rowItem.setPadding(dp(10), dp(8), dp(10), dp(8));
            rowItem.setBackground(cell(12));
            rowItem.setClickable(true);
            rowItem.setFocusable(true);
            TextView tile = text("\u266a", 16f, NovaTheme.ACCENT);
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(accentWash(10));
            rowItem.addView(tile, new LinearLayout.LayoutParams(dp(36), dp(36)));
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(10), 0, 0, 0);
            TextView title = text(track.title, 13.5f, NovaTheme.TEXT);
            title.setTypeface(NovaType.strong());
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(title);
            if (track.subtitle != null && !track.subtitle.isEmpty()) {
                TextView sub = text(track.subtitle, 11f, NovaTheme.DIM);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(0, dp(2), 0, 0);
                labels.addView(sub);
            }
            rowItem.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Motion.applyPressSoft(rowItem);
            rowItem.setOnClickListener(v -> playAt(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            list.addView(rowItem, lp);
        }
    }

    private void playAt(int index) {
        if (index < 0 || index >= queue.size()) return;
        queueIndex = index;
        Track track = queue.get(index);
        currentTitle = track.title;
        nowPlaying.setText(track.title);
        playerBar.setVisibility(VISIBLE);
        playPause.setText("Loading\u2026");
        stopPlayer();
        if (track.localUri != null) {
            startPlayer(() -> {
                try {
                    player.setDataSource(context, track.localUri);
                    player.prepareAsync();
                } catch (Exception e) {
                    onPlayError("Could not play that file");
                }
            });
            return;
        }
        IO.execute(() -> {
            String url = resolveStream(track.videoId);
            main.post(() -> {
                if (url == null) {
                    playerBar.setVisibility(GONE);
                    toast("Stream unavailable \u2014 opening in Spotify");
                    openSpotifySearch(track);
                    return;
                }
                startPlayer(() -> {
                    try {
                        player.setDataSource(url);
                        player.prepareAsync();
                    } catch (Exception e) {
                        playerBar.setVisibility(GONE);
                        toast("Stream unavailable \u2014 opening in Spotify");
                        openSpotifySearch(track);
                    }
                });
            });
        });
    }

    private void startPlayer(Runnable prepare) {
        player = new MediaPlayer();
        player.setOnPreparedListener(mp -> {
            mp.start();
            playPause.setText("Pause");
            publishSession(true);
        });
        player.setOnErrorListener((mp, what, extra) -> {
            onPlayError("Playback failed");
            return true;
        });
        player.setOnCompletionListener(mp -> {
            if (queueIndex + 1 < queue.size()) {
                playAt(queueIndex + 1);
            } else {
                playPause.setText("Play");
            }
        });
        prepare.run();
    }

    private void onPlayError(String message) {
        playPause.setText("Play");
        toast(message);
    }

    private void togglePlay() {
        if (player == null) {
            if (queueIndex >= 0) playAt(queueIndex);
            return;
        }
        try {
            if (player.isPlaying()) {
                player.pause();
                playPause.setText("Play");
                publishSession(false);
            } else {
                player.start();
                playPause.setText("Pause");
                publishSession(true);
            }
        } catch (RuntimeException ignored) { }
    }

    private void stopPlayer() {
        if (player != null) {
            try {
                player.release();
            } catch (RuntimeException ignored) { }
            player = null;
        }
    }

    /** Opens the track's search directly in the Spotify app when present. */
    private void openSpotifySearch(Track track) {
        String artist = "";
        if (track.subtitle != null) {
            int cut = track.subtitle.indexOf(" \u00b7 ");
            artist = cut > 0 ? track.subtitle.substring(0, cut) : track.subtitle;
        }
        String query = (track.title + " " + artist).trim();
        String encoded;
        try {
            encoded = java.net.URLEncoder.encode(query, "UTF-8");
        } catch (Exception e) {
            encoded = query;
        }
        String[] uris = {"spotify:search:" + encoded,
                "https://open.spotify.com/search/" + encoded};
        for (String uri : uris) {
            try {
                Intent direct = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
                direct.setPackage("com.spotify.music");
                direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(direct);
                return;
            } catch (RuntimeException ignored) { }
        }
        openYouTube(track.videoId);
    }

    private void openYouTube(String videoId) {
        Uri watch = Uri.parse("https://music.youtube.com/watch?v=" + videoId);
        String[] packages = {"com.google.android.apps.youtube.music",
                "com.google.android.youtube"};
        for (String pkg : packages) {
            try {
                Intent direct = new Intent(Intent.ACTION_VIEW, watch);
                direct.setPackage(pkg);
                direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(direct);
                return;
            } catch (RuntimeException ignored) { }
        }
        try {
            Intent view = new Intent(Intent.ACTION_VIEW, watch);
            view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(view);
        } catch (RuntimeException ignored) { }
    }

    // ---- YouTube Music innerTube (search + best-effort stream) ----

    private List<Track> searchYouTube(String query) {
        List<Track> out = new ArrayList<>();
        try {
            String body = "{\"context\":{\"client\":{\"clientName\":\"WEB_REMIX\","
                    + "\"clientVersion\":\"1.20241127.01.00\",\"hl\":\"en\",\"gl\":\"US\"}},"
                    + "\"query\":" + JSONObject.quote(query) + ","
                    + "\"params\":\"EgWKAQIIAWoKEAoQAxAAEAMQBC\"}";
            String json = post("https://music.youtube.com/youtubei/v1/search?key=" + WEB_KEY, body);
            lastFetchOk = json != null;
            if (json == null) return out;
            JSONObject root = new JSONObject(json);
            collectTracks(root, out);
        } catch (Exception ignored) { }
        return out;
    }

    private void collectTracks(Object node, List<Track> out) {
        if (out.size() >= 30) return;
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject nav = obj.optJSONObject("navigationEndpoint");
            JSONObject watch = nav == null ? null : nav.optJSONObject("watchEndpoint");
            if (watch != null && watch.has("videoId")) {
                String title = firstRunText(obj);
                if (title != null && !title.isEmpty()) {
                    Track t = new Track();
                    t.videoId = watch.optString("videoId");
                    t.title = title;
                    t.subtitle = flexSubtitle(obj);
                    out.add(t);
                    return;
                }
            }
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                collectTracks(obj.opt(keys.next()), out);
                if (out.size() >= 30) return;
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectTracks(arr.opt(i), out);
                if (out.size() >= 30) return;
            }
        }
    }

    private String firstRunText(JSONObject item) {
        JSONArray flex = item.optJSONArray("flexColumns");
        if (flex == null || flex.length() == 0) return null;
        JSONObject col = flex.optJSONObject(0);
        if (col == null) return null;
        JSONObject renderer = col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        if (renderer == null) return null;
        return runsText(renderer.optJSONObject("text"));
    }

    private String flexSubtitle(JSONObject item) {
        JSONArray flex = item.optJSONArray("flexColumns");
        if (flex == null || flex.length() < 2) return "";
        JSONObject col = flex.optJSONObject(1);
        if (col == null) return "";
        JSONObject renderer = col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        if (renderer == null) return "";
        String text = runsText(renderer.optJSONObject("text"));
        return text == null ? "" : text;
    }

    private String runsText(JSONObject textObject) {
        if (textObject == null) return null;
        JSONArray runs = textObject.optJSONArray("runs");
        if (runs == null) return null;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) out.append(run.optString("text", ""));
        }
        String text = out.toString().trim();
        return text.isEmpty() ? null : text;
    }

    /**
     * Optimized stream resolve (Meld-style strategy, leaner stack): try
     * innerTube clients that return direct audio URLs, prefer itag 140
     * (AAC, hardware-decoded on this class of phone), fall back to the
     * HLS manifest, cache results per video. No SABR/PO-token machinery.
     */
    private String resolveStream(String videoId) {
        synchronized (streamCache) {
            String cached = streamCache.get(videoId);
            if (cached != null) return cached;
        }
        String hls = null;
        String[][] clients = {
                {"ANDROID_VR", "1.65.10",
                        "\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\","
                                + "\"osName\":\"Android\",\"osVersion\":\"12L\","
                                + "\"androidSdkVersion\":32"},
                {"ANDROID", "19.09.37",
                        "\"deviceMake\":\"Google\",\"deviceModel\":\"Pixel 7\","
                                + "\"osName\":\"Android\",\"osVersion\":\"13\","
                                + "\"androidSdkVersion\":33"},
                {"TVHTML5", "7.20241113.16.00",
                        "\"deviceMake\":\"Samsung\",\"deviceModel\":\"SmartTV\","
                                + "\"osName\":\"Android TV\",\"osVersion\":\"12\","
                                + "\"androidSdkVersion\":32"},
                {"WEB_REMIX", "1.20241127.01.00",
                        "\"platform\":\"DESKTOP\""},
        };
        for (String[] client : clients) {
            String body = "{\"context\":{\"client\":{\"clientName\":\"" + client[0]
                    + "\",\"clientVersion\":\"" + client[1] + "\","
                    + client[2] + ",\"hl\":\"en\",\"gl\":\"US\"}},"
                    + "\"videoId\":" + JSONObject.quote(videoId) + ","
                    + "\"playbackContext\":{\"contentPlaybackContext\":{"
                    + "\"vis\":\"0\",\"referer\":\"https://music.youtube.com/\"}}}";
            String json = post("https://www.youtube.com/youtubei/v1/player?key="
                    + ANDROID_KEY, body, 8000);
            if (json == null) continue;
            try {
                JSONObject root = new JSONObject(json);
                JSONObject streaming = root.optJSONObject("streamingData");
                if (streaming == null) continue;
                if (hls == null) {
                    String manifest = streaming.optString("hlsManifestUrl", "");
                    if (!manifest.isEmpty()) hls = manifest;
                }
                String direct = pickDirectAudio(streaming);
                if (direct != null) {
                    synchronized (streamCache) {
                        if (streamCache.size() > 32) streamCache.clear();
                        streamCache.put(videoId, direct);
                    }
                    return direct;
                }
            } catch (Exception ignored) { }
        }
        return hls;
    }

    private String pickDirectAudio(JSONObject streaming) {
        JSONArray formats = streaming.optJSONArray("adaptiveFormats");
        if (formats == null) formats = streaming.optJSONArray("formats");
        if (formats == null) return null;
        String bestMp4 = null;
        long bestMp4Bitrate = -1;
        String bestAudio = null;
        long bestAudioBitrate = -1;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String mime = f.optString("mimeType", "");
            String url = f.optString("url", "");
            if (url.isEmpty() || !mime.startsWith("audio")) continue;
            if (f.optInt("itag", -1) == 140) return url;
            long bitrate = f.optLong("bitrate", 0);
            if (mime.startsWith("audio/mp4") && bitrate > bestMp4Bitrate) {
                bestMp4Bitrate = bitrate;
                bestMp4 = url;
            }
            if (bitrate > bestAudioBitrate) {
                bestAudioBitrate = bitrate;
                bestAudio = url;
            }
        }
        return bestMp4 != null ? bestMp4 : bestAudio;
    }

    private String post(String url, String body) {
        return post(url, body, 15000);
    }

    private String post(String url, String body, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent", UA_ANDROID);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            InputStream in = conn.getResponseCode() == 200 ? conn.getInputStream() : conn.getErrorStream();
            if (in == null) return null;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                int read;
                while ((read = reader.read(buf)) >= 0) sb.append(buf, 0, read);
                return sb.toString();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        searchGen++;
        if (mediaSession != null) {
            try {
                mediaSession.setActive(false);
                mediaSession.release();
            } catch (RuntimeException ignored) { }
            mediaSession = null;
        }
        stopPlayer();
        super.onDetachedFromWindow();
    }
}
