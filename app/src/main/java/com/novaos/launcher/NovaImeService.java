package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * NOVA Keys v1: a small docked glass keyboard built with the launcher's own
 * programmatic-UI patterns. English + Taglish suggestions from a bundled word
 * list, frequency-learned words, clipboard history, emoji panel, undo/redo,
 * voice typing via the system speech recognizer, and auto-correct.
 * Password fields get no suggestions, learning, or clipboard saving.
 */
public final class NovaImeService extends InputMethodService {
    private static final String PREFS = "nova_keys";
    private static final String KEY_CLIPS = "clip_history";
    private static final String KEY_RECENT_EMOJI = "emoji_recent";
    private static final String SEP = "\u001E";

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
    private final StringBuilder composing = new StringBuilder();
    private boolean composingSupported = true;
    private boolean gliding;
    private final StringBuilder glidePath = new StringBuilder();
    private int glidePrefixLen;
    private boolean glideFirstUpper;
    private boolean glideFirstCommitted;
    private View glideLastKey;
    private final List<String> undoStack = new ArrayList<>();
    private final List<String> redoStack = new ArrayList<>();
    private final Map<View, Drawable> normalBg = new HashMap<>();
    private final TextView[] numKeys = new TextView[10];
    private final TextView[] r1Keys = new TextView[10];
    private final TextView[] r2Keys = new TextView[9];
    private final TextView[] r3Keys = new TextView[7];

    private View rootView;
    private boolean builtDark;
    private LinearLayout keysPanel;
    private View clipboardPanel;
    private View emojiPanel;
    private LinearLayout suggestionsArea;
    private final TextView[] suggestionSlots = new TextView[3];
    private ImageView btnClipboard, btnUndo, btnMic, btnEmoji;
    private ImageView shiftIcon;
    private TextView modeKey, enterKey;
    private TextView previewBubble;
    private View previewKey;

    private LinearLayout clipContent;
    private LinearLayout emojiContent;
    private final TextView[] emojiCatButtons = new TextView[4];
    private int emojiCat;

    private boolean darkTheme;
    private int fgColor, dimColor, accentColor;
    private int lastShiftShown = -1;
    private Drawable keyBgDrawable, enterBgDrawable, pressedBgDrawable, pillBgDrawable;

    private boolean symbolsMode;
    private int shiftState; // 0 off, 1 once, 2 caps
    private boolean passwordField;
    private boolean backspaceHeld;
    private int currentPanel = PANEL_KEYS;

    private final BroadcastReceiver voiceReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || passwordField) return;
            if (VoiceActivity.ACTION_START_LISTENING.equals(intent.getAction())) {
                startListeningInternal();
            }
        }
    };

    private SpeechRecognizer recognizer;
    private boolean listening;
    private ValueAnimator micPulse;
    private final List<String> voiceLangs = new ArrayList<>();
    private int voiceLangIndex;
    private String pendingVoiceText;

    private final RecognitionListener voiceListener = new RecognitionListener() {
        @Override public void onReadyForSpeech(android.os.Bundle params) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float rmsdB) { }
        @Override public void onBufferReceived(byte[] buffer) { }
        @Override public void onEndOfSpeech() { }

        @Override public void onError(int error) {
            boolean retryable = error == SpeechRecognizer.ERROR_NO_MATCH
                    || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                    || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE;
            listening = false;
            destroyRecognizer();
            if (retryable && voiceLangIndex + 1 < voiceLangs.size()) {
                // Try the next language (device locale -> fil-PH -> en-PH) so
                // Taglish speech is understood instead of silently failing.
                voiceLangIndex++;
                startListeningWithLang();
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
            listening = false;
            updateMicUi();
            destroyRecognizer();
            ArrayList<String> matches = results.getStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION);
            if (matches == null || matches.isEmpty()) return;
            String text = matches.get(0);
            if (TextUtils.isEmpty(text)) return;
            if (getCurrentInputConnection() == null) {
                // Editor not attached this instant (e.g. just after a permission
                // dialog): hold the text and type it when input next starts.
                pendingVoiceText = text.trim() + " ";
                return;
            }
            finalizeComposing(false);
            commitAndRecord(text.trim() + " ");
            if (!passwordField) {
                for (String token : text.split("\\s+")) bumpLearned(token);
            }
            updateSuggestions();
        }

        @Override public void onPartialResults(android.os.Bundle partialResults) {
            if (!listening || suggestionSlots[0] == null) return;
            ArrayList<String> matches = partialResults.getStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION);
            if (matches != null && !matches.isEmpty()) {
                suggestionSlots[0].setText(matches.get(0));
            }
        }

        @Override public void onEvent(int eventType, android.os.Bundle params) { }
    };

    private final List<String> dictWords = new ArrayList<>();
    private final Map<String, Integer> dictRank = new HashMap<>();
    private final Set<String> dictSet = new HashSet<>();

    private final Runnable backspaceRepeat = new Runnable() {
        @Override public void run() {
            if (!backspaceHeld) return;
            doBackspace();
            handler.postDelayed(this, 60L);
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
        try {
            if (getWindow() != null && getWindow().getWindow() != null) {
                // Transparent: the rounded panel supplies its own opaque base, so the window's
                // square corners no longer show as black.
                getWindow().getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(0x00000000));
            }
        } catch (RuntimeException ignored) { }
        loadDictionary();
        android.content.IntentFilter filter = new android.content.IntentFilter(VoiceActivity.ACTION_START_LISTENING);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(voiceReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(voiceReceiver, filter);
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(backspaceRepeat);
        handler.removeCallbacks(spaceLongPress);
        try { unregisterReceiver(voiceReceiver); } catch (RuntimeException ignored) { }
        super.onDestroy();
    }

    private void loadDictionary() {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(getResources().openRawResource(R.raw.words)))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String w = line.trim().toLowerCase(Locale.ROOT);
                if (w.isEmpty() || dictSet.contains(w)) continue;
                dictRank.put(w, dictWords.size());
                dictWords.add(w);
                dictSet.add(w);
            }
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------ theme

    private boolean systemDark() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * A Drawable keeps one set of bounds, so one instance must never be shared between views.
     * Sharing made keys of different widths draw with another key's size (square boxes with
     * round corners). Every view gets its own copy.
     */
    private Drawable own(Drawable d) {
        if (d == null) return null;
        Drawable.ConstantState state = d.getConstantState();
        return state == null ? d : state.newDrawable(getResources()).mutate();
    }

    private GradientDrawable roundedBg(int color, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(Math.round(radiusDp)));
        return g;
    }

    private void applyThemeColors() {
        darkTheme = systemDark();
        fgColor = darkTheme ? 0xFFFFFFFF : 0xFF1B1D22;
        dimColor = darkTheme ? 0xFF9A9FA8 : 0xFF6B7078;
        accentColor = 0xFFFFB224;
        keyBgDrawable = NovaTheme.pill(this, 11, darkTheme ? 0x33FFFFFF : 0xFFFFFFFF,
                darkTheme ? 0x26FFFFFF : 0x1F000000);
        enterBgDrawable = NovaTheme.pill(this, 11, accentColor, 0);
        pressedBgDrawable = NovaTheme.pill(this, 11, accentColor, 0);
        pillBgDrawable = roundedBg(darkTheme ? 0x26FFFFFF : 0xE6EEF4FA,
                darkTheme ? 0x2AFFFFFF : 0x1F000000, 14);
    }

    // ------------------------------------------------------------ view building

    @Override
    public View onCreateInputView() {
        // The framework attaches the returned view to its own input frame. Returning a
        // cached instance that is already attached throws "The specified child already
        // has a parent" inside setInputView() and the keyboard never appears, so every
        // request gets a freshly built tree.
        applyThemeColors();
        builtDark = darkTheme;
        try {
            android.view.Window window = getWindow() != null ? getWindow().getWindow() : null;
            if (window != null) {
                window.setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(0x00000000));
                window.setFormat(android.graphics.PixelFormat.TRANSLUCENT);
            }
            if (window != null) {
                window.getDecorView().setBackgroundColor(0x00000000);
            }
        } catch (RuntimeException ignored) { }
        rootView = buildRoot();
        return rootView;
    }

    private View buildRoot() {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(0x00000000);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(6), dp(8), dp(6), dp(10));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                darkTheme ? new int[]{0xE62D3036, 0xD91D2024, 0xCC131518}
                        : new int[]{0xF2FFFFFF, 0xEAF4F5F7, 0xDFE6E8EC});
        float r = dp(24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        GradientDrawable base = new GradientDrawable();
        base.setColor(darkTheme ? 0xFF101114 : 0xFFEFF0F2);
        base.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(new android.graphics.drawable.LayerDrawable(new Drawable[]{base, bg}));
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
            frame.setBackgroundColor(darkTheme ? 0xFF101114 : 0xFFEFF0F2);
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
        previewBubble.setTextColor(0xFF16130A);
        previewBubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        previewBubble.setTypeface(NovaType.medium());
        previewBubble.setGravity(Gravity.CENTER);
        previewBubble.setPadding(dp(12), dp(4), dp(12), dp(6));
        previewBubble.setBackground(NovaTheme.pill(this, 12, accentColor, 0));
        previewBubble.setVisibility(View.GONE);
        previewBubble.setMinWidth(dp(46));
        frame.addView(previewBubble, new FrameLayout.LayoutParams(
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
        button.setBackground(own(pillBgDrawable));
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

    private TextView makeTextKey(int id, float weight, int heightDp, float textSizeSp, Drawable bg) {
        TextView key = new TextView(this);
        key.setGravity(Gravity.CENTER);
        key.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        key.setTextColor(bg == enterBgDrawable ? 0xFF16130A : fgColor);
        key.setTypeface(NovaType.medium());
        Drawable keyOwn = own(bg);
        key.setBackground(keyOwn);
        normalBg.put(key, keyOwn);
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
        Drawable containerOwn = own(keyBgDrawable);
        container.setBackground(containerOwn);
        normalBg.put(container, containerOwn);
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

    private LinearLayout buildKeysPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);

        LinearLayout numbers = keyRow();
        for (int i = 0; i < 10; i++) {
            numKeys[i] = makeTextKey(ID_NUM + i, 1f, kh(42), 16, keyBgDrawable);
            numbers.addView(numKeys[i]);
        }
        panel.addView(numbers);

        LinearLayout row1 = keyRow();
        for (int i = 0; i < 10; i++) {
            r1Keys[i] = makeTextKey(ID_R1 + i, 1f, kh(54), 19, keyBgDrawable);
            row1.addView(r1Keys[i]);
        }
        panel.addView(row1);

        LinearLayout row2 = keyRow();
        row2.setPadding(dp(16), 0, dp(16), 0);
        for (int i = 0; i < 9; i++) {
            r2Keys[i] = makeTextKey(ID_R2 + i, 1f, kh(54), 19, keyBgDrawable);
            row2.addView(r2Keys[i]);
        }
        panel.addView(row2);

        LinearLayout row3 = keyRow();
        row3.addView(makeIconKey(ID_SHIFT, R.drawable.ic_keys_shift, 1.5f, kh(54)));
        for (int i = 0; i < 7; i++) {
            r3Keys[i] = makeTextKey(ID_R3 + i, 1f, kh(54), 19, keyBgDrawable);
            row3.addView(r3Keys[i]);
        }
        row3.addView(makeIconKey(ID_BACK, R.drawable.ic_keys_backspace, 1.5f, kh(54)));
        panel.addView(row3);

        LinearLayout bottom = keyRow();
        boolean extended = extendedLandscape();
        modeKey = makeTextKey(ID_MODE, extended ? 1.2f : 1.4f, kh(54), 14, keyBgDrawable);
        bottom.addView(modeKey);
        if (extended) {
            TextView commaKey = makeTextKey(ID_COMMA, 1.1f, kh(54), 16, keyBgDrawable);
            commaKey.setText(",");
            bottom.addView(commaKey);
        }
        TextView spaceKey = makeTextKey(ID_SPACE, extended ? 4.0f : 4.6f, kh(54), 13, keyBgDrawable);
        spaceKey.setText("English · Taglish");
        spaceKey.setTextColor(dimColor);
        bottom.addView(spaceKey);
        if (extended) {
            TextView periodKey = makeTextKey(ID_PERIOD, 1.1f, kh(54), 16, keyBgDrawable);
            periodKey.setText(".");
            bottom.addView(periodKey);
            TextView leftKey = makeTextKey(ID_LEFT, 1.1f, kh(54), 16, keyBgDrawable);
            leftKey.setText("\u2190");
            bottom.addView(leftKey);
            TextView rightKey = makeTextKey(ID_RIGHT, 1.1f, kh(54), 16, keyBgDrawable);
            rightKey.setText("\u2192");
            bottom.addView(rightKey);
        }
        enterKey = makeTextKey(ID_ENTER, extended ? 1.5f : 1.6f, kh(54), 13, enterBgDrawable);
        bottom.addView(enterKey);
        panel.addView(bottom);

        // Glide can also start in the gaps between keys: the panel owns the touch
        // stream from there and tracks letters as the finger slides over them.
        panel.setOnTouchListener((v, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN && currentPanel == PANEL_KEYS && !symbolsMode) {
                View hit = hitLetterKey(ev.getRawX(), ev.getRawY());
                char c = hit == null ? 0 : letterForKeyView(hit);
                if (c != 0) {
                    glidePath.setLength(0);
                    glidePath.append(c);
                    glidePrefixLen = composing.length();
                    glideFirstUpper = shiftState > 0;
                    glideFirstCommitted = false;
                    gliding = false;
                    glideLastKey = hit;
                    return true;
                }
            } else if (action == MotionEvent.ACTION_MOVE && glidePath.length() > 0) {
                glideMove(ev);
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (glidePath.length() > 0) {
                    glideEnd(action == MotionEvent.ACTION_UP);
                    return true;
                }
            }
            return false;
        });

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
            suggestionsArea.setVisibility(panel == PANEL_KEYS ? View.VISIBLE : View.INVISIBLE);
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
        TextView[][] rows = {numKeys, r1Keys, r2Keys, r3Keys};
        for (int row = 0; row < rows.length; row++) {
            for (TextView key : rows[row]) {
                if (key == null) continue;
                key.animate().cancel();
                key.setAlpha(0.25f);
                key.animate().alpha(1f).setStartDelay(row * 28L).setDuration(170L).start();
            }
        }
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
            if (shiftState != lastShiftShown) {
                lastShiftShown = shiftState;
                shiftIcon.animate().cancel();
                shiftIcon.setScaleX(0.7f);
                shiftIcon.setScaleY(0.7f);
                shiftIcon.animate().scaleX(1f).scaleY(1f).setDuration(220L)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
            }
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
                haptic();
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
        for (int i = 0; i < r1Keys.length; i++) if (r1Keys[i] == view) return ROW1.charAt(i);
        for (int i = 0; i < r2Keys.length; i++) if (r2Keys[i] == view) return ROW2.charAt(i);
        for (int i = 0; i < r3Keys.length; i++) if (r3Keys[i] == view) return ROW3.charAt(i);
        return 0;
    }

    private void glideMove(MotionEvent ev) {
        if (glidePath.length() == 0 || symbolsMode) return;
        View hit = hitLetterKey(ev.getRawX(), ev.getRawY());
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

    private View hitLetterKey(float rawX, float rawY) {
        View hit = hitInRow(r1Keys, rawX, rawY);
        if (hit == null) hit = hitInRow(r2Keys, rawX, rawY);
        if (hit == null) hit = hitInRow(r3Keys, rawX, rawY);
        return hit;
    }

    private View hitInRow(TextView[] keys, float rawX, float rawY) {
        int[] loc = new int[2];
        int tol = dp(5);
        for (TextView key : keys) {
            if (key == null) continue;
            key.getLocationOnScreen(loc);
            if (rawX >= loc[0] - tol && rawX <= loc[0] + key.getWidth() + tol
                    && rawY >= loc[1] - tol && rawY <= loc[1] + key.getHeight() + tol) {
                return key;
            }
        }
        return null;
    }

    /** Basic glide decode: best dictionary word the stroke path spells (LCS-ranked). */
    private void applyGlideDecode() {
        String decoded = decodeGlide(glidePath.toString());
        if (decoded == null) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        String cased = glideFirstUpper ? matchCase(decoded, "X") : decoded;
        String prefix = composing.substring(0, Math.min(glidePrefixLen, composing.length()));
        String newWord = prefix + cased;
        if (composingSupported) {
            composing.setLength(0);
            composing.append(newWord);
            ic.setComposingText(composing, 1);
        } else {
            // Only the stroke's first letter reached the editor; swap it for the word.
            if (glideFirstCommitted) ic.deleteSurroundingText(1, 0);
            ic.commitText(cased, 1);
            composing.setLength(0);
            composing.append(newWord);
        }
        updateSuggestions();
    }

    /**
     * Glide decode by spatial edit distance: align the traced letter path to each
     * candidate word, where substituting a neighbouring key costs less than a far
     * one. Real traces pick up neighbouring keys along the way; this tolerates them
     * while still rejecting strokes that spell nothing in the dictionary.
     */
    private String decodeGlide(String path) {
        StringBuilder collapsed = new StringBuilder();
        for (int i = 0; i < path.length(); i++) {
            if (i == 0 || path.charAt(i) != path.charAt(i - 1)) collapsed.append(path.charAt(i));
        }
        String c = collapsed.toString();
        if (c.length() < 2) return null;
        String best = null;
        double bestCost = Double.MAX_VALUE;
        int bestRank = Integer.MAX_VALUE;
        for (String w : dictWords) {
            if (w.charAt(0) != c.charAt(0)) continue;
            if (Math.abs(w.length() - c.length()) > 4) continue;
            double cost = spatialDistance(c, w);
            int rank = dictRank.get(w);
            if (cost < bestCost || (cost == bestCost && rank < bestRank)) {
                best = w;
                bestCost = cost;
                bestRank = rank;
            }
        }
        if (best == null) return null;
        return bestCost <= best.length() * 0.7 + 1.2 ? best : null;
    }

    private double[] letterPos(char ch) {
        int r1 = ROW1.indexOf(ch);
        if (r1 >= 0) return new double[]{r1, 0};
        int r2 = ROW2.indexOf(ch);
        if (r2 >= 0) return new double[]{r2 + 0.5, 1};
        int r3 = ROW3.indexOf(ch);
        if (r3 >= 0) return new double[]{r3 + 1.0, 2};
        return new double[]{0, 0};
    }

    private double spatialDistance(String path, String word) {
        int n = path.length();
        int m = word.length();
        double[][] dp = new double[n + 1][m + 1];
        for (int i = 1; i <= n; i++) dp[i][0] = i * 0.8;
        for (int j = 1; j <= m; j++) dp[0][j] = j * 0.8;
        for (int i = 1; i <= n; i++) {
            for (int j = 1; j <= m; j++) {
                char pc = path.charAt(i - 1);
                char wc = word.charAt(j - 1);
                double sub;
                if (pc == wc) {
                    sub = 0;
                } else {
                    double[] a = letterPos(pc);
                    double[] b = letterPos(wc);
                    double d = Math.hypot(a[0] - b[0], a[1] - b[1]);
                    sub = Math.min(1.0, d / 2.0);
                }
                dp[i][j] = Math.min(dp[i][j - 1] + 0.8,
                        Math.min(dp[i - 1][j] + 0.8, dp[i - 1][j - 1] + sub));
            }
        }
        return dp[n][m];
    }

    private void pressVisual(View v, boolean down) {
        Drawable normal = normalBg.get(v);
        if (normal != null) v.setBackground(down ? own(pressedBgDrawable) : normal);
        v.animate().cancel();
        v.animate().scaleX(down ? 0.93f : 1f).scaleY(down ? 0.93f : 1f)
                .setDuration(80L).start();
    }

    private void haptic() {
        try {
            Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vibrator != null) {
                vibrator.vibrate(VibrationEffect.createOneShot(12L, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (RuntimeException ignored) { }
    }

    private void onKeyDown(int id) {
        if (id == ID_BACK) {
            doBackspace();
            backspaceHeld = true;
            handler.postDelayed(backspaceRepeat, 380L);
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
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        int code = direction < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    private void commitLetter(char lower) {
        if (symbolsMode) return; // letter slots show symbols; handled below via labels
        char c = shiftState > 0 ? Character.toUpperCase(lower) : lower;
        composing.append(c);
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            if (composingSupported) {
                if (!ic.setComposingText(composing, 1)) {
                    // Some editors cannot compose (setComposingText fails): fall back
                    // to committing each letter directly so typing still lands.
                    composingSupported = false;
                    ic.commitText(String.valueOf(c), 1);
                }
            } else {
                ic.commitText(String.valueOf(c), 1);
            }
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

    private void commitSymbolSlot(String symbols, int index) {
        commitChar(symbols.charAt(index));
    }

    private void pressSpace() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (composing.length() > 0) {
            String word = composing.toString();
            String corrected = passwordField ? null : bestCorrection(word.toLowerCase(Locale.ROOT));
            String fixed = corrected != null ? matchCase(corrected, word) : word;
            if (composingSupported) {
                String out = fixed + " ";
                ic.commitText(out, 1);
                recordUndo(out);
            } else if (corrected != null && !corrected.equalsIgnoreCase(word)) {
                ic.deleteSurroundingText(word.length(), 0);
                ic.commitText(fixed + " ", 1);
                recordUndo(fixed + " ");
            } else {
                ic.commitText(" ", 1);
            }
            if (!passwordField) bumpLearned(fixed);
            composing.setLength(0);
            updateSuggestions();
        } else {
            ic.commitText(" ", 1);
        }
    }

    private void pressEnter() {
        finalizeComposing(false);
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        EditorInfo info = getCurrentInputEditorInfo();
        int action = info == null ? EditorInfo.IME_ACTION_UNSPECIFIED
                : (info.imeOptions & EditorInfo.IME_MASK_ACTION);
        if (action != EditorInfo.IME_ACTION_UNSPECIFIED && action != EditorInfo.IME_ACTION_NONE) {
            ic.performEditorAction(action);
        } else {
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
        }
    }

    private void doBackspace() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        haptic();
        if (composing.length() > 0) {
            composing.deleteCharAt(composing.length() - 1);
            if (composingSupported) {
                if (composing.length() == 0) {
                    ic.finishComposingText();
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
    }

    private void stopBackspaceRepeat() {
        backspaceHeld = false;
        handler.removeCallbacks(backspaceRepeat);
    }

    /** Ends the composing word (with auto-correct when adding a trailing space matters less). */
    private void finalizeComposing(boolean withSpace) {
        if (composing.length() == 0) return;
        InputConnection ic = getCurrentInputConnection();
        String word = composing.toString();
        String corrected = passwordField ? null : bestCorrection(word.toLowerCase(Locale.ROOT));
        String fixed = corrected != null ? matchCase(corrected, word) : word;
        if (ic != null) {
            if (composingSupported) {
                String out = withSpace ? fixed + " " : fixed;
                ic.commitText(out, 1);
                recordUndo(out);
            } else if (corrected != null && !corrected.equalsIgnoreCase(word)) {
                ic.deleteSurroundingText(word.length(), 0);
                ic.commitText(fixed, 1);
                recordUndo(fixed);
            }
            if (withSpace && !composingSupported) ic.commitText(" ", 1);
        }
        if (!passwordField) bumpLearned(fixed);
        composing.setLength(0);
        updateSuggestions();
    }

    private void commitAndRecord(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || TextUtils.isEmpty(text)) return;
        ic.commitText(text, 1);
        recordUndo(text);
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
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || undoStack.isEmpty()) {
            Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = undoStack.remove(undoStack.size() - 1);
        ic.deleteSurroundingText(text.length(), 0);
        redoStack.add(text);
        haptic();
    }

    private void redoAction() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || redoStack.isEmpty()) return;
        String text = redoStack.remove(redoStack.size() - 1);
        ic.commitText(text, 1);
        undoStack.add(text);
        haptic();
    }

    // ------------------------------------------------------------ suggestions

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private Map<String, Integer> learnedCounts() {
        Map<String, Integer> out = new HashMap<>();
        for (Map.Entry<String, ?> e : prefs().getAll().entrySet()) {
            if (e.getKey().startsWith("learn.") && e.getValue() instanceof Number) {
                out.put(e.getKey().substring(6), ((Number) e.getValue()).intValue());
            }
        }
        return out;
    }

    private void bumpLearned(String raw) {
        if (raw == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = Character.toLowerCase(raw.charAt(i));
            if ((c >= 'a' && c <= 'z') || c == '\'') sb.append(c);
        }
        String word = sb.toString().replaceAll("^'+|'+$", "");
        if (word.length() < 2 || word.length() > 20) return;
        Set<Character> distinct = new HashSet<>();
        for (int i = 0; i < word.length(); i++) distinct.add(word.charAt(i));
        if (distinct.size() == 1) return;
        SharedPreferences p = prefs();
        p.edit().putInt("learn." + word, p.getInt("learn." + word, 0) + 1).apply();
    }

    private int rankOf(String word, Map<String, Integer> learned) {
        Integer count = learned.get(word);
        if (count != null && count > 0) return -1000 - count;
        Integer rank = dictRank.get(word);
        return rank == null ? Integer.MAX_VALUE : rank;
    }

    private String bestCorrection(String word) {
        if (word == null || word.length() < 3 || dictSet.contains(word)) return null;
        for (int i = 0; i < word.length(); i++) {
            if (!Character.isLetter(word.charAt(i))) return null;
        }
        Map<String, Integer> learned = learnedCounts();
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

    private List<String> suggestionsFor(String rawWord) {
        List<String> out = new ArrayList<>();
        if (passwordField) return out;
        Map<String, Integer> learned = learnedCounts();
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
        String correction = bestCorrection(word);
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
        if (Character.isUpperCase(template.charAt(0))) {
            return Character.toUpperCase(suggestion.charAt(0)) + suggestion.substring(1);
        }
        return suggestion;
    }

    private void updateSuggestions() {
        if (suggestionSlots[0] == null) return;
        List<String> suggestions = passwordField ? new ArrayList<String>()
                : suggestionsFor(composing.toString());
        for (int i = 0; i < suggestionSlots.length; i++) {
            String text = i < suggestions.size()
                    ? matchCase(suggestions.get(i), composing.toString()) : "";
            boolean differs = !text.contentEquals(suggestionSlots[i].getText());
            suggestionSlots[i].setText(text);
            if (differs && !text.isEmpty()) {
                suggestionSlots[i].setAlpha(0f);
                suggestionSlots[i].animate().alpha(1f).setDuration(130L).start();
            }
        }
    }

    private void onSuggestionTap(int index) {
        if (index < 0 || index >= suggestionSlots.length) return;
        String text = suggestionSlots[index].getText().toString().trim();
        if (text.isEmpty()) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        String out = text + " ";
        if (!composingSupported && composing.length() > 0) {
            ic.deleteSurroundingText(composing.length(), 0);
        }
        ic.commitText(out, 1);
        recordUndo(out);
        if (!passwordField) bumpLearned(text);
        composing.setLength(0);
        updateSuggestions();
        haptic();
    }

    // ------------------------------------------------------------ preview bubble

    private String labelForKey(int id) {
        if (id >= ID_NUM && id < ID_NUM + 10) {
            return numKeys[id - ID_NUM] == null ? "" : numKeys[id - ID_NUM].getText().toString();
        }
        if (id >= ID_R1 && id < ID_R1 + 10) {
            return r1Keys[id - ID_R1] == null ? "" : r1Keys[id - ID_R1].getText().toString();
        }
        if (id >= ID_R2 && id < ID_R2 + 9) {
            return r2Keys[id - ID_R2] == null ? "" : r2Keys[id - ID_R2].getText().toString();
        }
        if (id >= ID_R3 && id < ID_R3 + 7) {
            return r3Keys[id - ID_R3] == null ? "" : r3Keys[id - ID_R3].getText().toString();
        }
        return "";
    }

    private void showPreview(View keyView, int id) {
        if (previewBubble == null || rootView == null) return;
        String label = labelForKey(id);
        if (TextUtils.isEmpty(label)) {
            hidePreview();
            return;
        }
        previewKey = keyView;
        previewBubble.setText(label);
        previewBubble.setVisibility(View.VISIBLE);
        previewBubble.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int[] keyLoc = new int[2];
        int[] rootLoc = new int[2];
        keyView.getLocationOnScreen(keyLoc);
        rootView.getLocationOnScreen(rootLoc);
        // Give the bubble an exact size and keep it fully inside the keyboard. Keys at the right
        // edge (p, l, m) used to push it past the edge, so FrameLayout squeezed it into a
        // narrow, oddly shaped box. Space, shift, delete, enter and ?123 show no bubble, which is
        // why only letter keys looked broken.
        int bubbleW = previewBubble.getMeasuredWidth();
        int bubbleH = previewBubble.getMeasuredHeight();
        int maxX = Math.max(0, rootView.getWidth() - bubbleW);
        int x = keyLoc[0] - rootLoc[0] + keyView.getWidth() / 2 - bubbleW / 2;
        int y = keyLoc[1] - rootLoc[1] - bubbleH - dp(8);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) previewBubble.getLayoutParams();
        lp.width = bubbleW;
        lp.height = bubbleH;
        lp.leftMargin = Math.min(Math.max(0, x), maxX);
        lp.topMargin = Math.max(0, y);
        lp.rightMargin = 0;
        lp.bottomMargin = 0;
        previewBubble.setLayoutParams(lp);
        previewBubble.animate().cancel();
        previewBubble.setAlpha(1f);
        previewBubble.setScaleX(0.7f);
        previewBubble.setScaleY(0.7f);
        previewBubble.animate().scaleX(1f).scaleY(1f).setDuration(90L).start();
    }

    private void hidePreview() {
        if (previewBubble != null && previewBubble.getVisibility() == View.VISIBLE) {
            previewBubble.animate().alpha(0f).setDuration(60L)
                    .withEndAction(() -> previewBubble.setVisibility(View.GONE)).start();
        }
        previewKey = null;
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
        if (passwordField) return;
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
            empty.setText("Clipboard is empty.\nCopy something, then tap the clipboard button.");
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
            item.setBackground(own(pillBgDrawable));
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
                Toast.makeText(this, "Removed", Toast.LENGTH_SHORT).show();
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
                emojiCatButtons[i].setBackground(i == emojiCat ? own(pillBgDrawable) : null);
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
        if (passwordField) {
            Toast.makeText(this, "Voice typing is off in password fields", Toast.LENGTH_SHORT).show();
            return;
        }
        if (listening) {
            stopListening(true);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
            try {
                Intent intent = new Intent(this, VoiceActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (RuntimeException e) {
                Toast.makeText(this, "Voice typing unavailable on this phone",
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }
        startListeningInternal();
    }

    private void startListeningInternal() {
        if (passwordField || listening) return;
        voiceLangs.clear();
        String deviceLang = Locale.getDefault().toLanguageTag();
        voiceLangs.add(deviceLang);
        if (!"fil-PH".equals(deviceLang)) voiceLangs.add("fil-PH");
        if (!"en-PH".equals(deviceLang)) voiceLangs.add("en-PH");
        voiceLangIndex = 0;
        startListeningWithLang();
    }

    private void startListeningWithLang() {
        try {
            if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(voiceListener);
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
        if (listening) {
            if (micPulse == null) {
                micPulse = ValueAnimator.ofFloat(1f, 0.45f);
                micPulse.setDuration(450L);
                micPulse.setRepeatMode(ValueAnimator.REVERSE);
                micPulse.setRepeatCount(ValueAnimator.INFINITE);
                micPulse.addUpdateListener(a -> {
                    if (btnMic != null) btnMic.setAlpha((Float) a.getAnimatedValue());
                });
            }
            if (!micPulse.isStarted()) micPulse.start();
        } else {
            if (micPulse != null) micPulse.cancel();
            btnMic.setAlpha(1f);
        }
    }

    // ------------------------------------------------------------ lifecycle

    private boolean isPasswordInput(EditorInfo info) {
        if (info == null) return false;
        int variation = info.inputType & EditorInfo.TYPE_MASK_VARIATION;
        return variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD;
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
        passwordField = isPasswordInput(attribute);
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        passwordField = isPasswordInput(info);
        composing.setLength(0);
        composingSupported = true;
        gliding = false;
        glidePath.setLength(0);
        symbolsMode = false;
        shiftState = 0;
        stopBackspaceRepeat();
        stopListening(true);
        handler.removeCallbacks(spaceLongPress);
        hidePreview();
        if (rootView == null || builtDark != systemDark()) {
            setInputView(onCreateInputView());
        }
        refreshKeyLabels();
        showPanel(PANEL_KEYS);
        updateEnterLabel(info);
        updateSuggestions();
        if (pendingVoiceText != null) {
            String text = pendingVoiceText;
            pendingVoiceText = null;
            commitAndRecord(text);
        }
        captureClipboard();
        if (rootView != null) {
            rootView.setAlpha(0f);
            rootView.setTranslationY(dp(24));
            rootView.animate().alpha(1f).translationY(0f).setDuration(260L).start();
        }
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        stopBackspaceRepeat();
        stopListening(true);
        handler.removeCallbacks(spaceLongPress);
        hidePreview();
        InputConnection ic = getCurrentInputConnection();
        if (ic != null && composing.length() > 0) ic.finishComposingText();
        composing.setLength(0);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (builtDark != systemDark()) rootView = null;
    }
}
