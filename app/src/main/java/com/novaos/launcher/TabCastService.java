package com.novaos.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

/**
 * Keeps the TabCast receiver alive in the background. The receiver WebView
 * lives in this foreground service's own overlay window (never
 * reparented, like the music embed), sized over the pane while it is
 * visible and parked offscreen at the same full size while backgrounded,
 * so the page keeps reporting "visible" and audio/WebRTC keep running
 * after NOVA is left, the pane is minimized or closed, or the screen
 * locks. (Full-size offscreen instead of 1x1: a page loaded at 1x1 locks
 * in that viewport scale and renders super-zoomed.) Closing/minimizing the pane is
 * not a stop; only the in-page Disconnect button or the notification's
 * Disconnect action tears the session down.
 *
 * Fail-safe: the page re-arms itself after a sudden cut (see app.js), and
 * this service polls the page health every few seconds; if signaling is
 * dead, the media path failed, or Chromium paused the audio while a stream
 * is armed, it calls the page's recover hook - evaluateJavascript still
 * runs even when the page's own timers are throttled in the background.
 */
public final class TabCastService extends Service {
    static final String ACTION_START = "com.novaos.launcher.TABCAST_START";
    static final String ACTION_STOP = "com.novaos.launcher.TABCAST_STOP";
    private static final String CHANNEL_ID = "nova_tabcast";
    private static final int NOTIFICATION_ID = 9107;
    private static final String PREFS = "nova_launcher";
    private static final String KEY_WANT_LIVE = "tabcast_want_live";
    private static final long WATCHDOG_MS = 4000L;
    private static final long WAKELOCK_TIMEOUT_MS = 30L * 60L * 1000L;
    private static final int OFFSCREEN_X = -10000;

    static volatile TabCastService instance;
    static WebView heldView;
    static volatile boolean running;
    static volatile boolean overlayUnavailable;
    /** Set by the notification Disconnect action; the pane watcher must not
     *  resurrect the session in the background while this is set (only a
     *  shown pane or a fresh attach clears it via ensure()). */
    static volatile boolean explicitlyStopped;
    static String stateText = "Ready";
    static boolean wantLive;
    static volatile String tabcastCode = "";
    static volatile String tabcastStats = "";
    private TabCastSignalServer signalServer;

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;
    private int winX = Integer.MIN_VALUE;
    private int winY;
    private int winW = 1;
    private int winH = 1;
    private boolean winTouchable;
    private int peerDeadPolls;
    private int idlePolls;
    private int mediaDeadPolls;

    // ------------------------------------------------------------------ static entry points

    static boolean isRunning() {
        return running && heldView != null;
    }

    static boolean overlayUnavailable() {
        return overlayUnavailable;
    }

    static void clearUnavailable() {
        overlayUnavailable = false;
    }

    static boolean isExplicitlyStopped() {
        return explicitlyStopped;
    }

    /** Starts the service (and receiver) if needed. Returns false when the
     *  foreground start was refused; the pane then falls back to embedding
     *  the WebView itself. */

    static boolean ensure(Context context) {
        if (instance != null && heldView != null) return true;
        if (overlayUnavailable) return false;
        explicitlyStopped = false;
        try {
            context.startForegroundService(new Intent(context, TabCastService.class)
                    .setAction(ACTION_START));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Sizes the receiver overlay over the pane while it is visible. */
    static void showAt(Context context, int x, int y, int w, int h) {
        TabCastService s = instance;
        if (s == null) {
            ensure(context);
            return;
        }
        s.applyWindow(x, y, Math.max(1, w), Math.max(1, h), true);
    }

    /** Parks the receiver offscreen at its last shown size (page stays
     *  visible; keeping the size avoids viewport-scale thrash/zoom). */
    static void collapse() {
        TabCastService s = instance;
        if (s != null) {
            int w = s.winW > 1 ? s.winW : 1;
            int h = s.winH > 1 ? s.winH : 1;
            s.applyWindow(OFFSCREEN_X, 0, w, h, false);
        }
    }

    // ------------------------------------------------------------------ service lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        wantLive = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_WANT_LIVE, false);
        if (wantLive) stateText = "Connection lost - waiting to reconnect";
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            // Tell the sender we are leaving, then tear down shortly after.
            if (heldView != null) {
                try {
                    heldView.evaluateJavascript(
                            "window.__tabCastBye && window.__tabCastBye()", null);
                } catch (RuntimeException ignored) { }
            }
            handler.postDelayed(() -> teardown(true), 350L);
            return START_NOT_STICKY;
        }
        if (!ensureView()) {
            // Overlay window refused (permission gone): flag it so the pane
            // falls back to embedding, and do not linger as a zombie service.
            overlayUnavailable = true;
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification note = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, note,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, note);
        }
        startWatchdog();
        return START_STICKY;
    }

    private void startSignalServer() {
        if (signalServer != null) signalServer.stop();
        signalServer = new TabCastSignalServer();
        signalServer.start();
        if (nearIds == null) computeNearIdsAsync();
    }

    static volatile String[] nearIds;

    static String nearIdsJson() {
        String[] ids = nearIds;
        if (ids == null) return null;
        StringBuilder js = new StringBuilder("[");
        for (int i = 0; i < ids.length; i++) {
            if (i > 0) js.append(',');
            js.append('"').append(ids[i]).append('"');
        }
        return js.append(']').toString();
    }

    /** Near-rendezvous ids (shared public-IP hash slots) computed in Java:
     *  the receiver page is served over http for LAN signaling, where
     *  crypto.subtle (used by the page-side tabcastNearIds) is unavailable. */
    private void computeNearIdsAsync() {
        Thread t = new Thread(() -> {
            String ip = "";
            for (String u : new String[]{
                    "https://api.ipify.org?format=json",
                    "https://api64.ipify.org?format=json"}) {
                try {
                    java.net.HttpURLConnection c =
                            (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                    c.setConnectTimeout(6000);
                    c.setReadTimeout(6000);
                    java.io.InputStream in = c.getInputStream();
                    java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                    byte[] chunk = new byte[4096];
                    int n;
                    while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
                    in.close();
                    String body = buf.toString("UTF-8");
                    int a = body.indexOf("\"ip\"");
                    int colon = a >= 0 ? body.indexOf(':', a) : -1;
                    int q1 = colon >= 0 ? body.indexOf('"', colon) : -1;
                    int q2 = q1 >= 0 ? body.indexOf('"', q1 + 1) : -1;
                    if (q2 > q1 + 1) {
                        ip = body.substring(q1 + 1, q2);
                        break;
                    }
                } catch (Exception ignored) { }
            }
            if (ip.isEmpty()) return;
            try {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                byte[] d = md.digest(("novatc1|" + ip).getBytes("UTF-8"));
                StringBuilder h = new StringBuilder();
                for (byte b : d) h.append(String.format("%02x", b));
                String hex = h.toString().substring(0, 20);
                String[] ids = new String[4];
                for (int i = 0; i < 4; i++) ids[i] = "tcnear-" + hex + "-" + i;
                nearIds = ids;
                WebView v = heldView;
                if (v != null) {
                    v.evaluateJavascript("window.NOVA_NEAR=" + nearIdsJson(), null);
                }
            } catch (Exception ignored) { }
        }, "NovaTabCastNear");
        t.setDaemon(true);
        t.start();
    }

    private void stopSignalServer() {
        TabCastSignalServer s = signalServer;
        signalServer = null;
        if (s != null) s.stop();
    }

    static String lanHost(Context c) {
        TabCastService s = instance;
        return s != null && s.signalServer != null ? s.signalServer.hostIp(c) : null;
    }

    static String lanEndpoint(Context c) {
        TabCastService s = instance;
        return s != null && s.signalServer != null ? s.signalServer.endpoint(c) : null;
    }

    static void shutdownNow() {
        stopForScreenOff();
    }

    /** Screen off: end the WebView, signaling listener, wakelock and FGS
     *  immediately. A visible pane may re-create it after the next screen-on. */
    static void stopForScreenOff() {
        TabCastService s = instance;
        if (s != null) s.handler.post(() -> s.teardown(true));
    }

    static void stopNow(Context c) {
        try {
            c.startService(new Intent(c, TabCastService.class).setAction(ACTION_STOP));
        } catch (RuntimeException ignored) { }
    }

    private boolean ensureView() {
        if (heldView != null && heldView.getParent() != null) return true;
        if (heldView != null) {
            // Removed from its window but never destroyed (e.g. teardown raced
            // a re-ensure): destroy it instead of leaking a second WebView.
            try { heldView.destroy(); } catch (RuntimeException ignored) { }
            heldView = null;
            running = false;
        }
        if (wm == null || lp == null) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            lp = new WindowManager.LayoutParams(
                    Math.max(1, dm.widthPixels), Math.max(1, dm.heightPixels),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.x = OFFSCREEN_X;
            lp.y = 0;
        }
        startSignalServer();
        WebView view;
        try {
            view = NovaTabCastPane.createReceiverWebView(
                    getApplicationContext(), new TabCastBridge());
        } catch (RuntimeException e) {
            return false;
        }
        try {
            wm.addView(view, lp);
        } catch (RuntimeException e) {
            try { view.destroy(); } catch (RuntimeException ignored) { }
            return false;
        }
        heldView = view;
        running = true;
        winX = Integer.MIN_VALUE;
        // Load only now that the window has a sane full size (offscreen):
        // loading at 1x1 locks Chromium into that viewport scale.
        NovaTabCastPane.loadReceiverPage(view);
        applyWindow(OFFSCREEN_X, 0, lp.width, lp.height, false);
        return true;
    }

    private void applyWindow(int x, int y, int w, int h, boolean touchable) {
        if (heldView == null || wm == null || lp == null) return;
        if (x == winX && y == winY && w == winW && h == winH && touchable == winTouchable) return;
        boolean comingFront = touchable && !winTouchable;
        if (comingFront) {
            // Same overlay type as the island: keep the island pill above
            // this window while the pane is showing.
            IslandOverlayService.raiseWindows();
        }
        winX = x;
        winY = y;
        winW = w;
        winH = h;
        winTouchable = touchable;
        lp.x = x;
        lp.y = y;
        lp.width = w;
        lp.height = h;
        if (touchable) {
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        try {
            wm.updateViewLayout(heldView, lp);
        } catch (RuntimeException ignored) { }
    }

    // ------------------------------------------------------------------ page bridge

    private final class TabCastBridge {
        @JavascriptInterface
        public void onState(String state, String detail, boolean live) {
            handler.post(() -> handleState(state, detail, live));
        }
    }

    private void handleState(String state, String detail, boolean live) {
        if (state == null) return;
        wantLive = live;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_WANT_LIVE, live).apply();
        switch (state) {
            case "ready":
                if (detail != null && !detail.isEmpty()) tabcastCode = detail;
                stateText = detail == null || detail.isEmpty()
                        ? "Ready" : "Ready - code " + detail;
                releaseWakeLock();
                break;
            case "request":
                stateText = "Connection request" + (detail == null || detail.isEmpty()
                        ? "" : " from " + detail) + " - open TabCast to accept";
                releaseWakeLock();
                break;
            case "waiting":
                stateText = "Reconnecting...";
                if (live) acquireWakeLock();
                break;
            case "live":
                stateText = "Playing" + (detail == null || detail.isEmpty()
                        ? "" : " from " + detail);
                acquireWakeLock();
                break;
            case "lost":
                stateText = "Connection lost - waiting to reconnect";
                if (live) acquireWakeLock();
                break;
            case "stopped":
                // In-page Disconnect: the page is necessarily covering the
                // pane right now, so reset to a fresh ready receiver in
                // place. A stopped event arriving while backgrounded (not
                // reachable by touch) tears the session down fully.
                if (winTouchable) {
                    restartInPlace();
                } else {
                    teardown(true);
                }
                return;
            default:
                break;
        }
        IslandOverlayService.pokeTabCast();
        refreshNotification();
    }

    // ------------------------------------------------------------------ watchdog

    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (instance != TabCastService.this || heldView == null) return;
            try {
                heldView.evaluateJavascript(
                        "window.__tabcastHealth ? window.__tabcastHealth() : ''",
                        TabCastService.this::onHealth);
            } catch (RuntimeException ignored) { }
            handler.postDelayed(this, WATCHDOG_MS);
        }
    };

    private void startWatchdog() {
        handler.removeCallbacks(watchdog);
        handler.postDelayed(watchdog, WATCHDOG_MS);
    }

    /** Health: peerOpen|connOpen|accepted|wantLive|pcState|hasStream|audioPaused */
    private void onHealth(String value) {
        if (value == null || heldView == null) return;
        String result = value.replace("\"", "").trim();
        if (result.isEmpty()) return;
        String[] p = result.split("\\|", -1);
        if (p.length < 5) return;
        boolean peerOpen = "1".equals(p[0]);
        boolean connOpen = "1".equals(p[1]);
        boolean accepted = "1".equals(p[2]);
        boolean live = "1".equals(p[3]);
        String pc = p[4];
        boolean hasStream = p.length > 5 && "1".equals(p[5]);
        boolean audioPaused = p.length > 6 && "1".equals(p[6]);
        if (p.length > 7) {
            String[] st = p[7].split(",", -1);
            String next = "";
            if (st.length >= 5 && !"0".equals(st[0]) && !"0".equals(st[1])) {
                next = st[0] + "x" + st[1] + " \u00B7 " + st[2] + "fps \u00B7 " + st[3] + " Mbps";
            }
            if (!next.equals(tabcastStats)) {
                tabcastStats = next;
                IslandOverlayService.pokeTabCast();
            }
        }

        // Keep the Java-side armed flag in step with the page (page reloads
        // after a sticky restart restore it from localStorage).
        if (live != wantLive) {
            wantLive = live;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_WANT_LIVE, live).apply();
        }

        boolean recover = false;
        if (live && !peerOpen) {
            // Signaling dead while armed: give the page's own retry a couple
            // of polls, then nudge it (its timers may be starved).
            if (++peerDeadPolls >= 2) recover = true;
        } else {
            peerDeadPolls = 0;
        }
        if (live && accepted) {
            if ("failed".equals(pc) || "closed".equals(pc)) {
                recover = true;
            } else if ("disconnected".equals(pc)) {
                if (++mediaDeadPolls >= 3) recover = true;
            } else if ("connected".equals(pc) && hasStream && audioPaused) {
                // Chromium paused the audio (backgrounding): resume it.
                recover = true;
            }
        }
        if (!live || !"disconnected".equals(pc)) mediaDeadPolls = 0;
        // Screen off and nobody casting: release the receiver WebView (the
        // big RAM chunk) after ~2 minutes idle. Not an explicit stop, so
        // the pane watcher re-ensures it next time TabCast is opened.
        boolean interactive = true;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            interactive = pm == null || pm.isInteractive();
        } catch (RuntimeException ignored) { }
        if (!interactive && !live && !connOpen) {
            if (++idlePolls >= 30) {
                idlePolls = 0;
                teardown(false);
                return;
            }
        } else {
            idlePolls = 0;
        }
        if (recover) {
            peerDeadPolls = 0;
            mediaDeadPolls = 0;
            try {
                heldView.evaluateJavascript(
                        "window.__tabCastRecover && window.__tabCastRecover()", null);
            } catch (RuntimeException ignored) { }
        }
    }

    // ------------------------------------------------------------------ wake lock / notification

    private void acquireWakeLock() {
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return;
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NovaTabCast:stream");
        }
        try {
            // Refresh on every arm so a long cast keeps the lock past the
            // timeout; the timeout only bounds a lock nobody releases.
            if (wakeLock.isHeld()) wakeLock.release();
            wakeLock.acquire(WAKELOCK_TIMEOUT_MS);
        } catch (RuntimeException ignored) { }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (RuntimeException ignored) { }
    }

    private Notification buildNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "TabCast", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(channel);
        }
        Intent open = new Intent(this, NovaAppActivity.class);
        open.putExtra(NovaAppActivity.EXTRA_TOOL, "tabcast");
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stopIntent = new Intent(this, TabCastService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_radio)
                .setContentTitle("TabCast")
                .setContentText(stateText)
                .setContentIntent(content)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE);
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", stopPi);
        return b.build();
    }

    private void refreshNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification());
    }

    // ------------------------------------------------------------------ teardown

    /** Fresh receiver page in the same service (in-page Disconnect while
     *  the pane is visible): same code, trust already cleared by the page. */
    private void restartInPlace() {
        releaseWakeLock();
        wantLive = false;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_WANT_LIVE, false).apply();
        stateText = "Ready";
        int x = winX, y = winY, w = winW, h = winH;
        destroyHeldView();
        if (!ensureView()) {
            overlayUnavailable = true;
            teardown(true);
            return;
        }
        refreshNotification();
        if (w > 1) applyWindow(x, y, w, h, true);
    }

    private void destroyHeldView() {
        WebView view = heldView;
        heldView = null;
        running = false;
        winX = Integer.MIN_VALUE;
        winW = 1;
        winH = 1;
        winTouchable = false;
        if (view != null) {
            if (wm != null) {
                try { wm.removeView(view); } catch (RuntimeException ignored) { }
            }
            try { view.destroy(); } catch (RuntimeException ignored) { }
        }
    }

    private void teardown(boolean explicit) {
        handler.removeCallbacks(watchdog);
        releaseWakeLock();
        stopSignalServer();
        if (explicit) explicitlyStopped = true;
        wantLive = false;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_WANT_LIVE, false).apply();
        stateText = "Ready";
        if (instance == this) instance = null;
        destroyHeldView();
        try { stopForeground(true); } catch (RuntimeException ignored) { }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(watchdog);
        releaseWakeLock();
        stopSignalServer();
        if (heldView != null) {
            WebView view = heldView;
            heldView = null;
            running = false;
            if (wm != null) {
                try { wm.removeView(view); } catch (RuntimeException ignored) { }
            }
            try { view.destroy(); } catch (RuntimeException ignored) { }
        }
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
