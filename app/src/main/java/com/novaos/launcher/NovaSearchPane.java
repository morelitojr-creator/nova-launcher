package com.novaos.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** NOVA Web: a Brave-inspired in-pane browser built around ONE WebView
 *  (inactive tabs are kept as saved state bundles only — no per-tab
 *  renderers, no tab screenshots — so RAM stays flat). Address bar is
 *  also search (DuckDuckGo lite suggestions + history), with per-site
 *  shields (ad/tracker blocking, cookies, JS, images), bookmarks,
 *  history, downloads, private tabs and a new-tab page with a live
 *  blocked-count privacy card. */
final class NovaSearchPane extends NovaToolPane {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final ExecutorService IMG_IO = Executors.newFixedThreadPool(2);
    private static final String PREFS = "nova_web";
    private static final int MAX_TABS = 8;

    private static final int SH_BLOCK = 1;
    private static final int SH_COOKIE3P = 2;
    private static final int SH_JS = 4;
    private static final int SH_IMAGES = 8;

    private static final String[] BLOCK_HOSTS = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "google-analytics.com", "googletagmanager.com", "adservice.google.com",
            "connect.facebook.net", "analytics.twitter.com", "scorecardresearch.com",
            "quantserve.com", "outbrain.com", "taboola.com", "criteo.com",
            "adsrvr.org", "amazon-adsystem.com", "ads.yahoo.com",
    };

    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/120.0 Safari/537.36";

    private static final class Tab {
        int id;
        String url = "";
        String title = "";
        Bundle state;
        Bitmap favicon;
        boolean privateTab;
        boolean desktop;
        int blockedSession;
    }

    private static final class SwitchView extends View {
        private boolean on;
        private float frac;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private android.animation.ValueAnimator animator;

        SwitchView(Context c) {
            super(c);
            knobPaint.setColor(0xFFFFFFFF);
            setClickable(true);
        }

        boolean isOn() {
            return on;
        }

        void setOn(boolean v) {
            setOn(v, false);
        }

        void setOn(boolean v, boolean animate) {
            on = v;
            if (animator != null) animator.cancel();
            if (animate && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                animator = android.animation.ValueAnimator.ofFloat(frac, v ? 1f : 0f);
                animator.setDuration(160L);
                animator.addUpdateListener(a -> {
                    frac = (float) a.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            } else {
                frac = v ? 1f : 0f;
                invalidate();
            }
        }

        private static int lerpColor(int a, int b, float f) {
            int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
            int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
            int r = (int) (ar + (br - ar) * f);
            int g = (int) (ag + (bg - ag) * f);
            int bl = (int) (ab + (bb - ab) * f);
            return 0xFF000000 | (r << 16) | (g << 8) | bl;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float h = getHeight();
            float w = getWidth();
            float r = h / 2f;
            trackPaint.setColor(lerpColor(0xFF3A3F46, NovaTheme.ACCENT, frac));
            canvas.drawRoundRect(0, 0, w, h, r, r, trackPaint);
            float kr = r - 3f * getResources().getDisplayMetrics().density;
            float cx = r + (w - 2f * r) * frac;
            canvas.drawCircle(cx, h / 2f, Math.max(0f, kr), knobPaint);
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView webView;
    private FrameLayout webStack;
    private ScrollView ntPage;
    private LinearLayout ntContent;
    private EditText urlInput;
    private TextView lockBtn;
    private TextView reloadBtn;
    private TextView starBtn;
    private ProgressBar progressBar;
    private LinearLayout suggestionsBox;
    private TextView backBtn;
    private TextView fwdBtn;
    private TextView tabsBadge;
    private LinearLayout findBar;
    private EditText findInput;
    private TextView findCount;

    private FrameLayout tabsSheet;
    private LinearLayout tabsGrid;
    private TextView tabsRegularBtn;
    private TextView tabsPrivateBtn;
    private boolean tabsPrivateMode;

    private FrameLayout shieldSheet;
    private TextView shieldHostView;
    private TextView shieldBlockedView;
    private SwitchView shieldMaster;
    private SwitchView swAds;
    private SwitchView swCookies;
    private SwitchView swJs;
    private SwitchView swImages;
    private LinearLayout shieldControlsBox;
    private LinearLayout shieldStatsBox;
    private TextView shieldBlockedTotal;
    private LinearLayout shieldEngineRow;

    private FrameLayout menuSheet;
    private LinearLayout menuBox;

    private FrameLayout listSheet;
    private TextView listTitle;
    private TextView listClearBtn;
    private LinearLayout listBox;

    private final List<Tab> tabs = new ArrayList<>();
    private int activeIndex;
    private int nextTabId = 1;
    private boolean webLoading;
    private boolean currentBlockAds = true;
    private String currentHost = "";
    private int blockedTotal;
    private String engine = "DuckDuckGo";
    private int defaultShieldMask = SH_BLOCK | SH_COOKIE3P | SH_JS | SH_IMAGES;
    private final Map<String, Integer> hostShield = new HashMap<>();
    private final List<String[]> bookmarks = new ArrayList<>(); // [title, url]
    private final List<String[]> history = new ArrayList<>();   // [time, title, url]
    private final Map<String, Bitmap> favIconCache =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) {
                            return size() > 40;
                        }
                    });
    private int suggGen;
    private final Runnable suggTask = this::doSuggestions;

    NovaSearchPane(Context context) {
        super(context);
        loadPrefs(context);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(10), dp(8), dp(10), dp(8));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // omnibox
        LinearLayout omni = row();
        omni.setGravity(Gravity.CENTER_VERTICAL);
        omni.setBackground(cell(24));
        omni.setPadding(dp(4), 0, dp(4), 0);
        lockBtn = text("\ud83d\udd0d", 15f, NovaTheme.DIM);
        lockBtn.setGravity(Gravity.CENTER);
        lockBtn.setContentDescription("Site information");
        omni.addView(lockBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        lockBtn.setOnClickListener(v -> openShield());
        urlInput = new EditText(context);
        urlInput.setSingleLine(true);
        urlInput.setHint("Search " + engine + " or type a URL");
        urlInput.setTextColor(NovaTheme.TEXT);
        urlInput.setHintTextColor(NovaTheme.DIM);
        urlInput.setTextSize(14.5f);
        urlInput.setPadding(dp(2), 0, dp(2), 0);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        omni.addView(urlInput, new LinearLayout.LayoutParams(0, -1, 1f));
        starBtn = text("\u2606", 18f, NovaTheme.DIM);
        starBtn.setGravity(Gravity.CENTER);
        starBtn.setContentDescription("Bookmark");
        starBtn.setVisibility(GONE);
        omni.addView(starBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        starBtn.setOnClickListener(v -> toggleBookmarkCurrent());
        reloadBtn = text("\u21bb", 19f, NovaTheme.TEXT);
        reloadBtn.setGravity(Gravity.CENTER);
        reloadBtn.setContentDescription("Reload");
        omni.addView(reloadBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        reloadBtn.setOnClickListener(v -> {
            if (webView == null) return;
            if (webLoading) {
                webView.stopLoading();
                webLoading = false;
                reloadBtn.setText("\u21bb");
                progressBar.setVisibility(INVISIBLE);
            } else if (activeTab() != null && !activeTab().url.isEmpty()) {
                webView.reload();
            }
        });
        LinearLayout.LayoutParams omniLp = matchWrap();
        omniLp.height = dp(48);
        root.addView(omni, omniLp);
        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                navigateInput();
                return true;
            }
            return false;
        });
        urlInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                lockBtn.setText("\ud83d\udd0d");
                urlInput.setSelection(urlInput.getText().length());
            } else {
                hideSuggestions();
                updateOmnibox();
            }
        });
        urlInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (!urlInput.hasFocus()) return;
                suggGen++;
                main.removeCallbacks(suggTask);
                main.postDelayed(suggTask, 250L);
            }
        });

        progressBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(ColorStateList.valueOf(NovaTheme.ACCENT));
        progressBar.setVisibility(INVISIBLE);
        LinearLayout.LayoutParams progLp = matchWrap();
        progLp.height = dp(3);
        progLp.topMargin = dp(4);
        root.addView(progressBar, progLp);
        buildEngineBar(root);

        suggestionsBox = new LinearLayout(context);
        suggestionsBox.setOrientation(LinearLayout.VERTICAL);
        suggestionsBox.setBackground(cell(16));
        suggestionsBox.setPadding(dp(6), dp(6), dp(6), dp(6));
        suggestionsBox.setVisibility(GONE);
        LinearLayout.LayoutParams suggLp = matchWrap();
        suggLp.topMargin = dp(6);
        root.addView(suggestionsBox, suggLp);

        webStack = new FrameLayout(context);
        LinearLayout.LayoutParams stackLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        stackLp.topMargin = dp(6);
        root.addView(webStack, stackLp);
        ensureWebView();

        ntPage = new ScrollView(context);
        ntContent = new LinearLayout(context);
        ntContent.setOrientation(LinearLayout.VERTICAL);
        ntContent.setPadding(dp(4), dp(10), dp(4), dp(16));
        ((ScrollView) ntPage).addView(ntContent, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ntPage.setVisibility(GONE);
        webStack.addView(ntPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // find bar
        findBar = new LinearLayout(context);
        findBar.setOrientation(LinearLayout.HORIZONTAL);
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        findBar.setBackground(cell(16));
        findBar.setPadding(dp(8), dp(4), dp(4), dp(4));
        findBar.setVisibility(GONE);
        EditText fi = new EditText(context);
        fi.setSingleLine(true);
        fi.setHint("Find in page");
        fi.setTextColor(NovaTheme.TEXT);
        fi.setHintTextColor(NovaTheme.DIM);
        fi.setTextSize(14f);
        fi.setBackground(null);
        findInput = fi;
        findBar.addView(fi, new LinearLayout.LayoutParams(0, -1, 1f));
        findCount = text("0/0", 12f, NovaTheme.DIM);
        findCount.setGravity(Gravity.CENTER);
        findBar.addView(findCount, new LinearLayout.LayoutParams(dp(52), -1));
        TextView findPrev = text("\u25b2", 13f, NovaTheme.TEXT);
        findPrev.setGravity(Gravity.CENTER);
        findPrev.setContentDescription("Previous match");
        findBar.addView(findPrev, new LinearLayout.LayoutParams(dp(38), -1));
        findPrev.setOnClickListener(v -> {
            if (webView != null) webView.findNext(false);
        });
        TextView findNextBtn = text("\u25bc", 13f, NovaTheme.TEXT);
        findNextBtn.setGravity(Gravity.CENTER);
        findNextBtn.setContentDescription("Next match");
        findBar.addView(findNextBtn, new LinearLayout.LayoutParams(dp(38), -1));
        findNextBtn.setOnClickListener(v -> {
            if (webView != null) webView.findNext(true);
        });
        TextView findClose = text("\u2715", 14f, NovaTheme.DIM);
        findClose.setGravity(Gravity.CENTER);
        findClose.setContentDescription("Close find");
        findBar.addView(findClose, new LinearLayout.LayoutParams(dp(38), -1));
        findClose.setOnClickListener(v -> hideFindBar());
        LinearLayout.LayoutParams findLp = matchWrap();
        findLp.height = dp(46);
        findLp.topMargin = dp(6);
        root.addView(findBar, findLp);
        findInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (webView == null) return;
                String q = s.toString();
                if (q.isEmpty()) {
                    webView.clearMatches();
                    findCount.setText("0/0");
                } else {
                    webView.findAllAsync(q);
                }
            }
        });

        // bottom toolbar (Brave layout)
        LinearLayout toolbar = row();
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setBackground(cell(18));
        toolbar.setPadding(dp(6), 0, dp(6), 0);
        LinearLayout.LayoutParams toolbarLp = matchWrap();
        toolbarLp.height = dp(54);
        toolbarLp.topMargin = dp(6);
        root.addView(toolbar, toolbarLp);
        backBtn = toolbarBtn(toolbar, "\u25c0", "Back", v -> {
            if (webView != null && webView.canGoBack()) webView.goBack();
        });
        fwdBtn = toolbarBtn(toolbar, "\u25b6", "Forward", v -> {
            if (webView != null && webView.canGoForward()) webView.goForward();
        });
        toolbarBtn(toolbar, "\u2302", "Home", v -> goNewTabPage());
        TextView bookmarksBtn = toolbarBtn(toolbar, "\u2691", "Bookmarks",
                v -> openListSheet("bookmarks"));
        FrameLayout tabsCell = new FrameLayout(context);
        TextView tabsGlyph = text("\u25a6", 19f, NovaTheme.TEXT);
        tabsGlyph.setGravity(Gravity.CENTER);
        tabsGlyph.setContentDescription("Tabs");
        tabsCell.addView(tabsGlyph, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tabsBadge = text("", 9f, NovaTheme.BG);
        tabsBadge.setTypeface(NovaType.strong());
        tabsBadge.setGravity(Gravity.CENTER);
        tabsBadge.setBackground(accent(9));
        tabsBadge.setMinWidth(dp(17));
        tabsBadge.setPadding(dp(3), 0, dp(3), 0);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(17), Gravity.TOP | Gravity.END);
        badgeLp.topMargin = dp(5);
        badgeLp.rightMargin = dp(6);
        tabsCell.addView(tabsBadge, badgeLp);
        tabsCell.setClickable(true);
        tabsCell.setOnClickListener(v -> openTabsSheet());
        toolbar.addView(tabsCell, new LinearLayout.LayoutParams(0, -1, 1f));
        TextView menuBtn = toolbarBtn(toolbar, "\u22ee", "Menu", v -> openMenuSheet());

        buildTabsSheet();
        buildShieldSheet();
        buildMenuSheet();
        buildListSheet();

        // initial tab is applied after prefs load in switchTabInitial()
        switchTab(Math.min(activeIndex, tabs.size() - 1));
    }

    private TextView toolbarBtn(LinearLayout parent, String glyph, String desc,
                                View.OnClickListener listener) {
        TextView b = text(glyph, 19f, NovaTheme.TEXT);
        b.setGravity(Gravity.CENTER);
        b.setContentDescription(desc);
        b.setOnClickListener(listener);
        parent.addView(b, new LinearLayout.LayoutParams(0, -1, 1f));
        return b;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    // ---------- prefs / store ----------

    private SharedPreferences prefs() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String enc(String v) {
        try {
            return java.net.URLEncoder.encode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return v == null ? "" : v;
        }
    }

    private static String dec(String v) {
        try {
            return URLDecoder.decode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return v == null ? "" : v;
        }
    }

    private void loadPrefs(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        blockedTotal = p.getInt("blocked_total", 0);
        engine = p.getString("engine", "DuckDuckGo");
        if (engineBase(engine) == null) engine = "DuckDuckGo";
        deepEnabled = p.getBoolean("deep", true);
        autoTranslate = p.getBoolean("translate", false);
        translateLang = p.getString("translate_lang", "en");
        if (translateName(translateLang) == null) translateLang = "en";
        defaultShieldMask = p.getInt("shield_default_mask", SH_BLOCK | SH_COOKIE3P | SH_JS | SH_IMAGES);
        String hosts = p.getString("shield_hosts", "");
        if (!hosts.isEmpty()) {
            for (String line : hosts.split("\n")) {
                int cut = line.indexOf('|');
                if (cut <= 0) continue;
                try {
                    hostShield.put(line.substring(0, cut),
                            Integer.parseInt(line.substring(cut + 1)));
                } catch (RuntimeException ignored) { }
            }
        }
        String bm = p.getString("bookmarks_data", "");
        if (!bm.isEmpty()) {
            for (String line : bm.split("\n")) {
                String[] parts = line.split("\t", -1);
                if (parts.length == 2) bookmarks.add(new String[]{dec(parts[0]), dec(parts[1])});
            }
        }
        String hist = p.getString("history_data", "");
        if (!hist.isEmpty()) {
            for (String line : hist.split("\n")) {
                String[] parts = line.split("\t", -1);
                if (parts.length == 3) {
                    history.add(new String[]{parts[0], dec(parts[1]), dec(parts[2])});
                }
            }
        }
        String tabsData = p.getString("tabs_data", "");
        if (!tabsData.isEmpty()) {
            for (String line : tabsData.split("\n")) {
                String[] parts = line.split("\t", -1);
                if (parts.length < 5) continue;
                Tab t = new Tab();
                try {
                    t.id = Integer.parseInt(parts[0]);
                    t.privateTab = "1".equals(parts[1]);
                    t.desktop = "1".equals(parts[2]);
                    t.url = dec(parts[3]);
                    t.title = dec(parts[4]);
                } catch (RuntimeException e) {
                    continue;
                }
                tabs.add(t);
                nextTabId = Math.max(nextTabId, t.id + 1);
            }
        }
        int savedActiveId = p.getInt("active_tab_id", -1);
        activeIndex = 0;
        if (savedActiveId >= 0) {
            for (int i = 0; i < tabs.size(); i++) {
                if (tabs.get(i).id == savedActiveId) activeIndex = i;
            }
        } else {
            activeIndex = p.getInt("active_tab", 0);
        }
        if (tabs.isEmpty()) {
            Tab t = new Tab();
            t.id = nextTabId++;
            tabs.add(t);
            activeIndex = 0;
        }
        if (activeIndex < 0 || activeIndex >= tabs.size()) activeIndex = 0;
    }

    private void saveTabsPrefs() {
        List<String> lines = new ArrayList<>();
        for (Tab t : tabs) {
            if (t.privateTab) continue; // private tabs are session-only
            lines.add(t.id + "\t" + (t.privateTab ? "1" : "0") + "\t"
                    + (t.desktop ? "1" : "0") + "\t" + enc(t.url == null ? "" : t.url)
                    + "\t" + enc(t.title == null ? "" : t.title));
        }
        Tab active = activeTab();
        prefs().edit()
                .putString("tabs_data", String.join("\n", lines))
                .putInt("active_tab", activeIndex)
                .putInt("active_tab_id", active == null ? -1 : active.id)
                .putInt("next_tab_id", nextTabId)
                .apply();
    }

    private void saveBlockedTotal() {
        prefs().edit().putInt("blocked_total", blockedTotal).apply();
    }

    private void saveShieldHosts() {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, Integer> e : hostShield.entrySet()) {
            lines.add(e.getKey() + "|" + e.getValue());
        }
        prefs().edit()
                .putString("shield_hosts", String.join("\n", lines))
                .putInt("shield_default_mask", defaultShieldMask)
                .apply();
    }

    private void saveBookmarks() {
        List<String> lines = new ArrayList<>();
        for (String[] b : bookmarks) lines.add(enc(b[0]) + "\t" + enc(b[1]));
        prefs().edit().putString("bookmarks_data", String.join("\n", lines)).apply();
    }

    private void saveHistory() {
        List<String> lines = new ArrayList<>();
        for (String[] h : history) lines.add(h[0] + "\t" + enc(h[1]) + "\t" + enc(h[2]));
        prefs().edit().putString("history_data", String.join("\n", lines)).apply();
    }

    // ---------- webview ----------

    private void ensureWebView() {
        if (webView != null) return;
        webView = new WebView(context);
        webView.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        ws.setLoadsImagesAutomatically(true);
        webView.setWebViewClient(new BrowserClient());
        webView.setWebChromeClient(new BrowserChrome());
        webView.setFindListener((activeMatch, matches, done) -> {
            findCount.setText(matches == 0 ? "0/0" : (activeMatch + 1) + "/" + matches);
        });
        webView.setDownloadListener(
                (url, ua, contentDisposition, mimeType, contentLength) ->
                        startDownload(url, ua, contentDisposition, mimeType));
        webStack.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private final class BrowserClient extends WebViewClient {
        @Override
        public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            Tab t = activeTab();
            if (t != null) t.url = url;
            webLoading = true;
            applyShieldFor(url);
            updateOmnibox();
            reloadBtn.setText("\u2715");
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            webLoading = false;
            Tab t = activeTab();
            if (t != null) {
                t.url = url;
                String title = view.getTitle();
                if (title != null && !title.isEmpty()) t.title = title;
                if (!t.privateTab && (url.startsWith("http://") || url.startsWith("https://"))) {
                    recordHistory(url, t.title);
                }
            }
            reloadBtn.setText("\u21bb");
            progressBar.setVisibility(INVISIBLE);
            updateOmnibox();
            updateToolbar();
            saveTabsPrefs();
            deepCheck(url);
            injectTranslate(url);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request,
                                    android.webkit.WebResourceError error) {
            super.onReceivedError(view, request, error);
            if (request != null && request.isForMainFrame()) {
                webLoading = false;
                reloadBtn.setText("\u21bb");
                progressBar.setVisibility(INVISIBLE);
                if (deepActive && lastQuery != null && request.getUrl() != null) {
                    String on = engineOfUrl(request.getUrl().toString());
                    final String cur = deepCurrent;
                    if (on != null && on.equals(cur)) {
                        main.post(() -> {
                            if (deepActive && cur.equals(deepCurrent)) deepNext();
                        });
                    }
                }
            }
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view,
                                                          WebResourceRequest request) {
            if (!currentBlockAds || request == null || request.getUrl() == null) return null;
            String host = hostOf(request.getUrl().toString());
            if (host == null || host.isEmpty()) return null;
            for (String bad : BLOCK_HOSTS) {
                if (host.equals(bad) || host.endsWith("." + bad)) {
                    synchronized (NovaSearchPane.this) {
                        blockedTotal++;
                        Tab t = activeTab();
                        if (t != null) t.blockedSession++;
                        if (blockedTotal % 25 == 0) saveBlockedTotal();
                    }
                    return new WebResourceResponse("text/plain", "UTF-8",
                            new ByteArrayInputStream(new byte[0]));
                }
            }
            return null;
        }
    }

    private final class BrowserChrome extends WebChromeClient {
        @Override
        public void onReceivedTitle(WebView view, String title) {
            super.onReceivedTitle(view, title);
            Tab t = activeTab();
            if (t != null && title != null && !title.isEmpty()) t.title = title;
        }

        @Override
        public void onReceivedIcon(WebView view, Bitmap icon) {
            super.onReceivedIcon(view, icon);
            if (icon == null) return;
            Bitmap small;
            try {
                small = Bitmap.createScaledBitmap(icon, 48, 48, true);
            } catch (RuntimeException e) {
                return;
            }
            Tab t = activeTab();
            if (t != null) {
                t.favicon = small;
                String h = hostOf(t.url == null ? "" : t.url);
                if (h != null && !h.isEmpty()) favIconCache.put(h, small);
            }
            if (tabsSheet != null && tabsSheet.getVisibility() == VISIBLE) rebuildTabsGrid();
            if (ntPage != null && ntPage.getVisibility() == VISIBLE) rebuildNtp();
        }

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            super.onProgressChanged(view, newProgress);
            progressBar.setProgress(newProgress);
            progressBar.setVisibility(newProgress >= 100 ? INVISIBLE : VISIBLE);
        }
    }

    // ---------- tabs ----------

    private Tab activeTab() {
        return activeIndex >= 0 && activeIndex < tabs.size() ? tabs.get(activeIndex) : null;
    }

    private void saveCurrentTabState() {
        Tab cur = activeTab();
        if (cur == null || webView == null) return;
        if (ntPage.getVisibility() == VISIBLE) return;
        try {
            Bundle b = new Bundle();
            webView.saveState(b);
            cur.state = b;
            String u = webView.getUrl();
            if (u != null) cur.url = u;
            String ti = webView.getTitle();
            if (ti != null && !ti.isEmpty()) cur.title = ti;
        } catch (RuntimeException ignored) { }
    }

    private void switchTab(int idx) {
        if (idx < 0 || idx >= tabs.size()) return;
        if (idx != activeIndex && webView != null) {
            webView.onPause();
            saveCurrentTabState();
        }
        activeIndex = idx;
        Tab t = tabs.get(idx);
        applyTabSettings(t);
        hideFindBar();
        hideSuggestions();
        if (t.url == null || t.url.isEmpty()) {
            showNtp();
        } else {
            showWeb();
            webView.stopLoading();
            if (t.state != null) {
                try {
                    webView.restoreState(t.state);
                } catch (RuntimeException e) {
                    webView.loadUrl(t.url);
                }
            } else {
                webView.loadUrl(t.url);
            }
            webView.onResume();
        }
        updateOmnibox();
        updateToolbar();
        updateTabsBadge();
        saveTabsPrefs();
    }

    private void newTab(boolean privateTab, String url) {
        if (tabs.size() >= MAX_TABS) {
            toast("Tab limit reached");
            return;
        }
        Tab t = new Tab();
        t.id = nextTabId++;
        t.privateTab = privateTab;
        if (url != null && !url.isEmpty()) t.url = url;
        tabs.add(t);
        switchTab(tabs.size() - 1);
    }

    private void closeTab(int idx) {
        if (idx < 0 || idx >= tabs.size()) return;
        Tab t = tabs.get(idx);
        boolean wasActive = idx == activeIndex;
        boolean wasLastPrivate = false;
        if (t.privateTab) {
            boolean anyOtherPrivate = false;
            for (int i = 0; i < tabs.size(); i++) {
                if (i != idx && tabs.get(i).privateTab) anyOtherPrivate = true;
            }
            wasLastPrivate = !anyOtherPrivate;
        }
        tabs.remove(idx);
        if (wasActive) {
            if (webView != null) webView.stopLoading();
            if (tabs.isEmpty()) {
                Tab nt = new Tab();
                nt.id = nextTabId++;
                nt.privateTab = t.privateTab;
                tabs.add(nt);
                activeIndex = 0;
            } else {
                activeIndex = Math.min(idx, tabs.size() - 1);
            }
            Tab now = activeTab();
            applyTabSettings(now);
            if (now.url == null || now.url.isEmpty()) {
                showNtp();
            } else {
                showWeb();
                webView.stopLoading();
                if (now.state != null) {
                    try {
                        webView.restoreState(now.state);
                    } catch (RuntimeException e) {
                        webView.loadUrl(now.url);
                    }
                } else {
                    webView.loadUrl(now.url);
                }
                webView.onResume();
            }
        } else if (idx < activeIndex) {
            activeIndex--;
        }
        if (wasLastPrivate) clearPrivateData();
        if (tabsSheet != null && tabsSheet.getVisibility() == VISIBLE) rebuildTabsGrid();
        updateOmnibox();
        updateToolbar();
        updateTabsBadge();
        saveTabsPrefs();
    }

    private void clearPrivateData() {
        try {
            CookieManager.getInstance().removeAllCookies(null);
        } catch (RuntimeException ignored) { }
        if (webView != null) {
            try {
                webView.clearCache(true);
            } catch (RuntimeException ignored) { }
        }
    }

    private void showWeb() {
        ntPage.setVisibility(GONE);
        webView.setVisibility(VISIBLE);
    }

    private void showNtp() {
        if (webView != null) webView.onPause();
        webView.setVisibility(GONE);
        rebuildNtp();
        ntPage.setVisibility(VISIBLE);
    }

    private void goNewTabPage() {
        saveCurrentTabState();
        Tab t = activeTab();
        if (t != null) {
            t.url = "";
            t.title = "";
            t.state = null;
        }
        if (webView != null) webView.stopLoading();
        hideFindBar();
        showNtp();
        updateOmnibox();
        updateToolbar();
    }

    private void applyTabSettings(Tab t) {
        if (webView == null || t == null) return;
        WebSettings ws = webView.getSettings();
        if (t.desktop) {
            ws.setUserAgentString(DESKTOP_UA);
            ws.setUseWideViewPort(true);
            ws.setLoadWithOverviewMode(true);
        } else {
            ws.setUserAgentString(null);
            ws.setUseWideViewPort(false);
            ws.setLoadWithOverviewMode(false);
        }
        applyShieldFor(t.url == null ? "" : t.url);
    }

    // ---------- navigation ----------

    private void navigateInput() {
        String text = urlInput.getText().toString().trim();
        hideSuggestions();
        if (text.isEmpty()) return;
        loadInActiveTab(resolveInput(text));
        urlInput.clearFocus();
        hideIme();
    }

    private String resolveInput(String text) {
        if (text.contains("://")) {
            lastQuery = null;
            deepActive = false;
            return text;
        }
        boolean looksHost = !text.contains(" ") && text.contains(".")
                && !text.startsWith(".") && !text.endsWith(".");
        if (looksHost) {
            lastQuery = null;
            deepActive = false;
            return "https://" + text;
        }
        lastQuery = text;
        deepTried.clear();
        deepTried.add(engine);
        deepCurrent = engine;
        deepActive = deepEnabled;
        deepGen++;
        return searchUrl(text);
    }

    private String searchUrl(String query) {
        return urlFor(engine, query);
    }

    // ---------- auto translate ----------

    /** code -> label for the target language. */
    private static final String[][] TR_LANGS = {
        {"en", "English"}, {"tl", "Filipino"}, {"ja", "Japanese"}, {"zh-CN", "Chinese"},
        {"ko", "Korean"}, {"es", "Spanish"}, {"fr", "French"}, {"ar", "Arabic"},
    };
    private boolean autoTranslate;
    private String translateLang = "en";
    private LinearLayout translateLangRow;

    private static String translateName(String code) {
        for (String[] l : TR_LANGS) if (l[0].equals(code)) return l[1];
        return null;
    }

    private void setAutoTranslate(boolean on) {
        autoTranslate = on;
        prefs().edit().putBoolean("translate", on).apply();
        if (webView == null) return;
        Tab t = activeTab();
        String url = t == null ? null : t.url;
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return;
        if (on) {
            injectTranslate(url);
        } else {
            // Drop the translate cookie everywhere it was set, then show the original page.
            webView.evaluateJavascript("(function(){var h=location.hostname.split('.');"
                    + "var x='; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';"
                    + "document.cookie='googtrans='+x;"
                    + "for(var i=0;i<h.length-1;i++){document.cookie='googtrans='+x+'; domain='"
                    + "+h.slice(i).join('.');document.cookie='googtrans='+x+'; domain=.'"
                    + "+h.slice(i).join('.');}})()", v -> {
                if (webView != null) webView.reload();
            });
        }
    }

    /**
     * Runs Google's page-translate widget on the loaded page. The googtrans cookie makes it
     * translate on its own; pages already in the target language are left alone.
     */
    private void injectTranslate(String url) {
        if (!autoTranslate || webView == null || url == null) return;
        if (!(url.startsWith("http://") || url.startsWith("https://"))) return;
        String tl = translateLang;
        String js = "(function(){var tl='" + tl + "';"
                + "var l=((document.documentElement&&document.documentElement.lang)||'')"
                + ".toLowerCase().split('-')[0];"
                + "if(l&&l===tl.toLowerCase().split('-')[0])return;"
                + "if(window.__novaTr)return;window.__novaTr=1;"
                + "var v='/auto/'+tl;"
                + "document.cookie='googtrans='+v+'; path=/';"
                + "document.cookie='googtrans='+v+'; path=/; domain='+location.hostname;"
                + "window.googleTranslateElementInit=function(){"
                + "new google.translate.TranslateElement({pageLanguage:'auto',"
                + "includedLanguages:tl,autoDisplay:false},'nova_tr_el');};"
                + "var d=document.createElement('div');d.id='nova_tr_el';"
                + "d.style.display='none';(document.body||document.documentElement).appendChild(d);"
                + "var s=document.createElement('script');"
                + "s.src='https://translate.google.com/translate_a/element.js"
                + "?cb=googleTranslateElementInit';"
                + "(document.body||document.documentElement).appendChild(s);})()";
        webView.evaluateJavascript(js, null);
    }

    // ---------- deep search ----------

    /** name -> search URL prefix; the query is appended URL-encoded. */
    private static final String[][] ENGINES = {
        {"DuckDuckGo", "https://lite.duckduckgo.com/lite/?q="},
        {"Brave Search", "https://search.brave.com/search?q="},
        {"Bing", "https://www.bing.com/search?q="},
        {"Google", "https://www.google.com/search?q="},
        {"Google Japan", "https://www.google.co.jp/search?hl=ja&gl=jp&q="},
        {"Yahoo Japan", "https://search.yahoo.co.jp/search?p="},
        {"Yandex", "https://yandex.com/search/?text="},
        {"Mojeek", "https://www.mojeek.com/search?q="},
        {"Startpage", "https://www.startpage.com/do/search?q="},
        {"Marginalia", "https://search.marginalia.nu/search?query="},
        {"Baidu", "https://www.baidu.com/s?wd="},
        {"Naver", "https://search.naver.com/search.naver?query="},
        {"Archive.org", "https://archive.org/search?query="},
    };
    /** Order tried when an engine returns nothing, errors out or shows a captcha. */
    private static final String[] DEEP_CHAIN = {
        "DuckDuckGo", "Brave Search", "Bing", "Google", "Google Japan", "Yahoo Japan",
        "Yandex", "Mojeek", "Startpage", "Marginalia", "Baidu", "Naver", "Archive.org",
    };
    private static final String DEEP_EMPTY_JS =
            "(function(){var t=((document.body&&document.body.innerText)||'').toLowerCase();"
            + "if(t.length<40)return true;if(t.length>2500)return false;"
            + "var p=['no results','did not match any documents','no results found','there are no results','not match any','no pages found','0 results','\u898b\u3064\u304b\u308a\u307e\u305b\u3093\u3067\u3057\u305f','\u043d\u0438\u0447\u0435\u0433\u043e \u043d\u0435 \u043d\u0430\u0448\u043b\u043e\u0441\u044c','\u043d\u0438\u0447\u0435\u0433\u043e \u043d\u0435 \u043d\u0430\u0439\u0434\u0435\u043d\u043e','\u6ca1\u6709\u627e\u5230','\u627e\u4e0d\u5230\u548c\u60a8\u7684\u67e5\u8be2','\uac80\uc0c9\uacb0\uacfc\uac00 \uc5c6\uc2b5\ub2c8\ub2e4'];for(var i=0;i<p.length;i++){if(t.indexOf(p[i])>=0)return true;}"
            + "return false;})()";

    private boolean deepEnabled = true;
    private boolean deepActive;
    private String lastQuery;
    private String deepCurrent;
    private int deepGen;
    private final java.util.HashSet<String> deepTried = new java.util.HashSet<>();
    private HorizontalScrollView engineBar;
    private LinearLayout engineBarRow;

    private static String engineBase(String name) {
        for (String[] e : ENGINES) if (e[0].equals(name)) return e[1];
        return null;
    }

    private String urlFor(String name, String query) {
        String base = engineBase(name);
        if (base == null) base = engineBase("DuckDuckGo");
        return base + enc(query);
    }

    /** Which engine's results page this URL is, or null. */
    private static String engineOfUrl(String url) {
        if (url == null) return null;
        for (String[] e : ENGINES) {
            int cut = e[1].indexOf('?');
            if (cut > 0 && url.startsWith(e[1].substring(0, cut))) return e[0];
        }
        return null;
    }

    private void buildEngineBar(LinearLayout root) {
        engineBar = new HorizontalScrollView(context);
        engineBar.setHorizontalScrollBarEnabled(false);
        engineBar.setVisibility(GONE);
        engineBarRow = row();
        engineBar.addView(engineBarRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        boolean first = true;
        for (String[] e : ENGINES) {
            final String name = e[0];
            TextView chip = deskButton(name, false);
            chip.setTag(name);
            chip.setBackground(cell(16));
            chip.setOnClickListener(v -> searchOn(name));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            if (!first) lp.leftMargin = dp(6);
            first = false;
            engineBarRow.addView(chip, lp);
        }
        LinearLayout.LayoutParams barLp = matchWrap();
        barLp.topMargin = dp(6);
        root.addView(engineBar, barLp);
    }

    private void updateEngineBar() {
        if (engineBar == null) return;
        Tab t = activeTab();
        String on = engineOfUrl(t == null ? null : t.url);
        boolean show = lastQuery != null && (on != null || (deepActive && deepCurrent != null));
        engineBar.setVisibility(show ? VISIBLE : GONE);
        if (!show) return;
        String sel = on != null ? on : deepCurrent;
        for (int i = 0; i < engineBarRow.getChildCount(); i++) {
            View ch = engineBarRow.getChildAt(i);
            if (!(ch instanceof TextView)) continue;
            boolean sameEngine = ch.getTag() != null && ch.getTag().equals(sel);
            ((TextView) ch).setBackground(sameEngine ? accent(16) : cell(16));
            ((TextView) ch).setTextColor(sameEngine ? NovaTheme.BG : NovaTheme.TEXT);
        }
    }

    /** Manual pick: run the same query on this engine and stop auto-fallback. */
    private void searchOn(String name) {
        if (lastQuery == null) return;
        deepActive = false;
        deepCurrent = name;
        deepGen++;
        loadInActiveTab(urlFor(name, lastQuery));
    }

    /** Called when a page finishes: if the engine we asked came back empty, try the next one. */
    private void deepCheck(final String url) {
        if (!deepActive || lastQuery == null || deepCurrent == null) return;
        String on = engineOfUrl(url);
        if (on == null) {
            String u = url == null ? "" : url.toLowerCase(Locale.ROOT);
            if (u.contains("captcha") || u.contains("/sorry/")) deepNext();
            return;
        }
        if (!on.equals(deepCurrent)) return;
        final int gen = deepGen;
        final String cur = deepCurrent;
        main.postDelayed(() -> {
            if (gen != deepGen || !deepActive || !cur.equals(deepCurrent) || webView == null) return;
            webView.evaluateJavascript(DEEP_EMPTY_JS, value -> {
                if (gen != deepGen || !deepActive || !cur.equals(deepCurrent)) return;
                if ("true".equals(value)) deepNext();
                else deepActive = false;
            });
        }, 700L);
    }

    private void deepNext() {
        if (lastQuery == null) {
            deepActive = false;
            return;
        }
        for (String name : DEEP_CHAIN) {
            if (deepTried.contains(name)) continue;
            deepTried.add(name);
            deepCurrent = name;
            loadInActiveTab(urlFor(name, lastQuery));
            return;
        }
        deepActive = false;
        updateEngineBar();
    }

    private void loadInActiveTab(String url) {
        Tab t = activeTab();
        if (t == null || url == null || url.isEmpty()) return;
        t.url = url;
        t.state = null;
        showWeb();
        applyShieldFor(url);
        webView.stopLoading();
        webView.loadUrl(url);
        webView.onResume();
        updateOmnibox();
    }

    private void hideIme() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) context
                            .getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && getWindowToken() != null) {
                imm.hideSoftInputFromWindow(getWindowToken(), 0);
            }
        } catch (RuntimeException ignored) { }
    }

    private void updateOmnibox() {
        updateEngineBar();
        Tab t = activeTab();
        if (t == null) return;
        String u = t.url == null ? "" : t.url;
        if (!urlInput.hasFocus()) {
            String shown = u;
            if (shown.startsWith("https://")) shown = shown.substring(8);
            else if (shown.startsWith("http://")) shown = shown.substring(7);
            if (!shown.equals(urlInput.getText().toString())) {
                urlInput.setText(shown);
            }
        }
        if (u.isEmpty()) {
            lockBtn.setText("\ud83d\udd0d");
        } else if (u.startsWith("https://")) {
            lockBtn.setText("\ud83d\udd12");
        } else if (u.startsWith("http://")) {
            lockBtn.setText("\u26a0");
        } else {
            lockBtn.setText("\ud83d\udd0d");
        }
        starBtn.setVisibility(u.isEmpty() ? GONE : VISIBLE);
        boolean marked = isBookmarked(u);
        starBtn.setText(marked ? "\u2605" : "\u2606");
        starBtn.setTextColor(marked ? NovaTheme.ACCENT : NovaTheme.DIM);
        if (!webLoading) reloadBtn.setText("\u21bb");
    }

    private void updateToolbar() {
        if (webView == null) return;
        boolean back = false;
        boolean fwd = false;
        try {
            back = webView.canGoBack();
            fwd = webView.canGoForward();
        } catch (RuntimeException ignored) { }
        backBtn.setAlpha(back ? 1f : 0.35f);
        fwdBtn.setAlpha(fwd ? 1f : 0.35f);
        updateTabsBadge();
    }

    private void updateTabsBadge() {
        if (tabsBadge == null) return;
        tabsBadge.setText(String.valueOf(tabs.size()));
    }

    // ---------- shield ----------

    private int shieldMaskForHost(String host) {
        if (host == null || host.isEmpty()) return defaultShieldMask;
        Integer m = hostShield.get(host);
        return m != null ? m : defaultShieldMask;
    }

    private void applyShieldFor(String url) {
        if (webView == null) return;
        String host = hostOf(url == null ? "" : url);
        currentHost = host == null ? "" : host;
        applyMask(shieldMaskForHost(currentHost));
    }

    private void applyMask(int mask) {
        if (webView == null) return;
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled((mask & SH_JS) != 0);
        ws.setLoadsImagesAutomatically((mask & SH_IMAGES) != 0);
        try {
            CookieManager.getInstance().setAcceptThirdPartyCookies(
                    webView, (mask & SH_COOKIE3P) != 0);
        } catch (RuntimeException ignored) { }
        currentBlockAds = (mask & SH_BLOCK) != 0;
    }

    private void setShieldBit(String host, int bit, boolean on) {
        int mask = shieldMaskForHost(host);
        mask = on ? (mask | bit) : (mask & ~bit);
        if (host == null || host.isEmpty()) {
            defaultShieldMask = mask;
        } else {
            hostShield.put(host, mask);
        }
        saveShieldHosts();
        if (host != null && host.equals(currentHost)) {
            applyMask(mask);
            if (webView != null && activeTab() != null
                    && activeTab().url != null && !activeTab().url.isEmpty()) {
                webView.reload();
            }
        }
    }

    // ---------- bookmarks / history ----------

    private boolean isBookmarked(String url) {
        if (url == null || url.isEmpty()) return false;
        for (String[] b : bookmarks) {
            if (url.equals(b[1])) return true;
        }
        return false;
    }

    private void toggleBookmarkCurrent() {
        Tab t = activeTab();
        if (t == null || t.url == null || t.url.isEmpty()) return;
        String url = t.url;
        boolean exists = false;
        for (int i = 0; i < bookmarks.size(); i++) {
            if (url.equals(bookmarks.get(i)[1])) {
                bookmarks.remove(i);
                exists = true;
                break;
            }
        }
        if (!exists) {
            String title = t.title == null || t.title.isEmpty() ? url : t.title;
            bookmarks.add(0, new String[]{title, url});
            while (bookmarks.size() > 100) bookmarks.remove(bookmarks.size() - 1);
        }
        saveBookmarks();
        Motion.pop(starBtn, 0.8f, 0L, 180L);
        updateOmnibox();
        if (ntPage.getVisibility() == VISIBLE) rebuildNtp();
    }

    private void recordHistory(String url, String title) {
        for (int i = 0; i < history.size(); i++) {
            if (url.equals(history.get(i)[2])) {
                history.remove(i);
                break;
            }
        }
        history.add(0, new String[]{String.valueOf(System.currentTimeMillis()),
                title == null ? "" : title, url});
        while (history.size() > 200) history.remove(history.size() - 1);
        saveHistory();
    }

    // ---------- suggestions ----------

    private void hideSuggestions() {
        if (suggestionsBox != null) suggestionsBox.setVisibility(GONE);
        suggGen++;
        main.removeCallbacks(suggTask);
    }

    private void doSuggestions() {
        final int gen = suggGen;
        final String query = urlInput.getText().toString().trim();
        if (query.isEmpty()) {
            hideSuggestions();
            return;
        }
        IO.execute(() -> {
            List<String[]> rows = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            String q = query.toLowerCase(Locale.US);
            for (String[] h : history) {
                if (rows.size() >= 3) break;
                if ((h[1].toLowerCase(Locale.US).contains(q)
                        || h[2].toLowerCase(Locale.US).contains(q)) && seen.add(h[2])) {
                    rows.add(new String[]{h[1], h[2]});
                }
            }
            for (Result r : fetchLite(query)) {
                if (rows.size() >= 7) break;
                if (seen.add(r.url)) rows.add(new String[]{r.title, r.url});
            }
            final List<String[]> out = rows;
            main.post(() -> {
                if (gen != suggGen || !urlInput.hasFocus()) return;
                showSuggestions(out);
            });
        });
    }

    private void showSuggestions(List<String[]> rows) {
        suggestionsBox.removeAllViews();
        if (rows.isEmpty()) {
            suggestionsBox.setVisibility(GONE);
            return;
        }
        for (String[] row : rows) {
            LinearLayout r = row();
            r.setPadding(dp(8), dp(7), dp(8), dp(7));
            r.setClickable(true);
            TextView tile = letterTile(row[1], 30);
            r.addView(tile, new LinearLayout.LayoutParams(dp(30), dp(30)));
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(10), 0, 0, 0);
            TextView title = text(row[0], 13f, NovaTheme.TEXT);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(title);
            TextView url = text(row[1], 10.5f, NovaTheme.DIM);
            url.setSingleLine(true);
            url.setEllipsize(TextUtils.TruncateAt.START);
            labels.addView(url);
            r.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final String target = row[1];
            r.setOnClickListener(v -> {
                hideSuggestions();
                loadInActiveTab(target);
                urlInput.clearFocus();
                hideIme();
            });
            suggestionsBox.addView(r);
        }
        suggestionsBox.setVisibility(VISIBLE);
    }

    private TextView letterTile(String url, int sizeDp) {
        String host = hostOf(url == null ? "" : url);
        String letter = host == null || host.isEmpty() ? "?" : host.substring(0, 1).toUpperCase(Locale.US);
        TextView t = text(letter, 13f, NovaTheme.ACCENT);
        t.setGravity(Gravity.CENTER);
        t.setBackground(accentWash(10));
        return t;
    }

    // ---------- new tab page ----------

    private void rebuildNtp() {
        ntContent.removeAllViews();

        // privacy stats card (Brave-style, all numbers real)
        LinearLayout stats = new LinearLayout(context);
        stats.setOrientation(LinearLayout.VERTICAL);
        stats.setBackground(cell(18));
        stats.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout statsHead = row();
        TextView shieldGlyph = text("\ud83d\udee1", 14f, NovaTheme.ACCENT);
        statsHead.addView(shieldGlyph);
        TextView statsTitle = text("Privacy", 13f, NovaTheme.TEXT);
        statsTitle.setTypeface(NovaType.strong());
        statsTitle.setPadding(dp(8), 0, 0, 0);
        statsHead.addView(statsTitle);
        stats.addView(statsHead);
        LinearLayout statsRow = row();
        LinearLayout.LayoutParams statsRowLp = matchWrap();
        statsRowLp.topMargin = dp(10);
        stats.addView(statsRow, statsRowLp);
        addStat(statsRow, blockedTotal, "Blocked");
        addStat(statsRow, tabs.size(), "Tabs open");
        addStat(statsRow, bookmarks.size(), "Bookmarks");
        LinearLayout.LayoutParams statsLp = matchWrap();
        statsLp.topMargin = dp(6);
        ntContent.addView(stats, statsLp);

        if (!bookmarks.isEmpty()) {
            TextView favHead = sectionHeader("Favorites");
            ntContent.addView(favHead);
            int cols = 4;
            for (int start = 0; start < bookmarks.size(); start += cols) {
                LinearLayout gridRow = row();
                LinearLayout.LayoutParams grp = matchWrap();
                grp.topMargin = dp(10);
                ntContent.addView(gridRow, grp);
                for (int c = 0; c < cols; c++) {
                    int idx = start + c;
                    if (idx >= bookmarks.size()) {
                        gridRow.addView(new View(context), new LinearLayout.LayoutParams(0, -1, 1f));
                        continue;
                    }
                    final String[] bm = bookmarks.get(idx);
                    LinearLayout tile = new LinearLayout(context);
                    tile.setOrientation(LinearLayout.VERTICAL);
                    tile.setGravity(Gravity.CENTER_HORIZONTAL);
                    tile.setClickable(true);
                    FrameLayout circle = new FrameLayout(context);
                    circle.setBackground(cell(26));
                    TextView letter = letterTile(bm[1], 52);
                    letter.setTextSize(17f);
                    circle.addView(letter, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
                    ImageView fav = new ImageView(context);
                    fav.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    circle.addView(fav, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
                    loadFavIconInto(fav, bm[1]);
                    tile.addView(circle, new LinearLayout.LayoutParams(dp(52), dp(52)));
                    TextView lab = text(bm[0], 10.5f, NovaTheme.TEXT);
                    lab.setSingleLine(true);
                    lab.setEllipsize(TextUtils.TruncateAt.END);
                    lab.setGravity(Gravity.CENTER);
                    lab.setPadding(dp(4), dp(6), dp(4), 0);
                    tile.addView(lab);
                    Motion.applyPressSoft(tile);
                    tile.setOnClickListener(v -> loadInActiveTab(bm[1]));
                    gridRow.addView(tile, new LinearLayout.LayoutParams(0, -1, 1f));
                }
            }
        }

        if (!history.isEmpty()) {
            TextView recHead = sectionHeader("Recent");
            ntContent.addView(recHead);
            int n = Math.min(6, history.size());
            for (int i = 0; i < n; i++) {
                final String[] h = history.get(i);
                LinearLayout r = row();
                r.setPadding(dp(10), dp(8), dp(10), dp(8));
                r.setBackground(cell(14));
                r.setClickable(true);
                TextView tile = letterTile(h[2], 36);
                r.addView(tile, new LinearLayout.LayoutParams(dp(36), dp(36)));
                LinearLayout labels = new LinearLayout(context);
                labels.setOrientation(LinearLayout.VERTICAL);
                labels.setPadding(dp(10), 0, 0, 0);
                TextView title = text(h[1], 13.5f, NovaTheme.TEXT);
                title.setTypeface(NovaType.strong());
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                labels.addView(title);
                TextView url = text(h[2], 10.5f, NovaTheme.DIM);
                url.setSingleLine(true);
                url.setEllipsize(TextUtils.TruncateAt.START);
                labels.addView(url);
                r.addView(labels, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                Motion.applyPressSoft(r);
                r.setOnClickListener(v -> loadInActiveTab(h[2]));
                LinearLayout.LayoutParams lp = matchWrap();
                lp.bottomMargin = dp(8);
                lp.topMargin = i == 0 ? dp(10) : 0;
                ntContent.addView(r, lp);
            }
        }
    }

    private void addStat(LinearLayout parent, long value, String label) {
        LinearLayout colu = new LinearLayout(context);
        colu.setOrientation(LinearLayout.VERTICAL);
        colu.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView v = text(formatCount(value), 20f, NovaTheme.ACCENT);
        v.setTypeface(NovaType.strong());
        v.setGravity(Gravity.CENTER);
        colu.addView(v);
        TextView l = text(label, 10.5f, NovaTheme.DIM);
        l.setGravity(Gravity.CENTER);
        colu.addView(l);
        parent.addView(colu, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private static String formatCount(long v) {
        if (v >= 1000000) return String.format(Locale.US, "%.1fM", v / 1e6);
        if (v >= 10000) return String.format(Locale.US, "%.1fK", v / 1e3);
        return String.valueOf(v);
    }

    private TextView sectionHeader(String label) {
        TextView h = text(label, 16f, NovaTheme.ACCENT);
        h.setTypeface(NovaType.strong());
        h.setPadding(dp(4), dp(18), dp(4), dp(2));
        return h;
    }

    private void loadFavIconInto(ImageView iv, String url) {
        String host = hostOf(url == null ? "" : url);
        if (host == null || host.isEmpty()) return;
        Bitmap cached = favIconCache.get(host);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        final String h = host;
        IMG_IO.execute(() -> {
            Bitmap b = fetchFavicon(h);
            if (b == null) return;
            favIconCache.put(h, b);
            main.post(() -> iv.setImageBitmap(b));
        });
    }

    private Bitmap fetchFavicon(String host) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(
                    "https://icons.duckduckgo.com/ip3/" + host + ".ico").openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            try (InputStream in = conn.getInputStream()) {
                Bitmap b = BitmapFactory.decodeStream(in);
                if (b == null) return null;
                return Bitmap.createScaledBitmap(b, 48, 48, true);
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---------- tabs sheet ----------

    private android.graphics.drawable.GradientDrawable solidBg(int radiusDp, int color) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(radiusDp));
        d.setColor(color);
        return d;
    }

    private void buildTabsSheet() {
        tabsSheet = new FrameLayout(context);
        tabsSheet.setBackgroundColor(NovaTheme.BG);
        tabsSheet.setVisibility(GONE);
        addView(tabsSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(12));
        tabsSheet.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout head = row();
        tabsRegularBtn = deskButton("Regular", false);
        tabsRegularBtn.setOnClickListener(v -> {
            tabsPrivateMode = false;
            restyleTabsMode();
            rebuildTabsGrid();
        });
        head.addView(tabsRegularBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        tabsPrivateBtn = deskButton("Private", false);
        LinearLayout.LayoutParams privLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        privLp.leftMargin = dp(6);
        head.addView(tabsPrivateBtn, privLp);
        tabsPrivateBtn.setOnClickListener(v -> {
            tabsPrivateMode = true;
            restyleTabsMode();
            rebuildTabsGrid();
        });
        View spacer = new View(context);
        head.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView closeAll = deskButton("Close all", false);
        head.addView(closeAll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        closeAll.setOnClickListener(v -> {
            closeAllTabs();
            rebuildTabsGrid();
        });
        TextView newTabBtn = deskButton("+ New tab", true);
        LinearLayout.LayoutParams newLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        newLp.leftMargin = dp(6);
        head.addView(newTabBtn, newLp);
        newTabBtn.setOnClickListener(v -> {
            tabsSheet.setVisibility(GONE);
            newTab(tabsPrivateMode, "");
        });
        col.addView(head, matchWrap());

        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        tabsGrid = new LinearLayout(context);
        tabsGrid.setOrientation(LinearLayout.VERTICAL);
        tabsGrid.setPadding(0, dp(12), 0, dp(12));
        sc.addView(tabsGrid, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = dp(4);
        col.addView(sc, scLp);
    }

    private void restyleTabsMode() {
        tabsRegularBtn.setBackground(tabsPrivateMode ? cell(18) : accent(18));
        tabsRegularBtn.setTextColor(tabsPrivateMode ? NovaTheme.TEXT : NovaTheme.BG);
        tabsPrivateBtn.setBackground(tabsPrivateMode ? accent(18) : cell(18));
        tabsPrivateBtn.setTextColor(tabsPrivateMode ? NovaTheme.BG : NovaTheme.TEXT);
    }

    private void closeAllTabs() {
        boolean hadPrivate = false;
        for (Tab t : tabs) if (t.privateTab) hadPrivate = true;
        tabs.clear();
        Tab nt = new Tab();
        nt.id = nextTabId++;
        nt.privateTab = tabsPrivateMode;
        tabs.add(nt);
        activeIndex = 0;
        if (webView != null) {
            webView.stopLoading();
            webView.clearHistory();
        }
        if (hadPrivate) clearPrivateData();
        Tab now = activeTab();
        applyTabSettings(now);
        showNtp();
        updateOmnibox();
        updateToolbar();
        saveTabsPrefs();
    }

    private void openTabsSheet() {
        Tab t = activeTab();
        tabsPrivateMode = t != null && t.privateTab;
        restyleTabsMode();
        rebuildTabsGrid();
        tabsSheet.setVisibility(VISIBLE);
        slideUp(tabsSheet);
    }

    private void slideUp(View v) {
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            int h = getHeight() > 0 ? getHeight() : dp(600);
            v.setTranslationY(h);
            v.animate().translationY(0f).setDuration(240L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                    .start();
        }
    }

    private void rebuildTabsGrid() {
        tabsGrid.removeAllViews();
        List<Integer> visible = new ArrayList<>();
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).privateTab == tabsPrivateMode) visible.add(i);
        }
        for (int start = 0; start < visible.size(); start += 2) {
            LinearLayout gridRow = row();
            LinearLayout.LayoutParams grp = matchWrap();
            grp.bottomMargin = dp(10);
            tabsGrid.addView(gridRow, grp);
            for (int c = 0; c < 2; c++) {
                if (start + c >= visible.size()) {
                    gridRow.addView(new View(context),
                            new LinearLayout.LayoutParams(0, -1, 1f));
                    continue;
                }
                final int realIdx = visible.get(start + c);
                final Tab t = tabs.get(realIdx);
                FrameLayout card = new FrameLayout(context);
                card.setBackground(realIdx == activeIndex ? accentWash(16) : cell(16));
                card.setClickable(true);
                LinearLayout inner = new LinearLayout(context);
                inner.setOrientation(LinearLayout.VERTICAL);
                inner.setPadding(dp(10), dp(10), dp(10), dp(10));
                LinearLayout top = row();
                TextView tile = letterTile(
                        t.url == null || t.url.isEmpty() ? t.title : t.url, 28);
                if (t.favicon != null) {
                    ImageView fav = new ImageView(context);
                    fav.setImageBitmap(t.favicon);
                    fav.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    FrameLayout tileBox = new FrameLayout(context);
                    tileBox.addView(tile, new FrameLayout.LayoutParams(dp(28), dp(28)));
                    tileBox.addView(fav, new FrameLayout.LayoutParams(dp(28), dp(28)));
                    top.addView(tileBox, new LinearLayout.LayoutParams(dp(28), dp(28)));
                } else {
                    top.addView(tile, new LinearLayout.LayoutParams(dp(28), dp(28)));
                }
                View spacer = new View(context);
                top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
                TextView close = text("\u2715", 14f, NovaTheme.DIM);
                close.setPadding(dp(8), dp(4), dp(2), dp(8));
                close.setContentDescription("Close tab");
                top.addView(close);
                close.setOnClickListener(v -> closeTab(realIdx));
                inner.addView(top);
                String titleText = t.title == null || t.title.isEmpty()
                        ? (t.url == null || t.url.isEmpty() ? "New tab" : t.url) : t.title;
                TextView cardTitle = text(titleText, 13f, NovaTheme.TEXT);
                cardTitle.setTypeface(NovaType.strong());
                cardTitle.setMaxLines(2);
                cardTitle.setEllipsize(TextUtils.TruncateAt.END);
                cardTitle.setPadding(0, dp(10), 0, 0);
                inner.addView(cardTitle);
                String host = hostOf(t.url == null ? "" : t.url);
                TextView cardHost = text(host == null || host.isEmpty() ? "" : host,
                        10.5f, NovaTheme.DIM);
                cardHost.setSingleLine(true);
                cardHost.setEllipsize(TextUtils.TruncateAt.END);
                cardHost.setPadding(0, dp(3), 0, 0);
                inner.addView(cardHost);
                if (t.privateTab) {
                    TextView badge = text("Private", 10f, NovaTheme.ACCENT);
                    badge.setPadding(0, dp(4), 0, 0);
                    inner.addView(badge);
                }
                card.addView(inner, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                Motion.applyPressSoft(card);
                card.setOnClickListener(v -> {
                    tabsSheet.setVisibility(GONE);
                    switchTab(realIdx);
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(132), 1f);
                if (c == 1) lp.leftMargin = dp(10);
                gridRow.addView(card, lp);
            }
        }
        stagger(tabsGrid);
    }

    // ---------- shield sheet ----------

    private void buildShieldSheet() {
        shieldSheet = new FrameLayout(context);
        shieldSheet.setVisibility(GONE);
        shieldSheet.setOnClickListener(v -> shieldSheet.setVisibility(GONE));
        addView(shieldSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(solidBg(22, 0xFF171B21));
        panel.setPadding(dp(16), dp(14), dp(16), dp(14));
        panel.setClickable(true);
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP);
        panelLp.leftMargin = dp(12);
        panelLp.rightMargin = dp(12);
        panelLp.topMargin = dp(58);
        shieldSheet.addView(panel, panelLp);

        LinearLayout head = row();
        TextView glyph = text("\ud83d\udee1", 17f, NovaTheme.ACCENT);
        glyph.setGravity(Gravity.CENTER);
        glyph.setBackground(accentWash(18));
        head.addView(glyph, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(10), 0, dp(10), 0);
        shieldHostView = text("", 16f, NovaTheme.TEXT);
        shieldHostView.setTypeface(NovaType.strong());
        shieldHostView.setSingleLine(true);
        shieldHostView.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(shieldHostView);
        TextView shieldSub = text("Shields", 12f, NovaTheme.DIM);
        shieldSub.setTag("shieldSub");
        labels.addView(shieldSub);
        head.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        shieldMaster = new SwitchView(context);
        head.addView(shieldMaster, new LinearLayout.LayoutParams(dp(56), dp(32)));
        panel.addView(head);

        shieldBlockedView = text("", 14f, NovaTheme.TEXT);
        shieldBlockedView.setPadding(0, dp(14), 0, 0);
        panel.addView(shieldBlockedView);

        View divider = new View(context);
        divider.setBackgroundColor(0x1CFFFFFF);
        LinearLayout.LayoutParams divLp = matchWrap();
        divLp.height = 1;
        divLp.topMargin = dp(12);
        divLp.bottomMargin = dp(4);
        panel.addView(divider, divLp);

        shieldControlsBox = new LinearLayout(context);
        shieldControlsBox.setOrientation(LinearLayout.VERTICAL);
        panel.addView(shieldControlsBox);
        swAds = shieldRow(shieldControlsBox, "Block ads & trackers", SH_BLOCK);
        swCookies = shieldRow(shieldControlsBox, "Third-party cookies", SH_COOKIE3P);
        swJs = shieldRow(shieldControlsBox, "JavaScript", SH_JS);
        swImages = shieldRow(shieldControlsBox, "Images", SH_IMAGES);

        shieldStatsBox = new LinearLayout(context);
        shieldStatsBox.setOrientation(LinearLayout.VERTICAL);
        panel.addView(shieldStatsBox);
        TextView totalLabel = text("Blocked all time", 12.5f, NovaTheme.DIM);
        totalLabel.setPadding(0, dp(6), 0, 0);
        shieldStatsBox.addView(totalLabel);
        shieldBlockedTotal = text("0", 26f, NovaTheme.ACCENT);
        shieldBlockedTotal.setTypeface(NovaType.strong());
        shieldStatsBox.addView(shieldBlockedTotal);
        TextView engineLabel = text("Search engine", 12.5f, NovaTheme.DIM);
        engineLabel.setPadding(0, dp(14), 0, dp(8));
        shieldStatsBox.addView(engineLabel);
        LinearLayout engineRow = row();
        shieldEngineRow = engineRow;
        HorizontalScrollView engineScroll = new HorizontalScrollView(context);
        engineScroll.setHorizontalScrollBarEnabled(false);
        engineScroll.addView(engineRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        shieldStatsBox.addView(engineScroll, matchWrap());
        boolean firstEngine = true;
        for (String[] eng : ENGINES) {
            final String name = eng[0];
            TextView chip = deskButton(name, false);
            chip.setTag(name);
            chip.setOnClickListener(v -> {
                engine = name;
                prefs().edit().putString("engine", name).apply();
                urlInput.setHint("Search " + engine + " or type a URL");
                restyleEngineChips();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
            if (!firstEngine) lp.leftMargin = dp(6);
            firstEngine = false;
            engineRow.addView(chip, lp);
        }
        restyleEngineChips();

        LinearLayout deepRow = row();
        deepRow.setPadding(0, dp(12), 0, dp(4));
        deepRow.addView(text("Deep search", 14.5f, NovaTheme.TEXT), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        SwitchView deepSwitch = new SwitchView(context);
        deepSwitch.setOn(deepEnabled, false);
        deepRow.addView(deepSwitch, new LinearLayout.LayoutParams(dp(52), dp(30)));
        deepSwitch.setOnClickListener(v -> {
            boolean on = !deepSwitch.isOn();
            deepSwitch.setOn(on, true);
            deepEnabled = on;
            prefs().edit().putBoolean("deep", on).apply();
        });
        shieldStatsBox.addView(deepRow);

        LinearLayout trRow = row();
        trRow.setPadding(0, dp(8), 0, dp(4));
        trRow.addView(text("Auto translate", 14.5f, NovaTheme.TEXT), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        SwitchView trSwitch = new SwitchView(context);
        trSwitch.setOn(autoTranslate, false);
        trRow.addView(trSwitch, new LinearLayout.LayoutParams(dp(52), dp(30)));
        trSwitch.setOnClickListener(v -> {
            boolean on = !trSwitch.isOn();
            trSwitch.setOn(on, true);
            setAutoTranslate(on);
        });
        shieldStatsBox.addView(trRow);

        translateLangRow = row();
        HorizontalScrollView trScroll = new HorizontalScrollView(context);
        trScroll.setHorizontalScrollBarEnabled(false);
        trScroll.addView(translateLangRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams trScrollLp = matchWrap();
        trScrollLp.topMargin = dp(6);
        shieldStatsBox.addView(trScroll, trScrollLp);
        boolean firstLang = true;
        for (String[] l : TR_LANGS) {
            final String code = l[0];
            TextView chip = deskButton(l[1], false);
            chip.setTag(code);
            chip.setOnClickListener(v -> {
                translateLang = code;
                prefs().edit().putString("translate_lang", code).apply();
                restyleTranslateChips();
                if (autoTranslate) {
                    Tab t = activeTab();
                    if (t != null && webView != null) {
                        // New target language: clear the old cookie state and reload the page.
                        webView.evaluateJavascript("window.__novaTr=0", null);
                        webView.reload();
                    }
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
            if (!firstLang) lp.leftMargin = dp(6);
            firstLang = false;
            translateLangRow.addView(chip, lp);
        }
        restyleTranslateChips();
    }

    private void restyleTranslateChips() {
        if (translateLangRow == null) return;
        for (int i = 0; i < translateLangRow.getChildCount(); i++) {
            View ch = translateLangRow.getChildAt(i);
            if (!(ch instanceof TextView)) continue;
            boolean on = translateLang.equals(ch.getTag());
            ((TextView) ch).setBackground(on ? accent(19) : cell(19));
            ((TextView) ch).setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
        }
    }

    private void restyleEngineChips() {
        if (shieldEngineRow == null) return;
        for (int i = 0; i < shieldEngineRow.getChildCount(); i++) {
            View ch = shieldEngineRow.getChildAt(i);
            if (ch instanceof TextView) {
                boolean on = engine.equals(ch.getTag());
                ((TextView) ch).setBackground(on ? accent(19) : cell(19));
                ((TextView) ch).setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
            }
        }
    }

    private SwitchView shieldRow(LinearLayout parent, String label, final int bit) {
        LinearLayout r = row();
        r.setPadding(0, dp(8), 0, dp(8));
        TextView lab = text(label, 14.5f, NovaTheme.TEXT);
        r.addView(lab, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        SwitchView sw = new SwitchView(context);
        r.addView(sw, new LinearLayout.LayoutParams(dp(52), dp(30)));
        parent.addView(r);
        sw.setOnClickListener(v -> {
            boolean on = !sw.isOn();
            sw.setOn(on, true);
            setShieldBit(pageModeHost(), bit, on);
            refreshShieldMaster();
        });
        return sw;
    }

    private String pageModeHost() {
        Tab t = activeTab();
        if (t == null || t.url == null || t.url.isEmpty()
                || !t.url.startsWith("http")) return "";
        String h = hostOf(t.url);
        return h == null ? "" : h;
    }

    private void refreshShieldMaster() {
        String host = pageModeHost();
        int mask = shieldMaskForHost(host);
        shieldMaster.setOn((mask & SH_BLOCK) != 0);
    }

    private void openShield() {
        String host = pageModeHost();
        boolean pageMode = !host.isEmpty();
        shieldControlsBox.setVisibility(pageMode ? VISIBLE : GONE);
        shieldStatsBox.setVisibility(pageMode ? GONE : VISIBLE);
        if (pageMode) {
            shieldHostView.setText(host);
            int mask = shieldMaskForHost(host);
            swAds.setOn((mask & SH_BLOCK) != 0);
            swCookies.setOn((mask & SH_COOKIE3P) != 0);
            swJs.setOn((mask & SH_JS) != 0);
            swImages.setOn((mask & SH_IMAGES) != 0);
            shieldMaster.setOn((mask & SH_BLOCK) != 0);
            Tab t = activeTab();
            int n = t == null ? 0 : t.blockedSession;
            shieldBlockedView.setText(n + " Trackers, ads, and more blocked.");
        } else {
            shieldHostView.setText("NOVA Shield");
            shieldBlockedTotal.setText(formatCount(blockedTotal));
            shieldBlockedView.setText(tabs.size() + " tabs open");
            shieldMaster.setOn((defaultShieldMask & SH_BLOCK) != 0);
        }
        shieldSheet.setVisibility(VISIBLE);
        shieldSheet.setAlpha(0f);
        shieldSheet.animate().alpha(1f).setDuration(160L).start();
        shieldMaster.setOnClickListener(v -> {
            boolean on = !shieldMaster.isOn();
            shieldMaster.setOn(on, true);
            setShieldBit(pageModeHost(), SH_BLOCK, on);
            swAds.setOn(on, true);
        });
    }

    // ---------- menu sheet ----------

    private void buildMenuSheet() {
        menuSheet = new FrameLayout(context);
        menuSheet.setVisibility(GONE);
        menuSheet.setOnClickListener(v -> menuSheet.setVisibility(GONE));
        addView(menuSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        menuBox = new LinearLayout(context);
        menuBox.setOrientation(LinearLayout.VERTICAL);
        menuBox.setBackground(solidBg(22, 0xFF171B21));
        menuBox.setPadding(dp(14), dp(8), dp(14), dp(14));
        menuBox.setClickable(true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        lp.leftMargin = dp(10);
        lp.rightMargin = dp(10);
        lp.bottomMargin = dp(76);
        menuSheet.addView(menuBox, lp);
    }

    private void openMenuSheet() {
        menuBox.removeAllViews();
        Tab t = activeTab();
        menuRow("+", "New tab", null, () -> {
            menuSheet.setVisibility(GONE);
            newTab(false, "");
        });
        menuRow("\u25d0", "New private tab", null, () -> {
            menuSheet.setVisibility(GONE);
            newTab(true, "");
        });
        menuDivider();
        menuRow("\u25a6", "Desktop site", t != null && t.desktop ? "On" : "Off", () -> {
            if (t == null) return;
            t.desktop = !t.desktop;
            applyTabSettings(t);
            if (webView != null && ntPage.getVisibility() != VISIBLE) webView.reload();
            saveTabsPrefs();
            menuSheet.setVisibility(GONE);
        });
        int mask = shieldMaskForHost(currentHost);
        menuRow("\u25a3", "Images", (mask & SH_IMAGES) != 0 ? "On" : "Off", () -> {
            boolean on = (shieldMaskForHost(currentHost) & SH_IMAGES) == 0;
            setShieldBit(currentHost, SH_IMAGES, on);
            menuSheet.setVisibility(GONE);
        });
        menuRow("\u6587", "Translate", autoTranslate ? "On" : "Off", () -> {
            menuSheet.setVisibility(GONE);
            setAutoTranslate(!autoTranslate);
        });
        menuDivider();
        menuRow("\u2691", "Bookmarks", null, () -> {
            menuSheet.setVisibility(GONE);
            openListSheet("bookmarks");
        });
        menuRow("\u25f7", "History", null, () -> {
            menuSheet.setVisibility(GONE);
            openListSheet("history");
        });
        menuRow("\u2193", "Downloads", null, () -> {
            menuSheet.setVisibility(GONE);
            openListSheet("downloads");
        });
        menuDivider();
        menuRow("\ud83d\udd0e", "Find in page", null, () -> {
            menuSheet.setVisibility(GONE);
            if (ntPage.getVisibility() == VISIBLE) return;
            findBar.setVisibility(VISIBLE);
            findInput.requestFocus();
        });
        menuRow("\u2197", "Share", null, () -> {
            menuSheet.setVisibility(GONE);
            shareCurrent();
        });
        menuRow("\u232b", "Clear browsing data", null, () -> {
            menuSheet.setVisibility(GONE);
            confirmClearData();
        });

        LinearLayout circles = row();
        circles.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams circlesLp = matchWrap();
        circlesLp.topMargin = dp(12);
        circlesLp.height = dp(54);
        menuBox.addView(circles, circlesLp);
        circleBtn(circles, "\u25b6", "Forward", v -> {
            menuSheet.setVisibility(GONE);
            if (webView != null && webView.canGoForward()) webView.goForward();
        });
        circleBtn(circles, "\u2197", "Share", v -> {
            menuSheet.setVisibility(GONE);
            shareCurrent();
        });
        circleBtn(circles, "\u2193", "Download page", v -> {
            menuSheet.setVisibility(GONE);
            if (webView != null && t != null && t.url != null && t.url.startsWith("http")) {
                startDownload(t.url, webView.getSettings().getUserAgentString(), null,
                        URLConnection.guessContentTypeFromName(t.url));
            }
        });
        circleBtn(circles, "\u21bb", "Reload", v -> {
            menuSheet.setVisibility(GONE);
            if (webView != null) webView.reload();
        });

        menuSheet.setVisibility(VISIBLE);
        slideUp(menuBox);
    }

    private void circleBtn(LinearLayout parent, String glyph, String desc,
                           View.OnClickListener listener) {
        TextView b = text(glyph, 18f, NovaTheme.TEXT);
        b.setGravity(Gravity.CENTER);
        b.setBackground(cell(27));
        b.setContentDescription(desc);
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(54), dp(54));
        lp.leftMargin = dp(6);
        lp.rightMargin = dp(6);
        parent.addView(b, lp);
    }

    private void menuDivider() {
        View d = new View(context);
        d.setBackgroundColor(0x1CFFFFFF);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.height = 1;
        lp.topMargin = dp(6);
        lp.bottomMargin = dp(6);
        menuBox.addView(d, lp);
    }

    private void menuRow(String glyph, String label, String state, Runnable action) {
        LinearLayout r = row();
        r.setPadding(dp(6), dp(11), dp(6), dp(11));
        r.setClickable(true);
        TextView g = text(glyph, 17f, NovaTheme.ACCENT);
        g.setGravity(Gravity.CENTER);
        r.addView(g, new LinearLayout.LayoutParams(dp(36), -1));
        TextView lab = text(label, 15f, NovaTheme.TEXT);
        lab.setPadding(dp(10), 0, 0, 0);
        r.addView(lab, new LinearLayout.LayoutParams(0, -1, 1f));
        if (state != null) {
            TextView pill = text(state, 11f, NovaTheme.BG);
            pill.setTypeface(NovaType.strong());
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(accent(11));
            pill.setPadding(dp(10), dp(3), dp(10), dp(3));
            r.addView(pill);
        }
        Motion.applyPressSoft(r);
        r.setOnClickListener(v -> action.run());
        menuBox.addView(r);
    }

    private void shareCurrent() {
        Tab t = activeTab();
        if (t == null || t.url == null || t.url.isEmpty()) return;
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, t.url);
            Intent chooser = Intent.createChooser(send, null);
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(chooser);
        } catch (RuntimeException ignored) { }
    }

    private void confirmClearData() {
        if (!(context instanceof Activity)) {
            doClearData();
            return;
        }
        try {
            new AlertDialog.Builder(context)
                    .setTitle("Clear browsing data?")
                    .setMessage("Removes history, cookies and cache. Bookmarks stay.")
                    .setPositiveButton("Clear", (d, w) -> doClearData())
                    .setNegativeButton("Cancel", null)
                    .show();
        } catch (RuntimeException e) {
            doClearData();
        }
    }

    private void doClearData() {
        history.clear();
        saveHistory();
        blockedTotal = 0;
        saveBlockedTotal();
        try {
            CookieManager.getInstance().removeAllCookies(null);
        } catch (RuntimeException ignored) { }
        if (webView != null) {
            try {
                webView.clearCache(true);
                webView.clearHistory();
            } catch (RuntimeException ignored) { }
        }
        // close private tabs, keep regular ones
        int activeId = activeTab() == null ? -1 : activeTab().id;
        tabs.removeIf(t -> t.privateTab);
        if (tabs.isEmpty()) {
            Tab nt = new Tab();
            nt.id = nextTabId++;
            tabs.add(nt);
        }
        activeIndex = 0;
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).id == activeId) activeIndex = i;
        }
        Tab now = activeTab();
        if (now != null) applyTabSettings(now);
        saveTabsPrefs();
        updateOmnibox();
        updateToolbar();
        if (ntPage != null && ntPage.getVisibility() == VISIBLE) rebuildNtp();
    }

    private void hideFindBar() {
        if (findBar == null) return;
        findBar.setVisibility(GONE);
        if (webView != null) {
            try {
                webView.clearMatches();
            } catch (RuntimeException ignored) { }
        }
        findCount.setText("0/0");
    }

    // ---------- generic list sheet (bookmarks/history/downloads) ----------

    private void buildListSheet() {
        listSheet = new FrameLayout(context);
        listSheet.setBackgroundColor(NovaTheme.BG);
        listSheet.setVisibility(GONE);
        addView(listSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(12));
        listSheet.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout head = row();
        TextView close = text("\u25be", 18f, NovaTheme.TEXT);
        close.setGravity(Gravity.CENTER);
        close.setBackground(cell(20));
        close.setContentDescription("Close");
        head.addView(close, new LinearLayout.LayoutParams(dp(38), dp(38)));
        close.setOnClickListener(v -> listSheet.setVisibility(GONE));
        listTitle = text("", 18f, NovaTheme.TEXT);
        listTitle.setTypeface(NovaType.strong());
        listTitle.setPadding(dp(10), 0, 0, 0);
        head.addView(listTitle, new LinearLayout.LayoutParams(0, -1, 1f));
        listClearBtn = deskButton("Clear", false);
        listClearBtn.setBackground(cell(17));
        head.addView(listClearBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        col.addView(head, matchWrap());
        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        listBox = new LinearLayout(context);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(12), 0, dp(12));
        sc.addView(listBox, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = dp(4);
        col.addView(sc, scLp);
    }

    private void openListSheet(String kind) {
        listBox.removeAllViews();
        listClearBtn.setVisibility(GONE);
        if (kind.equals("bookmarks")) {
            listTitle.setText("Bookmarks");
            for (String[] b : bookmarks) {
                listRow(b[0], b[1], favIconTile(b[1]), () -> loadInActiveTab(b[1]), () -> {
                    bookmarks.remove(b);
                    saveBookmarks();
                    openListSheet("bookmarks");
                    updateOmnibox();
                });
            }
            if (bookmarks.isEmpty()) listEmpty("No bookmarks");
        } else if (kind.equals("history")) {
            listTitle.setText("History");
            listClearBtn.setVisibility(VISIBLE);
            listClearBtn.setOnClickListener(v -> {
                history.clear();
                saveHistory();
                openListSheet("history");
            });
            for (String[] h : new ArrayList<>(history)) {
                listRow(h[1], h[2], favIconTile(h[2]), () -> loadInActiveTab(h[2]), () -> {
                    history.remove(h);
                    saveHistory();
                    openListSheet("history");
                });
            }
            if (history.isEmpty()) listEmpty("No history");
        } else {
            listTitle.setText("Downloads");
            loadDownloadsIntoList();
        }
        listSheet.setVisibility(VISIBLE);
        slideUp(listSheet);
    }

    private View favIconTile(String url) {
        FrameLayout box = new FrameLayout(context);
        TextView letter = letterTile(url, 40);
        box.addView(letter, new FrameLayout.LayoutParams(dp(40), dp(40)));
        ImageView fav = new ImageView(context);
        fav.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box.addView(fav, new FrameLayout.LayoutParams(dp(40), dp(40)));
        loadFavIconInto(fav, url);
        return box;
    }

    private void listEmpty(String label) {
        TextView t = text(label, 13f, NovaTheme.DIM);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(24), dp(16), dp(24));
        listBox.addView(t);
    }

    private void listRow(String title, String url, View tile, Runnable onOpen, Runnable onDelete) {
        LinearLayout r = row();
        r.setPadding(dp(12), dp(9), dp(8), dp(9));
        r.setBackground(cell(16));
        r.setClickable(true);
        r.addView(tile);
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(10), 0, dp(6), 0);
        TextView ti = text(title == null || title.isEmpty() ? url : title, 13.5f, NovaTheme.TEXT);
        ti.setTypeface(NovaType.strong());
        ti.setSingleLine(true);
        ti.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(ti);
        TextView u = text(url, 10.5f, NovaTheme.DIM);
        u.setSingleLine(true);
        u.setEllipsize(TextUtils.TruncateAt.START);
        labels.addView(u);
        r.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView del = text("\u2715", 14f, NovaTheme.DIM);
        del.setPadding(dp(8), dp(8), dp(6), dp(8));
        del.setContentDescription("Remove");
        del.setOnClickListener(v -> onDelete.run());
        r.addView(del);
        Motion.applyPressSoft(r);
        r.setOnClickListener(v -> {
            listSheet.setVisibility(GONE);
            onOpen.run();
        });
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(8);
        listBox.addView(r, lp);
    }

    private void loadDownloadsIntoList() {
        listEmpty("Loading downloads\u2026");
        IO.execute(() -> {
            List<String[]> rows = new ArrayList<>();
            List<Long> ids = new ArrayList<>();
            try {
                DownloadManager dm = (DownloadManager) context
                        .getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm != null) {
                    DownloadManager.Query q = new DownloadManager.Query();
                    q.setFilterByStatus(DownloadManager.STATUS_SUCCESSFUL
                            | DownloadManager.STATUS_RUNNING
                            | DownloadManager.STATUS_PAUSED
                            | DownloadManager.STATUS_FAILED);
                    try (Cursor c = dm.query(q)) {
                        int iId = c.getColumnIndex(DownloadManager.COLUMN_ID);
                        int iTitle = c.getColumnIndex(DownloadManager.COLUMN_TITLE);
                        int iStatus = c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                        int iTotal = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
                        int iDone = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
                        List<String[]> tmp = new ArrayList<>();
                        List<Long> tmpIds = new ArrayList<>();
                        while (c.moveToNext()) {
                            long id = iId >= 0 ? c.getLong(iId) : -1;
                            String title = iTitle >= 0 ? c.getString(iTitle) : null;
                            int status = iStatus >= 0 ? c.getInt(iStatus) : -1;
                            long total = iTotal >= 0 ? c.getLong(iTotal) : -1;
                            long done = iDone >= 0 ? c.getLong(iDone) : 0;
                            String st;
                            if (status == DownloadManager.STATUS_SUCCESSFUL) st = "Complete";
                            else if (status == DownloadManager.STATUS_RUNNING) {
                                st = total > 0 ? Math.round(done * 100f / total) + "%" : "Running";
                            } else if (status == DownloadManager.STATUS_FAILED) st = "Failed";
                            else st = "Paused";
                            tmp.add(new String[]{title == null ? "Download" : title, st});
                            tmpIds.add(id);
                        }
                        rows.addAll(tmp);
                        ids.addAll(tmpIds);
                    }
                }
            } catch (RuntimeException ignored) { }
            final List<String[]> finalRows = rows;
            final List<Long> finalIds = ids;
            main.post(() -> {
                if (listSheet.getVisibility() != VISIBLE) return;
                listBox.removeAllViews();
                if (finalRows.isEmpty()) {
                    listEmpty("No downloads");
                    return;
                }
                for (int i = 0; i < finalRows.size(); i++) {
                    final long dlId = finalIds.get(i);
                    String[] row = finalRows.get(i);
                    listRow(row[0], row[1], letterTile(row[0], 40), () -> openDownload(dlId), null);
                }
            });
        });
    }

    private void openDownload(long id) {
        try {
            DownloadManager dm = (DownloadManager) context
                    .getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return;
            Uri uri = dm.getUriForDownloadedFile(id);
            if (uri == null) return;
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(uri, "*/*");
            view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(view);
        } catch (RuntimeException ignored) { }
    }

    private void startDownload(String url, String userAgent, String contentDisposition, String mime) {
        try {
            String fileName = URLUtil.guessFileName(url, contentDisposition, mime);
            if (mime == null || mime.isEmpty()) {
                mime = URLConnection.guessContentTypeFromName(fileName);
            }
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            if (mime != null && !mime.isEmpty()) req.setMimeType(mime);
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, "NovaWeb/" + fileName);
            if (userAgent != null && !userAgent.isEmpty()) {
                req.addRequestHeader("User-Agent", userAgent);
            }
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null && !cookies.isEmpty()) req.addRequestHeader("Cookie", cookies);
            req.setTitle(fileName);
            DownloadManager dm = (DownloadManager) context
                    .getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) dm.enqueue(req);
        } catch (RuntimeException ignored) { }
    }

    // ---------- helpers ----------

    private static String hostOf(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            return new URL(url).getHost();
        } catch (Exception e) {
            String s = url;
            int scheme = s.indexOf("://");
            if (scheme >= 0) s = s.substring(scheme + 3);
            int slash = s.indexOf('/');
            if (slash >= 0) s = s.substring(0, slash);
            int colon = s.indexOf(':');
            if (colon >= 0) s = s.substring(0, colon);
            return s;
        }
    }

    private static final class Result {
        String title;
        String url;
    }

    private List<Result> fetchLite(String query) {
        String html = fetch("https://lite.duckduckgo.com/lite/?q=" + enc(query));
        List<Result> out = new ArrayList<>();
        if (html == null) return out;
        Pattern link = Pattern.compile(
                "href=\"//duckduckgo\\.com/l/\\?uddg=([^&\"]+)[^\"]*\"[^>]*>(.*?)</a>",
                Pattern.DOTALL);
        Matcher m = link.matcher(html);
        while (m.find() && out.size() < 30) {
            Result r = new Result();
            try {
                r.url = URLDecoder.decode(m.group(1), "UTF-8");
            } catch (Exception e) {
                continue;
            }
            r.title = clean(m.group(2));
            if (r.title.isEmpty() || r.url == null) continue;
            out.add(r);
        }
        return out;
    }

    private String fetch(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 NovaSearch");
            try (InputStream in = conn.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder body = new StringBuilder();
                char[] buf = new char[4096];
                int read;
                while ((read = reader.read(buf)) >= 0) {
                    body.append(buf, 0, read);
                    if (body.length() > 600_000) break;
                }
                return body.toString();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String clean(String html) {
        if (html == null) return "";
        String text = html.replaceAll("<[^>]+>", "");
        text = text.replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&apos;", "'")
                .replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ");
        return text.trim().replaceAll("\\s+", " ");
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (webView != null) {
            try {
                webView.onResume();
            } catch (RuntimeException ignored) { }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        saveCurrentTabState();
        saveTabsPrefs();
        saveBlockedTotal();
        if (webView != null) {
            try {
                webView.onPause();
                webView.stopLoading();
            } catch (RuntimeException ignored) { }
            if (context instanceof Activity && ((Activity) context).isFinishing()) {
                try {
                    ((ViewGroup) webView.getParent()).removeView(webView);
                } catch (RuntimeException ignored) { }
                try {
                    webView.destroy();
                } catch (RuntimeException ignored) { }
                webView = null;
            }
        }
        super.onDetachedFromWindow();
    }
}
