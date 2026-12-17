package com.novaos.launcher;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/**
 * TabCast receiver: plays audio/video streamed from the TabCast Chrome extension.
 * The page ships in assets/tabcast and is served from a private https origin, so it
 * opens without a network round trip; only signaling and WebRTC use the network.
 * Closing the window detaches the pane and ends the stream; minimizing keeps it playing.
 */
final class NovaTabCastPane extends NovaToolPane {
    private static final String HOST = "tabcast.nova.invalid";
    private WebView webView;

    NovaTabCastPane(Context context) {
        super(context);
        setBackgroundColor(0xFF0A0B0D);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void start() {
        if (webView != null) return;
        try {
            webView = new WebView(context);
        } catch (RuntimeException e) {
            addView(text("Android System WebView unavailable", 14f, NovaTheme.DIM));
            return;
        }
        webView.setBackgroundColor(Color.TRANSPARENT);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view,
                    WebResourceRequest request) {
                if (!HOST.equals(request.getUrl().getHost())) return null;
                String name = request.getUrl().getLastPathSegment();
                String mime;
                if ("index.html".equals(name)) mime = "text/html";
                else if ("app.js".equals(name) || "config.js".equals(name)
                        || "peerjs.min.js".equals(name)) mime = "text/javascript";
                else return notFound();
                try {
                    return new WebResourceResponse(mime, "utf-8",
                            context.getAssets().open("tabcast/" + name));
                } catch (IOException e) {
                    return notFound();
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !HOST.equals(request.getUrl().getHost());
            }
        });
        addView(webView, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        webView.loadUrl("https://" + HOST + "/index.html");
    }

    private static WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8",
                new ByteArrayInputStream(new byte[0]));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        setKeepScreenOn(true);
        start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (webView != null) {
            removeView(webView);
            webView.destroy();
            webView = null;
        }
        super.onDetachedFromWindow();
    }
}
