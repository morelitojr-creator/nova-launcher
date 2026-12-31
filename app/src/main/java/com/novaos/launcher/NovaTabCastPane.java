package com.novaos.launcher;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * TabCast receiver pane: a placeholder for the WebView owned by
 * TabCastService. While the pane is visible the service sizes its overlay
 * window exactly over this pane; when the pane is minimized, closed, or
 * NOVA is backgrounded the overlay parks offscreen at full size and the
 * stream keeps playing (the service notifies on-state). Detaching this
 * pane never ends the stream - only the in-page Disconnect button or the
 * notification's Disconnect action does.
 *
 * Without "Display over other apps" the overlay window cannot be created,
 * so the pane embeds its own WebView as before (foreground only; the
 * page-side auto-reconnect still applies while it is open).
 * The page ships in assets/tabcast, served from a private https origin.
 */
final class NovaTabCastPane extends NovaToolPane {
    private static final String HOST = "tabcast.nova.invalid";
    private static final long WATCHER_MS = 2500L;

    /** Chromium pauses/throttles hidden pages; keeping the offscreen
     *  background surface reporting visible is what lets audio continue in
     *  the background (same trick as the music embed). */
    private static final String VISIBILITY_SPOOF_JS =
            "(function(){try{Object.defineProperty(document,'hidden',"
                    + "{get:function(){return false;},configurable:true});}catch(e){}"
                    + "try{Object.defineProperty(document,'visibilityState',"
                    + "{get:function(){return 'visible';},configurable:true});}catch(e){}"
                    + "try{document.hasFocus=function(){return true;};}catch(e){}})()";

    private WebView webView;
    private boolean overlayMode;
    private boolean fallback;
    private android.view.ViewTreeObserver windowObserver;
    private final Handler handler = new Handler(Looper.getMainLooper());

    NovaTabCastPane(Context context) {
        super(context);
        setBackgroundColor(0xFF0A0B0D);
    }

    /** The shared receiver WebView: private-origin asset serving, media
     *  autoplay, and (when bridge is given) the TabCastService state
     *  bridge. TabCastService calls this with the application context. */
    @SuppressLint("SetJavaScriptEnabled")
    static WebView createReceiverWebView(Context context, Object bridge) {
        WebView view = new WebView(context);
        view.setBackgroundColor(Color.TRANSPARENT);
        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        if (bridge != null) view.addJavascriptInterface(bridge, "NovaTabCast");
        view.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap favicon) {
                super.onPageStarted(v, url, favicon);
                try { v.evaluateJavascript(VISIBILITY_SPOOF_JS, null); }
                catch (RuntimeException ignored) { }
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v,
                    WebResourceRequest request) {
                if (!HOST.equals(request.getUrl().getHost())) return null;
                String name = request.getUrl().getLastPathSegment();
                String mime;
                if ("index.html".equals(name)) mime = "text/html";
                else if ("app.js".equals(name) || "config.js".equals(name)
                        || "peerjs.min.js".equals(name)) mime = "text/javascript";
                else return notFound();
                try {
                    java.io.InputStream in = context.getAssets().open("tabcast/" + name);
                    if ("config.js".equals(name)) {
                        String lan = TabCastService.lanHost(context);
                        if (lan != null) {
                            String near = TabCastService.nearIdsJson();
                            // The page runs on this phone: dial loopback, not the
                            // wifi IP. Cleartext ws:// to a LAN IP is blocked by
                            // Android WebView (ERR_CLEARTEXT_NOT_PERMITTED,
                            // verified via DevTools); 127.0.0.1 is exempt. The
                            // extension still uses the wifi IP from the PC.
                            byte[] pre = ("window.NOVA_LAN={\"host\":\"127.0.0.1\",\"port\":"
                                    + TabCastSignalServer.PORT + "};\n"
                                    + "window.NOVA_LAN_IP=\"" + lan + "\";\n"
                                    + (near != null ? "window.NOVA_NEAR=" + near + ";\n" : ""))
                                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                            byte[] body = readAll(in);
                            byte[] both = new byte[pre.length + body.length];
                            System.arraycopy(pre, 0, both, 0, pre.length);
                            System.arraycopy(body, 0, both, pre.length, body.length);
                            return new WebResourceResponse(mime, "utf-8",
                                    new ByteArrayInputStream(both));
                        }
                    }
                    return new WebResourceResponse(mime, "utf-8", in);
                } catch (IOException e) {
                    return notFound();
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                return !HOST.equals(request.getUrl().getHost());
            }
        });
        return view;
    }

    /** Loads the receiver page. Split from creation so the service can put
     *  the WebView in a full-size (offscreen) window first: loading while
     *  the window is 1x1 makes Chromium lock in that tiny viewport scale
     *  and the page stays super-zoomed after the window grows. */
    static void loadReceiverPage(WebView view) {
        // https on purpose (as in every version before 2b448fc): the page
        // needs a secure context for RTCPeerConnection (audio/video/data
        // control) and crypto.subtle. LAN signaling still works because
        // the injected endpoint is loopback ws://127.0.0.1, which is
        // exempt from both mixed-content and Android cleartext rules
        // (the wifi-IP ws:// form dies with ERR_CLEARTEXT_NOT_PERMITTED).
        view.loadUrl("https://" + HOST + "/index.html");
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private static WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8",
                new ByteArrayInputStream(new byte[0]));
    }

    /** Embedded fallback WebView (no overlay permission). */
    private void startEmbedded() {
        if (webView != null || overlayMode) return;
        try {
            webView = createReceiverWebView(context, null);
        } catch (RuntimeException e) {
            addView(text("Android System WebView unavailable", 14f, NovaTheme.DIM));
            return;
        }
        addView(webView, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loadReceiverPage(webView);
    }

    private void syncOverlay() {
        if (!overlayMode) return;
        boolean show = getVisibility() == View.VISIBLE && isShown()
                && getWindowVisibility() == View.VISIBLE
                && getWidth() > 0 && getHeight() > 0;
        if (!show) {
            TabCastService.collapse();
            return;
        }
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        TabCastService.showAt(context, loc[0], loc[1], getWidth(), getHeight());
    }

    /** Keeps a visible pane matched to a live service session: restarts the
     *  session after an in-page Disconnect, and drops to the embedded
     *  fallback if the overlay window turned out to be unavailable. */
    private final Runnable watcher = new Runnable() {
        @Override
        public void run() {
            if (!overlayMode) return;
            android.os.PowerManager pm = (android.os.PowerManager)
                    context.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) {
                TabCastService.collapse();
                handler.postDelayed(this, WATCHER_MS);
                return;
            }
            if (TabCastService.overlayUnavailable()) {
                overlayMode = false;
                fallback = true;
                startEmbedded();
                return;
            }
            if (!TabCastService.isRunning()) {
                // After the notification Disconnect, do not resurrect the
                // session in the background; a shown pane (or fresh attach)
                // re-arms it.
                boolean shown = getVisibility() == View.VISIBLE && isShown()
                        && getWindowVisibility() == View.VISIBLE;
                if (!TabCastService.isExplicitlyStopped() || shown) {
                    TabCastService.ensure(context);
                }
            }
            syncOverlay();
            handler.postDelayed(this, WATCHER_MS);
        }
    };

    private final View.OnLayoutChangeListener layoutListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> syncOverlay();

    // Window-wide layout passes also fire when an ancestor window is dragged
    // (this pane's own bounds within its parent do not change then), which
    // is when the overlay must follow. Registered on the captured observer
    // and removed with that same reference on detach.
    private final android.view.ViewTreeObserver.OnGlobalLayoutListener globalLayoutListener =
            this::syncOverlay;

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        setKeepScreenOn(true);
        addOnLayoutChangeListener(layoutListener);
        windowObserver = getViewTreeObserver();
        if (windowObserver.isAlive()) {
            windowObserver.addOnGlobalLayoutListener(globalLayoutListener);
        }
        if (!fallback && Settings.canDrawOverlays(context)) {
            overlayMode = true;
            TabCastService.clearUnavailable();
            TabCastService.ensure(context);
            handler.post(this::syncOverlay);
            handler.removeCallbacks(watcher);
            handler.postDelayed(watcher, WATCHER_MS);
        } else {
            startEmbedded();
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncOverlay();
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(watcher);
        removeOnLayoutChangeListener(layoutListener);
        if (windowObserver != null && windowObserver.isAlive()) {
            windowObserver.removeOnGlobalLayoutListener(globalLayoutListener);
        }
        windowObserver = null;
        if (overlayMode) {
            // Keep the stream alive in the background service.
            TabCastService.collapse();
        } else if (webView != null) {
            removeView(webView);
            webView.destroy();
            webView = null;
        }
        super.onDetachedFromWindow();
    }
}
