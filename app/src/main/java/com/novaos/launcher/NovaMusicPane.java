package com.novaos.launcher;

import android.animation.ValueAnimator;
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
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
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
import java.util.regex.Pattern;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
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
    private android.widget.SeekBar seekBar;
    private boolean seekDragging;
    private final java.util.List<View> rowViews = new java.util.ArrayList<>();
    private boolean likedMode;
    private boolean libraryMode;
    private int sourceTabIndex;
    private final TextView[] tabBtns = new TextView[5];
    private String currentSource = "NOVA Music";
    private boolean feedMode;
    private final java.util.List<Track> similarTracks = new java.util.ArrayList<>();
    private final java.util.Map<String, Integer> playCounts = new java.util.HashMap<>();
    private final java.util.Map<String, Track> countTracks = new java.util.HashMap<>();
    private final java.util.List<Playlist> playlists = new java.util.ArrayList<>();
    private LinearLayout searchHistBox;
    private final java.util.List<String> searchHistory = new ArrayList<>();
    private FrameLayout actionSheet;
    private LinearLayout actionSheetBox;
    private FrameLayout playlistSheet;
    private FrameLayout plArtBox;
    private TextView plTitleView;
    private TextView plSubView;
    private TextView plHeadTitle;
    private LinearLayout plList;
    private TextView plShuffleBtn;
    private TextView plSortView;
    private LinearLayout plFilterRow;
    private EditText plFilterInput;
    private java.util.List<Track> plTracks = new ArrayList<>();
    private java.util.List<Track> plDisplayTracks = new ArrayList<>();
    private Playlist plCurrent;
    private boolean plAuto;
    private String plName = "";
    private int plSortMode;
    private FrameLayout createDialog;
    private EditText createInput;
    private java.util.function.Consumer<String> createCallback;
    private Track pendingAddTrack;
    private FrameLayout pickerSheet;
    private LinearLayout pickerList;
    private TextView npSourceName;
    private TextView npLyricPreview;
    private android.widget.ImageView npThumb;
    private TextView npAddBtn;
    private TextView npSheetMenuBtn;
    private TextView miniLikeBtn;
    private View miniRing;
    private TextView miniGlyph;
    private String artistSheetName = "";
    private LinearLayout pageRoot;
    private android.widget.ImageView miniArt;
    private TextView barShuffleBtn;
    private TextView barRepeatBtn;
    private LinearLayout.LayoutParams embedHostPageLp;
    private FrameLayout nowSheet;
    private LinearLayout sheetContent;
    private android.widget.ImageView sheetArtBg;
    private TextView npCloseBtn;
    private TextView npQueueBtn;
    private TextView npLyricsBtn;
    private TextView npRadioBtn;
    private TextView npVideoBtn;
    private boolean canvasVideoMode;
    private android.webkit.WebView canvasView;
    private android.view.WindowManager canvasWM;
    private android.view.WindowManager.LayoutParams canvasLp;
    private String canvasVideoId = "";
    private boolean canvasSyncRegistered;
    private int canvasWinX = Integer.MIN_VALUE;
    private int canvasWinY;
    private int canvasWinW;
    private int canvasWinH;
    private android.content.BroadcastReceiver canvasScreenReceiver;
    private final android.view.ViewTreeObserver.OnGlobalLayoutListener canvasSyncListener =
            () -> syncCanvasWindow();
    private TextView miniArtist;
    private View miniProgressFill;
    private FrameLayout miniProgressTrack;
    private final java.util.List<TextView> rowTitles = new java.util.ArrayList<>();
    private FrameLayout artistSheet;
    private android.widget.ImageView artistHero;
    private TextView artistNameView;
    private LinearLayout artistList;
    private final java.util.List<Track> artistTracks = new java.util.ArrayList<>();
    private FrameLayout sheetEmbedSlot;
    private FrameLayout sheetSeekSlot;
    private FrameLayout sheetLyricsSlot;
    private android.widget.ImageView sheetArt;
    private TextView npTitle;
    private TextView npArtist;
    private TextView npCur;
    private TextView npDur;
    private TextView npPlayBtn;
    private TextView npShuffleBtn;
    private TextView npRepeatBtn;
    private TextView npSleepBtn;
    private TextView npLikeBtn;
    private LinearLayout sheetQueueList;
    private ScrollView sheetQueueScroll;
    private boolean sheetOpen;
    private boolean sheetLyricsShown;
    private boolean sheetQueueShown;
    private static final ExecutorService ART_IO = Executors.newFixedThreadPool(3);
    private static final android.util.LruCache<String, android.graphics.Bitmap> ART_CACHE =
            new android.util.LruCache<String, android.graphics.Bitmap>(
                    (int) (Runtime.getRuntime().maxMemory() / 1024 / 12)) {
                @Override protected int sizeOf(String key, android.graphics.Bitmap value) {
                    return value.getByteCount() / 1024;
                }
            };
    private boolean lastEmbedPlaying;
    private long lastEmbedPosMs;
    private long lastEmbedDurMs;
    private String feedSig = "";
    private String lyricsTriedFor;
    private android.view.WindowManager embedWM;
    private android.view.WindowManager.LayoutParams embedLp;
    private boolean embedSyncRegistered;
    private boolean embedWindowHeld;
    private int embedWinX = Integer.MIN_VALUE;
    private int embedWinY;
    private int embedWinW;
    private int embedWinH;
    private boolean embedWinTouchable;
    private final TextView nowPlaying;
    private final LinearLayout playerBar;
    private int searchGen;
    private boolean lastFetchOk;
    private String lastQuery = "";
    private boolean localMode;
    private boolean spotifyMode;
    private ScrollView lyricsScroll;
    private TextView lyricsView;
    private LinearLayout lyricsCol;
    private boolean lyricsSheet;
    private android.animation.ValueAnimator lyricScrollAnim;
    private LinearLayout.LayoutParams listScrollLp;
    private LinearLayout.LayoutParams lyricsLp;
    private final java.util.List<Long> lyricTimes = new ArrayList<>();
    private final java.util.List<String> lyricLines = new ArrayList<>();
    /** Synced lyric lines + timestamps shared with the dynamic island
     *  (same process) so the island can show the current line. */
    public static volatile java.util.List<String> islandLyricLines = new ArrayList<>();
    public static volatile java.util.List<Long> islandLyricTimes = new ArrayList<>();
    /** lyricCacheKey() of the track the island lines above belong to. */
    public static volatile String islandLyricKey = "";
    private int lyricHighlighted = -1;

    private MediaPlayer player;
    private TextView sleepBtn;
    private boolean shuffleMode;
    private int repeatMode;
    private int sleepIdx;
    private long sleepDeadlineMs;
    private float playSpeed = 1f;
    private Runnable sleepTimerTask;
    private TextView downloadBtn;
    private volatile boolean downloading;
    private volatile boolean downloadCancelled;
    private boolean lastResolveWasHls;
    private boolean newPipeTried;
    private String lastResolveSource = "";
    private String npHlsUrl;
    private String npDashUrl;
    private String lastDirectMime = "";
    private String failedVideoId;
    private android.media.session.MediaSession mediaSession;
    private android.media.session.MediaSession.Callback sessionCallback;
    private final java.util.Map<String, String> streamCache = new java.util.HashMap<>();
    private volatile String visitorData;
    private static volatile NovaMusicPane activePane;
    private static volatile boolean npInit;
    private static volatile boolean npInitFailed;
    private String currentTitle = "";
    private final List<Track> queue = new ArrayList<>();
    private int queueIndex = -1;

    static final class Track {
        String title;
        String subtitle;
        String videoId;   // YouTube only
        String spotifyId; // Spotify catalog only
        Uri localUri;     // on-device only
    }

    static final class Playlist {
        int id;
        String name = "";
        final java.util.List<Track> tracks = new java.util.ArrayList<>();
    }

    private static final class SheetAction {
        final String label;
        final Runnable run;
        SheetAction(String label, Runnable run) {
            this.label = label;
            this.run = run;
        }
    }

    NovaMusicPane(Context context) {
        super(context);
        activePane = this;
        loadPlayCounts();
        loadPlaylists();
        loadSearchHistory();

        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(10), dp(14), dp(10));
        page.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF1E4A33, 0xFF16261D, MUSIC_BG, MUSIC_BG}));
        pageRoot = page;
        addView(page, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout toolbar = row();
        queryInput = new EditText(context);
        queryInput.setSingleLine(true);
        queryInput.setHint("Search songs");
        queryInput.setTextColor(NovaTheme.TEXT);
        queryInput.setHintTextColor(NovaTheme.DIM);
        queryInput.setTextSize(14f);
        queryInput.setPadding(dp(16), dp(8), dp(18), dp(8));
        try {
            android.graphics.drawable.Drawable mag = context.getResources()
                    .getDrawable(R.drawable.ic_search, null).mutate();
            mag.setColorFilter(0xFFB3B3B3, android.graphics.PorterDuff.Mode.SRC_IN);
            mag.setBounds(0, 0, dp(20), dp(20));
            queryInput.setCompoundDrawables(mag, null, null, null);
            queryInput.setCompoundDrawablePadding(dp(10));
        } catch (RuntimeException ignored) { }
        {
            android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
            pill.setColor(0xFF2A2A2A);
            pill.setCornerRadius(dp(24));
            queryInput.setBackground(pill);
        }
        queryInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        toolbar.addView(queryInput, new LinearLayout.LayoutParams(0, dp(46), 1f));
        TextView go = deskButton("\u2192", true);
        go.setTextSize(20f);
        go.setPadding(0, 0, 0, 0);
        go.setContentDescription("Search");
        go.setBackground(ovalBg(MUSIC_GREEN));
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(dp(46), dp(42));
        goLp.leftMargin = dp(8);
        goLp.height = dp(46);
        toolbar.addView(go, goLp);
        Motion.applyPress(go);
        TextView globeBtn = text("\u25ce", 17f, NovaTheme.DIM);
        globeBtn.setGravity(Gravity.CENTER);
        globeBtn.setContentDescription("Source");
        globeBtn.setVisibility(GONE);
        LinearLayout.LayoutParams globeLp = new LinearLayout.LayoutParams(dp(40), dp(42));
        globeLp.leftMargin = dp(6);
        toolbar.addView(globeBtn, globeLp);
        globeBtn.setOnClickListener(v -> selectTab((sourceTabIndex + 1) % 5));
        page.addView(toolbar);
        go.setOnClickListener(v -> search());
        searchHistBox = new LinearLayout(context);
        searchHistBox.setOrientation(LinearLayout.VERTICAL);
        searchHistBox.setBackground(cell(16));
        searchHistBox.setPadding(dp(6), dp(6), dp(6), dp(6));
        searchHistBox.setVisibility(GONE);
        LinearLayout.LayoutParams histBoxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        histBoxLp.topMargin = dp(6);
        page.addView(searchHistBox, histBoxLp);
        queryInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && queryInput.getText().toString().trim().isEmpty()) {
                showSearchHistoryBox();
            } else if (!hasFocus) {
                searchHistBox.setVisibility(GONE);
            }
        });
        queryInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                if (s.toString().trim().isEmpty() && queryInput.hasFocus()) {
                    showSearchHistoryBox();
                } else {
                    searchHistBox.setVisibility(GONE);
                }
            }
        });
        queryInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                search();
                return true;
            }
            return false;
        });

        status = text("", 11f, NovaTheme.DIM);
        status.setPadding(dp(4), dp(8), dp(4), dp(4));
        setStatus("");

        TextView topMusic = text("Music", 26f, NovaTheme.TEXT);
        topMusic.setTypeface(NovaType.strong());
        topMusic.setPadding(dp(4), dp(10), dp(4), dp(4));
        topMusic.setVisibility(GONE);
        {
            int hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
            TextView greet = text(hr < 12 ? "Good morning" : hr < 18 ? "Good afternoon"
                    : "Good evening", 26f, NovaTheme.TEXT);
            greet.setTypeface(NovaType.strong());
            greet.setPadding(dp(2), dp(4), dp(2), dp(10));
            page.addView(greet, 0, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout chipRow = row();
            String[] chipNames = {"Music", "Liked", "Library", "Device"};
            final int[] chipTabs = {0, 2, 4, 1};
            chipViews = new TextView[4];
            for (int ci = 0; ci < 4; ci++) {
                final int tab = chipTabs[ci];
                TextView chip = text(chipNames[ci], 13f, NovaTheme.TEXT);
                chip.setTypeface(NovaType.strong());
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(16), 0, dp(16), 0);
                chip.setOnClickListener(v -> selectTab(tab));
                Motion.applyPressSoft(chip);
                chipViews[ci] = chip;
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
                if (ci > 0) clp.leftMargin = dp(8);
                chipRow.addView(chip, clp);
            }
            chipTabIds = chipTabs;
            page.addView(chipRow, 1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            restyleChips();
        }
        page.addView(topMusic, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        page.addView(status);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(2), 0, dp(10));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        listScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        page.addView(scroll, listScrollLp);

        lyricsScroll = new ScrollView(context);
        lyricsScroll.setVerticalScrollBarEnabled(false);
        lyricsView = text("", 15f, NovaTheme.TEXT);
        lyricsCol = new LinearLayout(context);
        lyricsCol.setOrientation(LinearLayout.VERTICAL);
        lyricsCol.setPadding(dp(14), dp(8), dp(14), dp(40));
        lyricsScroll.setVerticalFadingEdgeEnabled(true);
        lyricsScroll.setFadingEdgeLength(dp(16));
        lyricsScroll.addView(lyricsCol, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        lyricsScroll.setVisibility(GONE);
        lyricsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.9f);
        lyricsLp.topMargin = dp(8);
        page.addView(lyricsScroll, lyricsLp);

        playerBar = new LinearLayout(context);
        playerBar.setOrientation(LinearLayout.VERTICAL);
        playerBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        {
            android.graphics.drawable.GradientDrawable barBg = new android.graphics.drawable.GradientDrawable();
            barBg.setColor(0xFF2B2B2B);
            barBg.setCornerRadius(dp(10));
            playerBar.setBackground(barBg);
        }
        playerBar.setVisibility(GONE);
        playerBar.setOnClickListener(v -> expandSheet());
        LinearLayout topRow = row();
        nowPlaying = text("", 12.5f, NovaTheme.TEXT);
        nowPlaying.setTypeface(NovaType.strong());
        nowPlaying.setSingleLine(true);
        nowPlaying.setEllipsize(TextUtils.TruncateAt.END);
        FrameLayout miniArtWrap = new FrameLayout(context);
        miniArtWrap.setClickable(true);
        miniArtWrap.setOnClickListener(v -> togglePlay());
        miniArt = new android.widget.ImageView(context);
        miniArt.setBackground(accentWash(26));
        miniArt.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        miniArt.setContentDescription("Artwork");
        miniArt.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(6));
            }
        });
        miniArt.setClipToOutline(true);
        miniArtWrap.addView(miniArt, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        miniRing = new MiniRingView(context);
        miniRing.setVisibility(GONE);
        miniArtWrap.addView(miniRing, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        miniGlyph = text("", 15f, NovaTheme.TEXT);
        miniGlyph.setGravity(Gravity.CENTER);
        miniArtWrap.addView(miniGlyph, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        artLp.rightMargin = dp(10);
        topRow.addView(miniArtWrap, artLp);
        LinearLayout miniLabels = new LinearLayout(context);
        miniLabels.setOrientation(LinearLayout.VERTICAL);
        miniLabels.setPadding(dp(2), 0, dp(6), 0);
        miniLabels.addView(nowPlaying);
        miniArtist = text("", 11f, NovaTheme.DIM);
        miniArtist.setSingleLine(true);
        miniArtist.setEllipsize(TextUtils.TruncateAt.END);
        miniLabels.addView(miniArtist);
        topRow.addView(miniLabels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        playPause = new StateGlyphButton(context);
        playPause.setTextSize(17f);
        playPause.setTypeface(NovaType.strong());
        playPause.setGravity(Gravity.CENTER);
        playPause.setBackground(ovalBg(0xFFFFFFFF));
        playPause.setTextColor(0xFF000000);
        Motion.applyPressSoft(playPause);
        playPause.setText("Pause");
        playPause.setOnClickListener(v -> togglePlay());
        miniLikeBtn = deskButton("\u2661", false);
        miniLikeBtn.setBackground(null);
        miniLikeBtn.setTextSize(20f);
        miniLikeBtn.setContentDescription("Like");
        miniLikeBtn.setOnClickListener(v -> {
            Track ct = currentTrack();
            if (ct != null) toggleLike(ct);
            Motion.pop(miniLikeBtn, 0.8f, 0L, 180L);
            refreshTransportLabels();
        });
        LinearLayout.LayoutParams miniNextLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        miniNextLp.rightMargin = dp(8);
        topRow.addView(miniLikeBtn, miniNextLp);
        topRow.addView(playPause, new LinearLayout.LayoutParams(dp(42), dp(42)));
        playerBar.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        seekBar = new android.widget.SeekBar(context);
        seekBar.setMax(0);
        seekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        seekBar.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0x66FFFFFF));
        android.graphics.drawable.GradientDrawable seekThumb =
                new android.graphics.drawable.GradientDrawable();
        seekThumb.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        seekThumb.setSize(dp(14), dp(14));
        seekThumb.setColor(0xFFFFFFFF);
        seekBar.setThumb(seekThumb);
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seekLp.topMargin = dp(2);
        seekBar.setLayoutParams(seekLp);
        seekBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {
                seekDragging = true;
            }
            @Override public void onProgressChanged(android.widget.SeekBar sb, int progress,
                                                      boolean fromUser) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {
                seekDragging = false;
                seekToPosition(sb.getProgress());
            }
        });
        playerBar.addView(seekBar);
        seekBar.setVisibility(GONE);

        LinearLayout actionsRow = row();
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(32));
        actionsLp.topMargin = dp(6);
        playerBar.addView(actionsRow, actionsLp);
        actionsRow.setVisibility(GONE);
        miniProgressTrack = new FrameLayout(context);
        miniProgressTrack.setBackgroundColor(0x2EFFFFFF);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        progLp.topMargin = dp(8);
        progLp.height = dp(2);
        playerBar.addView(miniProgressTrack, progLp);
        miniProgressTrack.setVisibility(VISIBLE);
        miniProgressFill = new View(context);
        miniProgressFill.setBackgroundColor(MUSIC_GREEN);
        miniProgressTrack.addView(miniProgressFill, new FrameLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView radioBtn = deskButton("Radio", false);
        radioBtn.setOnClickListener(v -> startRadio());
        downloadBtn = deskButton("Download", false);
        downloadBtn.setOnClickListener(v -> downloadCurrent());
        TextView shuffleBtn = deskButton("Shuffle off", false);
        barShuffleBtn = shuffleBtn;
        shuffleBtn.setOnClickListener(v -> {
            shuffleMode = !shuffleMode;
            shuffleBtn.setText(shuffleMode ? "Shuffle on" : "Shuffle off");
            refreshTransportLabels();
        });
        TextView repeatBtn = deskButton("Repeat off", false);
        barRepeatBtn = repeatBtn;
        repeatBtn.setOnClickListener(v -> {
            repeatMode = (repeatMode + 1) % 3;
            repeatBtn.setText(repeatMode == 0 ? "Repeat off"
                    : repeatMode == 1 ? "Repeat all" : "Repeat one");
            refreshTransportLabels();
        });
        sleepBtn = deskButton("Sleep off", false);
        sleepBtn.setOnClickListener(v -> cycleSleep());
        TextView[] barButtons = {radioBtn, downloadBtn, shuffleBtn, repeatBtn, sleepBtn};
        for (int i = 0; i < barButtons.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            actionsRow.addView(barButtons[i], lp);
        }
        embedHost = new FrameLayout(context);
        embedHost.setVisibility(GONE);
        embedHost.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View view,
                                               android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(14));
            }
        });
        embedHost.setClipToOutline(true);
        embedHost.setBackground(cell(14));
        LinearLayout.LayoutParams embedLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(170));
        embedLp.topMargin = dp(8);
        page.addView(embedHost, embedLp);
        embedHostPageLp = embedLp;
        buildNowSheet();
        LinearLayout.LayoutParams playerBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        playerBarLp.topMargin = dp(8);
        playerBarLp.bottomMargin = dp(2);
        page.addView(playerBar, playerBarLp);
        LinearLayout bottomBar = row();
        bottomBar.setBackgroundColor(0xF2121212);
        bottomBar.setPadding(dp(14), dp(6), dp(14), dp(6));
        int[] navRes = {R.drawable.ic_home, R.drawable.ic_search, R.drawable.ic_library,
                R.drawable.ic_heart_filled};
        String[] navNames = {"Home", "Search", "Library", "Liked"};
        navIcons = new ImageView[4];
        navLabels = new TextView[4];
        for (int ni = 0; ni < 4; ni++) {
            final int which = ni;
            LinearLayout item = new LinearLayout(context);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            ImageView ic = new ImageView(context);
            ic.setImageResource(navRes[ni]);
            navIcons[ni] = ic;
            item.addView(ic, new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView lb = text(navNames[ni], 10f, 0xFFA7A7A7);
            lb.setGravity(Gravity.CENTER);
            lb.setPadding(0, dp(2), 0, 0);
            navLabels[ni] = lb;
            item.addView(lb);
            item.setContentDescription(navNames[ni]);
            Motion.applyPressSoft(item);
            item.setOnClickListener(v -> {
                if (which == 0) selectTab(0);
                else if (which == 2) selectTab(4);
                else if (which == 3) selectTab(2);
                else if (!queryInput.getText().toString().trim().isEmpty()) search();
                else {
                    queryInput.requestFocus();
                    try {
                        ((android.view.inputmethod.InputMethodManager) context
                                .getSystemService(Context.INPUT_METHOD_SERVICE))
                                .showSoftInput(queryInput, 0);
                    } catch (RuntimeException ignored) { }
                }
            });
            bottomBar.addView(item, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        LinearLayout.LayoutParams bottomBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        bottomBarLp.topMargin = dp(6);
        bottomBarLp.leftMargin = -dp(14);
        bottomBarLp.rightMargin = -dp(14);
        bottomBarLp.bottomMargin = -dp(10);
        page.addView(bottomBar, bottomBarLp);
        restyleChips();

        mediaSession = new android.media.session.MediaSession(context, "NovaMusic");
        sessionCallback = new android.media.session.MediaSession.Callback() {
            @Override public void onPlay() {
                if (embedActive && embedView != null) {
                    embedView.evaluateJavascript(EMBED_PLAY_JS, null);
                    lastEmbedPlaying = true;
                    playPause.setText("Pause");
                    publishSession(true);
                    return;
                }
                if (player != null && !player.isPlaying()) {
                    try { player.start(); } catch (RuntimeException ignored) { }
                    playPause.setText("Pause");
                    publishSession(true);
                } else if (player == null && queueIndex >= 0) {
                    playAt(queueIndex);
                }
            }
            @Override public void onPause() {
                if (embedActive && embedView != null) {
                    embedView.evaluateJavascript(EMBED_PAUSE_JS, null);
                    lastEmbedPlaying = false;
                    playPause.setText("Play");
                    publishSession(false);
                    return;
                }
                if (player != null && player.isPlaying()) {
                    try { player.pause(); } catch (RuntimeException ignored) { }
                    playPause.setText("Play");
                    publishSession(false);
                }
            }
            @Override public void onSkipToNext() {
                syncQueueToPlaying();
                if (queueIndex + 1 < queue.size()) playAt(queueIndex + 1);
            }
            @Override public void onSkipToPrevious() {
                syncQueueToPlaying();
                if (queueIndex > 0) playAt(queueIndex - 1);
            }
            @Override public void onSeekTo(long pos) {
                lastEmbedPosMs = pos;
                seekToPosition((int) pos);
            }
            @Override public void onStop() {
                stopPlayer();
                playPause.setText("Play");
                publishSession(false);
            }
        };
        mediaSession.setCallback(sessionCallback);
        mediaSession.setFlags(android.media.session.MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | android.media.session.MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        adoptHeldPlayback();
    sleepTimerTask = () -> {
        if (embedActive && embedView != null) {
            embedView.evaluateJavascript(EMBED_PAUSE_JS, null);
            playPause.setText("Play");
            publishSession(false);
        } else if (player != null && player.isPlaying()) {
            try { player.pause(); } catch (RuntimeException ignored) { }
            playPause.setText("Play");
            publishSession(false);
        }
        sleepIdx = 0;
        sleepDeadlineMs = 0;
        stopSleepFade();
        if (sleepBtn != null) sleepBtn.setText("Sleep off");
        refreshTransportLabels();
        toast("Sleep timer \u2014 paused");
    };
        if (!localMode && !spotifyMode && !likedMode && player == null && !embedActive
                && queue.isEmpty()) {
            showRecents();
        }
    }

    /** Adopts playback held by MusicPlaybackService back into this pane:
     *  called from the constructor and when the pane's window becomes
     *  visible again after a background transfer. */
    private void adoptHeldPlayback() {
        if (!MusicPlaybackService.hasActive()) return;
        if (embedView != null || player != null) return;
        if (mediaSession != null) {
            try { mediaSession.release(); } catch (RuntimeException ignored) { }
            mediaSession = null;
        }
        mediaSession = MusicPlaybackService.heldSession;
        if (mediaSession != null) mediaSession.setCallback(sessionCallback);
        player = MusicPlaybackService.heldPlayer;
        embedView = MusicPlaybackService.heldEmbedView;
        embedWM = MusicPlaybackService.heldEmbedWM;
        embedLp = MusicPlaybackService.heldEmbedLp;
        embedActive = MusicPlaybackService.heldEmbedActive;
        currentTitle = MusicPlaybackService.heldTitle;
        queueIndex = MusicPlaybackService.heldIndex;
        if (MusicPlaybackService.heldQueue != null) {
            List<Track> heldCopy = new ArrayList<>(MusicPlaybackService.heldQueue);
            queue.clear();
            queue.addAll(heldCopy);
            playQueue = heldCopy;
            playIndex = queueIndex;
            playingTrack = queueIndex >= 0 && queueIndex < heldCopy.size()
                    ? heldCopy.get(queueIndex) : null;
        }
        embedTrack = playingTrack;
        if (embedView != null) {
            // The adopted WebView still carries the previous pane's JS
            // bridge/client; that pane's embedActive is false after it
            // transferred playback, so 'ended' and page-finished events
            // were silently dropped. Rebind this pane's bridge/client.
            try {
                embedView.addJavascriptInterface(new EmbedBridge(), "NovaBg");
                embedView.setWebViewClient(new EmbedWebClient());
            } catch (RuntimeException ignored) { }
            embedReadyFor = playingTrack == null ? null : playingTrack.videoId;
        }
        boolean wasPlaying = MusicPlaybackService.heldPlaying;
        MusicPlaybackService.releaseToPane();
        if (embedView != null && embedHost != null) {
            embedHost.setVisibility(GONE);
            registerEmbedSync();
            embedHost.post(() -> syncEmbedWindow());
        }
        if ((currentTitle == null || currentTitle.isEmpty()) && currentTrack() != null
                && currentTrack().title != null) {
            currentTitle = currentTrack().title;
        }
        if (currentTitle != null && !currentTitle.isEmpty()) {
            nowPlaying.setText(currentTitle);
            if (miniArt != null && currentTrack() != null) {
                loadArtInto(miniArt, currentTrack(), false);
            }
            if (miniArtist != null && currentTrack() != null) {
                miniArtist.setText(artistOf(currentTrack()));
            }
            playerBar.setVisibility(VISIBLE);
            boolean playing = wasPlaying || embedActive
                    || (player != null && player.isPlaying());
            playPause.setText(playing ? "Pause" : "Play");
            publishSession(playing);
            fetchLyricsForCurrent();
            main.removeCallbacks(seekTick);
            main.post(seekTick);
            if (embedActive) {
                main.removeCallbacks(adSkipTick);
                main.post(adSkipTick);
            }
        }
        dbg("adopted held playback title=" + currentTitle);
    }

    // ---- now-playing sheet (Spotify/Meld style) ----

    private static final class MiniRingView extends android.view.View {
        private final android.graphics.Paint bgPaint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint arcPaint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float progress;

        MiniRingView(Context c) {
            super(c);
            float stroke = 2.5f * c.getResources().getDisplayMetrics().density;
            bgPaint.setStyle(android.graphics.Paint.Style.STROKE);
            bgPaint.setStrokeWidth(stroke);
            bgPaint.setColor(0x33FFFFFF);
            arcPaint.setStyle(android.graphics.Paint.Style.STROKE);
            arcPaint.setStrokeWidth(stroke);
            arcPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            arcPaint.setColor(MUSIC_GREEN);
        }

        void setProgress(float p) {
            float v = Math.max(0f, Math.min(1f, p));
            if (v != progress) {
                progress = v;
                invalidate();
            }
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            float inset = 2f + 1.25f * getResources().getDisplayMetrics().density;
            android.graphics.RectF r = new android.graphics.RectF(
                    inset, inset, getWidth() - inset, getHeight() - inset);
            canvas.drawArc(r, 0f, 360f, false, bgPaint);
            if (progress > 0f) {
                canvas.drawArc(r, -90f, 360f * progress, false, arcPaint);
            }
        }
    }

    /** Shows a play/pause glyph but still reports its state text
     *  ("Pause"/"Play"/"Loading\u2026"), which the rest of the pane reads. */
    private static final class StateGlyphButton extends TextView {
        private CharSequence state;

        StateGlyphButton(Context c) { super(c); }

        @Override
        public void setText(CharSequence text, BufferType type) {
            state = text;
            String t = text == null ? "" : text.toString();
            super.setText(t.startsWith("Pause") ? "\u2016"
                    : t.startsWith("Loading") ? "\u2026" : "\u25b6", type);
        }

        @Override
        public CharSequence getText() {
            return state == null ? super.getText() : state;
        }
    }

    private TextView circleBtn(String glyph, String desc, int sizeDp,
                               android.graphics.drawable.Drawable bg, int color, float textSize,
                               View.OnClickListener listener) {
        TextView v = text(glyph, textSize, color);
        v.setGravity(Gravity.CENTER);
        v.setBackground(bg);
        v.setContentDescription(desc);
        v.setOnClickListener(listener);
        if (!"Play or pause".equals(desc)) Motion.applyPressSoft(v);
        return v;
    }

    private void openSheetMenu() {
        final Track t = currentTrack();
        if (t == null) return;
        java.util.List<SheetAction> actions = new java.util.ArrayList<>();
        actions.add(new SheetAction("Add to playlist", () -> openPlaylistPicker(t)));
        if (t.localUri == null) {
            actions.add(new SheetAction("Download", () -> downloadTrack(t)));
        }
        actions.add(new SheetAction("Radio", () -> startRadio()));
        actions.add(new SheetAction(speedLabel(), () -> cycleSpeed()));
        actions.add(new SheetAction("Share card", () -> shareCurrentCard()));
        if (!lyricLines.isEmpty()) {
            actions.add(new SheetAction("Karaoke", () -> toggleKaraoke()));
        }
        String artist = artistOf(t);
        if (!artist.isEmpty()) {
            actions.add(new SheetAction("Go to artist", () -> openArtistSheet(artist)));
        }
        openActionSheet(t.title, actions);
    }

    private void shareCurrentTrack() {
        Track t = currentTrack();
        if (t == null) return;
        String url = "";
        if (t.videoId != null) url = "https://music.youtube.com/watch?v=" + t.videoId;
        else if (t.localUri != null) url = t.localUri.toString();
        if (url.isEmpty()) return;
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, url);
            Intent chooser = Intent.createChooser(send, null);
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(chooser);
        } catch (RuntimeException ignored) { }
    }

    private void updateLyricPreview(double sec) {
        if (npLyricPreview == null) return;
        if (!sheetOpen || sheetLyricsShown || lyricLines.isEmpty()) {
            npLyricPreview.setVisibility(GONE);
            return;
        }
        long ms = (long) (sec * 1000);
        int idx = -1;
        for (int i = 0; i < lyricTimes.size(); i++) {
            if (lyricTimes.get(i) <= ms) idx = i;
            else break;
        }
        if (idx < 0) idx = 0;
        if (idx >= lyricLines.size()) idx = lyricLines.size() - 1;
        String line = lyricLines.get(idx);
        if (!line.equals(npLyricPreview.getText().toString())) {
            npLyricPreview.setText(line);
        }
        npLyricPreview.setVisibility(VISIBLE);
    }

    /** The lyric line at the playhead, or "" — read on the main thread only. */
    private String currentLyricLine() {
        if (lyricLines.isEmpty()) return "";
        long ms;
        if (embedActive) {
            ms = lastEmbedPosMs;
        } else if (player != null) {
            try { ms = player.getCurrentPosition(); } catch (RuntimeException e) { ms = 0; }
        } else {
            ms = 0;
        }
        int idx = -1;
        for (int i = 0; i < lyricTimes.size(); i++) {
            if (lyricTimes.get(i) <= ms) idx = i;
            else break;
        }
        if (idx < 0) idx = 0;
        if (idx >= lyricLines.size()) idx = lyricLines.size() - 1;
        return lyricLines.get(idx);
    }

    /** Shares a square card: blurred cover, cover, title, artist, one line. */
    private void shareCurrentCard() {
        final Track t = currentTrack();
        if (t == null) return;
        final String title = t.title == null ? "" : t.title;
        final String artist = artistOf(t);
        final String lyric = currentLyricLine();
        IO.execute(() -> {
            String key = trackKey(t);
            android.graphics.Bitmap cover = ART_CACHE.get(key + "|L");
            if (cover == null) cover = ART_CACHE.get(key + "|S");
            if (cover == null) {
                cover = fetchArtBitmap(t, true, 1080);
                if (cover != null) ART_CACHE.put(key + "|L", cover);
            }
            android.graphics.Bitmap card = renderShareCard(cover, title, artist, lyric);
            if (card == null) return;
            try {
                java.io.File dir = new java.io.File(context.getFilesDir(), "share");
                if (!dir.isDirectory() && !dir.mkdirs()) return;
                java.io.File out = new java.io.File(dir, "nova-card.png");
                java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
                card.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos);
                fos.close();
                card.recycle();
                final java.io.File file = out;
                main.post(() -> {
                    Uri uri = NovaFileProvider.uriFor(context, file);
                    if (uri == null) return;
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("image/png");
                    send.putExtra(Intent.EXTRA_STREAM, uri);
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try {
                        Intent chooser = Intent.createChooser(send, null);
                        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(chooser);
                    } catch (RuntimeException ignored) { }
                });
            } catch (Exception ignored) { }
        });
    }

    private android.graphics.Bitmap renderShareCard(android.graphics.Bitmap cover, String title,
                                                    String artist, String lyric) {
        try {
            final int W = 1080;
            final int H = 1080;
            android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(W, H,
                    android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(out);
            android.graphics.Paint p = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            c.drawColor(MUSIC_BG);
            if (cover != null && !cover.isRecycled()) {
                android.graphics.Bitmap blur = makeBlur(cover);
                if (blur != null && !blur.isRecycled()) {
                    float scale = Math.max(W / (float) blur.getWidth(),
                            H / (float) blur.getHeight());
                    android.graphics.Matrix m = new android.graphics.Matrix();
                    m.setScale(scale, scale);
                    m.postTranslate((W - blur.getWidth() * scale) / 2f,
                            (H - blur.getHeight() * scale) / 2f);
                    c.drawBitmap(blur, m, p);
                    blur.recycle();
                }
                p.setColor(0xB3121212);
                c.drawRect(0, 0, W, H, p);
            }

            float maxW = W - dp(96);
            int art = 620;
            int ax = (W - art) / 2;
            int ay = dp(120);
            if (cover != null && !cover.isRecycled()) {
                android.graphics.RectF r = new android.graphics.RectF(ax, ay, ax + art, ay + art);
                c.save();
                android.graphics.Path path = new android.graphics.Path();
                path.addRoundRect(r, dp(30), dp(30), android.graphics.Path.Direction.CW);
                c.clipPath(path);
                float scale = Math.max(art / (float) cover.getWidth(),
                        art / (float) cover.getHeight());
                android.graphics.Matrix m = new android.graphics.Matrix();
                m.setScale(scale, scale);
                m.postTranslate(ax + (art - cover.getWidth() * scale) / 2f,
                        ay + (art - cover.getHeight() * scale) / 2f);
                c.drawBitmap(cover, m, p);
                c.restore();
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setColor(0x2EFFFFFF);
                p.setStrokeWidth(dp(3));
                c.drawRoundRect(r, dp(30), dp(30), p);
                p.setStyle(android.graphics.Paint.Style.FILL);
            }

            float y = ay + art + dp(84);
            p.setTypeface(NovaType.strong());
            p.setColor(0xFFFFFFFF);
            p.setTextSize(dp(44));
            y = drawCardLine(c, p, title, y, maxW);
            p.setTypeface(NovaType.body());
            p.setColor(0xB3FFFFFF);
            p.setTextSize(dp(28));
            y = drawCardLine(c, p, artist, y + dp(40), maxW);

            if (lyric != null && !lyric.isEmpty()) {
                float lineW = dp(72);
                p.setColor(MUSIC_GREEN);
                c.drawRect((W - lineW) / 2f, y + dp(48), (W + lineW) / 2f, y + dp(53), p);
                p.setTypeface(NovaType.medium());
                p.setColor(0xE6FFFFFF);
                p.setTextSize(dp(30));
                drawCardLine(c, p, "\u201c" + lyric + "\u201d", y + dp(112), maxW);
            }

            p.setTypeface(NovaType.medium());
            p.setColor(0x80FFFFFF);
            p.setTextSize(dp(22));
            drawCardLine(c, p, "NOVA", H - dp(56), maxW);
            return out;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Draws one centered, ellipsized line; returns the next baseline. */
    private float drawCardLine(android.graphics.Canvas c, android.graphics.Paint p, String text,
                               float y, float maxW) {
        if (text == null || text.isEmpty()) return y;
        android.text.TextPaint tp = new android.text.TextPaint(p);
        CharSequence shown = android.text.TextUtils.ellipsize(text, tp, (int) maxW,
                android.text.TextUtils.TruncateAt.END);
        float w = p.measureText(shown, 0, shown.length());
        c.drawText(shown, 0, shown.length(), (1080 - w) / 2f, y, p);
        return y;
    }

    private static final float[] SPEED_STEPS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};

    private String speedLabel() {
        return "Speed " + (playSpeed == (int) playSpeed
                ? String.valueOf((int) playSpeed) : String.valueOf(playSpeed)) + "\u00d7";
    }

    private void cycleSpeed() {
        int at = 0;
        for (int i = 0; i < SPEED_STEPS.length; i++) {
            if (Math.abs(SPEED_STEPS[i] - playSpeed) < 0.01f) at = i;
        }
        playSpeed = SPEED_STEPS[(at + 1) % SPEED_STEPS.length];
        musicPrefs().edit().putFloat("play_speed", playSpeed).apply();
        MusicPlaybackService.heldSpeed = playSpeed;
        applySpeed();
        dbg("playback speed=" + playSpeed);
    }

    /** JS injected into the embed poll so a recreated <video> keeps the rate. */
    private String embedSpeedJs() {
        return "try{if(v.playbackRate!==" + playSpeed + ")v.playbackRate=" + playSpeed
                + ";}catch(e){}";
    }

    private void applySpeed() {
        if (embedActive && embedView != null) {
            embedView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video'); if(v){" +
                            embedSpeedJs() + "}})()", null);
        } else if (player != null) {
            try {
                if (player.isPlaying()) {
                    player.setPlaybackParams(
                            new android.media.PlaybackParams().setSpeed(playSpeed));
                }
            } catch (RuntimeException ignored) { }
        }
    }

    private static final int MUSIC_GREEN = 0xFF1ED760;
    private static final int MUSIC_BG = 0xFF121212;

    @Override protected android.graphics.drawable.Drawable accent(int radiusDp) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(MUSIC_GREEN);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    @Override protected android.graphics.drawable.Drawable accentWash(int radiusDp) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(0x331ED760);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    @Override protected android.graphics.drawable.Drawable cell(int radiusDp) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(0x24FFFFFF);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    @Override protected android.graphics.drawable.Drawable cellStrong(int radiusDp) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(0x38FFFFFF);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private void buildNowSheet() {
        nowSheet = new FrameLayout(context);
        nowSheet.setBackgroundColor(MUSIC_BG);
        nowSheet.setVisibility(GONE);
        addView(nowSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        canvasVideoMode = musicPrefs().getBoolean("canvas_video", false);
        playSpeed = musicPrefs().getFloat("play_speed", 1f);
        if (playSpeed < 0.25f || playSpeed > 3f) playSpeed = 1f;
        sheetArtBg = new android.widget.ImageView(context);
        sheetArtBg.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        sheetArtBg.setImageAlpha(190);
        sheetArtBg.setVisibility(GONE);
        sheetArtBg.setContentDescription("Artwork");
        nowSheet.addView(sheetArtBg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View scrim = new View(context);
        android.graphics.drawable.GradientDrawable scrimGrad =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0x00000000, 0x00000000});
        scrim.setBackground(scrimGrad);
        nowSheet.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        sheetContent = new LinearLayout(context);
        sheetContent.setOrientation(LinearLayout.VERTICAL);
        sheetContent.setPadding(dp(14), dp(8), dp(14), dp(12));
        nowSheet.addView(sheetContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout handleRow = row();
        npCloseBtn = text("\u25be", 18f, NovaTheme.TEXT);
        npCloseBtn.setGravity(Gravity.CENTER);
        npCloseBtn.setBackground(cell(20));
        npCloseBtn.setContentDescription("Close player");
        npCloseBtn.setOnClickListener(v -> collapseSheet());
        handleRow.addView(npCloseBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));
        View sourceSpacer = new View(context);
        handleRow.addView(sourceSpacer, new LinearLayout.LayoutParams(0, -1, 1f));
        npSheetMenuBtn = text("\u22ee", 18f, NovaTheme.TEXT);
        npSheetMenuBtn.setGravity(Gravity.CENTER);
        npSheetMenuBtn.setBackground(cell(20));
        npSheetMenuBtn.setContentDescription("Song options");
        npSheetMenuBtn.setOnClickListener(v -> openSheetMenu());
        handleRow.addView(npSheetMenuBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));
        sheetContent.addView(handleRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        sheetLyricsSlot = new FrameLayout(context);
        sheetLyricsSlot.setVisibility(GONE);
        LinearLayout.LayoutParams lyricsSlotLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lyricsSlotLp.topMargin = dp(8);
        sheetContent.addView(sheetLyricsSlot, lyricsSlotLp);

        sheetEmbedSlot = new FrameLayout(context);
        sheetEmbedSlot.setBackground(cell(14));
        sheetEmbedSlot.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
            }
        });
        sheetEmbedSlot.setClipToOutline(true);
        sheetArt = new android.widget.ImageView(context);
        sheetArt.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        sheetArt.setBackground(accentWash(14));
        sheetArt.setContentDescription("Artwork");
        sheetEmbedSlot.addView(sheetArt, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        boolean landscapeNow = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout.LayoutParams slotLp = landscapeNow
                ? new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                : new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(300));
        slotLp.topMargin = dp(4);
        sheetContent.addView(sheetEmbedSlot, slotLp);
        npLyricPreview = text("", 16f, NovaTheme.TEXT);
        npLyricPreview.setTypeface(NovaType.strong());
        npLyricPreview.setSingleLine(true);
        npLyricPreview.setEllipsize(TextUtils.TruncateAt.END);
        npLyricPreview.setPadding(dp(2), dp(10), dp(2), 0);
        npLyricPreview.setVisibility(GONE);
        sheetContent.addView(npLyricPreview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout titleRow = row();
        npThumb = new android.widget.ImageView(context);
        npThumb.setBackground(accentWash(8));
        npThumb.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        npThumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(8));
            }
        });
        npThumb.setClipToOutline(true);
        npThumb.setContentDescription("Artwork");
        titleRow.addView(npThumb, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout titleLabels = new LinearLayout(context);
        titleLabels.setOrientation(LinearLayout.VERTICAL);
        titleLabels.setPadding(dp(10), 0, dp(6), 0);
        npTitle = text("", 22f, NovaTheme.TEXT);
        npTitle.setTypeface(NovaType.strong());
        npTitle.setSingleLine(true);
        npTitle.setEllipsize(TextUtils.TruncateAt.END);
        titleLabels.addView(npTitle);
        npArtist = text("", 13.5f, NovaTheme.TEXT);
        npArtist.setSingleLine(true);
        npArtist.setEllipsize(TextUtils.TruncateAt.END);
        npArtist.setPadding(0, dp(2), 0, 0);
        npArtist.setContentDescription("Artist");
        npArtist.setOnClickListener(v -> {
            Track ct = currentTrack();
            if (ct != null) openArtistSheet(artistOf(ct));
        });
        titleLabels.addView(npArtist);
        npSourceName = text("", 11f, NovaTheme.DIM);
        npSourceName.setSingleLine(true);
        npSourceName.setEllipsize(TextUtils.TruncateAt.END);
        npSourceName.setPadding(0, dp(3), 0, 0);
        titleLabels.addView(npSourceName);
        titleRow.addView(titleLabels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        npLikeBtn = deskButton("\u2661", false);
        npLikeBtn.setContentDescription("Like");
        npLikeBtn.setOnClickListener(v -> {
            Track ct = currentTrack();
            if (ct != null) toggleLike(ct);
            Motion.pop(npLikeBtn, 0.8f, 0L, 200L);
            refreshTransportLabels();
        });
        LinearLayout.LayoutParams likeLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        titleRow.addView(npLikeBtn, likeLp);
        npAddBtn = deskButton("+", false);
        npAddBtn.setBackground(cell(22));
        npAddBtn.setContentDescription("Add to playlist");
        npAddBtn.setOnClickListener(v -> {
            Track ct = currentTrack();
            if (ct != null) openPlaylistPicker(ct);
        });
        LinearLayout.LayoutParams addLp2 = new LinearLayout.LayoutParams(dp(44), dp(44));
        addLp2.leftMargin = dp(8);
        titleRow.addView(npAddBtn, addLp2);
        TextView npDownloadBtn = deskButton("Save", false);
        npDownloadBtn.setBackground(cell(22));
        npDownloadBtn.setContentDescription("Download");
        npDownloadBtn.setOnClickListener(v -> downloadCurrent());
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(dp(56), dp(44));
        dlLp.leftMargin = dp(8);
        titleRow.addView(npDownloadBtn, dlLp);
        LinearLayout.LayoutParams titleRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleRowLp.topMargin = dp(12);
        sheetContent.addView(titleRow, titleRowLp);

        LinearLayout seekRow = row();
        npCur = text("0:00", 10.5f, NovaTheme.DIM);
        seekRow.addView(npCur);
        sheetSeekSlot = new FrameLayout(context);
        seekRow.addView(sheetSeekSlot, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        npDur = text("0:00", 10.5f, NovaTheme.DIM);
        seekRow.addView(npDur);
        LinearLayout.LayoutParams seekRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seekRowLp.topMargin = dp(6);
        sheetContent.addView(seekRow, seekRowLp);

        LinearLayout transport = row();
        transport.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams transportLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(76));
        transportLp.topMargin = dp(6);
        sheetContent.addView(transport, transportLp);
        npShuffleBtn = circleBtn("\u21c4", "Shuffle", 48, null, NovaTheme.DIM, 19f, v -> {
            shuffleMode = !shuffleMode;
            refreshTransportLabels();
        });
        transport.addView(npShuffleBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView npPrevBtn = circleBtn("|\u25c0", "Previous", 56, null, NovaTheme.TEXT, 17f,
                v -> playPrev());
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        prevLp.leftMargin = dp(10);
        transport.addView(npPrevBtn, prevLp);
        android.graphics.drawable.GradientDrawable whiteDisc = new android.graphics.drawable.GradientDrawable();
        whiteDisc.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        whiteDisc.setColor(0xFFFFFFFF);
        npPlayBtn = circleBtn("\u25b6", "Play or pause", 72, whiteDisc, 0xFF000000, 26f, v -> {
            togglePlay();
            refreshTransportLabels();
            v.animate().cancel();
            v.setScaleX(0.84f);
            v.setScaleY(0.84f);
            v.animate().scaleX(1f).scaleY(1f).setDuration(320L)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
        });
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(dp(72), dp(72));
        playLp.leftMargin = dp(12);
        playLp.rightMargin = dp(12);
        transport.addView(npPlayBtn, playLp);
        TextView npNextBtn = circleBtn("\u25b6|", "Next", 56, null, NovaTheme.TEXT, 17f,
                v -> playNext());
        transport.addView(npNextBtn, new LinearLayout.LayoutParams(dp(56), dp(56)));
        npRepeatBtn = circleBtn("\u21ba", "Repeat", 48, null, NovaTheme.DIM, 19f, v -> {
            repeatMode = (repeatMode + 1) % 3;
            refreshTransportLabels();
        });
        LinearLayout.LayoutParams repLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        repLp.leftMargin = dp(10);
        transport.addView(npRepeatBtn, repLp);

        LinearLayout actions = row();
        LinearLayout.LayoutParams actionsLp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        actionsLp2.topMargin = dp(10);
        sheetContent.addView(actions, actionsLp2);
        npQueueBtn = deskButton("Queue", false);
        npQueueBtn.setBackground(cell(22));
        npQueueBtn.setOnClickListener(v -> toggleSheetQueue());
        npSleepBtn = deskButton("Sleep off", false);
        npSleepBtn.setBackground(cell(22));
        npSleepBtn.setOnClickListener(v -> {
            cycleSleep();
            refreshTransportLabels();
        });
        npLyricsBtn = deskButton("Lyrics", false);
        npLyricsBtn.setBackground(cell(22));
        npLyricsBtn.setOnClickListener(v -> toggleSheetLyrics());
        npVideoBtn = deskButton("Video", false);
        npVideoBtn.setBackground(cell(22));
        npVideoBtn.setContentDescription("Video artwork");
        npVideoBtn.setOnClickListener(v -> toggleCanvasVideo());
        npRadioBtn = deskButton("Radio", false);
        npRadioBtn.setBackground(cell(22));
        npRadioBtn.setOnClickListener(v -> startRadio());
        TextView[] actionBtns = {npQueueBtn, npSleepBtn, npLyricsBtn, npVideoBtn, npRadioBtn};
        for (int i = 0; i < actionBtns.length; i++) {
            actionBtns[i].setTextSize(11f);
            actionBtns[i].setSingleLine(true);
            actionBtns[i].setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            actions.addView(actionBtns[i], lp);
        }
        TextView shareBtn = circleBtn("\u2197", "Share", 44, cell(22), NovaTheme.TEXT, 17f,
                v -> shareCurrentTrack());
        LinearLayout.LayoutParams shareLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        shareLp.leftMargin = dp(6);
        actions.addView(shareBtn, shareLp);

        sheetQueueScroll = new ScrollView(context);
        sheetQueueScroll.setVerticalScrollBarEnabled(false);
        sheetQueueScroll.setVisibility(GONE);
        sheetQueueList = new LinearLayout(context);
        sheetQueueList.setOrientation(LinearLayout.VERTICAL);
        sheetQueueList.setPadding(0, dp(2), 0, dp(10));
        sheetQueueScroll.addView(sheetQueueList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams queueLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        queueLp.topMargin = dp(8);
        sheetContent.addView(sheetQueueScroll, queueLp);
    }

    private void expandSheet() {
        if (nowSheet == null || sheetOpen) return;
        if (playerBar == null || playerBar.getVisibility() != VISIBLE) return;
        if (currentTrack() == null && (currentTitle == null || currentTitle.isEmpty())) return;
        sheetOpen = true;
        embedWindowHeld = true;
        collapseEmbedWindow();
        nowSheet.setVisibility(VISIBLE);
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            int h = pageRoot != null && pageRoot.getHeight() > 0
                    ? pageRoot.getHeight() : dp(600);
            nowSheet.setTranslationY(h);
            nowSheet.animate().translationY(0f).setDuration(260L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                    .start();
        }
        if (seekBar != null && sheetSeekSlot != null) {
            if (seekBar.getParent() != null) {
                ((ViewGroup) seekBar.getParent()).removeView(seekBar);
            }
            sheetSeekSlot.addView(seekBar, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            seekBar.setVisibility(VISIBLE);
        }
        updateSheetArt();
        if (sheetEmbedSlot != null) {
            sheetEmbedSlot.postDelayed(() -> syncCanvasWindow(), 320L);
        }
        updateSheetLabels();
        refreshTransportLabels();
        rebuildQueueList();
    }

    private void collapseSheet() {
        if (nowSheet == null || !sheetOpen) return;
        sheetOpen = false;
        pauseCanvas();
        embedWindowHeld = false;
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            int h = nowSheet.getHeight() > 0 ? nowSheet.getHeight() : dp(600);
            nowSheet.animate().translationY(h).setDuration(220L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.2f))
                    .withEndAction(() -> {
                        nowSheet.setVisibility(GONE);
                        nowSheet.setTranslationY(0f);
                    })
                    .start();
        } else {
            nowSheet.setVisibility(GONE);
        }
        if (seekBar != null && playerBar != null) {
            if (seekBar.getParent() != null) {
                ((ViewGroup) seekBar.getParent()).removeView(seekBar);
            }
            playerBar.addView(seekBar, 1, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            seekBar.setVisibility(GONE);
        }
        moveLyricsToPage();
        sheetLyricsShown = false;
        sheetQueueShown = false;
        if (sheetLyricsSlot != null) sheetLyricsSlot.setVisibility(GONE);
        if (sheetEmbedSlot != null) sheetEmbedSlot.setVisibility(VISIBLE);
        if (sheetQueueScroll != null) sheetQueueScroll.setVisibility(GONE);
        moveEmbedHostToPage();
    }

    private void moveEmbedHostToPage() {
        if (embedHost == null || pageRoot == null) return;
        if (embedHost.getParent() != pageRoot) {
            if (embedHost.getParent() != null) {
                ((ViewGroup) embedHost.getParent()).removeView(embedHost);
            }
            pageRoot.addView(embedHost, embedHostPageLp);
            embedSyncRegistered = false;
            registerEmbedSync();
        }
        embedHost.post(() -> syncEmbedWindow());
    }

    /** Art/Video toggle for the sheet art slot; remembered across sessions. */
    private void toggleCanvasVideo() {
        canvasVideoMode = !canvasVideoMode;
        musicPrefs().edit().putBoolean("canvas_video", canvasVideoMode).apply();
        if (canvasVideoMode) {
            updateCanvasForCurrent();
        } else {
            pauseCanvas();
        }
        refreshTransportLabels();
    }

    /** Loads (or resumes) the muted looping Canvas video for the current
     *  track. Audio always comes from the normal player/embed; this second
     *  WebView is video-only and stays at alpha 0 (cover art behind)
     *  until its page reports a playable <video>. */
    private void updateCanvasForCurrent() {
        Track ct = currentTrack();
        if (!canvasVideoMode || !sheetOpen || sheetLyricsShown
                || ct == null || ct.videoId == null) {
            pauseCanvas();
            return;
        }
        if (!ensureCanvasView()) return;
        if (ct.videoId.equals(canvasVideoId)) {
            canvasView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');"
                            + " if(v){v.muted=true; var p=v.play();"
                            + " if(p&&p.catch)p.catch(function(){});}})()", null);
        } else {
            canvasVideoId = ct.videoId;
            canvasView.setAlpha(0f);
            canvasView.loadUrl("https://www.youtube.com/embed/" + ct.videoId
                    + "?autoplay=1&mute=1&controls=0&loop=1&playlist=" + ct.videoId
                    + "&playsinline=1&rel=0&modestbranding=1");
        }
        sheetEmbedSlot.post(() -> syncCanvasWindow());
        sheetEmbedSlot.postDelayed(() -> syncCanvasWindow(), 320L);
    }

    private boolean ensureCanvasView() {
        if (canvasView != null) return true;
        if (sheetEmbedSlot == null) return false;
        canvasView = new android.webkit.WebView(context);
        canvasView.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        canvasView.getSettings().setJavaScriptEnabled(true);
        canvasView.getSettings().setDomStorageEnabled(true);
        canvasView.getSettings().setMediaPlaybackRequiresUserGesture(false);
        canvasView.setBackgroundColor(0x00000000);
        canvasView.setAlpha(0f);
        canvasView.setWebViewClient(new CanvasWebClient());
        try {
            canvasWM = (android.view.WindowManager) context.getApplicationContext()
                    .getSystemService(android.content.Context.WINDOW_SERVICE);
            canvasLp = new android.view.WindowManager.LayoutParams(
                    1, 1, android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    android.graphics.PixelFormat.TRANSLUCENT);
            canvasLp.gravity = Gravity.TOP | Gravity.LEFT;
            canvasWM.addView(canvasView, canvasLp);
            canvasWinX = 0;
            canvasWinY = 0;
            canvasWinW = 1;
            canvasWinH = 1;
        } catch (RuntimeException e) {
            dbg("canvas overlay unavailable: " + e.getClass().getSimpleName());
            canvasView = null;
            canvasWM = null;
            canvasLp = null;
            return false;
        }
        if (!canvasSyncRegistered) {
            sheetEmbedSlot.getViewTreeObserver().addOnGlobalLayoutListener(canvasSyncListener);
            canvasSyncRegistered = true;
        }
        if (canvasScreenReceiver == null) {
            canvasScreenReceiver = new android.content.BroadcastReceiver() {
                @Override public void onReceive(android.content.Context c, Intent intent) {
                    pauseCanvas();
                }
            };
            try {
                context.registerReceiver(canvasScreenReceiver,
                        new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF));
            } catch (RuntimeException ignored) { }
        }
        return true;
    }

    private void pauseCanvas() {
        if (canvasView == null) return;
        try {
            canvasView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video'); if(v) v.pause();})()",
                    null);
        } catch (RuntimeException ignored) { }
        applyCanvasWindow(0, 0, 1, 1);
    }

    private void destroyCanvasView() {
        if (canvasView == null) return;
        try {
            if (canvasWM != null) canvasWM.removeView(canvasView);
        } catch (RuntimeException ignored) { }
        try { canvasView.destroy(); } catch (RuntimeException ignored) { }
        canvasView = null;
        canvasWM = null;
        canvasLp = null;
        canvasVideoId = "";
        canvasWinX = Integer.MIN_VALUE;
        if (canvasScreenReceiver != null) {
            try { context.unregisterReceiver(canvasScreenReceiver); }
            catch (RuntimeException ignored) { }
            canvasScreenReceiver = null;
        }
    }

    private void syncCanvasWindow() {
        boolean show = canvasView != null && canvasVideoMode && sheetOpen
                && !sheetLyricsShown && canvasVideoId != null
                && !canvasVideoId.isEmpty()
                && sheetEmbedSlot != null
                && sheetEmbedSlot.getVisibility() == VISIBLE
                && sheetEmbedSlot.isShown()
                && sheetEmbedSlot.getWidth() > 0 && sheetEmbedSlot.getHeight() > 0
                && getWindowVisibility() == VISIBLE;
        if (!show) {
            applyCanvasWindow(0, 0, 1, 1);
            return;
        }
        int[] loc = new int[2];
        sheetEmbedSlot.getLocationOnScreen(loc);
        applyCanvasWindow(loc[0], loc[1], sheetEmbedSlot.getWidth(),
                sheetEmbedSlot.getHeight());
    }

    private void applyCanvasWindow(int x, int y, int w, int h) {
        if (canvasView == null || canvasWM == null || canvasLp == null) return;
        if (x == canvasWinX && y == canvasWinY && w == canvasWinW && h == canvasWinH) return;
        canvasWinX = x;
        canvasWinY = y;
        canvasWinW = w;
        canvasWinH = h;
        canvasLp.x = x;
        canvasLp.y = y;
        canvasLp.width = w;
        canvasLp.height = h;
        try {
            canvasWM.updateViewLayout(canvasView, canvasLp);
        } catch (RuntimeException ignored) { }
    }

    private void updateSheetArt() {
        if (!sheetOpen) return;
        Track ct = currentTrack();
        // The sheet shows artwork (Spotify/Meld style), or the muted
        // looping Canvas video over the art slot in Video mode; the
        // audio embed keeps playing in its own collapsed overlay.
        moveEmbedHostToPage();
        sheetArt.setVisibility(VISIBLE);
        if (ct != null) loadArtInto(sheetArt, ct, true);
        updateSheetLabels();
        updateCanvasForCurrent();
    }

    private void updateSheetLabels() {
        if (npTitle == null) return;
        Track ct = currentTrack();
        if (ct != null) {
            npTitle.setText(ct.title == null ? "" : ct.title);
            npArtist.setText(artistOf(ct));
        } else if (currentTitle != null) {
            npTitle.setText(currentTitle);
            npArtist.setText("");
        }
        if (miniArtist != null) {
            Track mct = currentTrack();
            miniArtist.setText(mct == null ? "" : artistOf(mct));
        }
        if (npSourceName != null) npSourceName.setText("Playing from " + currentSource);
        if (npThumb != null) {
            Track tch = currentTrack();
            if (tch != null) loadArtInto(npThumb, tch, false);
        }
    }

    /** Mini player rises in the first time it appears. */
    private void showPlayerBar() {
        if (playerBar == null) return;
        boolean wasHidden = playerBar.getVisibility() != VISIBLE;
        playerBar.setVisibility(VISIBLE);
        if (wasHidden && ValueAnimator.areAnimatorsEnabled()) {
            playerBar.animate().cancel();
            playerBar.setAlpha(0f);
            playerBar.setTranslationY(dp(40));
            playerBar.animate().alpha(1f).translationY(0f).setDuration(380L)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f))
                    .start();
        }
    }

    private void refreshTransportLabels() {
        if (playPause != null && npPlayBtn != null) {
            String t = String.valueOf(playPause.getText());
            npPlayBtn.setText(t.startsWith("Pause") ? "\u2016" : "\u25b6");
            if (sheetArt != null) {
                float to = t.startsWith("Pause") ? 1f : 0.9f;
                sheetArt.animate().cancel();
                sheetArt.animate().scaleX(to).scaleY(to).setDuration(340L)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                        .start();
            }
        }
        String sh = shuffleMode ? "Shuffle on" : "Shuffle off";
        if (barShuffleBtn != null) barShuffleBtn.setText(sh);
        if (npShuffleBtn != null) {
            npShuffleBtn.setTextColor(shuffleMode ? MUSIC_GREEN : NovaTheme.DIM);
        }
        String rp = repeatMode == 0 ? "Repeat off"
                : repeatMode == 1 ? "Repeat all" : "Repeat one";
        if (barRepeatBtn != null) barRepeatBtn.setText(rp);
        if (npRepeatBtn != null) {
            npRepeatBtn.setTextColor(repeatMode != 0 ? MUSIC_GREEN : NovaTheme.DIM);
        }
        if (npSleepBtn != null && sleepBtn != null) {
            npSleepBtn.setText(sleepIdx == 0 ? "Sleep" : String.valueOf(sleepBtn.getText()));
        }
        boolean liked = isLiked(currentTrack());
        if (npLikeBtn != null) {
            npLikeBtn.setText(liked ? "\u2665" : "\u2661");
            stylePill(npLikeBtn, liked);
        }
        if (miniLikeBtn != null) {
            miniLikeBtn.setText(liked ? "\u2665" : "\u2661");
            miniLikeBtn.setTextColor(liked ? MUSIC_GREEN : NovaTheme.TEXT);
        }
        if (miniGlyph != null) {
            String pt = playPause == null ? "" : String.valueOf(playPause.getText());
            miniGlyph.setText(pt.startsWith("Play") ? "\u25b6" : "");
        }
        stylePill(npLyricsBtn, sheetLyricsShown);
        stylePill(npVideoBtn, canvasVideoMode);
        stylePill(npSleepBtn, sleepIdx != 0);
    }

    private void stylePill(TextView b, boolean on) {
        if (b == null) return;
        b.setBackground(on ? accent(22) : cell(22));
        b.setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
    }

    private Track playingTrack;
    private List<Track> playQueue = new ArrayList<>();
    private int playIndex = -1;

    /** Browsing or searching replaces the shown list; advancing must still
     *  follow the queue that is actually playing. */
    private void syncQueueToPlaying() {
        if (playingTrack == null || playQueue.isEmpty()) return;
        if (queueIndex >= 0 && queueIndex < queue.size()
                && queue.get(queueIndex) == playingTrack) return;
        List<Track> copy = new ArrayList<>(playQueue);
        queue.clear();
        queue.addAll(copy);
        queueIndex = playIndex;
    }

    private void playNext() {
        syncQueueToPlaying();
        if (queue.isEmpty()) return;
        if (shuffleMode && queue.size() > 1) {
            int next = (int) (Math.random() * queue.size());
            if (next == queueIndex) next = (next + 1) % queue.size();
            playAt(next);
        } else if (queueIndex + 1 < queue.size()) {
            playAt(queueIndex + 1);
        } else if (repeatMode == 1) {
            playAt(0);
        }
    }

    private void playPrev() {
        syncQueueToPlaying();
        if (queueIndex > 0) playAt(queueIndex - 1);
    }

    private void rebuildQueueList() {
        if (sheetQueueList == null) return;
        sheetQueueList.removeAllViews();
        for (int i = 0; i < queue.size(); i++) {
            final int index = i;
            Track t = queue.get(i);
            LinearLayout r = new LinearLayout(context);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(8), dp(8), dp(8), dp(8));
            r.setBackground(i == queueIndex ? accentWash(12) : cell(12));
            r.setClickable(true);
            android.widget.ImageView th = new android.widget.ImageView(context);
            th.setBackground(accentWash(10));
            th.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            loadArtInto(th, t, false);
            r.addView(th, new LinearLayout.LayoutParams(dp(36), dp(36)));
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(10), 0, 0, 0);
            TextView title = text(t.title, 13.5f, NovaTheme.TEXT);
            title.setTypeface(NovaType.strong());
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(title);
            if (t.subtitle != null && !t.subtitle.isEmpty()) {
                TextView sub = text(t.subtitle, 11f, NovaTheme.DIM);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(0, dp(2), 0, 0);
                labels.addView(sub);
            }
            r.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Motion.applyPressSoft(r);
            r.setOnClickListener(v -> playAt(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            sheetQueueList.addView(r, lp);
        }
    }

    private void toggleSheetQueue() {
        if (sheetQueueScroll == null) return;
        if (sheetQueueShown) {
            sheetQueueShown = false;
            sheetQueueScroll.setVisibility(GONE);
        } else {
            sheetQueueShown = true;
            sheetQueueScroll.setVisibility(VISIBLE);
            rebuildQueueList();
            if (sheetLyricsShown) toggleSheetLyrics();
        }
    }

    // ---- full-screen karaoke ----

    private void toggleKaraoke() {
        if (karaokeView == null) buildKaraoke();
        if (karaokeView == null) return;
        if (karaokeView.getVisibility() == VISIBLE) {
            karaokeView.animate().cancel();
            karaokeView.animate().alpha(0f).setDuration(160L)
                    .withEndAction(() -> karaokeView.setVisibility(GONE)).start();
            return;
        }
        if (lyricLines.isEmpty()) fetchLyricsForCurrent();
        karaokeIdx = -2;
        karaokeView.setVisibility(VISIBLE);
        karaokeView.setAlpha(0f);
        karaokeView.animate().alpha(1f).setDuration(200L).start();
        updateKaraoke(currentPosMs());
    }

    private long currentPosMs() {
        if (embedActive) return lastEmbedPosMs;
        if (player != null) {
            try { return player.getCurrentPosition(); } catch (RuntimeException e) { return 0; }
        }
        return 0;
    }

    private void buildKaraoke() {
        karaokeView = new FrameLayout(context);
        karaokeView.setBackgroundColor(MUSIC_BG);
        karaokeView.setVisibility(GONE);
        karaokeView.setOnClickListener(v -> toggleKaraoke());

        ImageView close = iconButton(R.drawable.ic_collapse, "Close lyrics");
        close.setColorFilter(NovaTheme.DIM);
        FrameLayout.LayoutParams closeLp = new FrameLayout.LayoutParams(dp(44), dp(44));
        closeLp.gravity = Gravity.TOP | Gravity.END;
        closeLp.topMargin = dp(14);
        closeLp.rightMargin = dp(14);
        close.setOnClickListener(v -> toggleKaraoke());
        karaokeView.addView(close, closeLp);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(28), dp(28), dp(28), dp(28));

        karaokeTitle = text("", 12f, NovaTheme.DIM);
        karaokeTitle.setGravity(Gravity.CENTER);
        karaokeTitle.setSingleLine(true);
        karaokeTitle.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(karaokeTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        karaokeCurrent = text("", 32f, NovaTheme.TEXT);
        karaokeCurrent.setTypeface(NovaType.strong());
        karaokeCurrent.setGravity(Gravity.CENTER);
        karaokeCurrent.setLineSpacing(dp(6), 1.1f);
        karaokeCurrent.setPadding(0, dp(48), 0, dp(16));
        LinearLayout.LayoutParams curLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        curLp.topMargin = dp(40);
        box.addView(karaokeCurrent, curLp);

        karaokeNext = text("", 17f, NovaTheme.DIM);
        karaokeNext.setGravity(Gravity.CENTER);
        karaokeNext.setLineSpacing(dp(4), 1.1f);
        box.addView(karaokeNext, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        karaokeCurrent.setOnClickListener(v -> seekKaraokeLine(karaokeCurrent));
        karaokeNext.setOnClickListener(v -> seekKaraokeLine(karaokeNext));

        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boxLp.gravity = Gravity.CENTER;
        karaokeView.addView(box, boxLp);
        addView(karaokeView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void seekKaraokeLine(TextView line) {
        int idx = line == karaokeNext ? karaokeNextIdx : karaokeCurIdx;
        if (idx < 0 || idx >= lyricTimes.size()) return;
        long at = lyricTimes.get(idx);
        if (at < 0) return;
        seekToPosition((int) at);
        updateLyricsHighlight(at);
        updateLyricPreview(at / 1000.0);
    }

    /** Current line large, next line dim below; both fade when they change. */
    private void updateKaraoke(long posMs) {
        if (karaokeView == null || karaokeView.getVisibility() != VISIBLE) return;
        if (lyricLines.isEmpty()) {
            karaokeView.setVisibility(GONE);
            return;
        }
        Track ct = currentTrack();
        String title = ct != null ? ct.title : currentTitle;
        String sub = ct != null ? artistOf(ct) : "";
        setTextFading(karaokeTitle, TextUtils.isEmpty(sub) || TextUtils.isEmpty(title)
                ? (title == null ? "" : title) : title + "  \u00b7  " + sub);
        int idx = -1;
        for (int i = 0; i < lyricTimes.size(); i++) {
            if (lyricTimes.get(i) <= posMs) idx = i;
            else break;
        }
        if (idx < 0) idx = 0;
        if (idx >= lyricLines.size()) idx = lyricLines.size() - 1;
        if (idx == karaokeIdx) return;
        karaokeIdx = idx;
        karaokeCurIdx = idx;
        karaokeNextIdx = idx + 1 < lyricLines.size() ? idx + 1 : -1;
        setTextFading(karaokeCurrent, lyricLines.get(idx));
        setTextFading(karaokeNext, idx + 1 < lyricLines.size() ? lyricLines.get(idx + 1) : "");
    }

    private void setTextFading(TextView view, String text) {
        if (view == null) return;
        if (text == null) text = "";
        if (view.getText() != null && text.contentEquals(view.getText())) return;
        view.setText(text);
        view.animate().cancel();
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(300L).start();
    }

    private void toggleSheetLyrics() {
        if (sheetLyricsSlot == null) return;
        if (sheetLyricsShown) {
            sheetLyricsShown = false;
            sheetLyricsSlot.setVisibility(GONE);
            if (sheetEmbedSlot != null) sheetEmbedSlot.setVisibility(VISIBLE);
            moveLyricsToPage();
            updateCanvasForCurrent();
        } else {
            sheetLyricsShown = true;
            moveLyricsToSheet();
            sheetLyricsSlot.setVisibility(VISIBLE);
            if (lyricsView != null && !lyricLines.isEmpty()) {
                lyricsView.setVisibility(VISIBLE);
            }
            if (npLyricPreview != null) npLyricPreview.setVisibility(GONE);
            pauseCanvas();
            if (sheetEmbedSlot != null) sheetEmbedSlot.setVisibility(GONE);
            if (lyricsScroll != null) {
                if (lyricsLp != null) lyricsLp.height = dp(190);
                lyricsScroll.setAlpha(0f);
                lyricsScroll.setVisibility(VISIBLE);
                lyricsScroll.animate().alpha(1f).setDuration(420L).start();
                lyricShownIdx = -2;
                if (lyricLines.isEmpty()) fetchLyricsForCurrent(); else renderLyricsHighlight();
            }
            if (sheetQueueShown) toggleSheetQueue();
        }
    }

    private void styleLyrics(boolean sheet) {
        if (lyricsScroll == null || lyricsCol == null) return;
        lyricsSheet = sheet;
        lyricsCol.setPadding(dp(14), sheet ? dp(40) : dp(8), dp(14), sheet ? dp(220) : dp(40));
        lyricsScroll.setFadingEdgeLength(sheet ? dp(56) : dp(16));
        lyricsCol.removeAllViews();
        lyricShownIdx = -2;
        if (!lyricLines.isEmpty()) renderLyricsHighlight();
    }

    private void moveLyricsToSheet() {
        if (lyricsScroll == null || sheetLyricsSlot == null) return;
        styleLyrics(true);
        if (lyricsScroll.getParent() != sheetLyricsSlot) {
            if (lyricsScroll.getParent() != null) {
                ((ViewGroup) lyricsScroll.getParent()).removeView(lyricsScroll);
            }
            sheetLyricsSlot.addView(lyricsScroll, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private void moveLyricsToPage() {
        if (lyricsScroll == null || pageRoot == null || playerBar == null) return;
        styleLyrics(false);
        if (lyricsScroll.getParent() != pageRoot) {
            if (lyricsScroll.getParent() != null) {
                ((ViewGroup) lyricsScroll.getParent()).removeView(lyricsScroll);
            }
            int idx = pageRoot.indexOfChild(playerBar);
            pageRoot.addView(lyricsScroll, Math.max(0, idx), lyricsLp);
        }
    }

    private String artistOf(Track t) {
        return artistOf(t == null ? null : t.subtitle);
    }

    private static String normalizeSubtitle(String s) {
        if (s == null) return "";
        String r = s.trim();
        while (!r.isEmpty() && (r.charAt(0) == '\u00b7' || r.charAt(0) == '\u2022')) {
            r = r.substring(1).trim();
        }
        return r;
    }

    private String artistOf(String subtitle) {
        if (subtitle == null) return "";
        int cut = subtitle.indexOf(" \u00b7 ");
        int cut2 = subtitle.indexOf(" \u2022 ");
        int use = cut < 0 ? cut2 : cut2 < 0 ? cut : Math.min(cut, cut2);
        String r = normalizeSubtitle(use > 0 ? subtitle.substring(0, use) : subtitle);
        if (r.matches("\\d+:\\d{2}(:\\d{2})?")) return "";
        return r;
    }

    private void setMiniProgress(double frac) {
        if (miniRing instanceof MiniRingView) {
            ((MiniRingView) miniRing).setProgress((float) frac);
        }
    }

    private void buildArtistSheet() {
        artistSheet = new FrameLayout(context);
        artistSheet.setBackgroundColor(NovaTheme.BG);
        artistSheet.setVisibility(GONE);
        addView(artistSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        FrameLayout hero = new FrameLayout(context);
        artistHero = new android.widget.ImageView(context);
        artistHero.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        artistHero.setBackground(accentWash(0));
        artistHero.setContentDescription("Artist artwork");
        hero.addView(artistHero, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View heroScrim = new View(context);
        android.graphics.drawable.GradientDrawable heroGrad =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0x00000000, 0xD9000000});
        heroScrim.setBackground(heroGrad);
        hero.addView(heroScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView back = text("\u25c0", 15f, NovaTheme.TEXT);
        back.setGravity(Gravity.CENTER);
        back.setBackground(cell(20));
        back.setContentDescription("Back");
        back.setOnClickListener(v -> hideArtistSheet());
        FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(dp(40), dp(40));
        backLp.leftMargin = dp(12);
        backLp.topMargin = dp(12);
        hero.addView(back, backLp);
        artistNameView = text("", 24f, NovaTheme.TEXT);
        artistNameView.setTypeface(NovaType.strong());
        artistNameView.setSingleLine(true);
        artistNameView.setEllipsize(TextUtils.TruncateAt.END);
        artistNameView.setPadding(dp(16), 0, dp(16), dp(12));
        hero.addView(artistNameView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        col.addView(hero, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(210)));
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), 0, dp(16), dp(16));
        LinearLayout acts = row();
        TextView radioPill = deskButton("Radio", false);
        radioPill.setBackground(cell(22));
        radioPill.setOnClickListener(v -> startArtistRadio());
        acts.addView(radioPill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)));
        TextView playPill = deskButton("\u25b6 Play", true);
        playPill.setBackground(accent(23));
        playPill.setOnClickListener(v -> playArtistTop());
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        playLp.leftMargin = dp(10);
        acts.addView(playPill, playLp);
        LinearLayout.LayoutParams actsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        actsLp.topMargin = dp(14);
        body.addView(acts, actsLp);
        TextView topHeader = text("Top tracks", 18f, MUSIC_GREEN);
        topHeader.setTypeface(NovaType.strong());
        topHeader.setPadding(0, dp(18), 0, dp(6));
        body.addView(topHeader);
        artistList = new LinearLayout(context);
        artistList.setOrientation(LinearLayout.VERTICAL);
        body.addView(artistList);
        col.addView(body);
        sc.addView(col, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        artistSheet.addView(sc, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void hideArtistSheet() {
        if (artistSheet == null || artistSheet.getVisibility() != VISIBLE) return;
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            int h = artistSheet.getHeight() > 0 ? artistSheet.getHeight() : dp(600);
            artistSheet.animate().translationY(h).setDuration(200L)
                    .withEndAction(() -> {
                        artistSheet.setVisibility(GONE);
                        artistSheet.setTranslationY(0f);
                    })
                    .start();
        } else {
            artistSheet.setVisibility(GONE);
        }
    }

    private void openArtistSheet(String artist) {
        if (artist == null || artist.isEmpty() || !isAttachedToWindow()) return;
        if (artistSheet == null) buildArtistSheet();
        artistNameView.setText(artist);
        artistSheetName = artist;
        artistList.removeAllViews();
        artistTracks.clear();
        artistSheet.setVisibility(VISIBLE);
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            int h = artistSheet.getHeight() > 0 ? artistSheet.getHeight() : dp(600);
            artistSheet.setTranslationY(h);
            artistSheet.animate().translationY(0f).setDuration(240L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                    .start();
        }
        IO.execute(() -> {
            java.util.List<Track> out = new java.util.ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (Track t : queue) {
                if (artist.equalsIgnoreCase(artistOf(t)) && seen.add(trackKey(t))) out.add(t);
            }
            try {
                for (Track t : searchYouTube(artist)) {
                    if (seen.add(trackKey(t))) out.add(t);
                    if (out.size() >= 12) break;
                }
            } catch (RuntimeException ignored) { }
            final java.util.List<Track> tracks = out;
            main.post(() -> {
                if (!isAttachedToWindow() || artistSheet == null
                        || artistSheet.getVisibility() != VISIBLE) return;
                artistTracks.clear();
                artistTracks.addAll(tracks);
                if (!tracks.isEmpty()) loadArtInto(artistHero, tracks.get(0), true);
                artistList.removeAllViews();
                for (int i = 0; i < tracks.size(); i++) {
                    final int index = i;
                    Track t = tracks.get(i);
                    LinearLayout r = new LinearLayout(context);
                    r.setOrientation(LinearLayout.HORIZONTAL);
                    r.setGravity(Gravity.CENTER_VERTICAL);
                    r.setPadding(dp(4), dp(8), dp(4), dp(8));
                    r.setClickable(true);
                    android.widget.ImageView th = new android.widget.ImageView(context);
                    th.setBackground(accentWash(10));
                    th.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    loadArtInto(th, t, false);
                    r.addView(th, new LinearLayout.LayoutParams(dp(48), dp(48)));
                    LinearLayout labels = new LinearLayout(context);
                    labels.setOrientation(LinearLayout.VERTICAL);
                    labels.setPadding(dp(12), 0, 0, 0);
                    TextView title = text(t.title, 14.5f, NovaTheme.TEXT);
                    title.setTypeface(NovaType.strong());
                    title.setSingleLine(true);
                    title.setEllipsize(TextUtils.TruncateAt.END);
                    labels.addView(title);
                    if (t.subtitle != null && !t.subtitle.isEmpty()) {
                        TextView sub = text(t.subtitle, 11.5f, NovaTheme.DIM);
                        sub.setSingleLine(true);
                        sub.setEllipsize(TextUtils.TruncateAt.END);
                        sub.setPadding(0, dp(2), 0, 0);
                        labels.addView(sub);
                    }
                    r.addView(labels, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    Motion.applyPressSoft(r);
                    r.setOnClickListener(v -> {
                        hideArtistSheet();
                        setSource(artistSheetName); showTracks(new java.util.ArrayList<>(artistTracks), false);
                        playAt(index);
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.bottomMargin = dp(4);
                    artistList.addView(r, lp);
                }
            });
        });
    }

    private void playArtistTop() {
        if (artistTracks.isEmpty()) return;
        hideArtistSheet();
        setSource(artistSheetName); showTracks(new java.util.ArrayList<>(artistTracks), false);
        playAt(0);
    }

    private void startArtistRadio() {
        String seed = null;
        for (Track t : artistTracks) {
            if (t.videoId != null) {
                seed = t.videoId;
                break;
            }
        }
        if (seed == null) {
            toast("Radio unavailable for this artist");
            return;
        }
        final String videoId = seed;
        IO.execute(() -> {
            List<Track> radio = fetchRadio(videoId);
            main.post(() -> {
                if (!isAttachedToWindow()) return;
                if (radio.isEmpty()) {
                    toast("Radio unavailable for this artist");
                    return;
                }
                hideArtistSheet();
                setSource("Radio"); showTracks(radio, false);
                playAt(0);
            });
        });
    }

    // ---- shared helpers for feed/library/playlists ----

    private LinearLayout.LayoutParams matchWrapX() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private android.graphics.drawable.GradientDrawable solidBg(int radiusDp, int color) {
        android.graphics.drawable.GradientDrawable d =
                new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(radiusDp));
        d.setColor(color);
        return d;
    }

    private android.graphics.drawable.GradientDrawable ovalBg(int color) {
        android.graphics.drawable.GradientDrawable d =
                new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    private void slideUpPanel(View v) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        int h = getHeight() > 0 ? getHeight() : dp(600);
        v.setTranslationY(h);
        v.animate().translationY(0f).setDuration(240L)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .start();
    }

    private android.widget.ImageView thumbView(Track t, int radiusDp) {
        android.widget.ImageView iv = new android.widget.ImageView(context);
        iv.setBackground(accentWash(radiusDp));
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        final int r = radiusDp;
        iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(r));
            }
        });
        iv.setClipToOutline(true);
        if (t != null) loadArtInto(iv, t, false);
        return iv;
    }

    private String durText(Track t) {
        if (t == null || t.subtitle == null) return "";
        String[] parts = t.subtitle.split("[\u00b7\u2022]");
        for (int i = parts.length - 1; i >= 0; i--) {
            String s = parts[i].trim();
            if (s.matches("\\d+:\\d{2}(:\\d{2})?")) return s;
        }
        return "";
    }

    private String subLine(Track t) {
        String artist = artistOf(t);
        String d = durText(t);
        if (artist.isEmpty()) return d;
        return d.isEmpty() ? artist : artist + " \u00b7 " + d;
    }

    static int parseDurationSec(String subtitle) {
        if (subtitle == null) return -1;
        String[] parts = subtitle.split("[\u00b7\u2022]");
        for (int i = parts.length - 1; i >= 0; i--) {
            String s = parts[i].trim();
            java.util.regex.Matcher m =
                    java.util.regex.Pattern.compile("^(\\d+):(\\d{2})(?::(\\d{2}))?$").matcher(s);
            if (m.matches()) {
                int a = Integer.parseInt(m.group(1));
                int b = Integer.parseInt(m.group(2));
                if (m.group(3) != null) return a * 3600 + b * 60 + Integer.parseInt(m.group(3));
                return a * 60 + b;
            }
        }
        return -1;
    }

    private static String fmtTotalSec(int sec) {
        if (sec < 0) return "";
        int h = sec / 3600;
        int m = (sec % 3600) / 60;
        int s = sec % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.US, "%d:%02d", m, s);
    }

    private int totalDurationSec(java.util.List<Track> tracks) {
        int sum = 0;
        for (Track t : tracks) {
            int d = parseDurationSec(t.subtitle);
            if (d < 0) return -1;
            sum += d;
        }
        return sum;
    }

    // ---- play counts / top tracks ----

    private void loadPlayCounts() {
        String data = musicPrefs().getString("play_counts", "");
        if (data.isEmpty()) return;
        for (String line : data.split("\n")) {
            int first = line.indexOf('\t');
            if (first < 0) continue;
            int second = line.indexOf('\t', first + 1);
            if (second < 0) continue;
            try {
                String key = line.substring(0, first);
                int c = Integer.parseInt(line.substring(first + 1, second));
                String rest = line.substring(second + 1);
                Track t = parseTrackLine(rest);
                playCounts.put(key, c);
                if (t != null) countTracks.put(key, t);
            } catch (RuntimeException ignored) { }
        }
    }

    private void savePlayCounts() {
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, Integer> e : playCounts.entrySet()) {
            Track t = countTracks.get(e.getKey());
            if (t == null) continue;
            lines.add(e.getKey() + "\t" + e.getValue() + "\t" + trackLine(t));
        }
        musicPrefs().edit().putString("play_counts", String.join("\n", lines)).apply();
    }

    private java.util.List<Track> top50Tracks() {
        java.util.List<java.util.Map.Entry<String, Integer>> es =
                new java.util.ArrayList<>(playCounts.entrySet());
        es.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        java.util.List<Track> out = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, Integer> e : es) {
            Track t = countTracks.get(e.getKey());
            if (t != null) out.add(t);
            if (out.size() >= 50) break;
        }
        return out;
    }

    // ---- search history ----

    private void loadSearchHistory() {
        String data = musicPrefs().getString("search_history_data", "");
        if (!data.isEmpty()) {
            for (String l : data.split("\n")) {
                if (!l.isEmpty()) searchHistory.add(decField(l));
            }
        }
    }

    private void saveSearchHistory() {
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String q : searchHistory) lines.add(encField(q));
        musicPrefs().edit().putString("search_history_data", String.join("\n", lines)).apply();
    }

    private void recordSearchHistory(String q) {
        if (q == null || q.trim().isEmpty()) return;
        searchHistory.remove(q);
        searchHistory.add(0, q);
        while (searchHistory.size() > 10) searchHistory.remove(searchHistory.size() - 1);
        saveSearchHistory();
    }

    private void showSearchHistoryBox() {
        if (searchHistBox == null) return;
        searchHistBox.removeAllViews();
        if (searchHistory.isEmpty()) {
            searchHistBox.setVisibility(GONE);
            return;
        }
        for (String q : new java.util.ArrayList<>(searchHistory)) {
            LinearLayout r = row();
            r.setPadding(dp(10), dp(9), dp(6), dp(9));
            r.setClickable(true);
            TextView icon = text("\u25f7", 15f, NovaTheme.DIM);
            icon.setGravity(Gravity.CENTER);
            r.addView(icon, new LinearLayout.LayoutParams(dp(32), -1));
            TextView lab = text(q, 14.5f, NovaTheme.TEXT);
            lab.setPadding(dp(10), 0, dp(6), 0);
            lab.setSingleLine(true);
            lab.setEllipsize(TextUtils.TruncateAt.END);
            r.addView(lab, new LinearLayout.LayoutParams(0, -1, 1f));
            TextView del = text("\u2715", 14f, NovaTheme.DIM);
            del.setPadding(dp(10), dp(6), dp(10), dp(6));
            del.setContentDescription("Remove search");
            del.setOnClickListener(v -> {
                searchHistory.remove(q);
                saveSearchHistory();
                showSearchHistoryBox();
            });
            r.addView(del);
            r.setOnClickListener(v -> {
                queryInput.setText(q);
                queryInput.setSelection(q.length());
                searchHistBox.setVisibility(GONE);
                search();
            });
            searchHistBox.addView(r);
        }
        searchHistBox.setVisibility(VISIBLE);
    }

    // ---- home feed (Recently played / Keep listening / Speed dial / Similar) ----

    private void showHomeFeed() {
        feedMode = true;
        list.animate().cancel();
        list.setAlpha(1f);
        list.removeAllViews();
        rowViews.clear();
        rowTitles.clear();
        java.util.List<Track> hist = loadHistory();
        queue.clear();
        queue.addAll(hist);
        queueIndex = -1;
        setStatus("");
        setSource("Recently played");
        String sig = hist.size() + ":" + (hist.isEmpty() ? ""
                : trackKey(hist.get(0)) + ":" + trackKey(hist.get(hist.size() - 1)));
        if (sig.equals(feedSig) && list.getChildCount() > 0) return;
        feedSig = sig;
        if (hist.isEmpty()) return;

        LinearLayout head = row();
        head.setPadding(dp(4), dp(12), dp(4), dp(8));
        TextView h1 = text("Recently played", 22f, NovaTheme.TEXT);
        h1.setTypeface(NovaType.strong());
        head.addView(h1, new LinearLayout.LayoutParams(0, -1, 1f));
        TextView playAll = deskButton("\u25b6", false);
        playAll.setContentDescription("Play all");
        playAll.setBackground(ovalBg(MUSIC_GREEN));
        playAll.setTextColor(0xFF000000);
        playAll.setPadding(0, 0, 0, 0);
        head.addView(playAll, new LinearLayout.LayoutParams(dp(44), dp(44)));
        playAll.setOnClickListener(v -> {
            if (!queue.isEmpty()) playAt(0);
        });
        list.addView(head, matchWrapX());

        int cardCount = Math.min(8, hist.size());
        for (int start = 0; start < cardCount; start += 2) {
            LinearLayout pair = row();
            for (int i = start; i < Math.min(start + 2, cardCount); i++) {
                final int index = i;
                final Track t = hist.get(i);
                LinearLayout card = row();
                card.setBackground(solidBg(6, 0xFF2B2B2B));
                card.setClickable(true);
                android.view.View th = thumbView(t, 0);
                th.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(android.view.View v,
                                                     android.graphics.Outline o) {
                        o.setRoundRect(0, 0, v.getWidth() + dp(6), v.getHeight(), dp(6));
                    }
                });
                th.setClipToOutline(true);
                card.addView(th, new LinearLayout.LayoutParams(dp(54), dp(54)));
                TextView title = text(t.title, 13f, NovaTheme.TEXT);
                title.setTypeface(NovaType.strong());
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setPadding(dp(10), 0, dp(8), 0);
                card.addView(title, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                Motion.applyPressSoft(card);
                card.setOnClickListener(v -> playAt(index));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(54), 1f);
                if (i > start) lp.leftMargin = dp(8);
                pair.addView(card, lp);
            }
            LinearLayout.LayoutParams pairLp = matchWrapX();
            pairLp.bottomMargin = dp(8);
            list.addView(pair, pairLp);
        }

        // Keep listening grid
        TextView h2 = text("Keep listening", 22f, NovaTheme.TEXT);
        h2.setTypeface(NovaType.strong());
        h2.setPadding(dp(4), dp(18), dp(4), dp(8));
        list.addView(h2);
        int gridCount = Math.min(6, hist.size());
        for (int start = 0; start < gridCount; start += 3) {
            LinearLayout gridRow = row();
            int end = Math.min(start + 3, gridCount);
            for (int i = start; i < end; i++) {
                final int index = i;
                final Track t = hist.get(i);
                LinearLayout cellCol = new LinearLayout(context);
                cellCol.setOrientation(LinearLayout.VERTICAL);
                cellCol.setClickable(true);
                FrameLayout artBox = new FrameLayout(context);
                artBox.setBackground(accentWash(12));
                artBox.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(android.view.View v,
                                                     android.graphics.Outline o) {
                        o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(6));
                    }
                });
                artBox.setClipToOutline(true);
                android.widget.ImageView art = new android.widget.ImageView(context);
                art.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                loadArtInto(art, t, false);
                artBox.addView(art, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                TextView playGlyph = text("\u25b6", 15f, 0xFFFFFFFF);
                playGlyph.setGravity(Gravity.CENTER);
                playGlyph.setBackground(ovalBg(0x66000000));
                playGlyph.setVisibility(GONE);
                artBox.addView(playGlyph, new FrameLayout.LayoutParams(
                        dp(38), dp(38), Gravity.CENTER));
                cellCol.addView(artBox, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(104)));
                TextView title = text(t.title, 13.5f, NovaTheme.TEXT);
                title.setTypeface(NovaType.strong());
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setPadding(0, dp(8), 0, 0);
                cellCol.addView(title);
                TextView sub = text(subLine(t), 11f, NovaTheme.DIM);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(0, dp(2), 0, 0);
                cellCol.addView(sub);
                Motion.applyPressSoft(cellCol);
                cellCol.setOnClickListener(v -> playAt(index));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                if (i > start) lp.leftMargin = dp(10);
                gridRow.addView(cellCol, lp);
            }
            for (int s2 = end - start; s2 < 3; s2++) {
                gridRow.addView(new View(context),
                        new LinearLayout.LayoutParams(0, -1, 1f));
            }
            LinearLayout.LayoutParams grp = matchWrapX();
            grp.topMargin = dp(4);
            grp.bottomMargin = dp(6);
            list.addView(gridRow, grp);
        }

        // Speed dial pager
        TextView h3 = text("Speed dial", 20f, MUSIC_GREEN);
        h3.setTypeface(NovaType.strong());
        h3.setPadding(dp(4), dp(18), dp(4), dp(8));
        list.addView(h3);
        final int dialCount = Math.min(9, hist.size());
        final int pages = (dialCount + 8) / 9;
        final int pageWdp = (int) (getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density) - 24;
        final int pageWpx = (int) (pageWdp * getResources().getDisplayMetrics().density);
        android.widget.HorizontalScrollView pager =
                new android.widget.HorizontalScrollView(context);
        pager.setHorizontalScrollBarEnabled(false);
        LinearLayout pagesRow = new LinearLayout(context);
        pagesRow.setOrientation(LinearLayout.HORIZONTAL);
        pager.addView(pagesRow, new android.widget.HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int page = 0; page < pages; page++) {
            LinearLayout pageBox = new LinearLayout(context);
            pageBox.setOrientation(LinearLayout.VERTICAL);
            for (int r = 0; r < 3; r++) {
                LinearLayout gridRow = row();
                pageBox.addView(gridRow, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(96)));
                for (int c = 0; c < 3; c++) {
                    final int gi = page * 9 + r * 3 + c;
                    FrameLayout tile = new FrameLayout(context);
                    tile.setBackground(accentWash(10));
                    tile.setClickable(true);
                    if (gi < dialCount) {
                        final Track t = hist.get(gi);
                        android.widget.ImageView art = new android.widget.ImageView(context);
                        art.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                        loadArtInto(art, t, false);
                        tile.addView(art, new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
                        View shade = new View(context);
                        android.graphics.drawable.GradientDrawable shadeGrad =
                                new android.graphics.drawable.GradientDrawable(
                                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                                        new int[]{0x00000000, 0xC0000000});
                        shade.setBackground(shadeGrad);
                        tile.addView(shade, new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, dp(44), Gravity.BOTTOM));
                        TextView cap = text(t.title, 12.5f, NovaTheme.TEXT);
                        cap.setTypeface(NovaType.strong());
                        cap.setSingleLine(true);
                        cap.setEllipsize(TextUtils.TruncateAt.END);
                        cap.setPadding(dp(8), dp(4), dp(8), dp(8));
                        tile.addView(cap, new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
                        Motion.applyPressSoft(tile);
                        tile.setOnClickListener(v -> playAt(gi));
                    }
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                    lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                    gridRow.addView(tile, lp);
                }
            }
            pagesRow.addView(pageBox, new LinearLayout.LayoutParams(dp(pageWdp),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        list.addView(pager, matchWrapX());
        if (pages > 1) {
            final LinearLayout dotsRow = new LinearLayout(context);
            dotsRow.setOrientation(LinearLayout.HORIZONTAL);
            dotsRow.setGravity(Gravity.CENTER);
            final java.util.List<TextView> dots = new java.util.ArrayList<>();
            for (int i = 0; i < pages; i++) {
                TextView d = text("\u25cf", 8f, i == 0 ? MUSIC_GREEN : 0xFF555B63);
                d.setPadding(dp(3), dp(4), dp(3), dp(4));
                dots.add(d);
                dotsRow.addView(d);
            }
            list.addView(dotsRow, matchWrapX());
            pager.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
                if (pageWpx <= 0) return;
                int page = Math.min(pages - 1, Math.max(0, (sx + pageWpx / 2) / pageWpx));
                for (int i = 0; i < dots.size(); i++) {
                    dots.get(i).setTextColor(i == page ? MUSIC_GREEN : 0xFF555B63);
                }
            });
        }

        String artist = artistOf(hist.get(0));
        if (!artist.isEmpty()) similarSection(artist);
    }

    private void similarSection(final String artist) {
        LinearLayout head = row();
        head.setPadding(dp(4), dp(18), dp(4), dp(8));
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setClickable(true);
        FrameLayout circ = new FrameLayout(context);
        android.widget.ImageView cimg = new android.widget.ImageView(context);
        cimg.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        cimg.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        cimg.setClipToOutline(true);
        Track first = queue.isEmpty() ? null : queue.get(0);
        if (first != null) loadArtInto(cimg, first, false);
        circ.addView(cimg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        head.addView(circ, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(12), 0, dp(6), 0);
        TextView eyebrow = text("Similar to", 11f, NovaTheme.DIM);
        labels.addView(eyebrow);
        TextView name = text(artist, 20f, MUSIC_GREEN);
        name.setTypeface(NovaType.strong());
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(name);
        head.addView(labels, new LinearLayout.LayoutParams(0, -1, 1f));
        TextView arrow = text("\u2192", 20f, MUSIC_GREEN);
        arrow.setPadding(dp(6), dp(6), dp(6), dp(6));
        head.addView(arrow);
        head.setOnClickListener(v -> openArtistSheet(artist));
        list.addView(head, matchWrapX());

        final android.widget.HorizontalScrollView hsv =
                new android.widget.HorizontalScrollView(context);
        hsv.setHorizontalScrollBarEnabled(false);
        final LinearLayout scards = new LinearLayout(context);
        scards.setOrientation(LinearLayout.HORIZONTAL);
        scards.setPadding(dp(2), dp(2), dp(2), dp(6));
        hsv.addView(scards, new android.widget.HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        list.addView(hsv, matchWrapX());

        IO.execute(() -> {
            java.util.List<Track> res = searchYouTube(artist);
            final java.util.List<Track> out =
                    res.size() > 12 ? new java.util.ArrayList<>(res.subList(0, 12)) : res;
            main.post(() -> {
                if (!feedMode || sourceTabIndex != 0) return;
                similarTracks.clear();
                similarTracks.addAll(out);
                for (int i = 0; i < out.size(); i++) {
                    final int index = i;
                    final Track t = out.get(i);
                    LinearLayout card = new LinearLayout(context);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setClickable(true);
                    FrameLayout artBox = new FrameLayout(context);
                    artBox.setBackground(accentWash(12));
                    artBox.setOutlineProvider(new android.view.ViewOutlineProvider() {
                        @Override public void getOutline(android.view.View v,
                                                         android.graphics.Outline o) {
                            o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12));
                        }
                    });
                    artBox.setClipToOutline(true);
                    android.widget.ImageView art = new android.widget.ImageView(context);
                    art.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    loadArtInto(art, t, false);
                    artBox.addView(art, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
                    card.addView(artBox, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(110)));
                    TextView title = text(t.title, 13f, NovaTheme.TEXT);
                    title.setTypeface(NovaType.strong());
                    title.setMaxLines(2);
                    title.setEllipsize(TextUtils.TruncateAt.END);
                    title.setPadding(0, dp(8), 0, 0);
                    card.addView(title);
                    TextView sub = text(subLine(t), 11f, NovaTheme.DIM);
                    sub.setSingleLine(true);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    sub.setPadding(0, dp(2), 0, 0);
                    card.addView(sub);
                    Motion.applyPressSoft(card);
                    card.setOnClickListener(v -> {
                        setSource(artist);
                        showTracks(new java.util.ArrayList<>(similarTracks), false);
                        playAt(index);
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(124), -1);
                    lp.rightMargin = dp(10);
                    scards.addView(card, lp);
                }
            });
        });
    }

    // ---- action sheet + row menu ----

    private void buildActionSheet() {
        if (actionSheet != null) return;
        actionSheet = new FrameLayout(context);
        actionSheet.setVisibility(GONE);
        actionSheet.setOnClickListener(v -> actionSheet.setVisibility(GONE));
        addView(actionSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        actionSheetBox = new LinearLayout(context);
        actionSheetBox.setOrientation(LinearLayout.VERTICAL);
        actionSheetBox.setBackground(solidBg(22, 0xFF171B21));
        actionSheetBox.setPadding(dp(14), dp(10), dp(14), dp(14));
        actionSheetBox.setClickable(true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        lp.leftMargin = dp(10);
        lp.rightMargin = dp(10);
        lp.bottomMargin = dp(76);
        actionSheet.addView(actionSheetBox, lp);
    }

    private void openActionSheet(String title, java.util.List<SheetAction> actions) {
        if (actionSheet == null) buildActionSheet();
        actionSheetBox.removeAllViews();
        if (title != null && !title.isEmpty()) {
            TextView h = text(title, 13f, NovaTheme.DIM);
            h.setPadding(dp(6), dp(4), dp(6), dp(10));
            h.setSingleLine(true);
            h.setEllipsize(TextUtils.TruncateAt.END);
            actionSheetBox.addView(h);
        }
        for (SheetAction a : actions) {
            TextView row = text(a.label, 15f, NovaTheme.TEXT);
            row.setPadding(dp(6), dp(13), dp(6), dp(13));
            row.setClickable(true);
            Motion.applyPressSoft(row);
            row.setOnClickListener(v -> {
                actionSheet.setVisibility(GONE);
                a.run.run();
            });
            actionSheetBox.addView(row);
        }
        actionSheet.setVisibility(VISIBLE);
        slideUpPanel(actionSheetBox);
    }

    private void openRowMenu(final Track t, final boolean inPlaylist, final int playlistIndex) {
        if (t == null) return;
        java.util.List<SheetAction> actions = new java.util.ArrayList<>();
        actions.add(new SheetAction("Play next", () -> {
            int at = queueIndex + 1;
            if (at < 0) at = 0;
            if (at > queue.size()) at = queue.size();
            queue.add(at, t);
            if (sheetOpen) rebuildQueueList();
        }));
        actions.add(new SheetAction("Add to queue", () -> {
            queue.add(t);
            if (sheetOpen) rebuildQueueList();
        }));
        actions.add(new SheetAction("Add to playlist", () -> openPlaylistPicker(t)));
        if (t.localUri == null) {
            actions.add(new SheetAction("Download", () -> downloadTrack(t)));
        }
        final String artist = artistOf(t);
        if (!artist.isEmpty()) {
            actions.add(new SheetAction("Go to artist", () -> openArtistSheet(artist)));
        }
        actions.add(new SheetAction(isLiked(t) ? "Unlike" : "Like", () -> {
            toggleLike(t);
            refreshTransportLabels();
        }));
        if (inPlaylist) {
            actions.add(new SheetAction("Remove from playlist", () -> {
                if (playlistIndex >= 0 && playlistIndex < plDisplayTracks.size()) {
                    Track removed = plDisplayTracks.get(playlistIndex);
                    plTracks.remove(removed);
                    if (plCurrent != null) {
                        plCurrent.tracks.remove(removed);
                        savePlaylists();
                    }
                    rebuildPlaylistRows();
                }
            }));
        }
        openActionSheet(t.title, actions);
    }

    // ---- playlists store ----

    private void loadPlaylists() {
        String data = musicPrefs().getString("playlists_data", "");
        if (data.isEmpty()) return;
        Playlist cur = null;
        for (String line : data.split("\n")) {
            if (line.startsWith("P\t")) {
                String[] parts = line.split("\t", -1);
                if (parts.length < 3) {
                    cur = null;
                    continue;
                }
                cur = new Playlist();
                try {
                    cur.id = Integer.parseInt(parts[1]);
                } catch (RuntimeException e) {
                    cur.id = 0;
                }
                cur.name = decField(parts[2]);
                playlists.add(cur);
            } else if (cur != null) {
                Track t = parseTrackLine(line);
                if (t != null) cur.tracks.add(t);
            }
        }
    }

    private void savePlaylists() {
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (Playlist pl : playlists) {
            lines.add("P\t" + pl.id + "\t" + encField(pl.name));
            for (Track t : pl.tracks) lines.add(trackLine(t));
        }
        musicPrefs().edit().putString("playlists_data", String.join("\n", lines)).apply();
    }

    private int nextPlaylistId() {
        int max = 0;
        for (Playlist pl : playlists) max = Math.max(max, pl.id);
        return max + 1;
    }

    private void addTrackToPlaylist(Playlist pl, Track t) {
        if (pl == null || t == null) return;
        String key = trackKey(t);
        for (Track x : pl.tracks) {
            if (key.equals(trackKey(x))) return;
        }
        pl.tracks.add(t);
        savePlaylists();
    }

    private java.util.List<Track> cachedTracksList() {
        java.util.List<Track> out = new java.util.ArrayList<>();
        java.io.File[] files = cacheDir().listFiles();
        if (files == null) return out;
        java.util.Arrays.sort(files,
                (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        java.util.Map<String, Track> lookup = new java.util.HashMap<>();
        for (Track t : loadHistory()) {
            if (t.videoId != null) lookup.put(t.videoId, t);
        }
        for (Track t : loadLikedTracks()) {
            if (t.videoId != null) lookup.put(t.videoId, t);
        }
        for (Playlist pl : playlists) {
            for (Track t : pl.tracks) {
                if (t.videoId != null) lookup.put(t.videoId, t);
            }
        }
        for (java.io.File f : files) {
            String n = f.getName();
            if (!n.endsWith(".m4a") && !n.endsWith(".webm")) continue;
            String vid = n.substring(0, n.length() - 4);
            Track t = lookup.get(vid);
            if (t == null) {
                t = new Track();
                t.videoId = vid;
                t.title = vid;
                t.subtitle = "Cached";
            }
            out.add(t);
        }
        return out;
    }

    // ---- library tab ----

    private void buildLibraryPage() {
        feedMode = false;
        list.animate().cancel();
        list.setAlpha(1f);
        list.removeAllViews();
        rowViews.clear();
        rowTitles.clear();
        queue.clear();
        queueIndex = -1;
        setStatus("");
        setSource("Library");
        TextView head = text("Your library", 22f, NovaTheme.TEXT);
        head.setTypeface(NovaType.strong());
        head.setPadding(dp(4), dp(12), dp(4), dp(10));
        list.addView(head);

        String[][] meta = {
                {"\u2661", "Liked", loadLikedTracks().size() + " songs"},
                {"\u2713", "Downloaded", "On this device"},
                {"\u21c4", "Cached", cachedTracksList().size() + " songs"},
                {"\u2197", "My Top 50", Math.min(50, playCounts.size()) + " songs"},
        };
        Runnable[] actions = {
                () -> selectTab(2),
                () -> selectTab(1),
                () -> openPlaylistPage(cachedTracksList(), "Cached", true, null),
                () -> openPlaylistPage(top50Tracks(), "My Top 50", true, null),
        };
        int total = meta.length + playlists.size() + 1;
        for (int start = 0; start < total; start += 2) {
            LinearLayout gridRow = row();
            LinearLayout.LayoutParams grp = matchWrapX();
            grp.bottomMargin = dp(10);
            list.addView(gridRow, grp);
            for (int c = 0; c < 2; c++) {
                int idx = start + c;
                if (idx >= total) {
                    gridRow.addView(new View(context),
                            new LinearLayout.LayoutParams(0, -1, 1f));
                    continue;
                }
                String glyph;
                String label;
                String sub;
                Runnable act;
                if (idx < meta.length) {
                    glyph = meta[idx][0];
                    label = meta[idx][1];
                    sub = meta[idx][2];
                    act = actions[idx];
                } else if (idx < meta.length + playlists.size()) {
                    Playlist pl = playlists.get(idx - meta.length);
                    glyph = "\u266b";
                    label = pl.name;
                    sub = pl.tracks.size() + " songs";
                    act = () -> openPlaylistPage(pl.tracks, pl.name, false, pl);
                } else {
                    glyph = "+";
                    label = "New playlist";
                    sub = "Create";
                    act = () -> startCreatePlaylist(null);
                }
                final Runnable run = act;
                LinearLayout tile = new LinearLayout(context);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER_HORIZONTAL);
                tile.setBackground(cell(16));
                tile.setPadding(dp(12), dp(18), dp(12), dp(14));
                tile.setClickable(true);
                TextView g = text(glyph, 34f, MUSIC_GREEN);
                g.setGravity(Gravity.CENTER);
                tile.addView(g, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
                TextView lab = text(label, 15f, NovaTheme.TEXT);
                lab.setTypeface(NovaType.strong());
                lab.setGravity(Gravity.CENTER);
                lab.setSingleLine(true);
                lab.setEllipsize(TextUtils.TruncateAt.END);
                lab.setPadding(0, dp(6), 0, 0);
                tile.addView(lab, matchWrapX());
                TextView sb = text(sub, 11f, NovaTheme.DIM);
                sb.setGravity(Gravity.CENTER);
                sb.setSingleLine(true);
                tile.addView(sb, matchWrapX());
                Motion.applyPressSoft(tile);
                tile.setOnClickListener(v -> run.run());
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(148), 1f);
                if (c == 1) lp.leftMargin = dp(10);
                gridRow.addView(tile, lp);
            }
        }
    }

    // ---- playlist detail page ----

    private TextView circleView(String glyph, int sizeDp,
                                android.graphics.drawable.Drawable bg, int color) {
        TextView v = text(glyph, 20f, color);
        v.setGravity(Gravity.CENTER);
        v.setBackground(bg);
        v.setContentDescription(glyph);
        return v;
    }

    private void buildPlaylistSheet() {
        playlistSheet = new FrameLayout(context);
        playlistSheet.setBackgroundColor(NovaTheme.BG);
        playlistSheet.setVisibility(GONE);
        addView(playlistSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(12));
        playlistSheet.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout head = row();
        TextView back = text("\u2190", 20f, NovaTheme.TEXT);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(6), dp(6), dp(12), dp(6));
        back.setContentDescription("Back");
        back.setOnClickListener(v -> playlistSheet.setVisibility(GONE));
        head.addView(back);
        plHeadTitle = text("", 19f, NovaTheme.TEXT);
        plHeadTitle.setTypeface(NovaType.strong());
        plHeadTitle.setSingleLine(true);
        plHeadTitle.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(plHeadTitle, new LinearLayout.LayoutParams(0, -1, 1f));
        TextView findBtn = text("\ud83d\udd0d", 17f, NovaTheme.TEXT);
        findBtn.setGravity(Gravity.CENTER);
        findBtn.setContentDescription("Filter");
        head.addView(findBtn, new LinearLayout.LayoutParams(dp(40), -1));
        findBtn.setOnClickListener(v -> {
            if (plFilterRow.getVisibility() == VISIBLE) {
                plFilterRow.setVisibility(GONE);
                plFilterInput.setText("");
            } else {
                plFilterRow.setVisibility(VISIBLE);
                plFilterInput.requestFocus();
            }
        });
        col.addView(head, matchWrapX());

        plFilterRow = new LinearLayout(context);
        plFilterRow.setOrientation(LinearLayout.HORIZONTAL);
        plFilterRow.setVisibility(GONE);
        plFilterInput = new EditText(context);
        plFilterInput.setSingleLine(true);
        plFilterInput.setHint("Filter");
        plFilterInput.setTextColor(NovaTheme.TEXT);
        plFilterInput.setHintTextColor(NovaTheme.DIM);
        plFilterInput.setTextSize(14f);
        plFilterInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        plFilterInput.setBackground(cell(16));
        plFilterRow.addView(plFilterInput, new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams filterLp = matchWrapX();
        filterLp.topMargin = dp(8);
        col.addView(plFilterRow, filterLp);
        plFilterInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                rebuildPlaylistRows();
            }
        });

        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout contentCol = new LinearLayout(context);
        contentCol.setOrientation(LinearLayout.VERTICAL);
        contentCol.setPadding(0, 0, 0, dp(16));
        sc.addView(contentCol, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        plArtBox = new FrameLayout(context);
        plArtBox.setBackground(cell(8));
        plArtBox.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(8));
            }
        });
        plArtBox.setClipToOutline(true);
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(dp(220), dp(220));
        artLp.gravity = Gravity.CENTER_HORIZONTAL;
        artLp.topMargin = dp(10);
        contentCol.addView(plArtBox, artLp);

        plTitleView = text("", 26f, NovaTheme.TEXT);
        plTitleView.setTypeface(NovaType.strong());
        plTitleView.setGravity(Gravity.CENTER);
        plTitleView.setPadding(dp(16), dp(14), dp(16), 0);
        contentCol.addView(plTitleView, matchWrapX());
        plSubView = text("", 13f, NovaTheme.DIM);
        plSubView.setGravity(Gravity.CENTER);
        plSubView.setPadding(dp(16), dp(6), dp(16), 0);
        contentCol.addView(plSubView, matchWrapX());

        LinearLayout acts = row();
        acts.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams actsLp = matchWrapX();
        actsLp.topMargin = dp(12);
        actsLp.height = dp(84);
        contentCol.addView(acts, actsLp);
        plShuffleBtn = circleView("\u21c4", 56, cell(28), NovaTheme.DIM);
        plShuffleBtn.setContentDescription("Shuffle");
        acts.addView(plShuffleBtn, new LinearLayout.LayoutParams(dp(56), dp(56)));
        plShuffleBtn.setOnClickListener(v -> {
            shuffleMode = !shuffleMode;
            refreshPlaylistShuffleStyle();
            refreshTransportLabels();
        });
        TextView playCircle = circleView("\u25b6", 84, accent(42), NovaTheme.BG);
        playCircle.setTextSize(28f);
        playCircle.setContentDescription("Play");
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(dp(84), dp(84));
        playLp.leftMargin = dp(14);
        playLp.rightMargin = dp(14);
        acts.addView(playCircle, playLp);
        playCircle.setOnClickListener(v -> playPlaylistFrom(0));
        TextView menucirc = circleView("\u22ee", 56, cell(28), NovaTheme.TEXT);
        menucirc.setContentDescription("Playlist options");
        acts.addView(menucirc, new LinearLayout.LayoutParams(dp(56), dp(56)));
        menucirc.setOnClickListener(v -> openPlaylistMenu());

        LinearLayout sortRow = row();
        sortRow.setPadding(dp(4), dp(14), dp(4), dp(8));
        plSortView = text(sortLabel(), 13f, MUSIC_GREEN);
        plSortView.setClickable(true);
        plSortView.setPadding(dp(4), dp(6), dp(12), dp(6));
        sortRow.addView(plSortView);
        View spacer = new View(context);
        sortRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView lockView = text("\ud83d\udd12", 15f, NovaTheme.DIM);
        lockView.setTag("plLock");
        sortRow.addView(lockView);
        contentCol.addView(sortRow, matchWrapX());
        plSortView.setOnClickListener(v -> {
            plSortMode = (plSortMode + 1) % 4;
            plSortView.setText(sortLabel());
            rebuildPlaylistRows();
        });

        plList = new LinearLayout(context);
        plList.setOrientation(LinearLayout.VERTICAL);
        contentCol.addView(plList, matchWrapX());

        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = dp(4);
        col.addView(sc, scLp);
    }

    private String sortLabel() {
        String[] labels = {"Custom order", "Title A-Z", "Shortest first", "Longest first"};
        return labels[plSortMode];
    }

    private void refreshPlaylistShuffleStyle() {
        if (plShuffleBtn == null) return;
        plShuffleBtn.setBackground(shuffleMode ? accent(28) : cell(28));
        plShuffleBtn.setTextColor(shuffleMode ? NovaTheme.BG : NovaTheme.DIM);
    }

    private void openPlaylistPage(java.util.List<Track> tracks, String name,
                                  boolean auto, Playlist pl) {
        if (playlistSheet == null) buildPlaylistSheet();
        plTracks = new java.util.ArrayList<>(tracks);
        plCurrent = pl;
        plAuto = auto;
        plName = name;
        plSortMode = 0;
        if (plFilterInput != null) plFilterInput.setText("");
        if (plFilterRow != null) plFilterRow.setVisibility(GONE);
        fillPlaylistHeader();
        rebuildPlaylistRows();
        playlistSheet.setVisibility(VISIBLE);
        slideUpPanel(playlistSheet);
    }

    private void fillPlaylistHeader() {
        if (playlistSheet == null) return;
        plHeadTitle.setText(plName);
        plTitleView.setText(plName);
        int total = totalDurationSec(plTracks);
        plSubView.setText(plTracks.size() + " songs"
                + (total >= 0 ? " \u00b7 " + fmtTotalSec(total) : ""));
        plSortView.setText(sortLabel());
        View lock = null;
        View found = null;
        // lock glyph visibility follows auto playlists
        plArtBox.removeAllViews();
        if (plTracks.isEmpty()) {
            TextView glyph = text("\u266a", 64f, NovaTheme.DIM);
            glyph.setGravity(Gravity.CENTER);
            plArtBox.addView(glyph, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else if (plTracks.size() >= 4) {
            LinearLayout rows = new LinearLayout(context);
            rows.setOrientation(LinearLayout.VERTICAL);
            for (int r = 0; r < 2; r++) {
                LinearLayout rowL = row();
                rows.addView(rowL, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                for (int c = 0; c < 2; c++) {
                    Track t = plTracks.get(r * 2 + c);
                    android.widget.ImageView iv = new android.widget.ImageView(context);
                    iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    iv.setBackground(accentWash(0));
                    loadArtInto(iv, t, false);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                    lp.setMargins(dp(1), dp(1), dp(1), dp(1));
                    rowL.addView(iv, lp);
                }
            }
            plArtBox.addView(rows, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            android.widget.ImageView iv = new android.widget.ImageView(context);
            iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            loadArtInto(iv, plTracks.get(0), true);
            plArtBox.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (!plAuto && plCurrent != null) {
            TextView edit = text("\u270e", 17f, NovaTheme.TEXT);
            edit.setGravity(Gravity.CENTER);
            edit.setBackground(ovalBg(0xAA000000));
            edit.setContentDescription("Rename playlist");
            FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(
                    dp(44), dp(44), Gravity.BOTTOM | Gravity.END);
            elp.bottomMargin = dp(10);
            elp.rightMargin = dp(10);
            plArtBox.addView(edit, elp);
            edit.setOnClickListener(v -> showCreatePlaylistDialog(plCurrent.name, name -> {
                if (name != null && !name.trim().isEmpty()) {
                    plCurrent.name = name.trim();
                    plName = plCurrent.name;
                    savePlaylists();
                    fillPlaylistHeader();
                    plHeadTitle.setText(plName);
                    if (libraryMode) buildLibraryPage();
                }
            }));
        }
        refreshPlaylistShuffleStyle();
    }

    private void rebuildPlaylistRows() {
        if (plList == null) return;
        plList.removeAllViews();
        plDisplayTracks = new java.util.ArrayList<>(plTracks);
        if (plSortMode == 1) {
            plDisplayTracks.sort((a, b) -> String.valueOf(a.title)
                    .compareToIgnoreCase(String.valueOf(b.title)));
        } else if (plSortMode == 2 || plSortMode == 3) {
            final boolean asc = plSortMode == 2;
            plDisplayTracks.sort((a, b) -> {
                int da = parseDurationSec(a.subtitle);
                int db = parseDurationSec(b.subtitle);
                if (da < 0) da = Integer.MAX_VALUE;
                if (db < 0) db = Integer.MAX_VALUE;
                return asc ? Integer.compare(da, db) : Integer.compare(db, da);
            });
        }
        String filter = "";
        if (plFilterInput != null) {
            filter = plFilterInput.getText().toString().trim().toLowerCase(Locale.US);
        }
        java.util.List<Track> shown = new java.util.ArrayList<>();
        for (Track t : plDisplayTracks) {
            String hay = (t.title + " " + (t.subtitle == null ? "" : t.subtitle))
                    .toLowerCase(Locale.US);
            if (filter.isEmpty() || hay.contains(filter)) shown.add(t);
        }
        plDisplayTracks = shown;
        if (shown.isEmpty()) {
            TextView empty = text(plTracks.isEmpty()
                    ? "The playlist is empty" : "No matches", 14f, NovaTheme.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(28), dp(16), dp(28));
            plList.addView(empty, matchWrapX());
            return;
        }
        boolean numbered = "My Top 50".equals(plName);
        Track playing = currentTrack();
        for (int i = 0; i < shown.size(); i++) {
            final int index = i;
            final Track t = shown.get(i);
            boolean isPlaying = t == playing;
            LinearLayout r = row();
            r.setPadding(dp(8), dp(8), dp(8), dp(8));
            r.setBackground(isPlaying ? accentWash(12) : null);
            r.setClickable(true);
            if (numbered) {
                TextView num = text(String.valueOf(i + 1), 13f, NovaTheme.DIM);
                num.setGravity(Gravity.CENTER);
                num.setTypeface(NovaType.mono());
                r.addView(num, new LinearLayout.LayoutParams(dp(30), -1));
            } else {
                r.addView(thumbView(t, 8), new LinearLayout.LayoutParams(dp(48), dp(48)));
            }
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(10), 0, dp(6), 0);
            TextView title = text(t.title, 15.5f, isPlaying ? MUSIC_GREEN : NovaTheme.TEXT);
            title.setTypeface(NovaType.strong());
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(title);
            boolean downloaded = t.localUri != null;
            if (!downloaded && t.videoId != null) {
                java.io.File cf = cacheFileFor(t);
                downloaded = cf != null && cf.exists();
            }
            TextView sub = text((downloaded ? "\u2713 " : "") + subLine(t), 12f, NovaTheme.DIM);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setPadding(0, dp(2), 0, 0);
            labels.addView(sub);
            r.addView(labels, new LinearLayout.LayoutParams(0, -1, 1f));
            TextView dots = text("\u22ee", 16f, NovaTheme.DIM);
            dots.setPadding(dp(8), dp(8), dp(4), dp(8));
            dots.setContentDescription("More options");
            dots.setOnClickListener(v -> openRowMenu(t, true, index));
            r.addView(dots);
            Motion.applyPressSoft(r);
            r.setOnClickListener(v -> playPlaylistFrom(index));
            LinearLayout.LayoutParams lp = matchWrapX();
            lp.bottomMargin = dp(6);
            plList.addView(r, lp);
        }
    }

    private void playPlaylistFrom(int idx) {
        if (plDisplayTracks.isEmpty()) return;
        queue.clear();
        queue.addAll(plDisplayTracks);
        setSource(plName);
        int start = idx;
        if (idx == 0 && shuffleMode && queue.size() > 1) {
            start = (int) (Math.random() * queue.size());
        }
        playAt(start);
        rebuildPlaylistRows();
    }

    private void openPlaylistMenu() {
        if (plAuto || plCurrent == null) return;
        java.util.List<SheetAction> actions = new java.util.ArrayList<>();
        actions.add(new SheetAction("Rename playlist", () ->
                showCreatePlaylistDialog(plCurrent.name, name -> {
                    if (name != null && !name.trim().isEmpty()) {
                        plCurrent.name = name.trim();
                        plName = plCurrent.name;
                        savePlaylists();
                        fillPlaylistHeader();
                        if (libraryMode) buildLibraryPage();
                    }
                })));
        actions.add(new SheetAction("Delete playlist", () -> {
            playlists.remove(plCurrent);
            savePlaylists();
            playlistSheet.setVisibility(GONE);
            if (libraryMode) buildLibraryPage();
        }));
        openActionSheet(plName, actions);
    }

    // ---- create playlist dialog (Spotify-style) ----

    private void buildCreateDialog() {
        createDialog = new FrameLayout(context);
        createDialog.setBackgroundColor(0xCC000000);
        createDialog.setVisibility(GONE);
        createDialog.setOnClickListener(v -> createDialog.setVisibility(GONE));
        addView(createDialog, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(28), 0, dp(28), 0);
        col.setClickable(true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        createDialog.addView(col, lp);
        TextView title = text("Give your playlist a name", 22f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        title.setGravity(Gravity.CENTER);
        col.addView(title, matchWrapX());
        createInput = new EditText(context);
        createInput.setSingleLine(true);
        createInput.setTextSize(26f);
        createInput.setTypeface(NovaType.strong());
        createInput.setGravity(Gravity.CENTER);
        createInput.setTextColor(NovaTheme.TEXT);
        createInput.setBackground(null);
        createInput.setPadding(dp(8), dp(10), dp(8), dp(6));
        LinearLayout.LayoutParams inLp = matchWrapX();
        inLp.topMargin = dp(16);
        col.addView(createInput, inLp);
        View underline = new View(context);
        underline.setBackgroundColor(0x66FFFFFF);
        LinearLayout.LayoutParams uLp = matchWrapX();
        uLp.height = 1;
        col.addView(underline, uLp);
        LinearLayout btns = row();
        btns.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams btnsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(46));
        btnsLp.gravity = Gravity.CENTER_HORIZONTAL;
        btnsLp.topMargin = dp(22);
        col.addView(btns, btnsLp);
        TextView cancel = deskButton("Cancel", false);
        android.graphics.drawable.GradientDrawable outline =
                new android.graphics.drawable.GradientDrawable();
        outline.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        outline.setCornerRadius(dp(23));
        outline.setColor(0x00000000);
        outline.setStroke(dp(1), 0x66FFFFFF);
        cancel.setBackground(outline);
        cancel.setMinWidth(dp(110));
        btns.addView(cancel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, -1));
        cancel.setOnClickListener(v -> createDialog.setVisibility(GONE));
        TextView create = deskButton("Create", true);
        create.setBackground(accent(23));
        create.setMinWidth(dp(110));
        LinearLayout.LayoutParams createLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, -1);
        createLp.leftMargin = dp(12);
        btns.addView(create, createLp);
        Runnable doCreate = () -> {
            String n = createInput.getText().toString().trim();
            createDialog.setVisibility(GONE);
            if (createCallback != null) createCallback.accept(n);
        };
        create.setOnClickListener(v -> doCreate.run());
        createInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                doCreate.run();
                return true;
            }
            return false;
        });
    }

    private void showCreatePlaylistDialog(String prefill,
                                          java.util.function.Consumer<String> callback) {
        if (createDialog == null) buildCreateDialog();
        createCallback = callback;
        createInput.setText(prefill == null ? "" : prefill);
        createInput.setSelection(createInput.getText().length());
        createDialog.setVisibility(VISIBLE);
        createInput.requestFocus();
    }

    private void startCreatePlaylist(Track pending) {
        pendingAddTrack = pending;
        final String def = "My playlist #" + (playlists.size() + 1);
        showCreatePlaylistDialog(def, name -> {
            Playlist pl = new Playlist();
            pl.id = nextPlaylistId();
            pl.name = name == null || name.trim().isEmpty() ? def : name.trim();
            playlists.add(pl);
            savePlaylists();
            Track add = pendingAddTrack;
            pendingAddTrack = null;
            if (add != null) {
                addTrackToPlaylist(pl, add);
                openPlaylistPage(pl.tracks, pl.name, false, pl);
            } else if (libraryMode) {
                buildLibraryPage();
            }
        });
    }

    // ---- add-to-playlist picker ----

    private void buildPickerSheet() {
        pickerSheet = new FrameLayout(context);
        pickerSheet.setBackgroundColor(NovaTheme.BG);
        pickerSheet.setVisibility(GONE);
        addView(pickerSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(12));
        pickerSheet.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout head = row();
        TextView back = text("\u25be", 18f, NovaTheme.TEXT);
        back.setGravity(Gravity.CENTER);
        back.setBackground(cell(20));
        back.setContentDescription("Close");
        head.addView(back, new LinearLayout.LayoutParams(dp(38), dp(38)));
        back.setOnClickListener(v -> pickerSheet.setVisibility(GONE));
        TextView title = text("Add to playlist", 19f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        title.setPadding(dp(10), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, -1, 1f));
        col.addView(head, matchWrapX());
        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        pickerList = new LinearLayout(context);
        pickerList.setOrientation(LinearLayout.VERTICAL);
        pickerList.setPadding(0, dp(12), 0, dp(12));
        sc.addView(pickerList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = dp(4);
        col.addView(sc, scLp);
    }

    private void openPlaylistPicker(final Track t) {
        if (t == null) return;
        if (pickerSheet == null) buildPickerSheet();
        pickerList.removeAllViews();
        LinearLayout newRow = row();
        newRow.setPadding(dp(12), dp(12), dp(12), dp(12));
        newRow.setBackground(cell(16));
        newRow.setClickable(true);
        TextView plus = text("+", 22f, MUSIC_GREEN);
        plus.setGravity(Gravity.CENTER);
        newRow.addView(plus, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView newLab = text("New playlist", 16f, NovaTheme.TEXT);
        newLab.setTypeface(NovaType.strong());
        newLab.setPadding(dp(12), 0, 0, 0);
        newRow.addView(newLab, new LinearLayout.LayoutParams(0, -1, 1f));
        Motion.applyPressSoft(newRow);
        newRow.setOnClickListener(v -> {
            pickerSheet.setVisibility(GONE);
            startCreatePlaylist(t);
        });
        LinearLayout.LayoutParams nlp = matchWrapX();
        nlp.bottomMargin = dp(8);
        pickerList.addView(newRow, nlp);
        for (Playlist pl : playlists) {
            final Playlist target = pl;
            LinearLayout r = row();
            r.setPadding(dp(12), dp(10), dp(12), dp(10));
            r.setBackground(cell(16));
            r.setClickable(true);
            TextView tile = text("\u266b", 18f, MUSIC_GREEN);
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(accentWash(10));
            r.addView(tile, new LinearLayout.LayoutParams(dp(44), dp(44)));
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(12), 0, 0, 0);
            TextView name = text(pl.name, 15.5f, NovaTheme.TEXT);
            name.setTypeface(NovaType.strong());
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(name);
            TextView sub = text(pl.tracks.size() + " songs", 12f, NovaTheme.DIM);
            sub.setPadding(0, dp(2), 0, 0);
            labels.addView(sub);
            r.addView(labels, new LinearLayout.LayoutParams(0, -1, 1f));
            Motion.applyPressSoft(r);
            r.setOnClickListener(v -> {
                addTrackToPlaylist(target, t);
                pickerSheet.setVisibility(GONE);
                if (playlistSheet != null && playlistSheet.getVisibility() == VISIBLE
                        && plCurrent == target) {
                    plTracks = new java.util.ArrayList<>(target.tracks);
                    rebuildPlaylistRows();
                }
            });
            LinearLayout.LayoutParams lp = matchWrapX();
            lp.bottomMargin = dp(8);
            pickerList.addView(r, lp);
        }
        if (playlists.isEmpty()) {
            TextView empty = text("No playlists yet", 13f, NovaTheme.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(20), dp(16), dp(20));
            pickerList.addView(empty);
        }
        pickerSheet.setVisibility(VISIBLE);
        slideUpPanel(pickerSheet);
    }

    private boolean isEmbedOnly(String videoId) {
        return videoId != null && musicPrefs().getStringSet("embed_only_ids",
                java.util.Collections.emptySet()).contains(videoId);
    }

    private void markEmbedOnly(String videoId) {
        if (videoId == null) return;
        java.util.Set<String> set = new java.util.HashSet<>(musicPrefs()
                .getStringSet("embed_only_ids", java.util.Collections.emptySet()));
        if (set.add(videoId)) {
            musicPrefs().edit().putStringSet("embed_only_ids", set).apply();
        }
    }

    private void updateLyricsHighlight(long posMs) {
        updateKaraoke(posMs);
        if (lyricLines.isEmpty()) return;
        int idx = -1;
        for (int i = 0; i < lyricTimes.size(); i++) {
            if (lyricTimes.get(i) <= posMs) idx = i;
            else break;
        }
        if (idx != lyricHighlighted && idx >= 0) {
            lyricHighlighted = idx;
            renderLyricsHighlight();
        }
    }

    /** Single source of truth for what is actually playing: mirrors the
     *  playing track + transport modes into the service statics so the
     *  background service, island and notification never republish a
     *  previous track after an advance. */
    private void syncHeldStatics() {
        Track ct = currentTrack();
        if (ct != null) {
            MusicPlaybackService.heldTitle = ct.title == null ? "" : ct.title;
            MusicPlaybackService.heldSubtitle = ct.subtitle == null ? "" : ct.subtitle;
            MusicPlaybackService.heldVideoId = ct.videoId == null ? "" : ct.videoId;
            if (!playQueue.isEmpty()) {
                MusicPlaybackService.heldQueue = playQueue;
                MusicPlaybackService.heldIndex = playIndex;
            } else {
                MusicPlaybackService.heldIndex = queueIndex;
            }
            MusicPlaybackService.heldSyncAtMs = android.os.SystemClock.uptimeMillis();
        }
        MusicPlaybackService.heldRepeatMode = repeatMode;
        MusicPlaybackService.heldShuffle = shuffleMode;
        MusicPlaybackService.heldSpeed = playSpeed;
    }

    private static String decJs(String s) {
        if (s == null) return "";
        try { return java.net.URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    /** Latch so the several ended signals (JS listener, position poll)
     *  advance the queue exactly once per track end. */
    private boolean markEndedOnce(String vid) {
        long now = android.os.SystemClock.uptimeMillis();
        String key = vid == null || vid.isEmpty() ? trackKey(currentTrack()) : "v:" + vid;
        if (key.equals(lastEndedKey) && now - lastEndedAtMs < 2500) return false;
        lastEndedKey = key;
        lastEndedAtMs = now;
        return true;
    }

    private void publishSession(boolean playing) {
        if (mediaSession == null) return;
        try {
            syncHeldStatics();
            Track nowTrack = currentTrack();
            String artist = nowTrack == null ? "" : artistOf(nowTrack);
            String title = nowTrack != null && nowTrack.title != null
                    && !nowTrack.title.isEmpty() ? nowTrack.title
                    : (currentTitle == null ? "" : currentTitle);
            long duration = 0;
            long position = 0;
            try {
                if (player != null && !embedActive) {
                    duration = Math.max(0, player.getDuration());
                    position = Math.max(0, player.getCurrentPosition());
                } else if (embedActive) {
                    duration = lastEmbedDurMs;
                    position = lastEmbedPosMs;
                }
            } catch (RuntimeException ignored) { }
            android.media.MediaMetadata.Builder meta = new android.media.MediaMetadata.Builder()
                    .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, artist);
            Track ct = currentTrack();
            android.graphics.Bitmap art = ct == null ? null
                    : ART_CACHE.get(trackKey(ct) + "|S");
            MusicPlaybackService.heldArt = art;
            if (art != null) {
                meta.putBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART, art);
            }
            if (duration > 0) {
                meta.putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, duration);
            }
            mediaSession.setMetadata(meta.build());
            mediaSession.setPlaybackState(new android.media.session.PlaybackState.Builder()
                    .setActions(android.media.session.PlaybackState.ACTION_PLAY
                            | android.media.session.PlaybackState.ACTION_PAUSE
                            | android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT
                            | android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS
                            | android.media.session.PlaybackState.ACTION_SEEK_TO
                            | android.media.session.PlaybackState.ACTION_STOP)
                    .setState(playing ? android.media.session.PlaybackState.STATE_PLAYING
                                    : android.media.session.PlaybackState.STATE_PAUSED,
                            position, playing ? 1f : 0f,
                            android.os.SystemClock.elapsedRealtime())
                    .build());
            mediaSession.setActive(true);
        } catch (RuntimeException ignored) { }
    }

    private void selectTab(int idx) {
        sourceTabIndex = idx;
        localMode = idx == 1;
        spotifyMode = idx == 3;
        likedMode = idx == 2;
        libraryMode = idx == 4;
        feedMode = false;
        restyleChips();
        restyleTabs(tabBtns[idx], tabBtns[0], tabBtns[1], tabBtns[2], tabBtns[3], tabBtns[4]);
        if (idx == 0) {
            String q = queryInput.getText().toString().trim();
            if (!q.isEmpty()) search();
            else showRecents();
        } else if (idx == 1) {
            loadLocal();
        } else if (idx == 2) {
            loadLiked();
        } else if (idx == 3) {
            if (spotifyCredentials() == null) {
                showSpotifySetup();
            } else {
                setStatus("");
            }
        } else {
            buildLibraryPage();
        }
    }

    private void setSource(String label) {
        currentSource = label == null ? "" : label;
        if (npSourceName != null) npSourceName.setText("Playing from " + currentSource);
    }

    private TextView[] chipViews;
    private int[] chipTabIds;
    private ImageView[] navIcons;
    private TextView[] navLabels;

    private void restyleChips() {
        if (chipViews == null) return;
        for (int i = 0; i < chipViews.length; i++) {
            boolean on = chipTabIds[i] == sourceTabIndex;
            chipViews[i].setBackground(solidBg(17, on ? MUSIC_GREEN : 0xFF2A2A2A));
            chipViews[i].setTextColor(on ? 0xFF000000 : NovaTheme.TEXT);
        }
        if (navIcons == null) return;
        int active = sourceTabIndex == 2 ? 3 : sourceTabIndex == 4 ? 2 : 0;
        for (int i = 0; i < navIcons.length; i++) {
            int c = i == active ? 0xFFFFFFFF : 0xFFA7A7A7;
            navIcons[i].setColorFilter(c, android.graphics.PorterDuff.Mode.SRC_IN);
            navLabels[i].setTextColor(c);
        }
    }

    private void restyleTabs(TextView active, TextView... all) {
        for (TextView tab : all) {
            if (tab == null) continue;
            boolean on = tab == active;
            tab.setBackground(on ? accent(18) : cell(18));
            tab.setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
            if (on) Motion.pop(tab, 0.92f, 0L, 180L);
        }
    }

    private static java.io.File musicLogFile;
    private static android.content.Context dbgCtx;

    static synchronized void dbg(String msg) {
        android.util.Log.d("NovaMusic", msg);
        try {
            android.content.Context ctx = activePane == null ? null : activePane.context;
            if (ctx != null) dbgCtx = ctx.getApplicationContext();
            ctx = dbgCtx;
            if (ctx == null) return;
            if (musicLogFile == null) {
                java.io.File dir = ctx.getExternalFilesDir(null);
                if (dir == null) return;
                musicLogFile = new java.io.File(dir, "music-debug.log");
            }
            try (java.io.FileWriter w = new java.io.FileWriter(musicLogFile, true)) {
                w.write(msg + "\n");
            }
        } catch (Exception ignored) { }
    }

    private void search() {
        String query = queryInput.getText().toString().trim();
        if (query.isEmpty()) return;
        if (libraryMode) selectTab(0);
        likedMode = false;
        lastQuery = query;
        recordSearchHistory(query);
        setSource("YouTube");
        if (spotifyMode) {
            searchSpotify(query);
            return;
        }
        final int gen = ++searchGen;
        setStatus("Searching\u2026");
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
            setStatus("Music access needed for on-device songs.");
            list.removeAllViews();
            TextView grant = deskButton("Grant music access", true);
            grant.setOnClickListener(v -> requestMusicPermission());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
            lp.topMargin = dp(10);
            list.addView(grant, lp);
            return;
        }
        setStatus("Loading songs\u2026");
        final int gen = ++searchGen;
        IO.execute(() -> {
            List<Track> found = queryLocal();
            main.post(() -> {
                if (gen == searchGen && isAttachedToWindow()) {
                    setSource("On device");
                    showTracks(found, true);
                }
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

    private void setStatus(String text) {
        if (status == null) return;
        status.setText(text == null ? "" : text);
        status.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void highlightPlayingRow() {
        for (int i = 0; i < rowViews.size(); i++) {
            boolean on = i == queueIndex && rowViews.size() == queue.size();
            rowViews.get(i).setBackground(null);
            if (i < rowTitles.size()) {
                rowTitles.get(i).setTextColor(on ? MUSIC_GREEN : NovaTheme.TEXT);
            }
        }
        if (sheetOpen) rebuildQueueList();
    }

    private String trackKey(Track t) {
        if (t == null) return "";
        if (t.videoId != null) return "v:" + t.videoId;
        if (t.localUri != null) return "l:" + t.localUri;
        if (t.spotifyId != null) return "s:" + t.spotifyId;
        return "t:" + (t.title == null ? "" : t.title) + "|" + (t.subtitle == null ? "" : t.subtitle);
    }

    private Track currentTrack() {
        // The playing track wins over whatever list is being browsed:
        // browsing/searching replaces `queue` (and resets queueIndex),
        // but the song actually playing must never change with it.
        if (playingTrack != null) return playingTrack;
        if (queueIndex >= 0 && queueIndex < queue.size()) return queue.get(queueIndex);
        return null;
    }

    private android.content.SharedPreferences musicPrefs() {
        return context.getSharedPreferences("nova_music", Context.MODE_PRIVATE);
    }

    private static String encField(String v) {
        try {
            return java.net.URLEncoder.encode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return v == null ? "" : v;
        }
    }

    private static String decField(String v) {
        try {
            return java.net.URLDecoder.decode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return v == null ? "" : v;
        }
    }

    private String trackLine(Track t) {
        return trackKey(t) + "\t" + encField(t.title) + "\t"
                + encField(normalizeSubtitle(t.subtitle)) + "\t"
                + encField(t.videoId) + "\t" + encField(t.spotifyId) + "\t"
                + encField(t.localUri == null ? "" : t.localUri.toString());
    }

    private Track parseTrackLine(String line) {
        String[] p = line.split("\t", -1);
        if (p.length < 6) return null;
        Track t = new Track();
        t.title = decField(p[1]);
        t.subtitle = normalizeSubtitle(decField(p[2]));
        String vid = decField(p[3]);
        t.videoId = vid.isEmpty() ? null : vid;
        String sid = decField(p[4]);
        t.spotifyId = sid.isEmpty() ? null : sid;
        String uri = decField(p[5]);
        t.localUri = uri.isEmpty() ? null : android.net.Uri.parse(uri);
        return t;
    }

    private boolean isLiked(Track t) {
        if (t == null) return false;
        return musicPrefs().getStringSet("liked_keys",
                java.util.Collections.emptySet()).contains(trackKey(t));
    }

    private void toggleLike(Track t) {
        if (t == null) return;
        android.content.SharedPreferences prefs = musicPrefs();
        String key = trackKey(t);
        java.util.Set<String> keys = new java.util.HashSet<>(
                prefs.getStringSet("liked_keys", java.util.Collections.emptySet()));
        String data = prefs.getString("liked_data", "");
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (!data.isEmpty()) lines.addAll(java.util.Arrays.asList(data.split("\n")));
        if (keys.contains(key)) {
            keys.remove(key);
            java.util.List<String> kept = new java.util.ArrayList<>();
            for (String l : lines) {
                if (!l.startsWith(key + "\t")) kept.add(l);
            }
            lines = kept;
        } else {
            keys.add(key);
            lines.add(trackLine(t));
        }
        prefs.edit().putStringSet("liked_keys", keys)
                .putString("liked_data", String.join("\n", lines)).apply();
    }

    private java.util.List<Track> loadLikedTracks() {
        java.util.List<Track> out = new java.util.ArrayList<>();
        String data = musicPrefs().getString("liked_data", "");
        if (!data.isEmpty()) {
            for (String l : data.split("\n")) {
                Track t = parseTrackLine(l);
                if (t != null) out.add(t);
            }
        }
        java.util.Collections.reverse(out);
        return out;
    }

    private void loadLiked() {
        setSource("Liked");
        showTracks(loadLikedTracks(), false);
    }

    private void recordHistory(Track t) {
        if (t == null) return;
        android.content.SharedPreferences prefs = musicPrefs();
        String key = trackKey(t);
        String data = prefs.getString("history_data", "");
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (!data.isEmpty()) {
            for (String l : data.split("\n")) {
                if (!l.startsWith(key + "\t")) lines.add(l);
            }
        }
        lines.add(0, trackLine(t));
        while (lines.size() > 30) lines.remove(lines.size() - 1);
        prefs.edit().putString("history_data", String.join("\n", lines)).apply();
        int c = playCounts.containsKey(key) ? playCounts.get(key) + 1 : 1;
        playCounts.put(key, c);
        countTracks.put(key, t);
        savePlayCounts();
    }

    private java.util.List<Track> loadHistory() {
        java.util.List<Track> out = new java.util.ArrayList<>();
        String data = musicPrefs().getString("history_data", "");
        if (!data.isEmpty()) {
            for (String l : data.split("\n")) {
                Track t = parseTrackLine(l);
                if (t != null) out.add(t);
            }
        }
        return out;
    }

    private void showRecents() {
        showHomeFeed();
    }

    /** Highest-resolution thumb available, decoded at a sample size matched
     *  to the request so the cache holds view-sized bitmaps, not originals.
     *  Large requests try maxresdefault first (a missing maxres comes back
     *  as a tiny placeholder or 404, so fall through to sd/hq by width). */
    private android.graphics.Bitmap fetchArtBitmap(Track t, boolean large, int reqPx) {
        try {
            if (t.localUri != null) {
                android.media.MediaMetadataRetriever mmr =
                        new android.media.MediaMetadataRetriever();
                try {
                    mmr.setDataSource(context, t.localUri);
                    byte[] pic = mmr.getEmbeddedPicture();
                    if (pic != null) {
                        return decodeSampled(pic, reqPx);
                    }
                } finally {
                    mmr.release();
                }
                return null;
            }
            if (t.videoId != null) {
                String base = "https://i.ytimg.com/vi/" + t.videoId + "/";
                if (large) {
                    android.graphics.Bitmap best = decodeSampled(
                            downloadBytes(base + "maxresdefault.jpg"), reqPx);
                    if (best != null && best.getWidth() >= 640) return best;
                    android.graphics.Bitmap sd = decodeSampled(
                            downloadBytes(base + "sddefault.jpg"), reqPx);
                    if (sd != null && (best == null || sd.getWidth() > best.getWidth())) {
                        best = sd;
                    }
                    if (best != null) return best;
                    return decodeSampled(downloadBytes(base + "hqdefault.jpg"), reqPx);
                }
                android.graphics.Bitmap b = decodeSampled(
                        downloadBytes(base + "hqdefault.jpg"), reqPx);
                if (b != null) return b;
                return decodeSampled(downloadBytes(base + "mqdefault.jpg"), reqPx);
            }
        } catch (Exception ignored) { }
        return null;
    }

    private byte[] downloadBytes(String url) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (c.getResponseCode() != 200) return null;
            java.io.InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int read;
            while ((read = in.read(buf)) > 0) {
                out.write(buf, 0, read);
                if (out.size() > 2_000_000) break;
            }
            return out.toByteArray();
        } catch (Exception ignored) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Power-of-two sample so neither dimension drops below the request;
     *  never upscales (sample 1 for small bitmaps). */
    private android.graphics.Bitmap decodeSampled(byte[] data, int reqPx) {
        if (data == null || data.length == 0) return null;
        int req = reqPx > 0 ? reqPx : 300;
        android.graphics.BitmapFactory.Options bounds =
                new android.graphics.BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= req
                && bounds.outHeight / (sample * 2) >= req) {
            sample *= 2;
        }
        android.graphics.BitmapFactory.Options opts =
                new android.graphics.BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
        try {
            return android.graphics.BitmapFactory.decodeByteArray(
                    data, 0, data.length, opts);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** Tiny box-blurred copy for the sheet backdrop: downscale hard, blur
     *  the few pixels, and let CENTER_CROP bilinear-upscale it. Separate
     *  cache entry so the crisp foreground art stays full-size. */
    private android.graphics.Bitmap makeBlur(android.graphics.Bitmap src) {
        int tw = 48;
        int th = Math.max(12, (int) Math.round(48f * src.getHeight()
                / Math.max(1, src.getWidth())));
        android.graphics.Bitmap tiny = android.graphics.Bitmap.createScaledBitmap(
                src, tw, th, true);
        int w = tiny.getWidth();
        int h = tiny.getHeight();
        int[] px = new int[w * h];
        tiny.getPixels(px, 0, w, 0, 0, w, h);
        px = boxBlurPass(px, w, h, true);
        px = boxBlurPass(px, w, h, false);
        android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(
                px, w, h, android.graphics.Bitmap.Config.ARGB_8888);
        if (tiny != out) tiny.recycle();
        return out;
    }

    private int[] boxBlurPass(int[] px, int w, int h, boolean horizontal) {
        int r = 4;
        int[] out = new int[px.length];
        int limit = horizontal ? w : h;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < limit; x++) {
                long sr = 0, sg = 0, sb = 0;
                int n = 0;
                for (int d = -r; d <= r; d++) {
                    int cx = horizontal ? x + d : x;
                    int cy = horizontal ? y : y + d;
                    int clx = Math.max(0, Math.min(horizontal ? w - 1 : h - 1,
                            horizontal ? cx : cy));
                    int sx = horizontal ? clx : y;
                    int sy = horizontal ? y : clx;
                    int c = px[sy * w + sx];
                    sr += (c >> 16) & 0xFF;
                    sg += (c >> 8) & 0xFF;
                    sb += c & 0xFF;
                    n++;
                }
                int alpha = px[(horizontal ? y : x) * w + (horizontal ? x : y)] & 0xFF000000;
                int idx = horizontal ? y * w + x : x * w + y;
                out[idx] = alpha | ((int) (sr / n) << 16)
                        | ((int) (sg / n) << 8) | (int) (sb / n);
            }
        }
        return out;
    }

    private void loadBlurInto(android.widget.ImageView iv, Track t) {
        if (iv == null || t == null) return;
        final String key = trackKey(t) + "|B";
        iv.setTag(key);
        android.graphics.Bitmap cached = ART_CACHE.get(key);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        ART_IO.execute(() -> {
            android.graphics.Bitmap src = fetchArtBitmap(t, true, 480);
            if (src == null) return;
            android.graphics.Bitmap b = makeBlur(src);
            if (b == null) return;
            ART_CACHE.put(key, b);
            main.post(() -> {
                if (key.equals(iv.getTag())) {
                    iv.setImageBitmap(b);
                }
            });
        });
    }

    private int sheetTint = MUSIC_BG;

    /** Spotify-style: the sheet washes in the artwork's dominant colour. */
    private void tintSheet(android.graphics.Bitmap b) {
        if (b == null || nowSheet == null) return;
        int c;
        try {
            c = android.graphics.Bitmap.createScaledBitmap(b, 1, 1, true).getPixel(0, 0);
        } catch (RuntimeException e) { return; }
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(c, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.1f);
        hsv[2] = Math.max(0.26f, Math.min(hsv[2], 0.52f));
        final int to = android.graphics.Color.HSVToColor(hsv);
        final int from = sheetTint;
        sheetTint = to;
        ValueAnimator va = ValueAnimator.ofObject(new android.animation.ArgbEvaluator(), from, to);
        va.setDuration(ValueAnimator.areAnimatorsEnabled() ? 600L : 1L);
        va.addUpdateListener(a -> nowSheet.setBackground(
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{(int) a.getAnimatedValue(), MUSIC_BG, MUSIC_BG})));
        va.start();
    }

    private void loadArtInto(android.widget.ImageView iv, Track t, boolean large) {
        if (iv == null || t == null) return;
        final String key = trackKey(t) + (large ? "|L" : "|S");
        iv.setTag(key);
        android.graphics.Bitmap cached = ART_CACHE.get(key);
        if (cached != null) {
            iv.setImageBitmap(cached);
            if (iv == sheetArt) tintSheet(cached);
            return;
        }
        final int reqPx = Math.max(large ? 900 : 300,
                Math.max(iv.getWidth(), iv.getHeight()));
        ART_IO.execute(() -> {
            android.graphics.Bitmap b = fetchArtBitmap(t, large, reqPx);
            if (b == null) return;
            ART_CACHE.put(key, b);
            main.post(() -> {
                Track cur = currentTrack();
                if (cur != null && key.equals(trackKey(cur) + "|S") && playPause != null) {
                    publishSession(!String.valueOf(playPause.getText()).startsWith("Play"));
                }
                if (key.equals(iv.getTag())) {
                    if (iv == sheetArt) tintSheet(b);
                    iv.setAlpha(0f);
                    iv.setImageBitmap(b);
                    iv.animate().alpha(1f).setDuration(220L).start();
                }
            });
        });
    }

    private void showTracks(List<Track> tracks, boolean local) {
        list.animate().cancel();
        list.setAlpha(0f);
        list.removeAllViews();
        queue.clear();
        queue.addAll(tracks);
        rowViews.clear();
        rowTitles.clear();
        queueIndex = -1;
        if (tracks.isEmpty()) {
            if (likedMode) {
                setStatus("No liked songs");
            } else {
                setStatus(local ? "No songs found on this device."
                        : lastFetchOk ? "No results for \u201c" + lastQuery + "\u201d"
                                : "No connection \u2014 check your network");
            }
            list.setAlpha(1f);
            return;
        }
        setStatus("");
        for (int i = 0; i < tracks.size(); i++) {
            final int index = i;
            Track track = tracks.get(i);
            LinearLayout rowItem = new LinearLayout(context);
            rowItem.setOrientation(LinearLayout.HORIZONTAL);
            rowItem.setGravity(Gravity.CENTER_VERTICAL);
            rowItem.setPadding(dp(4), dp(6), dp(4), dp(6));
            rowItem.setClickable(true);
            rowItem.setFocusable(true);
            android.widget.ImageView tile = new android.widget.ImageView(context);
            tile.setBackground(accentWash(10));
            tile.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            tile.setContentDescription(track.title);
            tile.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(android.view.View v,
                                                 android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(4));
                }
            });
            tile.setClipToOutline(true);
            rowItem.addView(tile, new LinearLayout.LayoutParams(dp(52), dp(52)));
            loadArtInto(tile, track, false);
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(10), 0, 0, 0);
            TextView title = text(track.title, 15.5f, NovaTheme.TEXT);
            title.setTypeface(NovaType.strong());
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(title);
            rowTitles.add(title);
            if (track.subtitle != null && !track.subtitle.isEmpty()) {
                TextView sub = text(track.subtitle, 12.5f, 0xFFB3B3B3);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(0, dp(2), 0, 0);
                labels.addView(sub);
                final Track subTrack = track;
                sub.setContentDescription("Artist");
                sub.setOnClickListener(v -> openArtistSheet(artistOf(subTrack)));
            }
            rowItem.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final Track heartTrack = track;
            boolean likedNow = isLiked(heartTrack);
            TextView heart = text(likedNow ? "\u2665" : "\u2661", 17f,
                    likedNow ? MUSIC_GREEN : NovaTheme.DIM);
            heart.setPadding(dp(10), dp(8), dp(6), dp(8));
            heart.setContentDescription("Like");
            heart.setOnClickListener(v -> {
                toggleLike(heartTrack);
                boolean now = isLiked(heartTrack);
                heart.setText(now ? "\u2665" : "\u2661");
                heart.setTextColor(now ? MUSIC_GREEN : NovaTheme.DIM);
                Motion.pop(heart, 0.75f, 0L, 200L);
                refreshTransportLabels();
            });
            rowItem.addView(heart, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            final TextView dots = text("\u22ee", 16f, NovaTheme.DIM);
            dots.setPadding(dp(8), dp(8), dp(4), dp(8));
            dots.setContentDescription("More options");
            dots.setOnClickListener(v -> openRowMenu(heartTrack, false, -1));
            rowItem.addView(dots, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            rowViews.add(rowItem);
            Motion.applyPressSoft(rowItem);
            rowItem.setOnClickListener(v -> playAt(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(2);
            list.addView(rowItem, lp);
            if (index < 12 && ValueAnimator.areAnimatorsEnabled()) {
                rowItem.setAlpha(0f);
                rowItem.setTranslationY(dp(18));
                rowItem.animate().alpha(1f).translationY(0f).setStartDelay(index * 30L)
                        .setDuration(300L)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                        .start();
            }
        }
        list.animate().alpha(1f).setDuration(180L).start();
        highlightPlayingRow();
    }

    private android.webkit.WebView embedView;
    private FrameLayout embedHost;
    private boolean embedActive;
    private final Runnable adSkipTick = new Runnable() {
        @Override public void run() {
            if (!embedActive || embedView == null) return;
            embedView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video'); if(!v) return;"
                            + "var rs=[document];"
                            + "var els=document.querySelectorAll('ytmusic-player,ytmusic-app,[id*=player],[class*=player]');"
                            + "for(var i=0;i<els.length&&rs.length<12;i++){if(els[i].shadowRoot)rs.push(els[i].shadowRoot);}"
                            + "function deep(sel){for(var r=0;r<rs.length;r++){var e=rs[r].querySelector(sel);if(e)return e;}return null;}"
                            + "var b=window.__novaSkipBtn; if(b&&!b.isConnected)b=null;"
                            + "if(!b){b=deep('.ytp-skip-ad-button')||deep('.ytp-ad-skip-button');"
                            + "if(b)window.__novaSkipBtn=b;}"
                            + "var p=document.getElementById('movie_player')||deep('.html5-video-player');"
                            + "var ad=!!b||!!deep('.ytp-ad-simple-ad-badge')"
                            + "||!!document.querySelector('.video-ads')"
                            + "||!!deep('.ytp-ad-player-overlay')"
                            + "||(p&&p.classList&&(p.classList.contains('ad-showing')"
                            + "||p.classList.contains('ad-interrupting')));"
                            + "if(ad){if(b){try{b.click();}catch(e){} return;}"
                            + "try{v.playbackRate=16;"
                            + "if(isFinite(v.duration)&&v.duration>0&&v.currentTime<v.duration-0.2)"
                            + "{v.currentTime=v.duration-0.1;}}catch(e){}}else{"
                            + "try{if(v.playbackRate!==1)v.playbackRate=1;}catch(e){}}})()",
                    null);
            main.postDelayed(this, 700L);
        }
    };
    private String embedReadyFor;
    private boolean embedTried;
    private Track embedTrack;
    private String lastEndedKey = "";
    private long lastEndedAtMs = 0;
    private String pageMismatchVid = "";
    private long pageMismatchSinceMs = 0;
    private long embedLoadAtMs = 0;

    private void ensureEmbedView() {
        if (embedView != null) return;
        if (embedHost == null) {
            dbg( "embed host missing, cannot start embed");
            return;
        }
        embedView = new android.webkit.WebView(context);
        embedView.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        embedView.getSettings().setJavaScriptEnabled(true);
        embedView.getSettings().setDomStorageEnabled(true);
        embedView.getSettings().setMediaPlaybackRequiresUserGesture(false);
        embedView.addJavascriptInterface(new EmbedBridge(), "NovaBg");
        embedView.setWebViewClient(new EmbedWebClient());
        // The embed lives permanently in its own overlay window, sized
        // over embedHost while the pane is visible and collapsed while
        // backgrounded. It is never reparented: moving a WebView between
        // windows corrupts its accessibility subtree (traversal crashes)
        // and makes Chromium pause playback on detach.
        try {
            embedWM = (android.view.WindowManager) context.getApplicationContext()
                    .getSystemService(android.content.Context.WINDOW_SERVICE);
            embedLp = new android.view.WindowManager.LayoutParams(
                    1, 1, android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    android.graphics.PixelFormat.TRANSLUCENT);
            embedLp.gravity = Gravity.TOP | Gravity.LEFT;
            embedWM.addView(embedView, embedLp);
            embedWinX = 0;
            embedWinY = 0;
            embedWinW = 1;
            embedWinH = 1;
            embedWinTouchable = false;
        } catch (RuntimeException e) {
            dbg("embed overlay unavailable: " + e.getClass().getSimpleName());
            embedView = null;
            embedWM = null;
            embedLp = null;
            return;
        }
        registerEmbedSync();
    }

    private void registerEmbedSync() {
        if (embedSyncRegistered || embedHost == null) return;
        embedHost.getViewTreeObserver().addOnGlobalLayoutListener(
                () -> syncEmbedWindow());
        embedSyncRegistered = true;
    }

    private void applyEmbedWindow(int x, int y, int w, int h, boolean touchable) {
        if (embedView == null || embedWM == null || embedLp == null) return;
        if (x == embedWinX && y == embedWinY && w == embedWinW && h == embedWinH
                && touchable == embedWinTouchable) return;
        embedWinX = x;
        embedWinY = y;
        embedWinW = w;
        embedWinH = h;
        embedWinTouchable = touchable;
        embedLp.x = x;
        embedLp.y = y;
        embedLp.width = w;
        embedLp.height = h;
        if (touchable) {
            embedLp.flags &= ~android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            embedLp.flags |= android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        try {
            embedWM.updateViewLayout(embedView, embedLp);
        } catch (RuntimeException ignored) { }
    }

    /** Sizes the embed overlay window over embedHost while the pane is
     *  visible; collapses it to 1x1 otherwise (background playback). */
    private void syncEmbedWindow() {
        boolean show = embedView != null && embedHost != null && !embedWindowHeld
                && embedHost.getVisibility() == VISIBLE && embedHost.isShown()
                && embedHost.getWidth() > 0 && embedHost.getHeight() > 0
                && getWindowVisibility() == VISIBLE;
        if (!show) {
            applyEmbedWindow(0, 0, 1, 1, false);
            return;
        }
        int[] loc = new int[2];
        embedHost.getLocationOnScreen(loc);
        applyEmbedWindow(loc[0], loc[1], embedHost.getWidth(), embedHost.getHeight(), true);
    }

    private void collapseEmbedWindow() {
        applyEmbedWindow(0, 0, 1, 1, false);
    }

    private void destroyEmbedView() {
        if (embedView == null) return;
        try {
            if (embedWM != null) embedWM.removeView(embedView);
        } catch (RuntimeException ignored) { }
        try { embedView.destroy(); } catch (RuntimeException ignored) { }
        embedView = null;
        embedWM = null;
        embedLp = null;
        embedSyncRegistered = false;
        embedWinX = Integer.MIN_VALUE;
    }

    /** YouTube rejects embed iframe documents without a verifiable
     *  Referer (error 152); data-URL pages send none, so re-fetch
     *  embed requests with explicit Referer/Origin headers. */
    /** YouTube Music pauses when the page reports hidden; a backgrounded
     *  embed must keep reporting visible so audio continues after leaving
     *  the pane/app or locking the screen. */
    private static final String VISIBILITY_SPOOF_JS =
            "(function(){try{Object.defineProperty(document,'hidden',"
                    + "{get:function(){return false;},configurable:true});}catch(e){}"
                    + "try{Object.defineProperty(document,'visibilityState',"
                    + "{get:function(){return 'visible';},configurable:true});}catch(e){}"
                    + "try{document.hasFocus=function(){return true;};}catch(e){}})()";
    private static final String EMBED_PLAY_JS =
            "(function(){var v=document.querySelector('video'); if(v){v.play();}"
                    + "else{var b=document.querySelector('.ytp-play-button'); if(b)b.click();}})()";
    private static final String EMBED_PAUSE_JS =
            "(function(){var v=document.querySelector('video'); if(v){v.pause();}"
                    + "else{var b=document.querySelector('.ytp-play-button'); if(b)b.click();}})()";

    private final class EmbedWebClient extends android.webkit.WebViewClient {
        private static final String ADBLOCK_HOOK_JS =
                "(function(){if(window.__novaAdBlock)return;window.__novaAdBlock=1;"
                        + "function strip(o){try{delete o.adPlacements;delete o.adSlots;"
                            + "if(o.streamingData)delete o.streamingData.adPlacements;}catch(e){}return o;}"
                        + "if(window.fetch){var origFetch=window.fetch;"
                        + "window.fetch=function(){var a=arguments;var u='';"
                        + "try{u=(a[0]&&a[0].url)||String(a[0]||'');}catch(e){}"
                        + "return origFetch.apply(this,a).then(function(r){"
                        + "try{if(u.indexOf('/youtubei/v1/player')>=0){"
                        + "return r.clone().text().then(function(t){"
                        + "if(t.indexOf('adPlacements')<0&&t.indexOf('adSlots')<0)return r;"
                        + "try{return new Response(JSON.stringify(strip(JSON.parse(t))),"
                        + "{status:200,headers:{'Content-Type':'application/json'}});}"
                        + "catch(e){return r;}});}}catch(e){}return r;});};}"
                        + "try{var oo=XMLHttpRequest.prototype.open;var os=XMLHttpRequest.prototype.send;"
                        + "XMLHttpRequest.prototype.open=function(){this.__novaUrl=arguments[1]||'';"
                        + "return oo.apply(this,arguments);};"
                        + "XMLHttpRequest.prototype.send=function(b){var self=this;"
                        + "this.addEventListener('load',function(){try{"
                        + "if(self.__novaUrl&&String(self.__novaUrl).indexOf('/youtubei/v1/player')>=0"
                        + "&&self.responseText&&self.responseText.indexOf('adPlacements')>=0){"
                        + "Object.defineProperty(self,'responseText',"
                        + "{value:JSON.stringify(strip(JSON.parse(self.responseText)))});}}catch(e){}});"
                        + "return os.apply(this,arguments);};}catch(e){}})()";

        @Override
        public void onPageStarted(android.webkit.WebView view, String url,
                                  android.graphics.Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            if (url == null || !url.contains("music.youtube.com")) return;
            view.evaluateJavascript(ADBLOCK_HOOK_JS, null);
            view.post(() -> view.evaluateJavascript(ADBLOCK_HOOK_JS, null));
            view.evaluateJavascript(VISIBILITY_SPOOF_JS, null);
        }

        @Override
        public void onPageFinished(android.webkit.WebView view, String url) {
            dbg("embed page finished: " + url);
            if (!embedActive || embedTrack == null) return;
            if (embedTrack.videoId != null && embedTrack.videoId.equals(embedReadyFor)) return;
            embedReadyFor = embedTrack.videoId;
            final Track readyTrack = embedTrack;
            main.post(() -> {
                if (!embedActive) return;
                playPause.setText("Pause");
                publishSession(true);
                fetchLyricsForCurrent();
                main.removeCallbacks(adSkipTick);
                main.post(adSkipTick);
                main.removeCallbacks(seekTick);
                main.post(seekTick);
                embedView.evaluateJavascript(ADBLOCK_HOOK_JS, null);
                main.postDelayed(() -> {
                    if (!embedActive || embedView == null) return;
                    embedView.evaluateJavascript(
                            "(function(){var v=document.querySelector('video');"
                                    + " if(!v) return 'novideo';"
                                    + " var id=''; try{var mp=document.getElementById('movie_player');"
                                    + " if(mp&&mp.getVideoData){var d=mp.getVideoData(); if(d)id=d.video_id||'';}}catch(e){}"
                                    + " if(!id){var m=location.href.match(/[?&]v=([^&]+)/); if(m)id=m[1];}"
                                    + " if(window.__novaEndedFor!==id){window.__novaEndedFor=id;"
                                    + " v.addEventListener('ended',function(){try{NovaBg.onEnded(id);}catch(e){}});}"
                                    + " if(v.paused){var p=v.play();"
                                    + " if(p&&p.catch)p.catch(function(){});}"
                                    + " return 'paused='+v.paused+' t='+v.currentTime"
                                    + " +' dur='+v.duration;})()",
                            value -> dbg("embed probe: " + value));
                }, 3000L);
                main.postDelayed(() -> {
                    if (!embedActive || embedView == null) return;
                    embedView.evaluateJavascript(
                            "(function(){var v=document.querySelector('video');"
                                    + " if(!v) return 'novideo';"
                                    + " if(v.error) return 'verror';"
                                    + " return 'paused='+v.paused+' t='+v.currentTime;})()",
                            value -> {
                                dbg("embed probe2: " + value);
                                if (value != null && (value.contains("novideo")
                                        || value.contains("verror"))) {
                                    stopEmbed();
                                    playerBar.setVisibility(GONE);
                                    toast("Stream unavailable");
                                    openSpotifySearch(readyTrack);
                                }
                            });
                }, 12000L);
            });
        }

        @Override
        public android.webkit.WebResourceResponse shouldInterceptRequest(
                android.webkit.WebView view, android.webkit.WebResourceRequest request) {
            String url = request.getUrl() == null ? "" : request.getUrl().toString();
            String host = "";
            try { host = request.getUrl().getHost(); } catch (RuntimeException ignored) { }
            if (host != null && (host.equals("doubleclick.net") || host.endsWith(".doubleclick.net")
                    || host.equals("googlesyndication.com") || host.endsWith(".googlesyndication.com")
                    || host.equals("googleadservices.com") || host.endsWith(".googleadservices.com")
                    || host.equals("adservice.google.com"))) {
                return new android.webkit.WebResourceResponse(
                        "text/plain", "UTF-8", new java.io.ByteArrayInputStream(new byte[0]));
            }
            if (request.isForMainFrame()) return null;
            if (!url.contains("youtube.com/embed/")) return null;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("Referer", "https://www.youtube.com/");
                conn.setRequestProperty("Origin", "https://www.youtube.com");
                String cookies = android.webkit.CookieManager.getInstance().getCookie(url);
                if (cookies != null) conn.setRequestProperty("Cookie", cookies);
                String ua = request.getRequestHeaders() == null ? null
                        : request.getRequestHeaders().get("User-Agent");
                if (ua != null) conn.setRequestProperty("User-Agent", ua);
                int code = conn.getResponseCode();
                dbg("embed intercept code=" + code);
                if (code != 200) {
                    conn.disconnect();
                    return null;
                }
                String type = conn.getContentType();
                String mime = type == null ? "text/html" : type.split(";")[0].trim();
                String enc = "UTF-8";
                return new android.webkit.WebResourceResponse(mime, enc, conn.getInputStream());
            } catch (Exception e) {
                dbg("embed intercept failed: " + e.getClass().getSimpleName());
                if (conn != null) conn.disconnect();
                return null;
            }
        }
    }

    /** Client for the muted Canvas video WebView. Mirrors the audio
     *  embed's ad-host blocking and Referer-refetch for /embed/ documents
     *  (including the main frame, which is how the Canvas loads). */
    private final class CanvasWebClient extends android.webkit.WebViewClient {
        @Override
        public void onPageFinished(android.webkit.WebView view, String url) {
            dbg("canvas page finished: " + url);
            if (url == null || !url.contains("/embed/")) return;
            view.postDelayed(() -> {
                if (canvasView == null || !canvasVideoMode || !sheetOpen) return;
                canvasView.evaluateJavascript(
                        "(function(){var v=document.querySelector('video');"
                                + " if(!v) return 'novideo'; v.muted=true;"
                                + " try{v.volume=0;}catch(e){}"
                                + " return ''+v.readyState;})()",
                        value -> {
                            if (value != null && !value.contains("novideo")
                                    && canvasView != null) {
                                canvasView.setAlpha(1f);
                            }
                        });
            }, 900L);
        }

        @Override
        public android.webkit.WebResourceResponse shouldInterceptRequest(
                android.webkit.WebView view, android.webkit.WebResourceRequest request) {
            String url = request.getUrl() == null ? "" : request.getUrl().toString();
            String host = "";
            try { host = request.getUrl().getHost(); } catch (RuntimeException ignored) { }
            if (host != null && (host.equals("doubleclick.net") || host.endsWith(".doubleclick.net")
                    || host.equals("googlesyndication.com") || host.endsWith(".googlesyndication.com")
                    || host.equals("googleadservices.com") || host.endsWith(".googleadservices.com")
                    || host.equals("adservice.google.com"))) {
                return new android.webkit.WebResourceResponse(
                        "text/plain", "UTF-8", new java.io.ByteArrayInputStream(new byte[0]));
            }
            if (!url.contains("youtube.com/embed/")) return null;
            java.net.HttpURLConnection conn = null;
            try {
                conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("Referer", "https://www.youtube.com/");
                conn.setRequestProperty("Origin", "https://www.youtube.com");
                String cookies = android.webkit.CookieManager.getInstance().getCookie(url);
                if (cookies != null) conn.setRequestProperty("Cookie", cookies);
                String ua = request.getRequestHeaders() == null ? null
                        : request.getRequestHeaders().get("User-Agent");
                if (ua != null) conn.setRequestProperty("User-Agent", ua);
                int code = conn.getResponseCode();
                if (code != 200) {
                    conn.disconnect();
                    return null;
                }
                String type = conn.getContentType();
                String mime = type == null ? "text/html" : type.split(";")[0].trim();
                return new android.webkit.WebResourceResponse(
                        mime, "UTF-8", conn.getInputStream());
            } catch (Exception e) {
                dbg("canvas intercept failed: " + e.getClass().getSimpleName());
                if (conn != null) conn.disconnect();
                return null;
            }
        }
    }

    private final class EmbedBridge {
        @android.webkit.JavascriptInterface
        public void onReady() {
            dbg( "embed: ready");
            main.post(() -> {
                if (!embedActive) return;
                playPause.setText("Pause");
                publishSession(true);
                fetchLyricsForCurrent();
            });
        }

        @android.webkit.JavascriptInterface
        public void onEnded() {
            onEnded("");
        }

        @android.webkit.JavascriptInterface
        public void onEnded(String videoId) {
            dbg( "embed: ended vid=" + videoId);
            main.post(() -> {
                if (!embedActive) return;
                // Stale listener left on a previous track's <video> element.
                if (videoId != null && !videoId.isEmpty() && embedTrack != null
                        && embedTrack.videoId != null
                        && !videoId.equals(embedTrack.videoId)) return;
                handleTrackEnded();
            });
        }

        @android.webkit.JavascriptInterface
        public void onError(String code) {
            dbg( "embed: error code=" + code);
            main.post(() -> {
                if (!embedActive) return;
                Track track = embedTrack;
                stopEmbed();
                playerBar.setVisibility(GONE);
                toast("Stream unavailable");
                if (track != null) openSpotifySearch(track);
            });
        }
    }

    private void startEmbed(Track track) {
        ensureEmbedView();
        if (embedView == null || embedHost == null) {
            dbg( "embed unavailable for " + track.title);
            toast("Stream unavailable");
            openSpotifySearch(track);
            return;
        }
        if (player != null) {
            try { player.release(); } catch (RuntimeException ignored) { }
            player = null;
        }
        dbg( "embed: start videoId=" + track.videoId);
        embedReadyFor = null;
        embedLoadAtMs = android.os.SystemClock.uptimeMillis();
        pageMismatchVid = "";
        embedActive = true;
        embedTrack = track;
        embedHost.setVisibility(GONE);
        lastEmbedPlaying = false;
        embedHost.post(() -> syncEmbedWindow());
        showPlayerBar();
        nowPlaying.setText(track.title);
        updateSheetLabels();
        playPause.setText("Loading\u2026");
        // Play through the real YouTube Music web player in the WebView:
        // the site mints its own tokens and plays with its own player,
        // bypassing our extraction/token problems entirely.
        String embedUrl = "https://music.youtube.com/watch?v=" + track.videoId;
        embedView.loadUrl(embedUrl);
        if (sheetOpen) updateSheetArt();
    }

    private void stopEmbed() {
        main.removeCallbacks(adSkipTick);
        main.removeCallbacks(seekTick);
        embedActive = false;
        embedTrack = null;
        if (embedView != null) {
            try {
                embedView.loadUrl("about:blank");
            } catch (RuntimeException ignored) { }
        }
        if (embedHost != null) {
            embedHost.setVisibility(GONE);
            embedHost.post(() -> syncEmbedWindow());
        }
        lastEmbedPlaying = false;
    }

    private long lastSessionPublishMs;

    private final Runnable seekTick = new Runnable() {
        @Override public void run() {
            if (!embedActive && player == null) return;
            if (!seekDragging && seekBar != null) {
                if (embedActive && embedView != null) {
                    embedView.evaluateJavascript(
                            "(function(){var v=document.querySelector('video'); if(!v) return '';"
                                    + embedSpeedJs()
                                    + "var id='',ti='',au=''; try{var mp=document.getElementById('movie_player');"
                                    + " if(mp&&mp.getVideoData){var d=mp.getVideoData(); if(d){id=d.video_id||'';ti=d.title||'';au=d.author||'';}}}catch(e){}"
                                    + " if(!id){var m=location.href.match(/[?&]v=([A-Za-z0-9_-]{11})/); if(m)id=m[1];}"
                                    + " return v.currentTime+'|'+(isFinite(v.duration)?v.duration:0)"
                                    + "+'|'+(v.paused?'1':'0')+'|'+id+'|'+encodeURIComponent(ti)"
                                    + "+'|'+encodeURIComponent(au)+'|'+(v.ended?'1':'0');})()",
                            value -> {
                                if (value == null || seekDragging) return;
                                try {
                                    String[] parts = value.replace("\"", "").split("\\|");
                                    double cur = Double.parseDouble(parts[0]);
                                    double dur = parts.length > 1 ? Double.parseDouble(parts[1]) : 0;
                                    if (dur > 0) {
                                        seekBar.setMax((int) Math.round(dur * 1000));
                                        seekBar.setProgress((int) Math.round(cur * 1000));
                                    }
                                    if (parts.length > 2) {
                                        lastEmbedPlaying = !"1".equals(parts[2]);
                                    }
                                    if (sheetOpen && npCur != null) {
                                        npCur.setText(formatDuration((long) (cur * 1000)));
                                        npDur.setText(formatDuration((long) (dur * 1000)));
                                    }
                                    lastEmbedPosMs = (long) (cur * 1000);
                                    lastEmbedDurMs = (long) (dur * 1000);
                                    String pageVid = parts.length > 3 ? parts[3].trim() : "";
                                    boolean pageEnded = parts.length > 6 && "1".equals(parts[6]);
                                    long nowMs = android.os.SystemClock.uptimeMillis();
                                    Track curTrack = currentTrack();
                                    String curVid = curTrack == null ? null : curTrack.videoId;
                                    if (!pageVid.isEmpty() && curVid != null
                                            && !pageVid.equals(curVid)) {
                                        // The page moved on by itself (autoplay).
                                        // Only trust a settled mismatch, never the
                                        // brief window while our own loadUrl lands.
                                        if (nowMs - embedLoadAtMs >= 2500) {
                                            if (!pageVid.equals(pageMismatchVid)) {
                                                pageMismatchVid = pageVid;
                                                pageMismatchSinceMs = nowMs;
                                            } else if (nowMs - pageMismatchSinceMs >= 1200) {
                                                pageMismatchVid = "";
                                                onPageAdvanced(pageVid,
                                                        parts.length > 4 ? decJs(parts[4]) : "",
                                                        parts.length > 5 ? decJs(parts[5]) : "",
                                                        !"1".equals(parts.length > 2 ? parts[2] : ""));
                                            }
                                        }
                                    } else {
                                        pageMismatchVid = "";
                                        if (pageEnded && embedTrack != null
                                                && pageVid.equals(embedTrack.videoId)) {
                                            handleTrackEnded();
                                        }
                                    }
                                    updateLyricsHighlight(lastEmbedPosMs);
                                    if (lyricLines.isEmpty() && cur > 0.05) {
                                        Track lct = currentTrack();
                                        String lvid = lct == null ? null : lct.videoId;
                                        if (lvid != null && !lvid.equals(lyricsTriedFor)) {
                                            lyricsTriedFor = lvid;
                                            fetchLyricsForCurrent();
                                        }
                                    }
                                    setMiniProgress(dur > 0 ? cur / dur : 0);
                                    updateLyricPreview(cur);
                                } catch (Exception ignored) { }
                            });
                } else if (player != null) {
                    try {
                        int dur = player.getDuration();
                        if (dur > 0) {
                            seekBar.setMax(dur);
                            seekBar.setProgress(player.getCurrentPosition());
                            if (sheetOpen && npCur != null) {
                                npCur.setText(formatDuration(player.getCurrentPosition()));
                                npDur.setText(formatDuration(dur));
                            }
                            setMiniProgress(dur > 0
                                    ? (double) player.getCurrentPosition() / dur : 0);
                            updateLyricsHighlight(player.getCurrentPosition());
                            updateLyricPreview(player.getCurrentPosition() / 1000.0);
                        }
                    } catch (RuntimeException ignored) { }
                }
            }
            // Keep the session (island / lock screen / Bluetooth) fresh while
            // playing: without this its position stayed frozen at the
            // track-start publish. The background service already does this
            // every second; the foreground pane never did.
            long publishNowMs = android.os.SystemClock.uptimeMillis();
            if (publishNowMs - lastSessionPublishMs >= 4000L) {
                lastSessionPublishMs = publishNowMs;
                boolean playingNow;
                try {
                    playingNow = embedActive ? lastEmbedPlaying
                            : (player != null && player.isPlaying());
                } catch (RuntimeException ignored) {
                    playingNow = false;
                }
                publishSession(playingNow);
            }
            main.postDelayed(this, 500L);
        }
    };

    private void seekToPosition(int ms) {
        if (embedActive && embedView != null) {
            embedView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');"
                            + "if(v){try{v.currentTime=" + (ms / 1000d) + ";}catch(e){}}})()", null);
        } else if (player != null) {
            try { player.seekTo(ms); } catch (RuntimeException ignored) { }
        }
    }

    private int playGeneration;
    private static final ExecutorService CACHE_IO = Executors.newFixedThreadPool(2);

    private void playAt(int index) {
        if (index < 0 || index >= queue.size()) return;
        queueIndex = index;
        MusicPlaybackService.heldIndex = index;
        Track heldTrack = queue.get(index);
        playingTrack = heldTrack;
        playQueue = new ArrayList<>(queue);
        playIndex = index;
        MusicPlaybackService.heldQueue = playQueue;
        MusicPlaybackService.heldTitle = heldTrack.title == null ? "" : heldTrack.title;
        MusicPlaybackService.heldSubtitle = heldTrack.subtitle == null ? "" : heldTrack.subtitle;
        syncHeldStatics();
        highlightPlayingRow();
        final int gen = ++playGeneration;
        downloadCancelled = true;
        embedTried = false;
        newPipeTried = false;
        Track track = queue.get(index);
        clearLyrics();
        recordHistory(track);
        if (feedMode) setSource("Recently played");
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) context
                            .getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            if (imm != null && getWindowToken() != null) {
                imm.hideSoftInputFromWindow(getWindowToken(), 0);
            }
        } catch (RuntimeException ignored) { }
        if (miniArt != null) loadArtInto(miniArt, track, false);
        setMiniProgress(0);
        updateSheetArt();
        if (track.spotifyId != null && track.videoId == null && track.localUri == null) {
            openSpotifyTrack(track);
            return;
        }
        currentTitle = track.title;
        nowPlaying.setText(track.title);
        updateSheetLabels();
        showPlayerBar();
        playPause.setText("Loading\u2026");
        publishSession(false);
        if (track.localUri != null) {
            stopPlayer();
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
        if (track.videoId != null) {
            final java.io.File cached = cacheFileFor(track);
            if (cached != null && cached.exists() && cached.length() > 0) {
                dbg("cache hit " + cached.getName());
                stopPlayer();
                startPlayer(() -> {
                    try {
                        player.setDataSource(cached.getAbsolutePath());
                        player.prepareAsync();
                    } catch (Exception e) {
                        onPlayError("Could not play that file");
                    }
                });
                return;
            }
        }
        if (track.videoId != null) {
            if (isEmbedOnly(track.videoId)) {
                startEmbed(track);
                return;
            }
            // Preload the hidden embed while direct resolve runs; the
            // direct path stops it if it wins, otherwise playback is
            // already underway when resolve gives up.
            startEmbed(track);
        }
        final boolean[] resolveStarted = {false};
        Runnable startResolveNull = () -> {
            if (resolveStarted[0]) return;
            resolveStarted[0] = true;
            resolveAndPlay(track, null, gen);
        };
        withPoToken(track.videoId, token -> {
            if (resolveStarted[0]) return;
            resolveStarted[0] = true;
            main.removeCallbacks(startResolveNull);
            resolveAndPlay(track, token, gen);
        });
        main.postDelayed(startResolveNull, 10000L);
    }

    private void resolveAndPlay(Track track, String token, int gen) {
        IO.execute(() -> {
            String url = resolveStream(track.videoId, token);
            main.post(() -> {
                if (gen != playGeneration || !isAttachedToWindow()) return;
                if (url == null) {
                    markEmbedOnly(track.videoId);
                    if (!embedActive) startEmbed(track);
                    return;
                }
                if (lastResolveWasHls) {
                    stopPlayer();
                    startPlayer(() -> {
                        try {
                            player.setDataSource(url);
                            player.prepareAsync();
                        } catch (Exception e) {
                            dbg( "setDataSource failed: "
                                    + e.getClass().getSimpleName() + ": " + e.getMessage());
                            fallbackAfterPrepareError(track);
                        }
                    });
                    return;
                }
                final String srcUa = "WEB".equals(lastResolveSource)
                        ? "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                                + "AppleWebKit/537.36 (KHTML, like Gecko) "
                                + "Chrome/120.0 Safari/537.36"
                        : "com.google.android.apps.youtube.vr.oculus/1.65.10 "
                                + "(Linux; U; Android 12L; "
                                + "eureka-user Build/SQ3A.220605.009.A1) gzip";
                startRemotePlayback(track, url, srcUa);
                cacheDownload(track, url, srcUa);
            });
        });
    }

    /** HTTP transport for signed googlevideo urls. Those urls are bound to
     *  the exact source IP of the player request (the ip= param); a plain
     *  HttpURLConnection may egress via a different IPv6 privacy address or
     *  IPv4 NAT and gets HTTP 403. When the url carries an IPv6 ip=, bind
     *  the socket source to that address and speak HTTP over raw TLS. */
    private static final class HttpMediaSource extends android.media.MediaDataSource {
        private final String url;
        private final String userAgent;
        private HttpURLConnection conn;
        private java.net.Socket sock;
        private InputStream in;
        private long pos = -1;
        private long totalSize = -1;

        HttpMediaSource(String url) {
            this(url, "com.google.android.apps.youtube.vr.oculus/1.65.10 "
                    + "(Linux; U; Android 12L; "
                    + "eureka-user Build/SQ3A.220605.009.A1) gzip");
        }

        HttpMediaSource(String url, String userAgent) {
            this.url = url;
            this.userAgent = userAgent;
        }

        private static String stripPot(String u) {
            int at = u.indexOf("pot=");
            if (at < 0) return u;
            int amp = u.indexOf('&', at);
            if (amp >= 0) return u.substring(0, at - 1) + u.substring(amp);
            return u.substring(0, at - 1);
        }

        private static String queryParam(String u, String name) {
            int q = u.indexOf('?');
            if (q < 0) return null;
            for (String part : u.substring(q + 1).split("&")) {
                int eq = part.indexOf('=');
                if (eq > 0 && part.substring(0, eq).equals(name)) {
                    try {
                        return java.net.URLDecoder.decode(part.substring(eq + 1), "UTF-8");
                    } catch (Exception e) {
                        return part.substring(eq + 1);
                    }
                }
            }
            return null;
        }

        private HttpURLConnection openOnce(String target, long offset)
                throws java.io.IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(target).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", userAgent);
            if (offset > 0) {
                c.setRequestProperty("Range", "bytes=" + offset + "-");
            }
            c.connect();
            return c;
        }

        private void noteHeaders(String contentRange, long contentLength, long offset) {
            if (contentRange != null) {
                int slash = contentRange.lastIndexOf('/');
                if (slash >= 0) {
                    try {
                        totalSize = Long.parseLong(contentRange.substring(slash + 1).trim());
                        return;
                    } catch (NumberFormatException ignored) { }
                }
            }
            if (contentLength >= 0) {
                totalSize = offset > 0 ? contentLength + offset : contentLength;
            }
        }

        /** Raw TLS GET bound to the ipv6 in the url's ip= param, following redirects. */
        private InputStream openBound(String target, long offset, java.net.Inet6Address local)
                throws java.io.IOException {
            String current = target;
            for (int hop = 0; hop <= 5; hop++) {
                URL u = new URL(current);
                java.net.InetAddress remote = null;
                for (java.net.InetAddress a : java.net.InetAddress.getAllByName(u.getHost())) {
                    if (a instanceof java.net.Inet6Address) { remote = a; break; }
                    if (remote == null) remote = a;
                }
                if (remote == null) throw new java.io.IOException("no address for host");
                javax.net.ssl.SSLSocketFactory factory =
                        (javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault();
                javax.net.ssl.SSLSocket socket =
                        (javax.net.ssl.SSLSocket) factory.createSocket();
                socket.bind(new java.net.InetSocketAddress(local, 0));
                socket.connect(new java.net.InetSocketAddress(remote, 443), 15000);
                socket.setSoTimeout(20000);
                dbg("bound local=" + socket.getLocalAddress() + " remote=" + remote);
                try {
                    javax.net.ssl.SSLParameters params = socket.getSSLParameters();
                    params.setServerNames(java.util.Collections.singletonList(
                            new javax.net.ssl.SNIHostName(u.getHost())));
                    socket.setSSLParameters(params);
                } catch (Exception ignored) { }
                sock = socket;
                socket.startHandshake();
                String path = u.getPath() + (u.getQuery() != null ? "?" + u.getQuery() : "");
                StringBuilder req = new StringBuilder();
                req.append("GET ").append(path).append(" HTTP/1.1\r\n");
                req.append("Host: ").append(u.getHost()).append("\r\n");
                req.append("User-Agent: ").append(userAgent).append("\r\n");
                req.append("Connection: close\r\n");
                if (offset > 0) req.append("Range: bytes=").append(offset).append("-\r\n");
                req.append("\r\n");
                OutputStream out = socket.getOutputStream();
                out.write(req.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.flush();
                InputStream raw = socket.getInputStream();
                StringBuilder head = new StringBuilder();
                int matched = 0;
                int b;
                byte[] endSeq = {'\r', '\n', '\r', '\n'};
                while ((b = raw.read()) >= 0) {
                    head.append((char) b);
                    if (b == endSeq[matched]) {
                        matched++;
                        if (matched == 4) break;
                    } else {
                        matched = (b == '\r') ? 1 : 0;
                    }
                    if (head.length() > 65536) break;
                }
                String headText = head.toString();
                String firstLine = headText.length() > 0 ? headText.split("\r\n")[0] : "";
                int code = -1;
                try {
                    String[] parts = firstLine.split(" ");
                    if (parts.length >= 2) code = Integer.parseInt(parts[1]);
                } catch (Exception ignored) { }
                String contentRange = null;
                String location = null;
                long contentLength = -1;
                boolean chunked = false;
                for (String line : headText.split("\r\n")) {
                    int colon = line.indexOf(':');
                    if (colon <= 0) continue;
                    String name = line.substring(0, colon).trim().toLowerCase(java.util.Locale.ROOT);
                    String value = line.substring(colon + 1).trim();
                    if (name.equals("content-range")) contentRange = value;
                    else if (name.equals("location")) location = value;
                    else if (name.equals("content-length")) {
                        try { contentLength = Long.parseLong(value); } catch (Exception ignored) { }
                    } else if (name.equals("transfer-encoding")
                            && value.toLowerCase(java.util.Locale.ROOT).contains("chunked")) {
                        chunked = true;
                    }
                }
                dbg("bound-http code=" + code + " offset=" + offset
                        + " len=" + contentLength + " chunked=" + chunked + " hop=" + hop);
                if ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308)
                        && location != null && hop < 5) {
                    dbg("bound redirect to host="
                            + new URL(new URL(current), location).getHost());
                    try { socket.close(); } catch (Exception ignored) { }
                    sock = null;
                    current = new URL(new URL(current), location).toString();
                    continue;
                }
                if (code != 200 && code != 206) {
                    throw new java.io.IOException("bound http " + code);
                }
                noteHeaders(contentRange, contentLength, offset);
                if (chunked) {
                    return new ChunkedInputStream(raw);
                }
                return raw;
            }
            throw new java.io.IOException("bound redirect loop");
        }

        private InputStream openStreamAt(long offset) throws java.io.IOException {
            String ip = queryParam(url, "ip");
            java.net.Inet6Address local6 = null;
            if (ip != null && ip.contains(":")) {
                try {
                    java.net.InetAddress a = java.net.InetAddress.getByName(ip);
                    if (a instanceof java.net.Inet6Address) local6 = (java.net.Inet6Address) a;
                } catch (Exception ignored) { }
            }
            if (local6 != null) {
                dbg("bound attempt offset=" + offset + " pot=" + url.contains("pot="));
                try {
                    return openBound(url, offset, local6);
                } catch (java.io.IOException first) {
                    dbg("bound failed: " + first.getClass().getSimpleName()
                            + " " + first.getMessage());
                    if (url.contains("pot=")) {
                        dbg( "bound retry nopot: " + first.getMessage());
                        try { closeQuietly(); } catch (Exception ignored) { }
                        return openBound(stripPot(url), offset, local6);
                    }
                    throw first;
                }
            }
            HttpURLConnection c = openOnce(url, offset);
            dbg( "http code=" + c.getResponseCode()
                    + " offset=" + offset + " len=" + c.getContentLengthLong()
                    + " pot=" + url.contains("pot="));
            if (c.getResponseCode() == 403 && url.contains("pot=")) {
                try { c.disconnect(); } catch (Exception ignored) { }
                c = openOnce(stripPot(url), offset);
                dbg( "http retry-nopot code="
                        + c.getResponseCode() + " len=" + c.getContentLengthLong());
            }
            conn = c;
            noteHeaders(c.getHeaderField("Content-Range"), c.getContentLengthLong(), offset);
            return c.getInputStream();
        }

        private void closeQuietly() {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
            try { if (sock != null) sock.close(); } catch (Exception ignored) { }
            try { if (conn != null) conn.disconnect(); } catch (Exception ignored) { }
            in = null;
            sock = null;
            conn = null;
            pos = -1;
        }

        @Override
        public synchronized int readAt(long position, byte[] buffer, int offset, int size) {
            try {
                if (position != pos || in == null) {
                    closeQuietly();
                    in = openStreamAt(position);
                    pos = position;
                }
                int total = 0;
                while (total < size) {
                    int r = in.read(buffer, offset + total, size - total);
                    if (r < 0) break;
                    total += r;
                }
                if (total > 0) pos += total;
                return total;
            } catch (Exception e) {
                dbg( "readAt failed pos=" + position
                        + " e=" + e.getClass().getSimpleName());
                return -1;
            }
        }

        @Override
        public synchronized long getSize() {
            try {
                if (totalSize < 0 && in == null) {
                    // Keep this stream: readAt(0) must reuse the same
                    // connection (a second open can burn a bound token).
                    in = openStreamAt(0);
                    pos = 0;
                }
            } catch (Exception e) {
                dbg( "getSize failed e=" + e.getClass().getSimpleName());
            }
            return totalSize > 0 ? totalSize : -1;
        }

        @Override
        public synchronized void close() {
            closeQuietly();
        }
    }

    private static final class ChunkedInputStream extends InputStream {
        private final InputStream in;
        private long remainingInChunk;
        private boolean done;
        private final byte[] crlf = new byte[2];
        private int crlfRead;

        ChunkedInputStream(InputStream in) {
            this.in = in;
        }

        private boolean readChunkSize() throws java.io.IOException {
            StringBuilder line = new StringBuilder();
            int b;
            while ((b = in.read()) >= 0) {
                if (b == '\n') break;
                if (b != '\r') line.append((char) b);
                if (line.length() > 64) break;
            }
            if (line.length() == 0) return false;
            int semi = line.indexOf(";");
            String num = semi >= 0 ? line.substring(0, semi) : line.toString();
            try {
                remainingInChunk = Long.parseLong(num.trim(), 16);
            } catch (NumberFormatException e) {
                return false;
            }
            if (remainingInChunk == 0) {
                // consume trailers until blank line
                int prev = -1;
                while ((b = in.read()) >= 0) {
                    if (b == '\n' && prev == '\r') {
                        // header block end handled loosely: stop at empty line pair
                    }
                    prev = b;
                    if (b == '\n') {
                        // peek next char logic skipped; trailers are rare/absent
                        break;
                    }
                }
                done = true;
                return false;
            }
            crlfRead = 0;
            return true;
        }

        @Override
        public int read(byte[] buf, int off, int len) throws java.io.IOException {
            if (done) return -1;
            if (remainingInChunk == 0 && !readChunkSize()) return -1;
            int toRead = (int) Math.min(len, remainingInChunk);
            int r = in.read(buf, off, toRead);
            if (r < 0) { done = true; return -1; }
            remainingInChunk -= r;
            if (remainingInChunk == 0) {
                // consume trailing CRLF after chunk data
                int guard = 0;
                while (crlfRead < 2 && guard++ < 4) {
                    int b = in.read();
                    if (b < 0) break;
                    if (b == '\r' || b == '\n') crlfRead++;
                    else break;
                }
            }
            return r;
        }

        @Override
        public int read() throws java.io.IOException {
            byte[] one = new byte[1];
            int r = read(one, 0, 1);
            return r < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public void close() throws java.io.IOException {
            in.close();
        }
    }

    private void startPlayer(Runnable prepare) {
        stopEmbed();
        if (player != null) {
            try { player.release(); } catch (RuntimeException ignored) { }
            player = null;
        }
        player = new MediaPlayer();
        player.setOnPreparedListener(mp -> {
            mp.start();
            applySpeed();
            playPause.setText("Pause");
            publishSession(true);
            fetchLyricsForCurrent();
            main.removeCallbacks(seekTick);
            main.post(seekTick);
        });
        player.setOnErrorListener((mp, what, extra) -> {
            dbg( "play error what=" + what + " extra=" + extra
                    + " track=" + currentTitle);
            if (embedActive) return true;
            if (queueIndex >= 0 && queueIndex < queue.size()
                    && queue.get(queueIndex).videoId != null) {
                fallbackAfterPrepareError(queue.get(queueIndex));
                return true;
            }
            onPlayError("Playback failed");
            return true;
        });
        player.setOnCompletionListener(mp -> handleTrackEnded());
        prepare.run();
    }

    private void fallbackAfterPrepareError(Track track) {
        if (!isAttachedToWindow()) return;
        if (!newPipeTried && !"newpipe".equals(lastResolveSource)
                && track != null && track.videoId != null) {
            newPipeTried = true;
            tryNewPipePlayback(track);
            return;
        }
        if (!embedTried && track != null && track.videoId != null) {
            embedTried = true;
            markEmbedOnly(track.videoId);
            if (!embedActive || embedTrack == null
                    || !track.videoId.equals(embedTrack.videoId)) {
                startEmbed(track);
            }
            return;
        }
        onPlayError("Playback failed");
    }

    private void tryNewPipePlayback(Track track) {
        dbg( "fallback: trying NewPipe for " + track.videoId);
        IO.execute(() -> {
            String url = resolveViaNewPipe(track.videoId);
            main.post(() -> {
                if (!isAttachedToWindow()) return;
                if (url == null) {
                    final String manifest = npHlsUrl != null ? npHlsUrl : npDashUrl;
                    if (manifest != null) {
                        dbg( "fallback: playing manifest "
                                + (npHlsUrl != null ? "hls" : "dash"));
                        lastResolveSource = "newpipe-manifest";
                        stopPlayer();
                        startPlayer(() -> {
                            try {
                                player.setDataSource(manifest);
                                player.prepareAsync();
                            } catch (Exception e) {
                                dbg( "manifest setDataSource failed: "
                                        + e.getClass().getSimpleName() + ": " + e.getMessage());
                                fallbackAfterPrepareError(track);
                            }
                        });
                        return;
                    }
                    if (!embedTried) {
                        embedTried = true;
                        startEmbed(track);
                    } else {
                        onPlayError("Playback failed");
                    }
                    return;
                }
                lastResolveSource = "newpipe";
                lastResolveWasHls = false;
                startRemotePlayback(track, url,
                        "com.google.ios.youtube/19.29.1 "
                                + "(iPhone16,2; U; CPU iOS 17_5 like Mac OS X) gzip");
            });
        });
    }

    private void startRemotePlayback(Track track, String url, String ua) {
        IO.execute(() -> {
            boolean ok = false;
            HttpMediaSource probe = new HttpMediaSource(url, ua);
            try {
                long size = probe.getSize();
                byte[] buf = new byte[1024];
                int r = probe.readAt(0, buf, 0, buf.length);
                ok = r > 0;
                dbg("probe " + (ok ? "ok" : "fail") + " size=" + size + " r=" + r);
            } catch (Exception e) {
                dbg("probe exception " + e.getClass().getSimpleName());
            } finally {
                probe.close();
            }
            final boolean success = ok;
            main.post(() -> {
                if (!isAttachedToWindow()) return;
                if (!success) {
                    fallbackAfterPrepareError(track);
                    return;
                }
                stopPlayer();
                startPlayer(() -> {
                    try {
                        player.setDataSource(new HttpMediaSource(url, ua));
                        player.prepareAsync();
                    } catch (Exception e) {
                        dbg( "setDataSource failed: " + e.getClass().getSimpleName()
                                + ": " + e.getMessage());
                        fallbackAfterPrepareError(track);
                    }
                });
            });
        });
    }

    private void onPlayError(String message) {
        playPause.setText("Play");
        toast(message);
    }

    /** off -> 15m -> 30m -> 60m -> stop after this song -> off */
    private void cycleSleep() {
        sleepIdx = (sleepIdx + 1) % 5;
        long[] minutes = {0, 15, 30, 60, 0};
        main.removeCallbacks(sleepTimerTask);
        if (sleepIdx == 4) {
            sleepDeadlineMs = 0;
            sleepBtn.setText("Sleep end");
            startSleepFade();
        } else if (sleepIdx > 0) {
            sleepDeadlineMs = android.os.SystemClock.uptimeMillis()
                    + minutes[sleepIdx] * 60000L;
            main.postDelayed(sleepTimerTask, minutes[sleepIdx] * 60000L);
            sleepBtn.setText("Sleep " + minutes[sleepIdx] + "m");
            startSleepFade();
        } else {
            sleepDeadlineMs = 0;
            sleepBtn.setText("Sleep off");
            stopSleepFade();
        }
    }

    /** Last six seconds of whatever the sleep is waiting for: the timer, or
     *  the current song when sleeping "end". Runs while armed, cheap. */
    private final Runnable sleepFadeTick = new Runnable() {
        @Override public void run() {
            if (sleepIdx == 0) {
                setPlaybackVolume(1f);
                return;
            }
            long remaining = -1;
            if (sleepIdx == 4) {
                long dur = embedActive ? lastEmbedDurMs : safePlayerDuration();
                long pos = embedActive ? lastEmbedPosMs : safePlayerPosition();
                remaining = dur > 0 ? dur - pos : -1;
            } else {
                remaining = sleepDeadlineMs - android.os.SystemClock.uptimeMillis();
            }
            setPlaybackVolume(remaining < 0 ? 1f
                    : Math.max(0f, Math.min(1f, remaining / 6000f)));
            main.postDelayed(this, 400L);
        }
    };

    private void startSleepFade() {
        main.removeCallbacks(sleepFadeTick);
        main.post(sleepFadeTick);
    }

    private void stopSleepFade() {
        main.removeCallbacks(sleepFadeTick);
        setPlaybackVolume(1f);
    }

    private int safePlayerDuration() {
        try { return player != null ? player.getDuration() : 0; }
        catch (RuntimeException ignored) { return 0; }
    }

    private int safePlayerPosition() {
        try { return player != null ? player.getCurrentPosition() : 0; }
        catch (RuntimeException ignored) { return 0; }
    }

    private void setPlaybackVolume(float v) {
        if (embedActive && embedView != null) {
            embedView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');"
                            + "if(v){try{v.volume=" + v + ";}catch(e){}}})()", null);
        } else if (player != null) {
            try { player.setVolume(v, v); } catch (RuntimeException ignored) { }
        }
    }

    /** The embed page advanced to a different video on its own (YouTube
     *  autoplay) while our queue state still points at the previous track.
     *  Adopt what is actually playing instead of showing the old song in
     *  the mini player, sheet, lyrics and island. Repeat-one/shuffle keep
     *  their meaning by reloading/playing our intended track. */
    private void onPageAdvanced(String vid, String title, String author, boolean playing) {
        Track cur = currentTrack();
        if (repeatMode == 2 && cur != null && cur.videoId != null) {
            startEmbed(cur);
            return;
        }
        if (shuffleMode && playQueue.size() > 1) {
            syncQueueToPlaying();
            int next = (int) (Math.random() * queue.size());
            if (next == queueIndex) next = (next + 1) % queue.size();
            playAt(next);
            return;
        }
        Track found = null;
        int foundIdx = -1;
        for (int i = 0; i < playQueue.size(); i++) {
            if (vid.equals(playQueue.get(i).videoId)) {
                found = playQueue.get(i);
                foundIdx = i;
                break;
            }
        }
        if (found == null) {
            found = new Track();
            found.videoId = vid;
            found.title = title == null || title.isEmpty() ? vid : title;
            found.subtitle = author == null ? "" : author;
            playQueue.add(found);
            foundIdx = playQueue.size() - 1;
        }
        playingTrack = found;
        playIndex = foundIdx;
        embedTrack = found;
        // Reconcile the browsed queue with the playing queue so
        // queueIndex/playIndex/playingTrack agree and the adopted
        // track (even one only known from the autoplay) is present
        // in the list. Do not pre-set embedReadyFor: the embed
        // page-finished for this video still has to run its block.
        syncQueueToPlaying();
        currentTitle = found.title == null ? "" : found.title;
        if (nowPlaying != null) nowPlaying.setText(currentTitle);
        if (miniArt != null) loadArtInto(miniArt, found, false);
        clearLyrics();
        recordHistory(found);
        updateSheetLabels();
        if (sheetOpen) updateSheetArt();
        highlightPlayingRow();
        publishSession(playing);
        refreshTransportLabels();
        fetchLyricsForCurrent();
        dbg("page advance adopted title=" + currentTitle);
    }

    private void handleTrackEnded() {
        if (sleepIdx == 4) {
            sleepStopAfterSong();
            return;
        }
        if (!markEndedOnce(playingTrack == null || playingTrack.videoId == null
                ? null : playingTrack.videoId)) return;
        syncQueueToPlaying();
        if (repeatMode == 2) {
            if (embedActive && embedView != null) {
                embedView.evaluateJavascript(
                        "(function(){var v=document.querySelector('video');"
                                + " if(v){v.currentTime=0; v.play();}})()", null);
                playPause.setText("Pause");
                publishSession(true);
            } else if (player != null) {
                try {
                    player.seekTo(0);
                    player.start();
                    playPause.setText("Pause");
                    publishSession(true);
                } catch (RuntimeException ignored) { }
            }
            return;
        }
        if (shuffleMode && queue.size() > 1) {
            int next = (int) (Math.random() * queue.size());
            if (next == queueIndex) next = (next + 1) % queue.size();
            playAt(next);
            return;
        }
        if (queueIndex + 1 < queue.size()) {
            playAt(queueIndex + 1);
        } else if (repeatMode == 1 && !queue.isEmpty()) {
            playAt(0);
        } else {
            playPause.setText("Play");
            publishSession(false);
        }
    }

    /** Sleep mode 4: let the current song finish, then stop. */
    private void sleepStopAfterSong() {
        sleepIdx = 0;
        sleepDeadlineMs = 0;
        stopSleepFade();
        if (sleepBtn != null) sleepBtn.setText("Sleep off");
        if (embedActive && embedView != null) {
            embedView.evaluateJavascript(EMBED_PAUSE_JS, null);
        } else if (player != null) {
            try { player.pause(); } catch (RuntimeException ignored) { }
        }
        playPause.setText("Play");
        publishSession(false);
        refreshTransportLabels();
    }

    private void togglePlay() {
        if (embedActive && embedView != null) {
            embedView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video'); if(!v) return 'none';"
                            + " if(v.paused){v.play(); return 'play';} v.pause(); return 'pause';})()",
                    value -> {
                        boolean play = value != null && value.contains("play");
                        lastEmbedPlaying = play;
                        playPause.setText(play ? "Pause" : "Play");
                        publishSession(play);
                        refreshTransportLabels();
                    });
            return;
        }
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
                applySpeed();
                playPause.setText("Pause");
                publishSession(true);
            }
        } catch (RuntimeException ignored) { }
    }

    private void stopPlayer() {
        stopEmbed();
        if (player != null) {
            try {
                player.release();
            } catch (RuntimeException ignored) { }
            player = null;
        }
    }

    /** Opens the track's search directly in the Spotify app when present. */
    private void openSpotifySearch(Track track) {
        String artist = artistOf(track);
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
            JSONObject rctx = root.optJSONObject("responseContext");
            if (rctx != null && rctx.optString("visitorData", "").length() > 0) {
                visitorData = rctx.optString("visitorData");
            }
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
    private static final class HttpDownloader
            extends org.schabi.newpipe.extractor.downloader.Downloader {
        @Override
        public org.schabi.newpipe.extractor.downloader.Response execute(
                org.schabi.newpipe.extractor.downloader.Request request)
                throws java.io.IOException {
            HttpURLConnection conn = (HttpURLConnection) new URL(request.url()).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod(request.httpMethod());
            if (request.headers() != null) {
                for (java.util.Map.Entry<String, java.util.List<String>> h
                        : request.headers().entrySet()) {
                    if (h.getValue() == null) continue;
                    for (String value : h.getValue()) {
                        conn.addRequestProperty(h.getKey(), value);
                    }
                }
            }
            byte[] data = request.dataToSend();
            if (data != null && data.length > 0) {
                conn.setDoOutput(true);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(data);
                }
            }
            int code = conn.getResponseCode();
            java.util.Map<String, java.util.List<String>> headers = new java.util.HashMap<>();
            for (java.util.Map.Entry<String, java.util.List<String>> e
                    : conn.getHeaderFields().entrySet()) {
                if (e.getKey() != null) headers.put(e.getKey(), e.getValue());
            }
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String body = "";
            if (in != null) {
                String enc = conn.getHeaderField("Content-Encoding");
                if (enc != null && enc.toLowerCase(java.util.Locale.ROOT).contains("gzip")) {
                    in = new java.util.zip.GZIPInputStream(in);
                }
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    char[] buf = new char[4096];
                    int read;
                    while ((read = reader.read(buf)) >= 0) {
                        sb.append(buf, 0, read);
                        if (sb.length() > 8_000_000) break;
                    }
                    body = sb.toString();
                }
            }
            String message = conn.getResponseMessage();
            String finalUrl = conn.getURL().toString();
            try {
                java.net.URL u = new URL(finalUrl);
                dbg( "np-http " + request.httpMethod() + " "
                        + u.getHost() + u.getPath() + " code=" + code
                        + " enc=" + conn.getHeaderField("Content-Encoding")
                        + " bodylen=" + body.length());
            } catch (Exception ignored) { }
            conn.disconnect();
            return new org.schabi.newpipe.extractor.downloader.Response(
                    code, message == null ? "" : message, headers, body, finalUrl);
        }
    }

    private static final class PoProvider
            implements org.schabi.newpipe.extractor.services.youtube.PoTokenProvider {
        @Override
        public org.schabi.newpipe.extractor.services.youtube.PoTokenResult
                getWebClientPoToken(String videoId) {
            NovaMusicPane pane = activePane;
            dbg( "po-provider web called pane="
                    + (pane != null) + " visitor=" + (pane != null && pane.visitorData != null));
            if (pane == null || pane.visitorData == null) return null;
            String player = pane.mintBlocking(videoId);
            dbg( "po-provider player="
                    + (player == null ? "null" : "len" + player.length()));
            if (player == null) return null;
            String streaming = pane.mintBlocking(pane.visitorData);
            dbg( "po-provider streaming="
                    + (streaming == null ? "null" : "len" + streaming.length()));
            return new org.schabi.newpipe.extractor.services.youtube.PoTokenResult(
                    pane.visitorData, player, streaming);
        }

        @Override
        public org.schabi.newpipe.extractor.services.youtube.PoTokenResult
                getWebEmbedClientPoToken(String videoId) {
            return mintAll("web-embed", videoId);
        }

        @Override
        public org.schabi.newpipe.extractor.services.youtube.PoTokenResult
                getAndroidClientPoToken(String videoId) {
            return mintAll("android", videoId);
        }

        @Override
        public org.schabi.newpipe.extractor.services.youtube.PoTokenResult
                getIosClientPoToken(String videoId) {
            return mintAll("ios", videoId);
        }

        private org.schabi.newpipe.extractor.services.youtube.PoTokenResult
                mintAll(String kind, String videoId) {
            dbg( "po-provider " + kind + " called");
            return getWebClientPoToken(videoId);
        }
    }

    private String mintBlocking(String binding) {
        CompletableFuture<String> future = new CompletableFuture<>();
        main.post(() -> withPoToken(binding, future::complete));
        try {
            return future.get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            return null;
        }
    }

    private String resolveViaNewPipe(String videoId) {
        if (!ensureNpInit()) return null;
        try {
            // Direct construction skips link-handler URL parsing entirely.
            org.schabi.newpipe.extractor.stream.StreamExtractor extractor =
                    new org.schabi.newpipe.extractor.services.youtube.extractors
                            .YoutubeStreamExtractor(
                            org.schabi.newpipe.extractor.ServiceList.YouTube,
                            new org.schabi.newpipe.extractor.linkhandler.LinkHandler(
                                    "https://www.youtube.com/watch?v=" + videoId,
                                    videoId, videoId));
            extractor.fetchPage();
            npHlsUrl = null;
            npDashUrl = null;
            try {
                npDashUrl = extractor.getDashMpdUrl();
                npHlsUrl = extractor.getHlsUrl();
                dbg( "newpipe videoStreams="
                        + extractor.getVideoStreams().size()
                        + " dash=" + (npDashUrl != null)
                        + " hls=" + (npHlsUrl != null));
            } catch (Exception ignored) { }
            java.util.List<org.schabi.newpipe.extractor.stream.AudioStream> audios =
                    extractor.getAudioStreams();
            org.schabi.newpipe.extractor.stream.AudioStream bestMp4 = null;
            org.schabi.newpipe.extractor.stream.AudioStream bestAny = null;
            for (org.schabi.newpipe.extractor.stream.AudioStream stream : audios) {
                String url = stream.getUrl();
                if (url == null || url.isEmpty()) continue;
                String mime = stream.getFormat() == null ? ""
                        : stream.getFormat().getMimeType();
                if (bestAny == null || stream.getBitrate() > bestAny.getBitrate()) {
                    bestAny = stream;
                }
                if (mime != null && mime.contains("mp4")
                        && (bestMp4 == null || stream.getBitrate() > bestMp4.getBitrate())) {
                    bestMp4 = stream;
                }
            }
            org.schabi.newpipe.extractor.stream.AudioStream pick =
                    bestMp4 != null ? bestMp4 : bestAny;
            dbg( "newpipe streams=" + audios.size()
                    + " pick=" + (pick == null ? "none" : pick.getFormat()));
            return pick == null ? null : pick.getUrl();
        } catch (Throwable t) {
            dbg( "newpipe failed: "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
            return null;
        }
    }

    private static boolean ensureNpInit() {
        if (npInit) return true;
        if (npInitFailed) return false;
        synchronized (NovaMusicPane.class) {
            if (npInit) return true;
            if (npInitFailed) return false;
            try {
                org.schabi.newpipe.extractor.NewPipe.init(new HttpDownloader());
                org.schabi.newpipe.extractor.services.youtube.extractors
                        .YoutubeStreamExtractor.setPoTokenProvider(new PoProvider());
                // Playable direct streams in extractor 0.26 come from the
                // iOS client (with streaming-url po token); opt in explicitly.
                org.schabi.newpipe.extractor.services.youtube.extractors
                        .YoutubeStreamExtractor.setFetchIosClient(true);
                npInit = true;
                dbg( "newpipe init ok");
                return true;
            } catch (Throwable t) {
                dbg( "newpipe init failed: " + t);
                npInitFailed = true;
                return false;
            }
        }
    }

    private String potForStreamUrl(String playerToken) {
        // googlevideo wants the *streaming* token (bound to visitorData) in
        // the url pot param; the player token (bound to videoId) goes in the
        // player request body. Mint the streaming one when we can.
        if (visitorData != null && !visitorData.isEmpty()) {
            String streaming = mintBlocking(visitorData);
            if (streaming != null) return streaming;
        }
        return playerToken;
    }

    private String resolveStream(String videoId, String poToken) {
        String cachedRaw;
        synchronized (streamCache) {
            cachedRaw = streamCache.get(videoId);
        }
        if (cachedRaw != null) {
            lastResolveWasHls = false;
            lastResolveSource = "cache";
            return withPot(cachedRaw, potForStreamUrl(poToken));
        }
        if (visitorData == null) fetchVisitorId();
        String hls = null;
        String[][] clients = {
                {"WEB", "2.20241127.09.00",
                        "\"platform\":\"DESKTOP\""},
                {"ANDROID_VR", "1.65.10",
                        "\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\","
                                + "\"osName\":\"Android\",\"osVersion\":\"12L\","
                                + "\"androidSdkVersion\":32"},
                {"ANDROID", "19.09.37",
                        "\"deviceMake\":\"Google\",\"deviceModel\":\"Pixel 7\","
                                + "\"osName\":\"Android\",\"osVersion\":\"13\","
                                + "\"androidSdkVersion\":33"},
        };
        for (int attempt = 0; attempt < 2; attempt++) {
            for (String[] client : clients) {
                StringBuilder ctx = new StringBuilder();
                ctx.append("{\"clientName\":\"").append(client[0]).append("\",")
                        .append("\"clientVersion\":\"").append(client[1]).append("\",")
                        .append(client[2]).append(",\"hl\":\"en\",\"gl\":\"US\"");
                if (visitorData != null && !visitorData.isEmpty()) {
                    ctx.append(",\"visitorData\":").append(JSONObject.quote(visitorData));
                }
                ctx.append('}');
                String body = "{\"context\":{\"client\":" + ctx + "},"
                        + "\"videoId\":" + JSONObject.quote(videoId) + ","
                        + "\"playbackContext\":{\"contentPlaybackContext\":{"
                        + "\"vis\":\"0\",\"referer\":\"https://music.youtube.com/\"}}}";
                if (poToken != null && !poToken.isEmpty()) {
                    body = body.substring(0, body.length() - 1)
                            + ",\"serviceIntegrityDimensions\":{\"poToken\":"
                            + JSONObject.quote(poToken) + "}}";
                }
                java.util.Map<String, String> headers = null;
                if ("WEB".equals(client[0])) {
                    headers = new java.util.HashMap<>();
                    headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                            + "AppleWebKit/537.36 (KHTML, like Gecko) "
                            + "Chrome/120.0 Safari/537.36");
                }
                String json = post("https://www.youtube.com/youtubei/v1/player?key="
                        + ("WEB".equals(client[0]) ? WEB_KEY : ANDROID_KEY), body, 8000, headers);
                if (json == null) {
                    dbg( "resolve " + client[0] + " null resp");
                    continue;
                }
                try {
                    JSONObject root = new JSONObject(json);
                    JSONObject streaming = root.optJSONObject("streamingData");
                    JSONObject playability = root.optJSONObject("playabilityStatus");
                    String status = playability == null ? "?"
                            : playability.optString("status", "?");
                    if (streaming == null) {
                        dbg( "resolve " + client[0]
                                + " status=" + status + " no streamingData");
                        continue;
                    }
                    if (hls == null) {
                        String manifest = streaming.optString("hlsManifestUrl", "");
                        if (!manifest.isEmpty()) hls = manifest;
                    }
                    String direct = pickDirectAudio(streaming);
                    dbg( "resolve " + client[0]
                            + " status=" + status + " direct=" + (direct != null)
                            + " hls=" + (hls != null));
                    if (direct != null) {
                        lastResolveWasHls = false;
                        lastResolveSource = client[0];
                        dbg( "direct url hasPot="
                                + direct.contains("pot=") + " len=" + direct.length());
                        synchronized (streamCache) {
                            if (streamCache.size() > 32) streamCache.clear();
                            streamCache.put(videoId, direct);
                        }
                        return withPot(direct, potForStreamUrl(poToken));
                    }
                } catch (Exception ignored) { }
            }
            if (attempt == 0) fetchVisitorId();
        }
        String viaNewPipe = resolveViaNewPipe(videoId);
        if (viaNewPipe != null) {
            lastResolveWasHls = false;
            lastResolveSource = "newpipe";
            lastDirectMime = viaNewPipe.contains("mime=audio%2Fwebm") ? "audio/webm" : "audio/mp4";
            return viaNewPipe;
        }
        lastResolveWasHls = hls != null;
        lastResolveSource = hls != null ? "hls" : "none";
        return hls == null ? null : withPot(hls, potForStreamUrl(poToken));
    }

    private void fetchVisitorId() {
        try {
            String json = post("https://youtubei.googleapis.com/youtubei/v1/visitor_id?key="
                    + ANDROID_KEY, "{}", 8000);
            if (json == null) return;
            JSONObject root = new JSONObject(json);
            JSONObject rctx = root.optJSONObject("responseContext");
            if (rctx != null) {
                String vd = rctx.optString("visitorData", "");
                if (!vd.isEmpty()) visitorData = vd;
            }
        } catch (Exception ignored) { }
    }

    private static String withPot(String url, String poToken) {
        if (url == null || poToken == null || poToken.isEmpty()
                || url.contains("pot=")) return url;
        try {
            return url + (url.contains("?") ? "&" : "?") + "pot="
                    + URLEncoder.encode(poToken, "UTF-8");
        } catch (Exception e) {
            return url + (url.contains("?") ? "&" : "?") + "pot=" + poToken;
        }
    }

    // ---- PO token minting (bgutils protocol via a hidden WebView) ----

    private android.webkit.WebView poWebView;
    private boolean poStarted;
    private boolean poMinterReady;
    private long poMintExpiry;
    private String poMintingFor;
    private final java.util.Map<String, String> poTokens = new java.util.HashMap<>();
    private final java.util.List<Object[]> poPending = new ArrayList<>();

    private void withPoToken(String videoId, java.util.function.Consumer<String> done) {
        String cached = poTokens.get(videoId);
        if (cached != null) {
            done.accept(cached);
            return;
        }
        poPending.add(new Object[]{videoId, done});
        if (poMintingFor == null) pumpPo();
    }

    @SuppressWarnings("unchecked")
    private void pumpPo() {
        if (poPending.isEmpty()) {
            poMintingFor = null;
            return;
        }
        Object[] next = poPending.get(0);
        String vid = (String) next[0];
        String cached = poTokens.get(vid);
        if (cached != null) {
            poPending.remove(0);
            ((java.util.function.Consumer<String>) next[1]).accept(cached);
            pumpPo();
            return;
        }
        poMintingFor = vid;
        if (!poMinterReady) {
            ensurePoSession();
            return;
        }
        if (poWebView == null) {
            failPoSession("no webview");
            return;
        }
        String glue = "(async () => { try {"
                + " const bytes = await window.__mintCb(new TextEncoder().encode("
                + JSONObject.quote(vid) + "));"
                + " let bin = ''; bytes.forEach(b => bin += String.fromCharCode(b));"
                + " NovaBg.postToken(btoa(bin).replace(/\\+/g, '-').replace(/\\//g, '_'));"
                + " } catch (e) { NovaBg.postError('' + e); } })()";
        poWebView.evaluateJavascript(glue, null);
    }

    private void ensurePoSession() {
        if (poStarted) return;
        if (poMinterReady && System.currentTimeMillis() > poMintExpiry) {
            destroyPoWebView();
            poMinterReady = false;
        }
        if (poMinterReady) {
            pumpPo();
            return;
        }
        poStarted = true;
        IO.execute(() -> {
          try {
            String html = get("https://www.youtube.com/", PO_UA);
            String ytcfg = null;
            String program = null;
            String globalName = null;
            String interpreterUrl = null;
            if (html != null) {
                java.util.regex.Matcher mc = Pattern.compile(
                        "ytcfg\\.set\\((\\{.+?\\})\\);", Pattern.DOTALL).matcher(html);
                if (mc.find()) ytcfg = mc.group(1);
                java.util.regex.Matcher ma = Pattern.compile(
                        "window\\.ytAtN\\(\\s*(\\{[\\s\\S]*?\\})\\s*\\)").matcher(html);
                if (ma.find()) {
                    try {
                        JSONObject loose = new JSONObject(looseToStrict(ma.group(1)));
                        JSONObject bg = null;
                        Object rObj = loose.opt("R");
                        if (rObj instanceof JSONObject) {
                            bg = ((JSONObject) rObj).optJSONObject("bgChallenge");
                        } else if (rObj instanceof String) {
                            JSONObject inner = new JSONObject(decodeHexEscapes((String) rObj));
                            bg = inner.optJSONObject("bgChallenge");
                        }
                        if (bg != null) {
                            program = bg.optString("program", null);
                            globalName = bg.optString("globalName", null);
                            Object iu = bg.opt("interpreterUrl");
                            if (iu instanceof JSONObject) {
                                JSONObject wrapped = (JSONObject) iu;
                                interpreterUrl = wrapped.optString(
                                        "privateDoNotAccessOrElseTrustedResourceUrlWrappedValue", null);
                                if (interpreterUrl == null) {
                                    java.util.Iterator<String> keys = wrapped.keys();
                                    while (keys.hasNext() && interpreterUrl == null) {
                                        Object v = wrapped.opt(keys.next());
                                        if (v instanceof String) interpreterUrl = (String) v;
                                    }
                                }
                            } else if (iu instanceof JSONArray) {
                                JSONArray arr = (JSONArray) iu;
                                for (int i = 0; i < arr.length(); i++) {
                                    if (arr.opt(i) instanceof String) {
                                        interpreterUrl = arr.optString(i);
                                        break;
                                    }
                                }
                            } else if (iu instanceof String) {
                                interpreterUrl = (String) iu;
                            }
                        }
                    } catch (Exception ignored) { }
                }
            }
            final String fYtcfg = ytcfg;
            final String fProgram = program;
            final String fGlobal = globalName;
            final String fInterpUrl = interpreterUrl;
            main.post(() -> {
                if (fYtcfg == null || fProgram == null || fGlobal == null || fInterpUrl == null) {
                    dbg( "po: page parse failed");
                    failPoSession("parse");
                    return;
                }
                IO.execute(() -> {
                    String js = get("https:" + fInterpUrl, PO_UA);
                    main.post(() -> {
                        if (js == null) {
                            failPoSession("interpreter fetch");
                            return;
                        }
                        startPoWebView(fYtcfg, fProgram, fGlobal, js);
                    });
                });
            });
          } catch (Exception e) {
            dbg( "po bootstrap failed: " + e);
            main.post(() -> failPoSession("bootstrap"));
          }
        });
    }

    private void startPoWebView(String ytcfg, String program, String globalName, String interpreterJs) {
        try {
            poWebView = new android.webkit.WebView(context);
            poWebView.getSettings().setJavaScriptEnabled(true);
            poWebView.setWebViewClient(new android.webkit.WebViewClient() {
                @Override
                public void onPageFinished(android.webkit.WebView view, String url) {
                    view.evaluateJavascript(interpreterJs, null);
                    String glue = "(async () => { try {"
                            + " const out = window.__wpo = [];"
                            + " let fns = null;"
                            + " const vm = window[" + JSONObject.quote(globalName) + "];"
                            + " const ret = vm.a(" + JSONObject.quote(program) + ","
                            + " function(a, b, c, d) { fns = {asyncFn: a, shutdownFunction: b,"
                            + " passEventFunction: c, checkCameraFunction: d}; },"
                            + " true, undefined, function() {}, [[], []], undefined, false,"
                            + " [function(){}, function(){}, function(){}, function(){}, function(){}]);"
                            + " window.__syncFn = ret && ret[0];"
                            + " for (let i = 0; i < 100 && !fns; i++) {"
                            + " await new Promise(r => setTimeout(r, 100)); }"
                            + " if (!fns) throw new Error('no vm fns');"
                            + " const resp = await new Promise((resolve, reject) => {"
                            + " const to = setTimeout(() => reject(new Error('snap timeout')), 20000);"
                            + " fns.asyncFn(function(x) { clearTimeout(to); resolve(x); },"
                            + " [null, undefined, out, false]); });"
                            + " NovaBg.postSnapshot(resp);"
                            + " } catch (e) { NovaBg.postError('' + e); } })()";
                    view.evaluateJavascript(glue, null);
                }
            });
            poWebView.addJavascriptInterface(new PoBridge(), "NovaBg");
            String html = "<html><head><script>window.yt = {config_: " + ytcfg
                    + "};</script></head><body></body></html>";
            poWebView.loadDataWithBaseURL("https://www.youtube.com/", html,
                    "text/html", "UTF-8", null);
        } catch (RuntimeException e) {
            failPoSession("webview");
        }
    }

    private final class PoBridge {
        @android.webkit.JavascriptInterface
        public void postSnapshot(String resp) {
            main.post(() -> {
                IO.execute(() -> {
                    String integrityToken = null;
                    long ttlSecs = 0;
                    try {
                        String body = new org.json.JSONArray()
                                .put("O43z0dpjhgX20SCx4KAo").put(resp).toString();
                        java.util.Map<String, String> headers = new java.util.HashMap<>();
                        headers.put("Content-Type", "application/json+protobuf");
                        headers.put("x-goog-api-key", PO_API_KEY);
                        headers.put("x-user-agent", "grpc-web-javascript/0.1");
                        headers.put("User-Agent", PO_UA);
                        String json = post("https://www.youtube.com/api/jnn/v1/GenerateIT",
                                body, 15000, headers);
                        if (json != null) {
                            org.json.JSONArray arr = new org.json.JSONArray(json);
                            integrityToken = arr.optString(0, null);
                            ttlSecs = arr.optLong(1, 0);
                        }
                    } catch (Exception ignored) { }
                    final String it = integrityToken;
                    final long ttl = ttlSecs;
                    main.post(() -> {
                        if (it == null || poWebView == null) {
                            failPoSession("generateIT");
                            return;
                        }
                        poMintExpiry = System.currentTimeMillis()
                                + Math.max(60_000L, (ttl - 120) * 1000L);
                        String glue = "window.__itB64 = " + JSONObject.quote(it) + ";"
                                + "(async () => { try {"
                                + " const b64 = window.__itB64.replace(/-/g, '+').replace(/_/g, '/');"
                                + " const bin = atob(b64);"
                                + " const bytes = new Uint8Array(bin.length);"
                                + " for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);"
                                + " const getMinter = window.__wpo[0];"
                                + " window.__mintCb = await getMinter(bytes);"
                                + " NovaBg.postMinterReady();"
                                + " } catch (e) { NovaBg.postError('' + e); } })()";
                        poWebView.evaluateJavascript(glue, null);
                    });
                });
            });
        }

        @android.webkit.JavascriptInterface
        public void postMinterReady() {
            main.post(() -> {
                poMinterReady = true;
                dbg( "po: minter ready");
                pumpPo();
            });
        }

        @android.webkit.JavascriptInterface
        public void postToken(String token) {
            main.post(() -> {
                String vid = poMintingFor;
                if (vid != null && token != null) poTokens.put(vid, token);
                poMintingFor = null;
                java.util.List<Object[]> deliver = new ArrayList<>();
                for (Object[] p : new ArrayList<>(poPending)) {
                    if (vid == null || vid.equals(p[0])) deliver.add(p);
                }
                poPending.removeAll(deliver);
                dbg( "po: token for " + vid
                        + " len=" + (token == null ? -1 : token.length()));
                for (Object[] p : deliver) {
                    @SuppressWarnings("unchecked")
                    java.util.function.Consumer<String> cb =
                            (java.util.function.Consumer<String>) p[1];
                    cb.accept(token);
                }
                pumpPo();
            });
        }

        @android.webkit.JavascriptInterface
        public void postError(String error) {
            main.post(() -> {
                dbg( "po error: " + error);
                failPoSession(error);
            });
        }
    }

    private void failPoSession(String why) {
        dbg( "po session failed: " + why);
        destroyPoWebView();
        poStarted = false;
        poMinterReady = false;
        poMintingFor = null;
        java.util.List<Object[]> pending = new ArrayList<>(poPending);
        poPending.clear();
        for (Object[] p : pending) {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> cb =
                    (java.util.function.Consumer<String>) p[1];
            cb.accept(null);
        }
    }

    private void destroyPoWebView() {
        if (poWebView != null) {
            try {
                poWebView.destroy();
            } catch (RuntimeException ignored) { }
            poWebView = null;
        }
    }

    private static String looseToStrict(String loose) {
        String s = loose.replaceAll(",\\s*([\\]}])", "$1");
        java.util.regex.Matcher m = Pattern.compile(
                "'((?:[^'\\\\]|\\\\[\\s\\S])*)'").matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String inner = m.group(1).replace("\\'", "'");
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(
                    JSONObject.quote(inner)));
        }
        m.appendTail(sb);
        return sb.toString().replaceAll("([{,]\\s*)([a-zA-Z0-9_$]+)\\s*:", "$1\"$2\":");
    }

    private static String decodeHexEscapes(String value) {
        java.util.regex.Matcher m = Pattern.compile("\\\\x([0-9A-Fa-f]{2})").matcher(value);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int code = Integer.parseInt(m.group(1), 16);
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(
                    String.valueOf((char) code)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private String get(String url, String ua) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", ua);
            try (InputStream in = conn.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                int read;
                while ((read = reader.read(buf)) >= 0) {
                    sb.append(buf, 0, read);
                    if (sb.length() > 2_000_000) break;
                }
                return sb.toString();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static final String PO_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw";
    private static final String PO_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36(KHTML, like Gecko)";

    private String pickDirectAudio(JSONObject streaming) {
        JSONArray formats = streaming.optJSONArray("adaptiveFormats");
        if (formats == null) formats = streaming.optJSONArray("formats");
        if (formats == null) return null;
        String bestMp4 = null;
        long bestMp4Bitrate = -1;
        String bestAudio = null;
        String bestAudioMime = "";
        long bestAudioBitrate = -1;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String mime = f.optString("mimeType", "");
            String url = f.optString("url", "");
            if (url.isEmpty() || !mime.startsWith("audio")) continue;
            if (f.optInt("itag", -1) == 140) {
                lastDirectMime = "audio/mp4";
                return url;
            }
            long bitrate = f.optLong("bitrate", 0);
            if (mime.startsWith("audio/mp4") && bitrate > bestMp4Bitrate) {
                bestMp4Bitrate = bitrate;
                bestMp4 = url;
            }
            if (bitrate > bestAudioBitrate) {
                bestAudioBitrate = bitrate;
                bestAudio = url;
                bestAudioMime = mime;
            }
        }
        if (bestMp4 != null) {
            lastDirectMime = "audio/mp4";
            return bestMp4;
        }
        lastDirectMime = bestAudioMime;
        return bestAudio;
    }

    private String post(String url, String body) {
        return post(url, body, 15000);
    }

    private String post(String url, String body, int timeoutMs) {
        return post(url, body, timeoutMs, null);
    }

    private String post(String url, String body, int timeoutMs,
                        java.util.Map<String, String> headers) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            if (headers != null) {
                for (java.util.Map.Entry<String, String> h : headers.entrySet()) {
                    conn.setRequestProperty(h.getKey(), h.getValue());
                }
            } else {
                conn.setRequestProperty("User-Agent", UA_ANDROID);
            }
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


    // ---- Spotify catalogue (Meld step 1: metadata) ----

    private String[] spotifyCredentials() {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences("nova-mini-apps", Context.MODE_PRIVATE);
        String id = prefs.getString("spotify_client_id", "");
        String secret = prefs.getString("spotify_client_secret", "");
        if (id == null || id.trim().isEmpty() || secret == null || secret.trim().isEmpty()) {
            return null;
        }
        return new String[]{id.trim(), secret.trim()};
    }

    private String spotifyToken() {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences("nova-mini-apps", Context.MODE_PRIVATE);
        String token = prefs.getString("spotify_token", null);
        long exp = prefs.getLong("spotify_token_exp", 0);
        if (token != null && !token.isEmpty() && exp > System.currentTimeMillis() + 60_000L) {
            return token;
        }
        String[] creds = spotifyCredentials();
        if (creds == null) return null;
        try {
            String basic = android.util.Base64.encodeToString(
                    (creds[0] + ":" + creds[1]).getBytes(StandardCharsets.UTF_8),
                    android.util.Base64.NO_WRAP);
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            headers.put("Authorization", "Basic " + basic);
            headers.put("Content-Type", "application/x-www-form-urlencoded");
            String json = post("https://accounts.spotify.com/api/token",
                    "grant_type=client_credentials", 15000, headers);
            if (json == null) return null;
            JSONObject root = new JSONObject(json);
            String fresh = root.optString("access_token", "");
            long expiresIn = root.optLong("expires_in", 3600);
            if (fresh.isEmpty()) return null;
            prefs.edit().putString("spotify_token", fresh)
                    .putLong("spotify_token_exp",
                            System.currentTimeMillis() + expiresIn * 1000L)
                    .apply();
            return fresh;
        } catch (Exception e) {
            return null;
        }
    }

    private EditText spotifyField(String hint, boolean password, String value) {
        EditText field = new EditText(context);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setHintTextColor(NovaTheme.DIM);
        field.setTextColor(NovaTheme.TEXT);
        field.setTextSize(13f);
        field.setPadding(dp(12), dp(10), dp(12), dp(10));
        field.setBackground(cell(12));
        if (password) {
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        if (value != null) field.setText(value);
        return field;
    }

    private void showSpotifySetup() {
        list.removeAllViews();
        queue.clear();
        queueIndex = -1;
        setStatus("");
        android.content.SharedPreferences prefs =
                context.getSharedPreferences("nova-mini-apps", Context.MODE_PRIVATE);
        EditText idField = spotifyField("Client ID", false,
                prefs.getString("spotify_client_id", ""));
        EditText secretField = spotifyField("Client secret", true,
                prefs.getString("spotify_client_secret", ""));
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        fLp.topMargin = dp(4);
        list.addView(idField, fLp);
        LinearLayout.LayoutParams fLp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        fLp2.topMargin = dp(8);
        list.addView(secretField, fLp2);
        TextView connect = deskButton("Connect Spotify", true);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        cLp.topMargin = dp(10);
        list.addView(connect, cLp);
        connect.setOnClickListener(v -> {
            String id = idField.getText().toString().trim();
            String secret = secretField.getText().toString().trim();
            if (id.isEmpty() || secret.isEmpty()) {
                toast("Enter both Client ID and Client secret");
                return;
            }
            prefs.edit().putString("spotify_client_id", id)
                    .putString("spotify_client_secret", secret)
                    .remove("spotify_token").remove("spotify_token_exp").apply();
            setStatus("Connecting\u2026");
            IO.execute(() -> {
                String token = spotifyToken();
                main.post(() -> setStatus(token != null
                        ? ""
                        : "Could not connect \u2014 check the credentials"));
            });
        });
    }

    private void searchSpotify(String query) {
        final int gen = ++searchGen;
        setStatus("Searching Spotify\u2026");
        list.removeAllViews();
        IO.execute(() -> {
            String token = spotifyToken();
            List<Track> found = new ArrayList<>();
            if (token != null) {
                try {
                    String country = Locale.getDefault().getCountry();
                    if (country == null || country.isEmpty()) country = "US";
                    java.util.Map<String, String> headers = new java.util.HashMap<>();
                    headers.put("Authorization", "Bearer " + token);
                    String json = getH("https://api.spotify.com/v1/search?q="
                            + enc(query) + "&type=track&limit=25&market=" + country, headers);
                    if (json != null) {
                        JSONObject root = new JSONObject(json);
                        JSONArray items = root.optJSONObject("tracks") == null ? null
                                : root.optJSONObject("tracks").optJSONArray("items");
                        if (items != null) {
                            for (int i = 0; i < items.length(); i++) {
                                JSONObject item = items.optJSONObject(i);
                                if (item == null) continue;
                                Track t = new Track();
                                t.spotifyId = item.optString("id", null);
                                t.title = item.optString("name", "");
                                StringBuilder artists = new StringBuilder();
                                JSONArray artistArr = item.optJSONArray("artists");
                                if (artistArr != null) {
                                    for (int a = 0; a < artistArr.length(); a++) {
                                        JSONObject ar = artistArr.optJSONObject(a);
                                        if (ar == null) continue;
                                        if (artists.length() > 0) artists.append(", ");
                                        artists.append(ar.optString("name", ""));
                                    }
                                }
                                String album = item.optJSONObject("album") == null ? ""
                                        : item.optJSONObject("album").optString("name", "");
                                t.subtitle = artists.toString()
                                        + (album.isEmpty() ? "" : " \u00b7 " + album)
                                        + " \u00b7 " + formatDuration(item.optLong("duration_ms", 0));
                                if (t.title != null && !t.title.isEmpty()) found.add(t);
                            }
                        }
                    }
                } catch (Exception ignored) { }
            }
            final List<Track> out = found;
            final boolean connected = token != null;
            main.post(() -> {
                if (gen != searchGen || !isAttachedToWindow()) return;
                if (!connected) {
                    setStatus("Spotify not connected");
                    showSpotifySetup();
                    return;
                }
                showTracks(out, false);
                setStatus(out.size() + " songs \u00b7 Spotify");
            });
        });
    }

    private void openSpotifyTrack(Track track) {
        String[] uris = {"spotify:track:" + track.spotifyId,
                "https://open.spotify.com/track/" + track.spotifyId};
        for (String uri : uris) {
            try {
                Intent direct = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
                direct.setPackage("com.spotify.music");
                direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(direct);
                return;
            } catch (RuntimeException ignored) { }
        }
        openSpotifySearch(track);
    }

    private static String enc(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }

    private static String getH(String url, java.util.Map<String, String> headers) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "NovaMusic/1.0 (NovaLauncher)");
            if (headers != null) {
                for (java.util.Map.Entry<String, String> h : headers.entrySet()) {
                    conn.setRequestProperty(h.getKey(), h.getValue());
                }
            }
            try (InputStream in = conn.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                int read;
                while ((read = reader.read(buf)) >= 0) {
                    sb.append(buf, 0, read);
                    if (sb.length() > 2_000_000) break;
                }
                return sb.toString();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---- synced lyrics (LRCLib) ----

    private void clearLyrics() {
        lyricsTriedFor = null;
        lyricTimes.clear();
        lyricLines.clear();
        islandLyricLines = new ArrayList<>();
        islandLyricTimes = new ArrayList<>();
        islandLyricKey = "";
        lyricHighlighted = -1; lyricShownIdx = -2;
        karaokeIdx = -2;
        if (karaokeView != null && karaokeView.getVisibility() == VISIBLE) {
            karaokeView.setVisibility(GONE);
        }
        if (lyricsCol != null) lyricsCol.removeAllViews();
        if (lyricScrollAnim != null) lyricScrollAnim.cancel();
        if (lyricsScroll != null) lyricsScroll.setVisibility(GONE);
        if (listScrollLp != null) listScrollLp.weight = 1f;
        if (lyricsLp != null) lyricsLp.weight = 0f;
        if (lyricsScroll != null && lyricsScroll.getParent() != null) {
            lyricsScroll.getParent().requestLayout();
        }
    }

    private void fetchLyricsForCurrent() {
        Track track = currentTrack();
        if (track == null) return;
        final String wantedKey = trackKey(track);
        String artist = artistOf(track);
        final String title = track.title;
        final String artistName = artist;
        dbg("lyrics fetch title=[" + title + "] artist=[" + artistName + "]");
        IO.execute(() -> {
            LyricData cached = readLyricCache(context, title, artistName);
            if (cached != null) {
                dbg("lyrics cache hit lines=" + cached.lines.size());
                applyLyrics(wantedKey, title, artistName, cached.times, cached.lines);
                return;
            }
            LyricData fetched = fetchLyricsFromNetwork(title, artistName);
            if (fetched == null || fetched.lines.isEmpty()) return;
            writeLyricCache(context, title, artistName, fetched.times, fetched.lines);
            applyLyrics(wantedKey, title, artistName, fetched.times, fetched.lines);
        });
    }

    /** LRCLib fetch + parse shared by the pane and the dynamic island
     *  (the island needs it when a track advances in the background to a
     *  song never opened in the pane). Null when nothing was found. */
    static LyricData fetchLyricsFromNetwork(String title, String artistName) {
            String json = artistName.isEmpty() ? null
                    : getH("https://lrclib.net/api/get?track_name=" + enc(title)
                            + "&artist_name=" + enc(artistName), null);
            String syncedLyricsText = null;
            String plainLyricsText = null;
            if (json != null) {
                try {
                    JSONObject root0 = new JSONObject(json);
                    syncedLyricsText = root0.optString("syncedLyrics", "");
                    plainLyricsText = root0.optString("plainLyrics", "");
                } catch (Exception ignored) { }
            }
            if ((syncedLyricsText == null || syncedLyricsText.isEmpty())
                    && (plainLyricsText == null || plainLyricsText.isEmpty())) {
                String searchUrl = "https://lrclib.net/api/search?track_name=" + enc(title)
                        + (artistName.isEmpty() ? "" : "&artist_name=" + enc(artistName));
                String searchJson = getH(searchUrl, null);
                if (searchJson != null) {
                    try {
                        org.json.JSONArray arr = new org.json.JSONArray(searchJson);
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject cand = arr.optJSONObject(i);
                            if (cand == null) continue;
                            String st = cand.optString("syncedLyrics", "");
                            String pt = cand.optString("plainLyrics", "");
                            if (st != null && !st.isEmpty()) {
                                syncedLyricsText = st;
                                plainLyricsText = pt;
                                break;
                            }
                            if (plainLyricsText == null || plainLyricsText.isEmpty()) {
                                plainLyricsText = pt;
                            }
                        }
                    } catch (Exception ignored) { }
                }
            }
            if ((syncedLyricsText == null || syncedLyricsText.isEmpty())
                    && (plainLyricsText == null || plainLyricsText.isEmpty())) return null;
            List<Long> times = new ArrayList<>();
            List<String> lines = new ArrayList<>();
            boolean synced = false;
            try {
                String syncedText = syncedLyricsText == null ? "" : syncedLyricsText;
                String plainText = plainLyricsText == null ? "" : plainLyricsText;
                if (syncedText != null && !syncedText.isEmpty()) {
                    java.util.regex.Matcher m = Pattern.compile(
                            "^\\[(\\d+):(\\d+(?:\\.\\d+)?)\\]\\s*(.*)$",
                            java.util.regex.Pattern.MULTILINE).matcher(syncedText);
                    while (m.find()) {
                        long mins = Long.parseLong(m.group(1));
                        double secs = Double.parseDouble(m.group(2));
                        times.add(mins * 60000L + Math.round(secs * 1000L));
                        lines.add(m.group(3));
                    }
                    synced = !lines.isEmpty();
                }
                if (!synced && plainText != null && !plainText.isEmpty()) {
                    for (String line : plainText.split("\n")) {
                        times.add(-1L);
                        lines.add(line);
                    }
                }
            } catch (Exception ignored) { }
            dbg("lyrics result lines=" + lines.size() + " synced=" + synced);
            if (lines.isEmpty()) return null;
            return new LyricData(times, lines);
    }

    // ---- offline lyric cache (also read by the dynamic island) ----

    /** Parsed lyric block shared between the pane and the island. */
    static final class LyricData {
        final List<Long> times;
        final List<String> lines;
        LyricData(List<Long> times, List<String> lines) {
            this.times = times;
            this.lines = lines;
        }
    }

    /** Stable per-title/artist id used for both the cache file and the
     *  island's "whose lyrics are these" check. */
    static String lyricCacheKey(String title, String artist) {
        // Canonicalise the artist: the background service publishes the raw
        // subtitle ("Artist \u2022 Title \u2022 3:43") where the pane publishes
        // just the artist, and the two must hash to the same lyric block.
        String a = artist == null ? "" : artist.trim();
        int cut = a.indexOf(" \u00b7 ");
        int cut2 = a.indexOf(" \u2022 ");
        int use = cut < 0 ? cut2 : cut2 < 0 ? cut : Math.min(cut, cut2);
        if (use > 0) a = a.substring(0, use).trim();
        while (!a.isEmpty() && (a.charAt(0) == '\u00b7' || a.charAt(0) == '\u2022')) {
            a = a.substring(1).trim();
        }
        if (a.matches("\\d+:\\d{2}(:\\d{2})?")) a = "";
        String k = (title == null ? "" : title).trim().toLowerCase(java.util.Locale.US)
                + "|" + a.toLowerCase(java.util.Locale.US);
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(k.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                    .append(Character.forDigit(b & 0xF, 16));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(k.hashCode());
        }
    }

    private static java.io.File lyricCacheFile(android.content.Context ctx, String title,
                                               String artist) {
        return new java.io.File(new java.io.File(ctx.getFilesDir(), "lyrics"),
                lyricCacheKey(title, artist) + ".json");
    }

    /** Null when absent or unreadable; never throws. */
    static LyricData readLyricCache(android.content.Context ctx, String title, String artist) {
        java.io.File f = lyricCacheFile(ctx, title, artist);
        if (!f.isFile() || f.length() <= 0 || f.length() > 400000L) return null;
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            org.json.JSONObject root = new org.json.JSONObject(
                    new String(bos.toByteArray(), "UTF-8"));
            org.json.JSONArray la = root.optJSONArray("l");
            org.json.JSONArray ta = root.optJSONArray("t");
            if (la == null || ta == null || la.length() == 0
                    || la.length() != ta.length()) return null;
            List<String> lines = new ArrayList<>();
            List<Long> times = new ArrayList<>();
            for (int i = 0; i < la.length(); i++) {
                String line = la.optString(i, "");
                if (line == null || line.isEmpty()) continue;
                lines.add(line);
                times.add(ta.optLong(i, -1L));
            }
            if (lines.isEmpty()) return null;
            return new LyricData(times, lines);
        } catch (Exception e) {
            return null;
        }
    }

    static void writeLyricCache(android.content.Context ctx, String title,
                                        String artist, List<Long> times, List<String> lines) {
        if (lines == null || lines.isEmpty()) return;
        try {
            java.io.File dir = new java.io.File(ctx.getFilesDir(), "lyrics");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            org.json.JSONObject root = new org.json.JSONObject();
            org.json.JSONArray la = new org.json.JSONArray();
            org.json.JSONArray ta = new org.json.JSONArray();
            for (int i = 0; i < lines.size(); i++) {
                la.put(lines.get(i));
                ta.put(i < times.size() ? times.get(i) : -1L);
            }
            root.put("l", la);
            root.put("t", ta);
            java.io.File f = lyricCacheFile(ctx, title, artist);
            java.io.File tmp = new java.io.File(f.getPath() + ".part");
            java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
            out.write(root.toString().getBytes("UTF-8"));
            out.close();
            if (!tmp.renameTo(f)) tmp.delete();
        } catch (Exception ignored) { }
    }

    /** Hands a lyric block to the UI (and to the island) on the main thread,
     *  dropping it if the track changed while it was loading. */
    private void applyLyrics(String wantedKey, String title, String artist,
                             List<Long> times, List<String> lines) {
        final List<Long> fTimes = new ArrayList<>(times);
        final List<String> fLines = new ArrayList<>(lines);
        final String fKey = lyricCacheKey(title, artist);
        main.post(() -> {
            if (!isAttachedToWindow()) return;
            Track nowTrack = currentTrack();
            if (nowTrack == null || !trackKey(nowTrack).equals(wantedKey)) return;
            lyricTimes.clear();
            lyricTimes.addAll(fTimes);
            lyricLines.clear();
            lyricLines.addAll(fLines);
            islandLyricLines = new ArrayList<>(fLines);
            islandLyricTimes = new ArrayList<>(fTimes);
            islandLyricKey = fKey;
            lyricHighlighted = -1; lyricShownIdx = -2;
            lyricsScroll.setVisibility(VISIBLE);
            if (listScrollLp != null) listScrollLp.weight = 0.55f;
            if (lyricsLp != null) lyricsLp.weight = 0f;
            if (lyricsScroll.getParent() != null) {
                lyricsScroll.getParent().requestLayout();
            }
            if (lyricsView != null) lyricsView.setVisibility(VISIBLE);
            renderLyricsHighlight();
            if (embedActive && embedView != null) {
                queryEmbedPositionForLyrics(wantedKey);
            } else {
                long pos = 0;
                try { pos = player != null ? player.getCurrentPosition() : 0; }
                catch (RuntimeException ignored) { }
                updateLyricsHighlight(pos);
            }
        });
    }

    /** The embed's position field is frozen while backgrounded (and 0 in a
     *  fresh pane), so a re-applied lyric block must ask the page where it
     *  actually is before highlighting/scrolling; the 500 ms tick would
     *  fix it anyway, this just avoids the jump to the top first. */
    private void queryEmbedPositionForLyrics(String wantedKey) {
        if (!embedActive || embedView == null) return;
        embedView.evaluateJavascript(
                "(function(){var v=document.querySelector('video');"
                        + " return v? String(v.currentTime):''})()",
                value -> {
                    if (value == null) return;
                    Track nowTrack = currentTrack();
                    if (nowTrack == null || !trackKey(nowTrack).equals(wantedKey)) return;
                    try {
                        lastEmbedPosMs = (long) (Double.parseDouble(
                                value.replace("\"", "").trim()) * 1000);
                    } catch (Exception ignored) { return; }
                    updateLyricsHighlight(lastEmbedPosMs);
                });
    }

    private int lyricShownIdx = -2;
    private android.animation.ValueAnimator lyricFade;
    private float lyricTouchY;
    private long lyricTouchAt;
    private FrameLayout karaokeView;
    private TextView karaokeTitle, karaokeCurrent, karaokeNext;
    private int karaokeIdx = -2;
    private int karaokeCurIdx = -1, karaokeNextIdx = -1;

    private boolean lyricsSynced() {
        return !lyricTimes.isEmpty() && lyricTimes.get(0) >= 0;
    }

    /** One big left-aligned line per lyric; the active one is lit and the
     *  rest recede, with the block gliding so the active line stays put. */
    private void buildLyricLines() {
        if (lyricsCol == null) return;
        lyricsCol.removeAllViews();
        final boolean synced = lyricsSynced();
        for (int i = 0; i < lyricLines.size(); i++) {
            final int idx = i;
            String line = lyricLines.get(i);
            if (line == null || line.trim().isEmpty()) line = "\u266A";
            TextView tv = new TextView(getContext());
            tv.setText(line);
            tv.setTypeface(NovaType.strong());
            tv.setTextColor(0xFFFFFFFF);
            tv.setTextSize(lyricsSheet ? 26f : 16f);
            tv.setGravity(Gravity.START);
            tv.setLineSpacing(dp(2), 1.05f);
            int v = lyricsSheet ? dp(9) : dp(5);
            tv.setPadding(dp(4), v, dp(4), v);
            tv.setPivotX(0f);
            tv.setAlpha(synced ? 0.38f : 0.92f);
            if (synced) tv.setScaleX(0.92f);
            if (synced) tv.setScaleY(0.92f);
            tv.setOnClickListener(vw -> {
                if (!synced || idx >= lyricTimes.size()) return;
                long at = lyricTimes.get(idx);
                if (at < 0) return;
                seekToPosition((int) at);
                lyricHighlighted = idx;
                renderLyricsHighlight();
            });
            lyricsCol.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void renderLyricsHighlight() {
        if (lyricsCol == null || lyricLines.isEmpty()) return;
        if (lyricsCol.getChildCount() != lyricLines.size()) {
            buildLyricLines();
            lyricShownIdx = -2;
        }
        if (!lyricsSynced()) return;
        final int from = lyricShownIdx;
        final int to = lyricHighlighted;
        if (from == to) return;
        lyricShownIdx = to;
        final boolean instant = from == -2 || !ValueAnimator.areAnimatorsEnabled();
        for (int i = 0; i < lyricsCol.getChildCount(); i++) {
            View tv = lyricsCol.getChildAt(i);
            float a = i == to ? 1f : (Math.abs(i - to) == 1 && to >= 0 ? 0.5f : 0.34f);
            float sc = i == to ? 1f : 0.92f;
            boolean near = (from >= 0 && Math.abs(i - from) <= 1)
                    || (to >= 0 && Math.abs(i - to) <= 1);
            tv.animate().cancel();
            if (instant || !near) {
                tv.setAlpha(a);
                tv.setScaleX(sc);
                tv.setScaleY(sc);
            } else {
                tv.animate().alpha(a).scaleX(sc).scaleY(sc).setDuration(320L)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                        .start();
            }
        }
        if (to >= 0) scheduleLyricsScroll(to, 0, instant);
    }

    /** Glides the block so line {@code idx} sits a third down. Waits for
     *  layout (re-parenting invalidates it); big jumps land instantly. */
    private void scheduleLyricsScroll(int idx, int attempt, boolean instant) {
        if (lyricsScroll == null || lyricsCol == null) return;
        lyricsScroll.postDelayed(() -> {
            if (lyricsScroll == null || lyricsCol == null
                    || idx >= lyricsCol.getChildCount()) return;
            View line = lyricsCol.getChildAt(idx);
            if (line.getHeight() == 0 || lyricsScroll.getHeight() == 0) {
                if (attempt < 90 && isAttachedToWindow()) {
                    scheduleLyricsScroll(idx, attempt + 1, instant);
                }
                return;
            }
            int target = Math.max(0, line.getTop() - lyricsScroll.getHeight() / 3);
            int cur = lyricsScroll.getScrollY();
            if (lyricScrollAnim != null) lyricScrollAnim.cancel();
            if (instant || Math.abs(target - cur) > lyricsScroll.getHeight() * 1.5f) {
                lyricsScroll.scrollTo(0, target);
                return;
            }
            lyricScrollAnim = ValueAnimator.ofInt(cur, target);
            lyricScrollAnim.setDuration(460L);
            lyricScrollAnim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f));
            lyricScrollAnim.addUpdateListener(a ->
                    lyricsScroll.scrollTo(0, (int) a.getAnimatedValue()));
            lyricScrollAnim.start();
        }, attempt == 0 ? 0L : 16L);
    }


    // ---- Radio (innertube next queue) + Downloads ----

    private void startRadio() {
        if (queueIndex < 0 || queueIndex >= queue.size()
                || queue.get(queueIndex).videoId == null) {
            toast("Radio needs a YouTube track playing");
            return;
        }
        final String videoId = queue.get(queueIndex).videoId;
        setStatus("Loading radio\u2026");
        IO.execute(() -> {
            List<Track> radio = fetchRadio(videoId);
            main.post(() -> {
                if (!isAttachedToWindow()) return;
                if (radio.isEmpty()) {
                    toast("Radio unavailable for this track");
                    return;
                }
                showTracks(radio, false);
                setStatus("Radio");
                playAt(0);
            });
        });
    }

    private List<Track> fetchRadio(String videoId) {
        List<Track> out = new ArrayList<>();
        try {
            String body = "{\"context\":{\"client\":{\"clientName\":\"WEB_REMIX\","
                    + "\"clientVersion\":\"1.20241127.01.00\",\"hl\":\"en\",\"gl\":\"US\"}},"
                    + "\"videoId\":" + JSONObject.quote(videoId) + ","
                    + "\"playlistId\":" + JSONObject.quote("RDAMVM" + videoId) + "}";
            String json = post("https://music.youtube.com/youtubei/v1/next?key="
                    + WEB_KEY, body, 12000);
            if (json == null) return out;
            collectRadioTracks(new JSONObject(json), out);
        } catch (Exception ignored) { }
        return out;
    }

    private void collectRadioTracks(Object node, List<Track> out) {
        if (out.size() >= 50) return;
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject panel = obj.optJSONObject("playlistPanelVideoRenderer");
            if (panel != null) {
                JSONObject nav = panel.optJSONObject("navigationEndpoint");
                JSONObject watch = nav == null ? null : nav.optJSONObject("watchEndpoint");
                String vid = watch == null ? null : watch.optString("videoId", null);
                String title = runsText(panel.optJSONObject("title"));
                if (vid != null && title != null && !title.isEmpty()) {
                    Track t = new Track();
                    t.videoId = vid;
                    t.title = title;
                    String byline = runsText(panel.optJSONObject("byline"));
                    String length = runsText(panel.optJSONObject("lengthText"));
                    t.subtitle = normalizeSubtitle((byline == null ? "" : byline)
                            + (length == null ? "" : " \u00b7 " + length));
                    out.add(t);
                    return;
                }
            }
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                collectRadioTracks(obj.opt(keys.next()), out);
                if (out.size() >= 50) return;
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectRadioTracks(arr.opt(i), out);
                if (out.size() >= 50) return;
            }
        }
    }


    private java.io.File cacheDir() {
        java.io.File dir = new java.io.File(
                context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC), "Cache");
        dir.mkdirs();
        return dir;
    }

    private java.io.File cacheFileFor(Track track) {
        if (track == null || track.videoId == null) return null;
        for (String ext : new String[]{"m4a", "webm"}) {
            java.io.File f = new java.io.File(cacheDir(), track.videoId + "." + ext);
            if (f.exists() && f.length() > 0) return f;
        }
        String ext = lastDirectMime != null && lastDirectMime.contains("webm") ? "webm" : "m4a";
        return new java.io.File(cacheDir(), track.videoId + "." + ext);
    }

    private void cacheDownload(Track track, String url, String ua) {
        if (track == null || track.videoId == null || url == null) return;
        final java.io.File dest = cacheFileFor(track);
        if (dest == null || dest.exists()) return;
        CACHE_IO.execute(() -> {
            java.io.File part = new java.io.File(cacheDir(), dest.getName() + ".part");
            HttpMediaSource src = new HttpMediaSource(url, ua);
            boolean ok = false;
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
                byte[] buf = new byte[65536];
                long done = 0;
                int r;
                while ((r = src.readAt(done, buf, 0, buf.length)) > 0) {
                    out.write(buf, 0, r);
                    done += r;
                    if (done > 200L * 1024 * 1024) break;
                }
                ok = done > 0;
            } catch (Exception e) {
                ok = false;
            } finally {
                src.close();
            }
            if (ok && part.renameTo(dest)) {
                dbg("cache stored " + dest.getName());
                pruneCache(dest);
            } else {
                part.delete();
                dbg("cache failed " + track.videoId);
            }
        });
    }

    private void pruneCache(java.io.File keep) {
        java.io.File[] files = cacheDir().listFiles();
        if (files == null) return;
        java.util.Arrays.sort(files,
                (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        long total = 0;
        for (java.io.File f : files) {
            if (!f.getName().endsWith(".part")) total += f.length();
        }
        for (java.io.File f : files) {
            if (total <= 200L * 1024 * 1024) break;
            if (f.equals(keep) || f.getName().endsWith(".part")) continue;
            long len = f.length();
            if (f.delete()) total -= len;
        }
    }

    private void downloadCurrent() {
        downloadTrack(currentTrack());
    }

    private void downloadTrack(Track dt) {
        if (downloading) {
            downloadCancelled = true;
            return;
        }
        if (dt == null) {
            toast("Play a song first");
            return;
        }
        final Track track = dt;
        if (track.localUri != null) {
            toast("Already on this device");
            return;
        }
        if (track.videoId == null) {
            toast("Downloads work for YouTube tracks");
            return;
        }
        final java.io.File cachedFile = cacheFileFor(track);
        if (cachedFile != null && cachedFile.exists()) {
            downloading = true;
            downloadBtn.setText("Cancel");
            IO.execute(() -> {
                boolean ok = false;
                java.io.File outFile = null;
                try {
                    String ext = cachedFile.getName().endsWith(".webm") ? "webm" : "m4a";
                    String safe = track.title == null ? "track"
                                        : track.title.replaceAll("[\\\\/:*?\"<>|]", "").trim();
                    java.io.File dir = new java.io.File(
                            context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC),
                            "NovaMusic");
                    dir.mkdirs();
                    outFile = new java.io.File(dir, safe + "." + ext);
                    java.nio.file.Files.copy(cachedFile.toPath(), outFile.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    ok = outFile.exists() && outFile.length() > 0;
                } catch (Exception e) {
                    ok = false;
                }
                final boolean success = ok;
                final java.io.File saved = outFile;
                main.post(() -> {
                    downloading = false;
                    downloadBtn.setText("Download");
                    if (success) {
                        setStatus("");
                        try {
                            android.media.MediaScannerConnection.scanFile(context,
                                    new String[]{saved.getAbsolutePath()}, null, null);
                        } catch (RuntimeException ignored) { }
                        if (localMode) loadLocal();
                    } else {
                        toast("Download failed");
                    }
                });
            });
            return;
        }
        downloading = true;
        downloadCancelled = false;
        downloadBtn.setText("Cancel");
        setStatus("Downloading\u2026");
        IO.execute(() -> {
            String token = mintBlocking(track.videoId);
            String url = resolveStream(track.videoId, token);
            if (url == null || lastResolveWasHls) {
                main.post(() -> {
                    downloading = false;
                    downloadBtn.setText("Download");
                    toast(lastResolveWasHls
                            ? "This stream can't be saved as a file"
                            : "Stream unavailable");
                });
                return;
            }
            String ext = lastDirectMime != null && lastDirectMime.contains("webm")
                    ? "webm" : "m4a";
            String safe = track.title == null ? "track"
                    : track.title.replaceAll("[\\\\/:*?\"<>|]", "").trim();
            if (safe.isEmpty()) safe = "track";
            java.io.File dir = new java.io.File(
                    context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC),
                    "NovaMusic");
            dir.mkdirs();
            java.io.File outFile = new java.io.File(dir, safe + "." + ext);
            boolean ok = false;
            HttpMediaSource src = new HttpMediaSource(url);
            try (java.io.FileOutputStream fileOut = new java.io.FileOutputStream(outFile)) {
                long total = src.getSize();
                byte[] buf = new byte[65536];
                long doneBytes = 0;
                long lastPosted = 0;
                int r;
                while (!downloadCancelled
                        && (r = src.readAt(doneBytes, buf, 0, buf.length)) > 0) {
                    fileOut.write(buf, 0, r);
                    doneBytes += r;
                    if (total > 0 && doneBytes - lastPosted > 512 * 1024) {
                        lastPosted = doneBytes;
                        final int pct = (int) (doneBytes * 100 / total);
                        main.post(() -> setStatus("Downloading\u2026 " + pct + "%"));
                    }
                }
                ok = !downloadCancelled && doneBytes > 0;
            } catch (Exception e) {
                ok = false;
            } finally {
                src.close();
            }
            if (!ok) outFile.delete();
            final boolean success = ok;
            final boolean cancelled = downloadCancelled;
            main.post(() -> {
                downloading = false;
                downloadBtn.setText("Download");
                if (success) {
                    setStatus("");
                    try {
                        android.media.MediaScannerConnection.scanFile(context,
                                new String[]{outFile.getAbsolutePath()}, null, null);
                    } catch (RuntimeException ignored) { }
                    if (localMode) loadLocal();
                } else {
                    toast(cancelled ? "Download cancelled" : "Download failed");
                }
            });
        });
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) {
            pauseCanvas();
            // Leaving the app (Home / switching apps / screen off) hides
            // this window without detaching the pane; hand playback to the
            // service so the embed keeps a visible surface and continues.
            if (player != null || embedActive) {
                transferToBackground();
            }
        } else {
            adoptHeldPlayback();
        }
    }

    /** Hands live playback to MusicPlaybackService so closing this pane (or
     *  leaving the app) does not stop the music. Same-process refs move over
     *  intact; the pane keeps no ownership afterwards. */
    private boolean transferToBackground() {
        if (player == null && !embedActive) return false;
        pauseCanvas();
        MusicPlaybackService.heldPlayer = player;
        MusicPlaybackService.heldEmbedView = embedView;
        MusicPlaybackService.heldSession = mediaSession;
        MusicPlaybackService.heldEmbedActive = embedActive;
        MusicPlaybackService.heldPlaying = embedActive ? lastEmbedPlaying
                : (player != null && player.isPlaying());
        syncHeldStatics();
        // The embed stays in its own overlay window for its whole life;
        // backgrounding only collapses that window to 1x1.
        if (embedActive && embedView != null) {
            MusicPlaybackService.heldEmbedWM = embedWM;
            MusicPlaybackService.heldEmbedLp = embedLp;
            collapseEmbedWindow();
        }
        player = null;
        embedView = null;
        embedActive = false;
        mediaSession = null;
        try {
            context.startForegroundService(new Intent(context, MusicPlaybackService.class)
                    .setAction(MusicPlaybackService.ACTION_TAKEOVER));
        } catch (RuntimeException e) {
            MusicPlaybackService.clearHeldAndRelease();
            return false;
        }
        dbg("bg takeover title=" + currentTitle);
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (activePane == this) activePane = null;
        searchGen++;
        main.removeCallbacks(sleepTimerTask);
        main.removeCallbacks(adSkipTick);
        main.removeCallbacks(seekTick);
        destroyPoWebView();
        poStarted = false;
        poMinterReady = false;
        poPending.clear();
        boolean transferred = transferToBackground();
        if (!transferred) {
            if (mediaSession != null) {
                try {
                    mediaSession.setActive(false);
                    mediaSession.release();
                } catch (RuntimeException ignored) { }
                mediaSession = null;
            }
            stopPlayer();
            destroyEmbedView();
            destroyCanvasView();
        }
        super.onDetachedFromWindow();
    }
}
