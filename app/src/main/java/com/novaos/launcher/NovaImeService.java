package com.novaos.launcher;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * NOVA Keys v1: a small docked glass keyboard built with the launcher's own
 * programmatic-UI patterns. English + Taglish suggestions from a bundled word
 * list, frequency-learned words, clipboard history, emoji panel, undo/redo,
 * voice typing via the system speech recognizer, and tap-to-correct
 * suggestions and space autocorrection.
 * Password fields get no suggestions, learning, or clipboard saving.
 */
public final class NovaImeService extends InputMethodService {
    private static final String PREFS = "nova_keys";
    private static final String KEY_CLIPS = "clip_history";
    private static final String KEY_RECENT_EMOJI = "emoji_recent";
    private static final String SEP = "\u001E";
    private static final VibrationEffect KEY_TICK = VibrationEffect.createOneShot(
            10L, VibrationEffect.DEFAULT_AMPLITUDE);

    private static final int ID_NUM = 0;       // + slot 0..9
    private static final int ID_R1 = 100;      // + slot 0..9
    private static final int ID_R2 = 200;      // + slot 0..8
    private static final int ID_R3 = 300;      // + slot 0..6
    private static final int ID_SHIFT = 400;
    private static final int ID_BACK = 401;
    private static final int ID_MODE = 402;
    private static final int ID_SPACE = 403;
    private static final int ID_ENTER = 404;
    private static final int ID_COMMA = 405;
    private static final int ID_PERIOD = 406;
    private static final int ID_LEFT = 407;
    private static final int ID_RIGHT = 408;

    private static final String ROW1 = "qwertyuiop";
    private static final String ROW2 = "asdfghjkl";
    private static final String ROW3 = "zxcvbnm";
    private static final String SYM_NUM = "!@#$%^&*()";
    private static final String SYM_R1 = "-=_+\\|/:;'";
    private static final String SYM_R2 = "()[]{}*&%";
    private static final String SYM_R3 = ".,?!:;@";

    private static final int PANEL_KEYS = 0;
    private static final int PANEL_CLIP = 1;
    private static final int PANEL_EMOJI = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int keyCount;
    private long lastKeyFlushMs;
    private final ExecutorService background = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "NOVA-IME-Worker");
        thread.setDaemon(true);
        return thread;
    });
    private final StringBuilder composing = new StringBuilder();
    private boolean composingSupported = false;
    private boolean gliding;
    private final StringBuilder glidePath = new StringBuilder(48);
    private int glidePrefixLen;
    private boolean glideFirstUpper;
    private boolean glideFirstCommitted;
    private View glideLastKey;
    private final List<String> undoStack = new ArrayList<>();
    private final List<String> redoStack = new ArrayList<>();
    private final Map<View, Drawable> normalBg = new IdentityHashMap<>();
    private final Map<View, Drawable> pressedBg = new IdentityHashMap<>();
    private final View[] letterKeys = new View[26];
    private final float[] keyCenterX = new float[26];
    private final float[] keyCenterY = new float[26];
    private final float[] keyHalfWidth = new float[26];
    private final float[] keyHalfHeight = new float[26];
    private final int[] locationBuffer = new int[2];
    private final int[] previewKeyLocation = new int[2];
    private final int[] previewRootLocation = new int[2];
    private volatile Map<String, Integer> learnedCache = Collections.emptyMap();
    private volatile long suggestionRequest;
    private volatile long glideRequest;
    private volatile int learnedVersion;
    private volatile long editorGeneration;
    private volatile long correctionRequest;
    private volatile boolean destroyed;
    private boolean inputViewActive;
    private boolean suggestionsAllowed = true;
    private boolean autoCorrectAllowed = true;
    private boolean learningAllowed = true;
    private Vibrator vibrator;
    private int backspaceRepeatCount;
    private final LinkedHashMap<String, List<String>> suggestionCache =
            new LinkedHashMap<String, List<String>>(48, 0.75f, true);
    private final TextView[] numKeys = new TextView[10];
    private final TextView[] r1Keys = new TextView[10];
    private final TextView[] r2Keys = new TextView[9];
    private final TextView[] r3Keys = new TextView[7];

    private View rootView;
    private LinearLayout keysPanel;
    private View clipboardPanel;
    private View emojiPanel;
    private LinearLayout suggestionsArea;
    private final TextView[] suggestionSlots = new TextView[3];
    private ImageView btnClipboard, btnUndo, btnMic, btnEmoji;
    private ImageView shiftIcon;
    private TextView modeKey, enterKey;
    private TextView previewBubble;

    private LinearLayout clipContent;
    private LinearLayout emojiContent;
    private final TextView[] emojiCatButtons = new TextView[4];
    private int emojiCat;

    private int fgColor, dimColor, accentColor;

    private boolean symbolsMode;
    private int shiftState; // 0 off, 1 once, 2 caps
    private boolean passwordField;
    private boolean backspaceHeld;
    private int currentPanel = PANEL_KEYS;

    private final BroadcastReceiver voiceReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (destroyed || intent == null || passwordField
                    || !VoiceActivity.ACTION_START_LISTENING.equals(intent.getAction())) return;
            boolean validRequest = voicePermissionPending
                    && voicePermissionGeneration == inputSessionGeneration;
            voicePermissionPending = false;
            if (validRequest && getInputConnectionSafe() != null) {
                startListeningInternal(true);
            }
        }
    };

    private SpeechRecognizer recognizer;
    private boolean listening;
    private final List<String> voiceLangs = new ArrayList<>();
    private int voiceLangIndex;
    private boolean voicePermissionPending;
    private long voicePermissionGeneration;
    private long inputSessionGeneration;

    private int voiceGeneration;

    private RecognitionListener createVoiceListener(final int session) {
        return new RecognitionListener() {
            @Override public void onReadyForSpeech(android.os.Bundle params) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }

            @Override public void onError(int error) {
                if (session != voiceGeneration || !listening || destroyed) return;
                boolean retryable = error == SpeechRecognizer.ERROR_NO_MATCH
                        || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                        || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE;
                listening = false;
                destroyRecognizer();
                if (retryable && voiceLangIndex + 1 < voiceLangs.size()) {
                    voiceLangIndex++;
                    startListeningWithLang(++voiceGeneration);
                    return;
                }
                updateMicUi();
                if (error != SpeechRecognizer.ERROR_NO_MATCH
                        && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    Toast.makeText(NovaImeService.this, "Voice typing unavailable",
                            Toast.LENGTH_SHORT).show();
                }
            }

            @Override public void onResults(android.os.Bundle results) {
                if (session != voiceGeneration || !listening || destroyed || passwordField) return;
                listening = false;
                updateMicUi();
                destroyRecognizer();
                ArrayList<String> matches = results.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches == null || matches.isEmpty()) return;
                String text = matches.get(0);
                if (TextUtils.isEmpty(text) || getInputConnectionSafe() == null) return;
                finalizeComposing(false);
                commitAndRecord(text.trim() + " ");
                if (learningAllowed) {
                    for (String token : text.split("\\s+")) bumpLearned(token);
                }
                updateSuggestions();
            }

            @Override public void onPartialResults(android.os.Bundle partialResults) {
                if (session != voiceGeneration || !listening || destroyed || passwordField
                        || suggestionSlots[0] == null) return;
                ArrayList<String> matches = partialResults.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()) {
                    suggestionSlots[0].setText(matches.get(0));
                }
            }

            @Override public void onEvent(int eventType, android.os.Bundle params) { }
        };
    }

    private final List<String> dictWords = new ArrayList<>();
    private final Map<String, Integer> dictRank = new HashMap<>();
    private final Set<String> dictSet = new HashSet<>();

    private final Runnable backspaceRepeat = new Runnable() {
        @Override public void run() {
            if (!backspaceHeld || destroyed) return;
            doBackspace(false);
            backspaceRepeatCount++;
            handler.postDelayed(this, backspaceRepeatCount > 12 ? 38L : 48L);
        }
    };
    private final Runnable spaceLongPress = new Runnable() {
        @Override public void run() {
            try {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showInputMethodPicker();
            } catch (RuntimeException ignored) { }
        }
    };

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NovaType.init(this);
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        try {
            if (getWindow() != null && getWindow().getWindow() != null) {
                getWindow().getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(NovaTheme.BG));
            }
        } catch (RuntimeException ignored) { }
        loadDictionary();
        loadLearnedWords();
        android.content.IntentFilter filter = new android.content.IntentFilter(
                VoiceActivity.ACTION_START_LISTENING);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(voiceReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(voiceReceiver, filter);
        }
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        inputViewActive = false;
        voicePermissionPending = false;
        editorGeneration++;
        suggestionRequest++;
        glideRequest++;
        stopBackspaceRepeat();
        handler.removeCallbacks(spaceLongPress);
        try { unregisterReceiver(voiceReceiver); } catch (RuntimeException ignored) { }
        stopListening(true);
        resetViewReferences();
        background.shutdownNow();
        vibrator = null;
        super.onDestroy();
    }

    private void loadDictionary() {
        background.execute(() -> {
            ArrayList<String> words = new ArrayList<>(900);
            HashMap<String, Integer> ranks = new HashMap<>(1024);
            HashSet<String> set = new HashSet<>(1024);
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(getResources().openRawResource(R.raw.words)))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String word = line.trim().toLowerCase(Locale.ROOT);
                    if (word.isEmpty() || set.contains(word)) continue;
                    ranks.put(word, words.size());
                    words.add(word);
                    set.add(word);
                }
            } catch (Exception ignored) { }
            if (destroyed) return;
            dictWords.clear();
            dictWords.addAll(words);
            dictRank.clear();
            dictRank.putAll(ranks);
            dictSet.clear();
            dictSet.addAll(set);
            handler.post(() -> {
                if (!destroyed) updateSuggestions();
            });
        });
    }

    private void loadLearnedWords() {
        background.execute(() -> {
            HashMap<String, Integer> loaded = new HashMap<>();
            try {
                for (Map.Entry<String, ?> entry : prefs().getAll().entrySet()) {
                    if (entry.getKey().startsWith("learn.") && entry.getValue() instanceof Number) {
                        loaded.put(entry.getKey().substring(6),
                                ((Number) entry.getValue()).intValue());
                    }
                }
            } catch (RuntimeException ignored) { }
            if (destroyed) return;
            handler.post(() -> {
                if (destroyed) return;
                HashMap<String, Integer> merged = new HashMap<>(loaded);
                for (Map.Entry<String, Integer> entry : learnedCache.entrySet()) {
                    Integer stored = merged.get(entry.getKey());
                    if (stored == null || entry.getValue() > stored) {
                        merged.put(entry.getKey(), entry.getValue());
                    }
                }
                learnedCache = Collections.unmodifiableMap(merged);
                learnedVersion++;
                updateSuggestions();
            });
        });
    }

    // ------------------------------------------------------------ theme

    private void applyThemeColors() {
        fgColor = NovaTheme.TEXT;
        dimColor = NovaTheme.DIM;
        accentColor = NovaTheme.ACCENT;
    }

    private Drawable newKeyBackground(boolean pressed) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(pressed ? NovaTheme.ACCENT : NovaTheme.SURFACE);
        drawable.setCornerRadius(dp(9));
        return drawable;
    }

    // ------------------------------------------------------------ view building

    private void resetViewReferences() {
        if (rootView != null) rootView.animate().cancel();
        normalBg.clear();
        pressedBg.clear();
        Arrays.fill(letterKeys, null);
        Arrays.fill(numKeys, null);
        Arrays.fill(r1Keys, null);
        Arrays.fill(r2Keys, null);
        Arrays.fill(r3Keys, null);
        Arrays.fill(suggestionSlots, null);
        Arrays.fill(emojiCatButtons, null);
        rootView = null;
        keysPanel = null;
        clipboardPanel = null;
        emojiPanel = null;
        suggestionsArea = null;
        btnClipboard = null;
        btnUndo = null;
        btnMic = null;
        btnEmoji = null;
        shiftIcon = null;
        modeKey = null;
        enterKey = null;
        previewBubble = null;
        numberPopup = null;
        clipContent = null;
        emojiContent = null;
        emojiCat = 0;
    }

    @Override
    public View onCreateInputView() {
        // The framework attaches the returned view to its own input frame. Returning a
        // cached instance that is already attached throws "The specified child already
        // has a parent" inside setInputView() and the keyboard never appears, so every
        // request gets a freshly built tree.
        applyThemeColors();
        resetViewReferences();
        try {
            android.view.Window window = getWindow() != null ? getWindow().getWindow() : null;
            if (window != null) {
                window.setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                window.setFormat(android.graphics.PixelFormat.TRANSLUCENT);
            }
            if (window != null) {
                window.getDecorView().setBackgroundColor(android.graphics.Color.TRANSPARENT);
            }
        } catch (RuntimeException ignored) { }
        rootView = buildRoot();
        return rootView;
    }

    private View buildRoot() {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(NovaTheme.BG);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(6), dp(8), dp(6), dp(10));
        GradientDrawable base = new GradientDrawable();
        base.setColor(NovaTheme.BG);
        float r = dp(24);
        base.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(base);
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            if (extendedLandscape()) {
                // Tablet on its side: the keyboard extends full-width instead
                // of the phone's centred slab.
                panelLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                panelLp.gravity = Gravity.BOTTOM;
                panel.setPadding(dp(10), dp(8), dp(10), dp(10));
            } else {
                // On its side the keyboard is a small centred slab, not a full-width wall.
                int maxW = Math.min(dp(520),
                        Math.round(getResources().getDisplayMetrics().widthPixels * 0.60f));
                panelLp.width = maxW;
                panelLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                panel.setPadding(dp(6), dp(4), dp(6), dp(6));
            }
            // The slab is centred, so paint the full-width root with the panel's base
            // colour; otherwise Funtouch fills the side gaps with pure black.
            frame.setBackgroundColor(NovaTheme.BG);
        }
        frame.addView(panel, panelLp);

        // Top strip: suggestions (left) + tool buttons (right).
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(topBar);

        suggestionsArea = new LinearLayout(this);
        suggestionsArea.setOrientation(LinearLayout.HORIZONTAL);
        suggestionsArea.setGravity(Gravity.CENTER_VERTICAL);
        topBar.addView(suggestionsArea, new LinearLayout.LayoutParams(0, dp(kh(40)), 1f));
        for (int i = 0; i < suggestionSlots.length; i++) {
            final int index = i;
            TextView slot = new TextView(this);
            slot.setTextColor(fgColor);
            slot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            slot.setTypeface(NovaType.medium());
            slot.setSingleLine(true);
            slot.setEllipsize(TextUtils.TruncateAt.END);
            slot.setGravity(Gravity.CENTER);
            slot.setClickable(true);
            slot.setOnClickListener(v -> onSuggestionTap(index));
            suggestionsArea.addView(slot, new LinearLayout.LayoutParams(0, dp(kh(40)), 1f));
            suggestionSlots[i] = slot;
        }

        btnUndo = makeToolButton(R.drawable.ic_keys_undo, "Undo", v -> undoAction());
        btnClipboard = makeToolButton(R.drawable.ic_keys_clipboard, "Clipboard", v -> togglePanel(PANEL_CLIP));
        btnMic = makeToolButton(R.drawable.ic_keys_mic, "Voice typing", v -> toggleListening());
        btnEmoji = makeToolButton(R.drawable.ic_keys_emoji, "Emoji", v -> togglePanel(PANEL_EMOJI));
        topBar.addView(btnUndo);
        topBar.addView(btnClipboard);
        topBar.addView(btnMic);
        topBar.addView(btnEmoji);

        keysPanel = buildKeysPanel();
        panel.addView(keysPanel);

        clipboardPanel = buildClipboardPanel();
        panel.addView(clipboardPanel);

        emojiPanel = buildEmojiPanel();
        panel.addView(emojiPanel);

        previewBubble = new TextView(this);
        previewBubble.setTextColor(NovaTheme.BG);
        previewBubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        previewBubble.setTypeface(NovaType.medium());
        previewBubble.setGravity(Gravity.CENTER);
        previewBubble.setPadding(dp(12), dp(4), dp(12), dp(6));
        previewBubble.setBackground(NovaTheme.pill(this, 12, accentColor, 0));
        previewBubble.setVisibility(View.GONE);
        previewBubble.setMinWidth(dp(46));
        frame.addView(previewBubble, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        numberPopup = new LinearLayout(this);
        numberPopup.setOrientation(LinearLayout.HORIZONTAL);
        numberPopup.setPadding(dp(4), dp(4), dp(4), dp(4));
        numberPopup.setBackground(NovaTheme.pill(this, 14, NovaTheme.SURFACE, 0x33FFFFFF));
        numberPopup.setVisibility(View.GONE);
        for (int i = 0; i < 3; i++) {
            TextView option = new TextView(this);
            option.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            option.setTextColor(fgColor);
            option.setGravity(Gravity.CENTER);
            numberOptions[i] = option;
            numberPopup.addView(option, new LinearLayout.LayoutParams(dp(42), dp(40)));
        }
        frame.addView(numberPopup, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        showPanel(PANEL_KEYS);
        return frame;
    }

    private ImageView makeToolButton(int iconRes, String description, View.OnClickListener click) {
        ImageView button = new ImageView(this);
        button.setImageResource(iconRes);
        button.setColorFilter(fgColor);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(8), dp(8), dp(8), dp(8));
        button.setBackground(newKeyBackground(false));
        button.setContentDescription(description);
        button.setClickable(true);
        button.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(38));
        lp.leftMargin = dp(4);
        button.setLayoutParams(lp);
        return button;
    }

    /** The Smart 10 tablet (model "Smart 10") gets an extended landscape
     *  layout only: full-width panel, portrait-height keys, extra bottom-row
     *  keys. Every other device keeps the phone layout exactly as before. */
    private boolean extendedTablet() {
        String model = android.os.Build.MODEL;
        return model != null && model.toLowerCase(java.util.Locale.ROOT).contains("smart");
    }

    private boolean extendedLandscape() {
        return extendedTablet()
                && getResources().getConfiguration().orientation
                        == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    /** Key height: shorter rows when the phone is on its side (desktop mode). */
    private int kh(int portraitDp) {
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        return landscape && !extendedLandscape() ? Math.round(portraitDp * 0.56f) : portraitDp;
    }

    private LinearLayout keyRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private TextView makeTextKey(int id, float weight, int heightDp, float textSizeSp) {
        TextView key = new TextView(this);
        key.setGravity(Gravity.CENTER);
        key.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        key.setTextColor(fgColor);
        key.setTypeface(NovaType.medium());
        Drawable keyOwn = newKeyBackground(false);
        key.setBackground(keyOwn);
        normalBg.put(key, keyOwn);
        pressedBg.put(key, newKeyBackground(true));
        if (id >= ID_R1 && id < ID_R1 + 10) letterKeys[id - ID_R1] = key;
        else if (id >= ID_R2 && id < ID_R2 + 9) letterKeys[10 + id - ID_R2] = key;
        else if (id >= ID_R3 && id < ID_R3 + 7) letterKeys[19 + id - ID_R3] = key;
        key.setTag(id);
        key.setClickable(true);
        key.setFocusable(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(heightDp), weight);
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        lp.topMargin = dp(3);
        lp.bottomMargin = dp(3);
        key.setLayoutParams(lp);
        key.setOnTouchListener((v, ev) -> onKeyTouch(v, ev, id));
        return key;
    }

    private View makeIconKey(int id, int iconRes, float weight, int heightDp) {
        FrameLayout container = new FrameLayout(this);
        Drawable containerOwn = newKeyBackground(false);
        container.setBackground(containerOwn);
        normalBg.put(container, containerOwn);
        pressedBg.put(container, newKeyBackground(true));
        container.setTag(id);
        container.setClickable(true);
        container.setFocusable(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(heightDp), weight);
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        lp.topMargin = dp(3);
        lp.bottomMargin = dp(3);
        container.setLayoutParams(lp);
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(fgColor);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setPadding(dp(12), dp(12), dp(12), dp(12));
        container.addView(icon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        container.setOnTouchListener((v, ev) -> onKeyTouch(v, ev, id));
        if (id == ID_SHIFT) shiftIcon = icon;
        return container;
    }

    /** Owns every touch on the keys so several fingers can type at once, gaps included. */
    private final class KeysLayout extends LinearLayout {
        KeysLayout(Context c) { super(c); }
        @Override public boolean onInterceptTouchEvent(MotionEvent ev) { return true; }
        @Override public boolean onTouchEvent(MotionEvent ev) { return handleKeysTouch(ev); }
    }

    // Holding a digit offers superscript, subscript and fraction forms.
    private static final String[] NUM_SUP = {"\u00B9", "\u00B2", "\u00B3", "\u2074", "\u2075",
            "\u2076", "\u2077", "\u2078", "\u2079", "\u2070"};
    private static final String[] NUM_SUB = {"\u2081", "\u2082", "\u2083", "\u2084", "\u2085",
            "\u2086", "\u2087", "\u2088", "\u2089", "\u2080"};
    private static final String[] NUM_FRAC = {"\u00BD", "\u2154", "\u00BE", "\u00BC", "\u2155",
            "\u2159", "\u2150", "\u215B", "\u2151", "\u00B0"};

    private LinearLayout numberPopup;
    private final TextView[] numberOptions = new TextView[3];
    private final String[] numberValues = new String[3];
    private int numberPopupPointer = -1;
    private int numberSelected;
    private int numberPendingPointer = -1;
    private int numberPendingId;
    private View numberPendingKey;
    private final Runnable numberLongPress = new Runnable() {
        @Override public void run() { showNumberPopup(); }
    };

    private void showNumberPopup() {
        if (numberPendingPointer < 0 || numberPendingKey == null || numberPopup == null
                || rootView == null || symbolsMode || destroyed) return;
        int digit = numberPendingId - ID_NUM;
        InputConnection ic = getInputConnectionSafe();
        if (ic == null) return;
        try {
            // Take back the plain digit typed on press; the chosen form replaces it.
            if (ic.deleteSurroundingText(1, 0) && !undoStack.isEmpty()) {
                undoStack.remove(undoStack.size() - 1);
            }
        } catch (RuntimeException ignored) { }
        numberValues[0] = NUM_SUP[digit];
        numberValues[1] = NUM_SUB[digit];
        numberValues[2] = NUM_FRAC[digit];
        for (int i = 0; i < 3; i++) numberOptions[i].setText(numberValues[i]);
        numberSelected = 0;
        highlightNumber();
        hidePreview();
        numberPopup.setVisibility(View.VISIBLE);
        numberPopup.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int w = numberPopup.getMeasuredWidth();
        int h = numberPopup.getMeasuredHeight();
        numberPendingKey.getLocationOnScreen(previewKeyLocation);
        rootView.getLocationOnScreen(previewRootLocation);
        int x = previewKeyLocation[0] - previewRootLocation[0] + numberPendingKey.getWidth() / 2 - w / 2;
        int y = previewKeyLocation[1] - previewRootLocation[1] - h - dp(6);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) numberPopup.getLayoutParams();
        lp.width = w;
        lp.height = h;
        lp.leftMargin = Math.min(Math.max(0, x), Math.max(0, rootView.getWidth() - w));
        lp.topMargin = Math.max(0, y);
        numberPopup.setLayoutParams(lp);
        numberPopupPointer = numberPendingPointer;
        numberPendingPointer = -1;
        haptic();
    }

    private void highlightNumber() {
        for (int i = 0; i < numberOptions.length; i++) {
            numberOptions[i].setBackground(i == numberSelected
                    ? NovaTheme.pill(this, 10, NovaTheme.ACCENT, 0) : null);
            numberOptions[i].setTextColor(i == numberSelected ? NovaTheme.BG : fgColor);
        }
    }

    private void moveNumberSelection(float rawX) {
        numberPopup.getLocationOnScreen(locationBuffer);
        int w = Math.max(1, numberPopup.getWidth());
        int index = (int) ((rawX - locationBuffer[0]) / (w / 3f));
        index = Math.max(0, Math.min(2, index));
        if (index != numberSelected) {
            numberSelected = index;
            highlightNumber();
        }
    }

    private void finishNumberPopup(boolean commit) {
        handler.removeCallbacks(numberLongPress);
        numberPendingPointer = -1;
        if (numberPopupPointer >= 0) {
            if (commit) {
                finalizeComposing(false);
                commitAndRecord(numberValues[numberSelected]);
            }
            if (numberPopup != null) numberPopup.setVisibility(View.GONE);
            numberPopupPointer = -1;
        }
    }

    private static final int MAX_POINTERS = 10;
    private final View[] pointerKey = new View[MAX_POINTERS];
    private final int[] pointerKeyId = new int[MAX_POINTERS];
    private int primaryPointer = -1;
    private int previewPointer = -1;

    private View hitAnyKey(float rawX, float rawY) {
        View best = null;
        float bestScore = Float.MAX_VALUE;
        for (View key : normalBg.keySet()) {
            if (key.getWidth() == 0 || key.getVisibility() != View.VISIBLE) continue;
            key.getLocationOnScreen(locationBuffer);
            float halfW = key.getWidth() * 0.5f;
            float halfH = key.getHeight() * 0.5f;
            float dx = Math.abs(rawX - (locationBuffer[0] + halfW)) / (halfW + dp(3));
            float dy = Math.abs(rawY - (locationBuffer[1] + halfH)) / (halfH + dp(4));
            if (dx > 1f || dy > 1f) continue;
            float score = dx * dx + dy * dy;
            if (score < bestScore) { bestScore = score; best = key; }
        }
        return best;
    }

    private boolean handleKeysTouch(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            int index = ev.getActionIndex();
            int pid = ev.getPointerId(index);
            if (pid >= MAX_POINTERS) return true;
            View key = hitAnyKey(ev.getRawX(index), ev.getRawY(index));
            if (key == null || !(key.getTag() instanceof Integer)) return true;
            int id = (Integer) key.getTag();
            pointerKey[pid] = key;
            pointerKeyId[pid] = id;
            pressVisual(key, true);
            if (id != ID_BACK) haptic();
            showPreview(key, id);
            previewPointer = pid;
            if (id == ID_SPACE) handler.postDelayed(spaceLongPress, 550L);
            if (id >= ID_NUM && id < ID_NUM + 10 && !symbolsMode && !passwordField) {
                numberPendingPointer = pid;
                numberPendingId = id;
                numberPendingKey = key;
                handler.removeCallbacks(numberLongPress);
                handler.postDelayed(numberLongPress, 380L);
            }
            char lc = letterForId(id);
            boolean first = action == MotionEvent.ACTION_DOWN || primaryPointer < 0;
            if (first) {
                primaryPointer = pid;
                if (lc != 0 && !symbolsMode) {
                    glidePath.setLength(0);
                    glidePath.append(lc);
                    glidePrefixLen = composing.length();
                    glideFirstUpper = shiftState > 0;
                    glideFirstCommitted = true;
                    gliding = false;
                    glideLastKey = key;
                } else {
                    glidePath.setLength(0);
                    glideLastKey = null;
                }
            }
            onKeyDown(id);
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (numberPopupPointer >= 0) {
                int ni = ev.findPointerIndex(numberPopupPointer);
                if (ni >= 0) moveNumberSelection(ev.getRawX(ni));
            }
            if (primaryPointer >= 0 && glidePath.length() > 0) {
                int index = ev.findPointerIndex(primaryPointer);
                if (index >= 0) glideMoveAt(ev.getRawX(index), ev.getRawY(index));
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP
                || action == MotionEvent.ACTION_CANCEL) {
            if (action == MotionEvent.ACTION_CANCEL) {
                for (int pid = 0; pid < MAX_POINTERS; pid++) releasePointer(pid, false);
            } else {
                int pid = ev.getPointerId(ev.getActionIndex());
                releasePointer(pid, action == MotionEvent.ACTION_UP || pid == primaryPointer);
            }
        }
        return true;
    }

    private void releasePointer(int pid, boolean endGlide) {
        if (pid < 0 || pid >= MAX_POINTERS || pointerKey[pid] == null) return;
        View key = pointerKey[pid];
        int id = pointerKeyId[pid];
        pointerKey[pid] = null;
        if (pid == numberPopupPointer) finishNumberPopup(endGlide);
        else if (pid == numberPendingPointer) {
            handler.removeCallbacks(numberLongPress);
            numberPendingPointer = -1;
        }
        if (pid == primaryPointer) {
            glideEnd(endGlide);
            primaryPointer = -1;
        }
        pressVisual(key, false);
        if (pid == previewPointer) hidePreview();
        if (id == ID_BACK) stopBackspaceRepeat();
        if (id == ID_SPACE) handler.removeCallbacks(spaceLongPress);
    }

    private LinearLayout buildKeysPanel() {
        LinearLayout panel = new KeysLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.getViewTreeObserver().addOnGlobalLayoutListener(() -> cacheLetterGeometry());

        LinearLayout numbers = keyRow();
        for (int i = 0; i < 10; i++) {
            numKeys[i] = makeTextKey(ID_NUM + i, 1f, kh(42), 16);
            numbers.addView(numKeys[i]);
        }
        panel.addView(numbers);

        LinearLayout row1 = keyRow();
        for (int i = 0; i < 10; i++) {
            r1Keys[i] = makeTextKey(ID_R1 + i, 1f, kh(54), 19);
            row1.addView(r1Keys[i]);
        }
        panel.addView(row1);

        LinearLayout row2 = keyRow();
        row2.setPadding(dp(16), 0, dp(16), 0);
        for (int i = 0; i < 9; i++) {
            r2Keys[i] = makeTextKey(ID_R2 + i, 1f, kh(54), 19);
            row2.addView(r2Keys[i]);
        }
        panel.addView(row2);

        LinearLayout row3 = keyRow();
        row3.addView(makeIconKey(ID_SHIFT, R.drawable.ic_keys_shift, 1.5f, kh(54)));
        for (int i = 0; i < 7; i++) {
            r3Keys[i] = makeTextKey(ID_R3 + i, 1f, kh(54), 19);
            row3.addView(r3Keys[i]);
        }
        row3.addView(makeIconKey(ID_BACK, R.drawable.ic_keys_backspace, 1.5f, kh(54)));
        panel.addView(row3);

        LinearLayout bottom = keyRow();
        boolean extended = extendedLandscape();
        modeKey = makeTextKey(ID_MODE, extended ? 1.2f : 1.4f, kh(54), 14);
        bottom.addView(modeKey);
        if (extended) {
            TextView commaKey = makeTextKey(ID_COMMA, 1.1f, kh(54), 16);
            commaKey.setText(",");
            bottom.addView(commaKey);
        }
        TextView spaceKey = makeTextKey(ID_SPACE, extended ? 4.0f : 4.6f, kh(54), 13);
        spaceKey.setText("English · Taglish");
        spaceKey.setTextColor(dimColor);
        bottom.addView(spaceKey);
        if (extended) {
            TextView periodKey = makeTextKey(ID_PERIOD, 1.1f, kh(54), 16);
            periodKey.setText(".");
            bottom.addView(periodKey);
            TextView leftKey = makeTextKey(ID_LEFT, 1.1f, kh(54), 16);
            leftKey.setText("\u2190");
            bottom.addView(leftKey);
            TextView rightKey = makeTextKey(ID_RIGHT, 1.1f, kh(54), 16);
            rightKey.setText("\u2192");
            bottom.addView(rightKey);
        }
        enterKey = makeTextKey(ID_ENTER, extended ? 1.5f : 1.6f, kh(54), 13);
        bottom.addView(enterKey);
        panel.addView(bottom);

        return panel;
    }

    private View buildClipboardPanel() {
        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(248)));
        clipContent = new LinearLayout(this);
        clipContent.setOrientation(LinearLayout.VERTICAL);
        clipContent.setPadding(dp(4), dp(6), dp(4), dp(6));
        scroll.addView(clipContent);
        return scroll;
    }

    private View buildEmojiPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(248)));

        LinearLayout cats = new LinearLayout(this);
        cats.setOrientation(LinearLayout.HORIZONTAL);
        cats.setPadding(dp(4), dp(2), dp(4), dp(2));
        String[] labels = {"😀", "🙏", "❤️", "🍔"};
        String[] names = {"Smileys", "Hands", "Hearts", "Food & things"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView cat = new TextView(this);
            cat.setText(labels[i]);
            cat.setContentDescription(names[i]);
            cat.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            cat.setGravity(Gravity.CENTER);
            cat.setPadding(dp(8), dp(4), dp(8), dp(4));
            cat.setClickable(true);
            cat.setOnClickListener(v -> {
                emojiCat = index;
                rebuildEmojiPanel();
            });
            cats.addView(cat, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            emojiCatButtons[i] = cat;
        }
        panel.addView(cats);

        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        emojiContent = new LinearLayout(this);
        emojiContent.setOrientation(LinearLayout.VERTICAL);
        emojiContent.setPadding(dp(4), dp(2), dp(4), dp(8));
        scroll.addView(emojiContent);
        panel.addView(scroll);
        return panel;
    }

    // ------------------------------------------------------------ panels

    private void togglePanel(int panel) {
        if (passwordField && panel == PANEL_CLIP) return;
        showPanel(currentPanel == panel ? PANEL_KEYS : panel);
        if (currentPanel == PANEL_CLIP) {
            captureClipboard();
            rebuildClipboardPanel();
        } else if (currentPanel == PANEL_EMOJI) {
            rebuildEmojiPanel();
        }
    }

    private void showPanel(int panel) {
        boolean changed = panel != currentPanel;
        currentPanel = panel;
        if (keysPanel == null) return;
        keysPanel.setVisibility(panel == PANEL_KEYS ? View.VISIBLE : View.GONE);
        if (clipboardPanel != null) clipboardPanel.setVisibility(panel == PANEL_CLIP ? View.VISIBLE : View.GONE);
        if (emojiPanel != null) emojiPanel.setVisibility(panel == PANEL_EMOJI ? View.VISIBLE : View.GONE);
        if (suggestionsArea != null) {
            suggestionsArea.setVisibility(panel == PANEL_KEYS && suggestionsAllowed && !passwordField
                    ? View.VISIBLE : View.INVISIBLE);
        }
        if (changed) {
            View shown = panel == PANEL_KEYS ? keysPanel : panel == PANEL_CLIP ? clipboardPanel : emojiPanel;
            if (shown != null) Motion.enter(shown, dp(10), 0.99f, 0L, 190L);
        }
        if (btnClipboard != null) btnClipboard.setColorFilter(panel == PANEL_CLIP ? accentColor : fgColor);
        if (btnEmoji != null) btnEmoji.setColorFilter(panel == PANEL_EMOJI ? accentColor : fgColor);
    }

    // ------------------------------------------------------------ key handling

    /** Rows dip and settle one after another when the layout switches between letters and symbols. */
    private void flashKeyRows() {
        for (TextView key : numKeys) if (key != null) key.setAlpha(1f);
        for (TextView key : r1Keys) if (key != null) key.setAlpha(1f);
        for (TextView key : r2Keys) if (key != null) key.setAlpha(1f);
        for (TextView key : r3Keys) if (key != null) key.setAlpha(1f);
    }

    private void refreshKeyLabels() {
        for (int i = 0; i < numKeys.length; i++) {
            if (numKeys[i] == null) continue;
            numKeys[i].setText(symbolsMode ? String.valueOf(SYM_NUM.charAt(i))
                    : String.valueOf(i == 9 ? '0' : (char) ('1' + i)));
        }
        refreshRowLabels(r1Keys, ROW1, SYM_R1);
        refreshRowLabels(r2Keys, ROW2, SYM_R2);
        refreshRowLabels(r3Keys, ROW3, SYM_R3);
        if (modeKey != null) modeKey.setText(symbolsMode ? "ABC" : "?123");
        if (shiftIcon != null) {
            shiftIcon.setColorFilter(!symbolsMode && shiftState > 0 ? accentColor : fgColor);
            shiftIcon.setAlpha(!symbolsMode && shiftState == 2 ? 1f : 0.85f);
        }
    }

    private void refreshRowLabels(TextView[] keys, String letters, String symbols) {
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] == null) continue;
            if (symbolsMode) {
                keys[i].setText(String.valueOf(symbols.charAt(i)));
            } else {
                char c = letters.charAt(i);
                keys[i].setText(String.valueOf(shiftState > 0 ? Character.toUpperCase(c) : c));
            }
        }
    }

    private boolean onKeyTouch(View v, MotionEvent ev, int id) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressVisual(v, true);
                if (id != ID_BACK) haptic();
                showPreview(v, id);
                if (id == ID_SPACE) handler.postDelayed(spaceLongPress, 550L);
                char lc = letterForId(id);
                if (lc != 0 && !symbolsMode) {
                    glidePath.setLength(0);
                    glidePath.append(lc);
                    glidePrefixLen = composing.length();
                    glideFirstUpper = shiftState > 0;
                    glideFirstCommitted = true;
                    gliding = false;
                    glideLastKey = v;
                } else {
                    glidePath.setLength(0);
                    glideLastKey = null;
                }
                onKeyDown(id);
                break;
            case MotionEvent.ACTION_MOVE:
                glideMove(ev);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                glideEnd(ev.getActionMasked() == MotionEvent.ACTION_UP);
                pressVisual(v, false);
                hidePreview();
                stopBackspaceRepeat();
                handler.removeCallbacks(spaceLongPress);
                break;
            default:
                break;
        }
        return true;
    }

    private char letterForId(int id) {
        if (id >= ID_R1 && id < ID_R1 + 10) return ROW1.charAt(id - ID_R1);
        if (id >= ID_R2 && id < ID_R2 + 9) return ROW2.charAt(id - ID_R2);
        if (id >= ID_R3 && id < ID_R3 + 7) return ROW3.charAt(id - ID_R3);
        return 0;
    }

    private char letterForKeyView(View view) {
        if (view == null) return 0;
        Object tag = view.getTag();
        return tag instanceof Integer ? letterForId((Integer) tag) : 0;
    }

    private void glideMove(MotionEvent ev) {
        glideMoveAt(ev.getRawX(), ev.getRawY());
    }

    private void glideMoveAt(float rawX, float rawY) {
        if (glidePath.length() == 0 || symbolsMode) return;
        View hit = hitLetterKey(rawX, rawY);
        if (hit != null && hit != glideLastKey) {
            char c = letterForKeyView(hit);
            if (c != 0) {
                glidePath.append(c);
                glideLastKey = hit;
                gliding = true;
                hidePreview();
            }
        }
    }

    private void glideEnd(boolean up) {
        if (up && gliding && glidePath.length() >= 2) {
            applyGlideDecode();
        }
        gliding = false;
        glidePath.setLength(0);
        glideLastKey = null;
    }

    private void cacheLetterGeometry() {
        for (int i = 0; i < letterKeys.length; i++) {
            View key = letterKeys[i];
            if (key == null || key.getWidth() <= 0 || key.getHeight() <= 0) continue;
            key.getLocationOnScreen(locationBuffer);
            keyCenterX[i] = locationBuffer[0] + key.getWidth() * 0.5f;
            keyCenterY[i] = locationBuffer[1] + key.getHeight() * 0.5f;
            keyHalfWidth[i] = key.getWidth() * 0.5f;
            keyHalfHeight[i] = key.getHeight() * 0.5f;
        }
    }

    private View hitLetterKey(float rawX, float rawY) {
        float bestScore = Float.MAX_VALUE;
        int bestIndex = -1;
        for (int i = 0; i < letterKeys.length; i++) {
            View key = letterKeys[i];
            if (key == null || key.getWidth() == 0) continue;
            float halfW = keyHalfWidth[i];
            float halfH = keyHalfHeight[i];
            if (halfW <= 0f || halfH <= 0f
                    || halfW != key.getWidth() * 0.5f || halfH != key.getHeight() * 0.5f) {
                key.getLocationOnScreen(locationBuffer);
                halfW = key.getWidth() * 0.5f;
                halfH = key.getHeight() * 0.5f;
                keyCenterX[i] = locationBuffer[0] + halfW;
                keyCenterY[i] = locationBuffer[1] + halfH;
                keyHalfWidth[i] = halfW;
                keyHalfHeight[i] = halfH;
            }
            if (halfW <= 0f || halfH <= 0f) continue;
            float dx = Math.abs(rawX - keyCenterX[i]) / (halfW * 1.35f);
            float dy = Math.abs(rawY - keyCenterY[i]) / (halfH * 1.65f);
            if (dx > 1f || dy > 1f) continue;
            float score = dx * dx + dy * dy;
            if (score < bestScore) {
                bestScore = score;
                bestIndex = i;
            }
        }
        return bestIndex < 0 ? null : letterKeys[bestIndex];
    }

    /** Basic glide decode: best dictionary word the stroke path spells (LCS-ranked). */
    private void applyGlideDecode() {
        if (destroyed) return;
        final String path = glidePath.toString();
        final String compositionBefore = composing.toString();
        final int prefixLength = Math.min(glidePrefixLen, compositionBefore.length());
        final String prefix = compositionBefore.substring(0, prefixLength);
        final boolean firstUpper = glideFirstUpper;
        final boolean firstCommitted = glideFirstCommitted;
        final long generation = editorGeneration;
        final long request = ++glideRequest;
        if (path.length() < 2) return;
        background.execute(() -> {
            String decoded = decodeGlide(path);
            if (decoded == null || destroyed || request != glideRequest) return;
            handler.post(() -> {
                if (destroyed || generation != editorGeneration || request != glideRequest
                        || !compositionBefore.contentEquals(composing)) return;
                InputConnection ic = getInputConnectionSafe();
                if (ic == null) return;
                String cased = firstUpper ? matchCase(decoded, "X") : decoded;
                String newWord = prefix + cased;
                try {
                    if (composingSupported) {
                        composing.setLength(0);
                        composing.append(newWord);
                        if (!ic.setComposingText(composing, 1)) {
                            composingSupported = false;
                            if (firstCommitted) ic.deleteSurroundingText(1, 0);
                            ic.commitText(cased, 1);
                        }
                    } else {
                        if (firstCommitted) ic.deleteSurroundingText(1, 0);
                        ic.commitText(cased, 1);
                        composing.setLength(0);
                        composing.append(newWord);
                    }
                } catch (RuntimeException ignored) {
                    composing.setLength(0);
                    composingSupported = false;
                }
                updateSuggestions();
            });
        });
    }

    /**
     * Glide decode by spatial edit distance: align the traced letter path to each
     * candidate word, where substituting a neighbouring key costs less than a far
     * one. Real traces pick up neighbouring keys along the way; this tolerates them
     * while still rejecting strokes that spell nothing in the dictionary.
     */
    private String decodeGlide(String path) {
        StringBuilder collapsed = new StringBuilder(path.length());
        for (int i = 0; i < path.length(); i++) {
            if (i == 0 || path.charAt(i) != path.charAt(i - 1)) collapsed.append(path.charAt(i));
        }
        String trace = collapsed.toString();
        if (trace.length() < 2 || dictWords.isEmpty()) return null;
        int maxWordLength = trace.length() + 4;
        double[] previous = new double[maxWordLength + 1];
        double[] current = new double[maxWordLength + 1];
        String best = null;
        double bestCost = Double.MAX_VALUE;
        int bestRank = Integer.MAX_VALUE;
        for (String word : dictWords) {
            int length = word.length();
            if (Math.abs(length - trace.length()) > 4 || length > maxWordLength) continue;
            double cost = spatialDistance(trace, word, previous, current);
            Integer rankValue = dictRank.get(word);
            int rank = rankValue == null ? Integer.MAX_VALUE : rankValue;
            if (cost < bestCost || (cost == bestCost && rank < bestRank)) {
                best = word;
                bestCost = cost;
                bestRank = rank;
            }
        }
        if (best == null) return null;
        return bestCost <= best.length() * 0.7 + 1.2 ? best : null;
    }

    private int letterX(char ch) {
        int index = ROW1.indexOf(ch);
        if (index >= 0) return index;
        index = ROW2.indexOf(ch);
        if (index >= 0) return index;
        index = ROW3.indexOf(ch);
        return index >= 0 ? index + 1 : 0;
    }

    private int letterY(char ch) {
        if (ROW1.indexOf(ch) >= 0) return 0;
        if (ROW2.indexOf(ch) >= 0) return 1;
        return 2;
    }

    private double spatialDistance(String path, String word, double[] previous, double[] current) {
        int n = path.length();
        int m = word.length();
        Arrays.fill(previous, 0, m + 1, 0d);
        for (int j = 1; j <= m; j++) previous[j] = j * 0.8;
        for (int i = 1; i <= n; i++) {
            current[0] = i * 0.8;
            char pathChar = path.charAt(i - 1);
            int pathX = letterX(pathChar);
            int pathY = letterY(pathChar);
            for (int j = 1; j <= m; j++) {
                char wordChar = word.charAt(j - 1);
                double substitute = 0d;
                if (pathChar != wordChar) {
                    double dx = pathX - letterX(wordChar);
                    double dy = pathY - letterY(wordChar);
                    substitute = Math.min(1d, Math.hypot(dx, dy) / 2d);
                }
                current[j] = Math.min(previous[j] + 0.8,
                        Math.min(current[j - 1] + 0.8, previous[j - 1] + substitute));
            }
            double[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[m];
    }

    private void pressVisual(View v, boolean down) {
        Drawable background = down ? pressedBg.get(v) : normalBg.get(v);
        if (background != null) v.setBackground(background);
    }

    private void haptic() {
        try {
            if (vibrator != null) {
                vibrator.vibrate(KEY_TICK);
            }
        } catch (RuntimeException ignored) { }
    }

    private void onKeyDown(int id) {
        if (id == ID_BACK) {
            backspaceRepeatCount = 0;
            doBackspace(true);
            backspaceHeld = true;
            handler.postDelayed(backspaceRepeat, 285L);
        } else if (id == ID_SHIFT) {
            if (symbolsMode) return;
            shiftState = (shiftState + 1) % 3;
            refreshKeyLabels();
        } else if (id == ID_MODE) {
            finalizeComposing(false);
            symbolsMode = !symbolsMode;
            flashKeyRows();
            if (symbolsMode) shiftState = 0;
            refreshKeyLabels();
        } else if (id == ID_SPACE) {
            pressSpace();
        } else if (id == ID_ENTER) {
            pressEnter();
        } else if (id == ID_COMMA) {
            commitChar(',');
        } else if (id == ID_PERIOD) {
            commitChar('.');
        } else if (id == ID_LEFT) {
            moveCursor(-1);
        } else if (id == ID_RIGHT) {
            moveCursor(1);
        } else if (id >= ID_NUM && id < ID_NUM + 10) {
            int i = id - ID_NUM;
            commitChar(symbolsMode ? SYM_NUM.charAt(i) : (i == 9 ? '0' : (char) ('1' + i)));
        } else if (id >= ID_R1 && id < ID_R1 + 10) {
            int i = id - ID_R1;
            if (symbolsMode) commitChar(SYM_R1.charAt(i));
            else commitLetter(ROW1.charAt(i));
        } else if (id >= ID_R2 && id < ID_R2 + 9) {
            int i = id - ID_R2;
            if (symbolsMode) commitChar(SYM_R2.charAt(i));
            else commitLetter(ROW2.charAt(i));
        } else if (id >= ID_R3 && id < ID_R3 + 7) {
            int i = id - ID_R3;
            if (symbolsMode) commitChar(SYM_R3.charAt(i));
            else commitLetter(ROW3.charAt(i));
        }
    }

    private void moveCursor(int direction) {
        finalizeComposing(false);
        InputConnection ic = getInputConnectionSafe();
        if (ic == null) return;
        int code = direction < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        try {
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        } catch (RuntimeException ignored) { }
    }

    private void commitLetter(char lower) {
        if (symbolsMode) return;
        InputConnection ic = getInputConnectionSafe();
        if (ic == null) return;
        char c = shiftState > 0 ? Character.toUpperCase(lower) : lower;
        composing.append(c);
        keyCount++;
        long nowKeys = android.os.SystemClock.elapsedRealtime();
        if (nowKeys - lastKeyFlushMs > 60000L && keyCount > 0) {
            StatsStore.addKeys(this, System.currentTimeMillis(), keyCount);
            keyCount = 0;
            lastKeyFlushMs = nowKeys;
        }
        try {
            if (composingSupported) {
                if (!ic.setComposingText(composing, 1)) {
                    composingSupported = false;
                    if (!ic.commitText(String.valueOf(c), 1)) {
                        composing.setLength(0);
                        return;
                    }
                }
            } else if (!ic.commitText(String.valueOf(c), 1)) {
                composing.setLength(0);
                return;
            }
        } catch (RuntimeException ignored) {
            composing.setLength(0);
            composingSupported = false;
            return;
        }
        if (shiftState == 1) {
            shiftState = 0;
            refreshKeyLabels();
        }
        updateSuggestions();
    }

    /** Commits a number/symbol character, closing any composing word first. */
    private void commitChar(char c) {
        finalizeComposing(false);
        commitAndRecord(String.valueOf(c));
    }

    private void pressSpace() {
        InputConnection ic = getInputConnectionSafe();
        if (ic == null) return;
        if (composing.length() > 0) {
            String word = composing.toString();
            String committed = word + " ";
            boolean accepted;
            try {
                accepted = composingSupported
                        ? ic.commitText(committed, 1) : ic.commitText(" ", 1);
            } catch (RuntimeException ignored) {
                composing.setLength(0);
                composingSupported = false;
                return;
            }
            if (!accepted) {
                composing.setLength(0);
                composingSupported = false;
                return;
            }
            recordUndo(committed);
            composing.setLength(0);
            updateSuggestions();
            if (learningAllowed && suggestionsAllowed) scheduleAutoCorrect(word, committed, editorGeneration);
            else if (learningAllowed) bumpLearned(word);
        } else {
            try { ic.commitText(" ", 1); } catch (RuntimeException ignored) { }
        }
    }

    private void scheduleAutoCorrect(String typedWord, String typedWithSpace, long generation) {
        if (destroyed) return;
        if (!autoCorrectAllowed || typedWord.length() < 3) {
            bumpLearned(typedWord);
            return;
        }
        final long request = ++correctionRequest;
        background.execute(() -> {
            String correction = bestCorrection(typedWord.toLowerCase(Locale.ROOT), learnedCache);
            if (destroyed || generation != editorGeneration || request != correctionRequest) return;
            final String corrected = correction == null ? null : matchCase(correction, typedWord);
            handler.post(() -> {
                if (destroyed || generation != editorGeneration || request != correctionRequest) return;
                if (corrected == null || corrected.equalsIgnoreCase(typedWord)) {
                    bumpLearned(typedWord);
                    return;
                }
                InputConnection active = getInputConnectionSafe();
                if (active == null) return;
                boolean replaced = false;
                try {
                    CharSequence before = active.getTextBeforeCursor(typedWithSpace.length(), 0);
                    if (before != null && before.length() == typedWithSpace.length()
                            && typedWithSpace.contentEquals(before)) {
                        String replacement = corrected + " ";
                        if (active.deleteSurroundingText(typedWithSpace.length(), 0)) {
                            if (active.commitText(replacement, 1)) {
                                replaceLastUndo(typedWithSpace, replacement);
                                replaced = true;
                            } else {
                                active.commitText(typedWithSpace, 1);
                            }
                        }
                    }
                } catch (RuntimeException ignored) { }
                bumpLearned(replaced ? corrected : typedWord);
            });
        });
    }

    private void replaceLastUndo(String oldText, String newText) {
        int last = undoStack.size() - 1;
        if (last >= 0 && oldText.equals(undoStack.get(last))) undoStack.set(last, newText);
    }

    private void pressEnter() {
        finalizeComposing(false);
        InputConnection ic = getInputConnectionSafe();
        if (ic == null) return;
        EditorInfo info = getCurrentInputEditorInfo();
        int action = info == null ? EditorInfo.IME_ACTION_UNSPECIFIED
                : (info.imeOptions & EditorInfo.IME_MASK_ACTION);
        try {
            if (action != EditorInfo.IME_ACTION_UNSPECIFIED && action != EditorInfo.IME_ACTION_NONE) {
                ic.performEditorAction(action);
            } else {
                ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
                ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
            }
        } catch (RuntimeException ignored) { }
    }

    private void doBackspace(boolean tactile) {
        InputConnection ic = getInputConnectionSafe();
        if (ic == null) return;
        if (tactile) haptic();
        try {
            if (composing.length() > 0) {
                composing.deleteCharAt(composing.length() - 1);
                if (composingSupported) {
                    if (composing.length() == 0) {
                        ic.setComposingText("", 1);
                    } else if (!ic.setComposingText(composing, 1)) {
                        composingSupported = false;
                        ic.deleteSurroundingText(1, 0);
                    }
                } else {
                    ic.deleteSurroundingText(1, 0);
                }
                updateSuggestions();
            } else {
                ic.deleteSurroundingText(1, 0);
            }
        } catch (RuntimeException ignored) {
            composing.setLength(0);
            composingSupported = false;
        }
    }

    private void stopBackspaceRepeat() {
        backspaceHeld = false;
        backspaceRepeatCount = 0;
        handler.removeCallbacks(backspaceRepeat);
    }

    /** Ends the composing word exactly as typed (corrections are tap-only). */
    private void finalizeComposing(boolean withSpace) {
        if (composing.length() == 0) return;
        InputConnection ic = getInputConnectionSafe();
        String word = composing.toString();
        if (ic == null) {
            composing.setLength(0);
            updateSuggestions();
            return;
        }
        try {
            boolean wordCommitted = !composingSupported;
            if (composingSupported) {
                String out = withSpace ? word + " " : word;
                wordCommitted = ic.commitText(out, 1);
                if (wordCommitted) recordUndo(out);
                else composingSupported = false;
            } else if (withSpace && ic.commitText(" ", 1)) {
                recordUndo(" ");
            }
            if (wordCommitted) bumpLearned(word);
        } catch (RuntimeException ignored) {
            composingSupported = false;
        }
        composing.setLength(0);
        updateSuggestions();
    }

    private void commitAndRecord(String text) {
        InputConnection ic = getInputConnectionSafe();
        if (ic == null || TextUtils.isEmpty(text)) return;
        try {
            if (ic.commitText(text, 1)) recordUndo(text);
        } catch (RuntimeException ignored) { }
    }

    private void recordUndo(String text) {
        if (TextUtils.isEmpty(text)) return;
        undoStack.add(text);
        while (undoStack.size() > 30) undoStack.remove(0);
        redoStack.clear();
    }

    private void undoAction() {
        if (composing.length() > 0) {
            finalizeComposing(false);
        }
        InputConnection ic = getInputConnectionSafe();
        if (ic == null || undoStack.isEmpty()) return;
        String text = undoStack.get(undoStack.size() - 1);
        try {
            if (!ic.deleteSurroundingText(text.length(), 0)) return;
            undoStack.remove(undoStack.size() - 1);
            redoStack.add(text);
            haptic();
        } catch (RuntimeException ignored) { }
    }

    private void redoAction() {
        InputConnection ic = getInputConnectionSafe();
        if (ic == null || redoStack.isEmpty()) return;
        String text = redoStack.get(redoStack.size() - 1);
        try {
            if (!ic.commitText(text, 1)) return;
            redoStack.remove(redoStack.size() - 1);
            undoStack.add(text);
            haptic();
        } catch (RuntimeException ignored) { }
    }

    // ------------------------------------------------------------ suggestions

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void bumpLearned(String raw) {
        if (raw == null || !learningAllowed || passwordField) return;
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = Character.toLowerCase(raw.charAt(i));
            if ((c >= 'a' && c <= 'z') || c == '\'') sb.append(c);
        }
        int start = 0;
        int end = sb.length();
        while (start < end && sb.charAt(start) == '\'') start++;
        while (end > start && sb.charAt(end - 1) == '\'') end--;
        if (end - start < 2 || end - start > 20) return;
        String word = sb.substring(start, end);
        boolean varied = false;
        for (int i = 1; i < word.length(); i++) {
            if (word.charAt(i) != word.charAt(0)) { varied = true; break; }
        }
        if (!varied) return;
        Map<String, Integer> next = new HashMap<>(learnedCache);
        int count = next.containsKey(word) ? next.get(word) : 0;
        next.put(word, count + 1);
        learnedCache = Collections.unmodifiableMap(next);
        learnedVersion++;
        if (!StatsStore.collecting(this)) return;
        prefs().edit().putInt("learn." + word, count + 1).apply();
    }

    private int rankOf(String word, Map<String, Integer> learned) {
        Integer count = learned.get(word);
        if (count != null && count > 0) return -1000 - count;
        Integer rank = dictRank.get(word);
        return rank == null ? Integer.MAX_VALUE : rank;
    }

    private String bestCorrection(String word, Map<String, Integer> learned) {
        if (word == null || word.length() < 3 || dictSet.contains(word)
                || learned.containsKey(word)) return null;
        for (int i = 0; i < word.length(); i++) {
            if (!Character.isLetter(word.charAt(i))) return null;
        }
        String best = null;
        int bestRank = Integer.MAX_VALUE;
        Set<String> variants = new LinkedHashSet<>();
        for (int i = 0; i < word.length(); i++) {
            variants.add(word.substring(0, i) + word.substring(i + 1));
        }
        for (int i = 0; i + 1 < word.length(); i++) {
            variants.add(word.substring(0, i) + word.charAt(i + 1) + word.charAt(i) + word.substring(i + 2));
        }
        for (int i = 0; i < word.length(); i++) {
            for (char c = 'a'; c <= 'z'; c++) {
                if (c != word.charAt(i)) variants.add(word.substring(0, i) + c + word.substring(i + 1));
            }
        }
        for (int i = 0; i <= word.length(); i++) {
            for (char c = 'a'; c <= 'z'; c++) {
                variants.add(word.substring(0, i) + c + word.substring(i));
            }
        }
        for (String v : variants) {
            int rank = rankOf(v, learned);
            if (rank < bestRank) {
                bestRank = rank;
                best = v;
            }
        }
        if (best == null) return null;
        // Trust learned words anywhere; dictionary fixes only for common words.
        if (bestRank < 0 || bestRank < 350) return best;
        return null;
    }

    private List<String> suggestionsFor(String rawWord, Map<String, Integer> learned,
                                         boolean allowSuggestions) {
        List<String> out = new ArrayList<>(3);
        if (!allowSuggestions) return out;
        String word = rawWord.toLowerCase(Locale.ROOT);
        if (word.isEmpty()) {
            List<Map.Entry<String, Integer>> entries = new ArrayList<>(learned.entrySet());
            entries.sort((a, b) -> {
                int byCount = Integer.compare(b.getValue(), a.getValue());
                return byCount != 0 ? byCount : a.getKey().compareTo(b.getKey());
            });
            for (Map.Entry<String, Integer> e : entries) {
                if (out.size() >= 3) break;
                out.add(e.getKey());
            }
            return out;
        }
        String correction = bestCorrection(word, learned);
        if (correction != null) out.add(correction);
        List<Map.Entry<String, Integer>> learnedMatches = new ArrayList<>();
        for (Map.Entry<String, Integer> e : learned.entrySet()) {
            if (e.getKey().startsWith(word) && !e.getKey().equals(word)) learnedMatches.add(e);
        }
        learnedMatches.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        for (Map.Entry<String, Integer> e : learnedMatches) {
            if (out.size() >= 3) break;
            if (!out.contains(e.getKey())) out.add(e.getKey());
        }
        for (String w : dictWords) {
            if (out.size() >= 3) break;
            if (w.startsWith(word) && !w.equals(word) && !out.contains(w)) out.add(w);
        }
        return out;
    }

    private String matchCase(String suggestion, String template) {
        if (template == null || template.isEmpty() || suggestion.isEmpty()) return suggestion;
        boolean hasLetter = false;
        boolean allUpper = true;
        for (int i = 0; i < template.length(); i++) {
            char c = template.charAt(i);
            if (Character.isLetter(c)) {
                hasLetter = true;
                if (!Character.isUpperCase(c)) allUpper = false;
            }
        }
        if (hasLetter && allUpper) return suggestion.toUpperCase(Locale.ROOT);
        if (Character.isUpperCase(template.charAt(0))) {
            return Character.toUpperCase(suggestion.charAt(0)) + suggestion.substring(1);
        }
        return suggestion;
    }

    private void updateSuggestions() {
        if (destroyed || suggestionSlots[0] == null) return;
        final long request = ++suggestionRequest;
        final long generation = editorGeneration;
        final String query = composing.toString();
        final boolean allow = suggestionsAllowed && !passwordField && currentPanel == PANEL_KEYS;
        final Map<String, Integer> learned = learnedCache;
        final int cacheVersion = learnedVersion;
        if (!allow) {
            applySuggestions(Collections.<String>emptyList(), query, request, generation);
            return;
        }
        background.execute(() -> {
            if (destroyed || request != suggestionRequest) return;
            String cacheKey = cacheVersion + ":" + query.toLowerCase(Locale.ROOT);
            List<String> results = suggestionCache.get(cacheKey);
            if (results == null) {
                results = suggestionsFor(query, learned, allow);
                results = Collections.unmodifiableList(new ArrayList<>(results));
                suggestionCache.put(cacheKey, results);
                while (suggestionCache.size() > 80) {
                    String first = suggestionCache.keySet().iterator().next();
                    suggestionCache.remove(first);
                }
            }
            final List<String> ready = results;
            handler.post(() -> applySuggestions(ready, query, request, generation));
        });
    }

    private void applySuggestions(List<String> suggestions, String query,
                                  long request, long generation) {
        if (destroyed || request != suggestionRequest || generation != editorGeneration
                || suggestionSlots[0] == null || !query.contentEquals(composing)) return;
        for (int i = 0; i < suggestionSlots.length; i++) {
            String text = i < suggestions.size()
                    ? matchCase(suggestions.get(i), query) : "";
            suggestionSlots[i].setText(text);
            suggestionSlots[i].setAlpha(1f);
        }
    }

    private void onSuggestionTap(int index) {
        if (passwordField || !suggestionsAllowed || index < 0 || index >= suggestionSlots.length) return;
        String text = suggestionSlots[index].getText().toString().trim();
        if (text.isEmpty()) return;
        InputConnection ic = getInputConnectionSafe();
        if (ic == null) return;
        String out = text + " ";
        try {
            if (!composingSupported && composing.length() > 0
                    && !ic.deleteSurroundingText(composing.length(), 0)) return;
            if (!ic.commitText(out, 1)) return;
            recordUndo(out);
            bumpLearned(text);
            composing.setLength(0);
            updateSuggestions();
            haptic();
        } catch (RuntimeException ignored) {
            composing.setLength(0);
            composingSupported = false;
        }
    }

    // ------------------------------------------------------------ preview bubble

    private CharSequence labelForKey(int id) {
        if (id >= ID_NUM && id < ID_NUM + 10) {
            return numKeys[id - ID_NUM] == null ? "" : numKeys[id - ID_NUM].getText();
        }
        if (id >= ID_R1 && id < ID_R1 + 10) {
            return r1Keys[id - ID_R1] == null ? "" : r1Keys[id - ID_R1].getText();
        }
        if (id >= ID_R2 && id < ID_R2 + 9) {
            return r2Keys[id - ID_R2] == null ? "" : r2Keys[id - ID_R2].getText();
        }
        if (id >= ID_R3 && id < ID_R3 + 7) {
            return r3Keys[id - ID_R3] == null ? "" : r3Keys[id - ID_R3].getText();
        }
        return "";
    }

    private void showPreview(View keyView, int id) {
        if (previewBubble == null || rootView == null) return;
        CharSequence label = labelForKey(id);
        if (TextUtils.isEmpty(label)) {
            hidePreview();
            return;
        }
        previewBubble.setText(label);
        previewBubble.setVisibility(View.VISIBLE);
        previewBubble.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        keyView.getLocationOnScreen(previewKeyLocation);
        rootView.getLocationOnScreen(previewRootLocation);
        // Give the bubble an exact size and keep it fully inside the keyboard. Keys at the right
        // edge (p, l, m) used to push it past the edge, so FrameLayout squeezed it into a
        // narrow, oddly shaped box. Space, shift, delete, enter and ?123 show no bubble, which is
        // why only letter keys looked broken.
        int bubbleW = previewBubble.getMeasuredWidth();
        int bubbleH = previewBubble.getMeasuredHeight();
        int maxX = Math.max(0, rootView.getWidth() - bubbleW);
        int x = previewKeyLocation[0] - previewRootLocation[0]
                + keyView.getWidth() / 2 - bubbleW / 2;
        int y = previewKeyLocation[1] - previewRootLocation[1] - bubbleH - dp(8);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) previewBubble.getLayoutParams();
        lp.width = bubbleW;
        lp.height = bubbleH;
        lp.leftMargin = Math.min(Math.max(0, x), maxX);
        lp.topMargin = Math.max(0, y);
        lp.rightMargin = 0;
        lp.bottomMargin = 0;
        previewBubble.setLayoutParams(lp);
        previewBubble.setAlpha(1f);
        previewBubble.setScaleX(1f);
        previewBubble.setScaleY(1f);
    }

    private void hidePreview() {
        if (previewBubble != null) previewBubble.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------ clipboard

    private List<String> loadClips() {
        List<String> out = new ArrayList<>();
        String raw = prefs().getString(KEY_CLIPS, "");
        if (!TextUtils.isEmpty(raw)) {
            for (String part : raw.split(SEP)) {
                if (!part.isEmpty()) out.add(part);
            }
        }
        return out;
    }

    private void saveClips(List<String> clips) {
        prefs().edit().putString(KEY_CLIPS, TextUtils.join(SEP, clips)).apply();
    }

    private void addClipHistory(String text) {
        if (TextUtils.isEmpty(text)) return;
        List<String> clips = loadClips();
        clips.remove(text);
        clips.add(0, text);
        while (clips.size() > 12) clips.remove(clips.size() - 1);
        saveClips(clips);
    }

    private void captureClipboard() {
        if (passwordField || !learningAllowed) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null
                    || cm.getPrimaryClip().getItemCount() == 0) return;
            CharSequence text = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (text == null) return;
            String value = text.toString().trim();
            if (value.isEmpty() || value.length() > 1000) return;
            addClipHistory(value);
        } catch (RuntimeException ignored) { }
    }

    private void rebuildClipboardPanel() {
        if (clipContent == null) return;
        clipContent.removeAllViews();
        List<String> clips = loadClips();
        if (clips.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No clips");
            empty.setTextColor(dimColor);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            empty.setPadding(dp(12), dp(20), dp(12), dp(12));
            clipContent.addView(empty);
            return;
        }
        TextView clear = new TextView(this);
        clear.setText("Clear all");
        clear.setTextColor(accentColor);
        clear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        clear.setPadding(dp(12), dp(6), dp(12), dp(6));
        clear.setClickable(true);
        clear.setOnClickListener(v -> {
            saveClips(new ArrayList<>());
            rebuildClipboardPanel();
        });
        clipContent.addView(clear);
        for (String clip : clips) {
            final String value = clip;
            TextView item = new TextView(this);
            item.setText(value);
            item.setTextColor(fgColor);
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            item.setMaxLines(2);
            item.setEllipsize(TextUtils.TruncateAt.END);
            item.setPadding(dp(12), dp(10), dp(12), dp(10));
            item.setBackground(newKeyBackground(false));
            item.setClickable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            lp.topMargin = dp(3);
            item.setLayoutParams(lp);
            item.setOnClickListener(v -> {
                finalizeComposing(false);
                commitAndRecord(value);
                showPanel(PANEL_KEYS);
                haptic();
            });
            item.setOnLongClickListener(v -> {
                List<String> fresh = loadClips();
                fresh.remove(value);
                saveClips(fresh);
                rebuildClipboardPanel();
                // The panel refresh is the removal feedback.
                return true;
            });
            clipContent.addView(item);
        }
        Motion.enter(clipContent, dp(8), 0.995f, 0L, 170L);
    }

    // ------------------------------------------------------------ emoji

    private static final String[][] EMOJI_CATS = {
            {"😀", "😁", "😂", "🤣", "😃", "😄", "😅", "😆", "😉", "😊", "😍", "😘",
             "😎", "🤩", "🥳", "😏", "😌", "😴", "🤤", "😷", "🤒", "🤕", "🤢", "🤮",
             "🤧", "🥵", "🥶", "😱", "😨", "😰", "😥", "😢", "😭", "😤", "😡", "😠",
             "🤬", "😳", "🥺", "😬", "🤨", "😐", "😑", "😶", "🙄", "😷"},
            {"👋", "🤚", "🖐️", "✋", "🖖", "👌", "🤌", "🤏", "✌️", "🤞", "🤟", "🤘",
             "🤙", "👈", "👉", "👆", "👇", "☝️", "👍", "👎", "✊", "👊", "👏", "🙌",
             "👐", "🤲", "🤝", "🙏", "💅", "💪", "👀", "👅", "👄", "🧑", "👩", "👨"},
            {"❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "🤎", "💔", "❣️", "💕",
             "💞", "💓", "💗", "💖", "💘", "💝", "💯", "🔥", "✨", "⭐", "🌟", "💫",
             "⚡", "🎉", "🎊", "🎁", "🏆", "🥇", "👑", "💎", "❗", "❓", "❌", "✅"},
            {"🍎", "🍌", "🍕", "🍔", "🌮", "🍜", "🍣", "🍩", "🍦", "🎂", "☕", "🍺",
             "🍷", "⚽", "🏀", "🚗", "🚕", "✈️", "🚀", "📱", "💻", "⌚", "🎧", "📷",
             "💡", "✂️", "📌", "📎", "🔑", "💰", "🎵", "🎬", "📚", "✏️", "⚙️", "🔧"}
    };

    private List<String> loadRecentEmoji() {
        List<String> out = new ArrayList<>();
        String raw = prefs().getString(KEY_RECENT_EMOJI, "");
        if (!TextUtils.isEmpty(raw)) {
            for (String part : raw.split(SEP)) {
                if (!part.isEmpty()) out.add(part);
            }
        }
        return out;
    }

    private void saveRecentEmoji(String emoji) {
        List<String> recent = loadRecentEmoji();
        recent.remove(emoji);
        recent.add(0, emoji);
        while (recent.size() > 24) recent.remove(recent.size() - 1);
        prefs().edit().putString(KEY_RECENT_EMOJI, TextUtils.join(SEP, recent)).apply();
    }

    private void rebuildEmojiPanel() {
        if (emojiContent == null) return;
        for (int i = 0; i < emojiCatButtons.length; i++) {
            if (emojiCatButtons[i] != null) {
                emojiCatButtons[i].setBackground(i == emojiCat ? newKeyBackground(false) : null);
                emojiCatButtons[i].setAlpha(i == emojiCat ? 1f : 0.55f);
            }
        }
        emojiContent.removeAllViews();
        List<String> recent = loadRecentEmoji();
        if (!recent.isEmpty()) {
            TextView header = emojiHeader("RECENT");
            emojiContent.addView(header);
            addEmojiGrid(recent);
        }
        addEmojiGrid(java.util.Arrays.asList(EMOJI_CATS[emojiCat]));
        Motion.enter(emojiContent, dp(8), 0.995f, 0L, 170L);
    }

    private TextView emojiHeader(String text) {
        TextView header = new TextView(this);
        header.setText(text);
        header.setTextColor(dimColor);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        header.setPadding(dp(8), dp(8), dp(8), dp(4));
        return header;
    }

    private void addEmojiGrid(List<String> emojis) {
        int perRow = 8;
        for (int start = 0; start < emojis.size(); start += perRow) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = start; i < Math.min(start + perRow, emojis.size()); i++) {
                final String emoji = emojis.get(i);
                TextView cell = new TextView(this);
                cell.setText(emoji);
                cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(dp(2), dp(7), dp(2), dp(7));
                cell.setClickable(true);
                cell.setOnClickListener(v -> commitEmoji(emoji));
                row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            emojiContent.addView(row);
        }
    }

    private void commitEmoji(String emoji) {
        finalizeComposing(false);
        commitAndRecord(emoji);
        saveRecentEmoji(emoji);
        haptic();
    }

    // ------------------------------------------------------------ voice

    /**
     * NOVA's own voice typing: the system SpeechRecognizer listens while the
     * keyboard stays on screen, partials preview in the suggestion strip, and
     * the final text is committed straight into the editor. Microphone
     * permission is asked for once via VoiceActivity (an IME cannot show the
     * system permission dialog itself).
     */
    private void toggleListening() {
        if (destroyed || !inputViewActive || passwordField) return;
        if (listening) {
            stopListening(true);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
            try {
                voicePermissionPending = true;
                voicePermissionGeneration = inputSessionGeneration;
                Intent intent = new Intent(this, VoiceActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (RuntimeException e) {
                voicePermissionPending = false;
                Toast.makeText(this, "Voice typing unavailable on this phone",
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }
        startListeningInternal(false);
    }

    private void startListeningInternal(boolean permissionResult) {
        if (destroyed || (!inputViewActive && !permissionResult) || passwordField || listening) return;
        voiceLangs.clear();
        String deviceLang = Locale.getDefault().toLanguageTag();
        voiceLangs.add(deviceLang);
        if (!"fil-PH".equals(deviceLang)) voiceLangs.add("fil-PH");
        if (!"en-PH".equals(deviceLang)) voiceLangs.add("en-PH");
        voiceLangIndex = 0;
        int session = ++voiceGeneration;
        startListeningWithLang(session);
    }

    private void startListeningWithLang(int session) {
        if (destroyed || session != voiceGeneration) return;
        try {
            if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(createVoiceListener(session));
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, voiceLangs.get(voiceLangIndex));
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            listening = true;
            updateMicUi();
            recognizer.startListening(intent);
        } catch (RuntimeException e) {
            if (session != voiceGeneration || destroyed) return;
            listening = false;
            updateMicUi();
            destroyRecognizer();
            Toast.makeText(this, "Voice typing unavailable on this phone", Toast.LENGTH_SHORT).show();
        }
    }

    private void destroyRecognizer() {
        if (recognizer != null) {
            try { recognizer.destroy(); } catch (RuntimeException ignored) { }
            recognizer = null;
        }
    }

    private void stopListening(boolean destroy) {
        voiceGeneration++;
        listening = false;
        updateMicUi();
        if (recognizer != null) {
            try {
                recognizer.stopListening();
                if (destroy) recognizer.destroy();
            } catch (RuntimeException ignored) { }
            if (destroy) recognizer = null;
        }
    }

    private void updateMicUi() {
        if (btnMic == null) return;
        btnMic.setColorFilter(listening ? accentColor : fgColor);
        btnMic.setAlpha(1f);
    }

    // ------------------------------------------------------------ lifecycle

    private boolean isPasswordInput(EditorInfo info) {
        if (info == null) return false;
        int inputClass = info.inputType & EditorInfo.TYPE_MASK_CLASS;
        int variation = info.inputType & EditorInfo.TYPE_MASK_VARIATION;
        if (inputClass == EditorInfo.TYPE_CLASS_TEXT) {
            return variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD;
        }
        return inputClass == EditorInfo.TYPE_CLASS_NUMBER
                && variation == EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD;
    }

    private InputConnection getInputConnectionSafe() {
        try { return super.getCurrentInputConnection(); }
        catch (RuntimeException ignored) { return null; }
    }

    private boolean isSuggestionsAllowed(EditorInfo info) {
        if (info == null || isPasswordInput(info)) return false;
        int inputClass = info.inputType & EditorInfo.TYPE_MASK_CLASS;
        int variation = info.inputType & EditorInfo.TYPE_MASK_VARIATION;
        if (inputClass != EditorInfo.TYPE_CLASS_TEXT) return false;
        if ((info.inputType & android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) return false;
        if ((info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return false;
        return variation != EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                && variation != EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                && variation != EditorInfo.TYPE_TEXT_VARIATION_URI
                && variation != EditorInfo.TYPE_TEXT_VARIATION_FILTER;
    }

    private boolean isLearningAllowed(EditorInfo info) {
        if (info == null || isPasswordInput(info)
                || (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return false;
        int inputClass = info.inputType & EditorInfo.TYPE_MASK_CLASS;
        int variation = info.inputType & EditorInfo.TYPE_MASK_VARIATION;
        if (inputClass == EditorInfo.TYPE_CLASS_TEXT) {
            return variation != EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    && variation != EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                    && variation != EditorInfo.TYPE_TEXT_VARIATION_URI
                    && variation != EditorInfo.TYPE_TEXT_VARIATION_FILTER;
        }
        return inputClass == EditorInfo.TYPE_CLASS_TEXT;
    }

    private void updateEnterLabel(EditorInfo info) {
        if (enterKey == null) return;
        String label = "Enter";
        if (info != null) {
            int action = info.imeOptions & EditorInfo.IME_MASK_ACTION;
            if (action == EditorInfo.IME_ACTION_SEND) label = "Send";
            else if (action == EditorInfo.IME_ACTION_DONE) label = "Done";
            else if (action == EditorInfo.IME_ACTION_GO) label = "Go";
            else if (action == EditorInfo.IME_ACTION_SEARCH) label = "Search";
            else if (action == EditorInfo.IME_ACTION_PREVIOUS) label = "Prev";
        }
        enterKey.setText(label);
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        inputSessionGeneration++;
        editorGeneration++;
        suggestionRequest++;
        glideRequest++;
        correctionRequest++;
        passwordField = isPasswordInput(attribute);
        undoStack.clear();
        redoStack.clear();
        suggestionsAllowed = isSuggestionsAllowed(attribute);
        learningAllowed = isLearningAllowed(attribute);
        autoCorrectAllowed = suggestionsAllowed && learningAllowed;
        composing.setLength(0);
        composingSupported = false;
        gliding = false;
        glidePath.setLength(0);
        glideLastKey = null;
        inputViewActive = false;
        voicePermissionPending = false;
        stopBackspaceRepeat();
        stopListening(true);
        handler.removeCallbacks(spaceLongPress);
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        inputViewActive = true;
        passwordField = isPasswordInput(info);
        suggestionsAllowed = isSuggestionsAllowed(info);
        learningAllowed = isLearningAllowed(info);
        autoCorrectAllowed = suggestionsAllowed && learningAllowed;
        composing.setLength(0);
        composingSupported = false;
        gliding = false;
        glidePath.setLength(0);
        glideLastKey = null;
        symbolsMode = false;
        shiftState = 0;
        stopBackspaceRepeat();
        stopListening(true);
        handler.removeCallbacks(spaceLongPress);
        hidePreview();
        if (rootView == null) setInputView(onCreateInputView());
        refreshKeyLabels();
        showPanel(PANEL_KEYS);
        updateEnterLabel(info);
        updatePrivacyUi();
        updateSuggestions();
        if (learningAllowed) captureClipboard();
        if (rootView != null) {
            rootView.setAlpha(1f);
            rootView.setTranslationY(0f);
        }
    }

    private void updatePrivacyUi() {
        if (btnClipboard != null) btnClipboard.setVisibility(passwordField ? View.GONE : View.VISIBLE);
        if (btnMic != null) btnMic.setVisibility(passwordField ? View.GONE : View.VISIBLE);
        if (passwordField && currentPanel != PANEL_KEYS) showPanel(PANEL_KEYS);
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart,
                                  int newSelEnd, int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd,
                candidatesStart, candidatesEnd);
        if (composing.length() == 0) return;
        InputConnection ic = getInputConnectionSafe();
        if (ic == null) {
            composing.setLength(0);
            composingSupported = false;
            return;
        }
        try {
            CharSequence before = ic.getTextBeforeCursor(composing.length(), 0);
            if (before != null && !composing.toString().contentEquals(before)) {
                ic.finishComposingText();
                composing.setLength(0);
                updateSuggestions();
            } else if (newSelStart != newSelEnd) {
                ic.finishComposingText();
                composing.setLength(0);
                updateSuggestions();
            }
        } catch (RuntimeException ignored) {
            composing.setLength(0);
            composingSupported = false;
        }
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        inputViewActive = false;
        editorGeneration++;
        suggestionRequest++;
        glideRequest++;
        correctionRequest++;
        stopBackspaceRepeat();
        stopListening(true);
        handler.removeCallbacks(spaceLongPress);
        hidePreview();
        InputConnection ic = getInputConnectionSafe();
        try {
            if (ic != null && composing.length() > 0) ic.finishComposingText();
        } catch (RuntimeException ignored) { }
        composing.setLength(0);
        gliding = false;
        glidePath.setLength(0);
    }

    @Override
    public void onWindowHidden() {
        super.onWindowHidden();
        finishNumberPopup(false);
        inputViewActive = false;
        editorGeneration++;
        suggestionRequest++;
        glideRequest++;
        correctionRequest++;
        stopBackspaceRepeat();
        stopListening(true);
        handler.removeCallbacks(spaceLongPress);
        hidePreview();
        InputConnection ic = getInputConnectionSafe();
        try {
            if (ic != null && composing.length() > 0) ic.finishComposingText();
        } catch (RuntimeException ignored) { }
        composing.setLength(0);
        gliding = false;
        glidePath.setLength(0);
        glideLastKey = null;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        editorGeneration++;
        suggestionRequest++;
        glideRequest++;
        correctionRequest++;
        stopBackspaceRepeat();
        handler.removeCallbacks(spaceLongPress);
        hidePreview();
        gliding = false;
        glidePath.setLength(0);
        glideLastKey = null;
        boolean visible = isInputViewShown();
        resetViewReferences();
        if (visible) {
            setInputView(onCreateInputView());
            refreshKeyLabels();
            updateEnterLabel(getCurrentInputEditorInfo());
            updatePrivacyUi();
            showPanel(PANEL_KEYS);
            updateMicUi();
            updateSuggestions();
        }
    }
}
