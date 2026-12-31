package com.novaos.launcher;

import android.content.Context;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Real finger tracking over every app, via Shizuku: a shell-side `getevent` writes touch events to
 * private files that are tailed here. Gives exact down/move/up and coordinates, which accessibility cannot.
 * Records from every direct touchscreen candidate (some devices expose two, e.g. a raw panel
 * device plus a vendor ts device): whichever stream actually reports finger events drives the
 * listener, each mapped with its own coordinate range.
 */
final class TouchWatch {
    interface Listener {
        void onDown(float x, float y);
        void onMove(float x, float y);
        void onUp();
    }

    private static final Pattern RANGE = Pattern.compile("\\b(0035|0036)\\s*:\\s*value\\s+-?\\d+,\\s*min\\s+(-?\\d+),\\s*max\\s+(\\d+)");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final class Stream {
        String dev;
        String name = "";
        int maxX, maxY;
        File file;
        RandomAccessFile raf;
        long pos;
        final StringBuilder pending = new StringBuilder();
        int rx, ry, slot;
        boolean down, wasDown, moved;
    }

    private final Context app;
    private final Listener l;
    private volatile boolean running;
    private volatile boolean starting;
    private Thread reader;
    private final List<Stream> streams = new ArrayList<>();

    TouchWatch(Context c, Listener l) {
        this.app = c.getApplicationContext();
        this.l = l;
    }

    private static volatile String status = "Starting";
    static String status() { return status; }

    boolean running() { return running; }

    void start() {
        if (running || starting) return;
        if (StatsStore.trackingPaused(app)) { status = "Paused (Tracking off)"; return; }
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    app.getSystemService(android.content.Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) { status = "Screen off"; return; }
        } catch (RuntimeException ignored) { }
        NovaShizuku.init(app);
        boolean shizuku = NovaShizuku.binderAlive() && NovaShizuku.granted();
        if (!shizuku) { status = "Needs Shizuku"; return; }
        File dir = app.getExternalFilesDir(null);
        if (dir == null) { status = "No storage"; return; }
        status = "Finding touchscreen";
        starting = true;
        NovaShizuku.exec(app, "/system/bin/getevent -p", (ok, out) -> {
            if (!ok || out == null) { starting = false; status = "Shizuku shell not ready"; return; }
            List<Stream> found = parseDevices(out);
            if (found.isEmpty()) { starting = false; status = "No touchscreen found"; return; }
            streams.clear();
            for (int i = 0; i < found.size(); i++) {
                Stream st = found.get(i);
                st.file = new File(dir, "touch" + i + ".log");
                streams.add(st);
            }
            launch();
        });
    }

    private static List<Stream> parseDevices(String out) {
        List<Stream> found = new ArrayList<>();
        String cur = null, curName = "";
        int tx = 0, ty = 0;
        boolean hx = false, hy = false, direct = false, btnTouch = false;
        for (String line : out.split("\n")) {
            String t = line.trim();
            if (t.startsWith("add device")) {
                addCandidate(found, cur, curName, tx, ty, hx, hy, direct, btnTouch);
                int i = t.indexOf("/dev/input/");
                cur = i >= 0 ? t.substring(i).trim() : null;
                curName = "";
                hx = hy = direct = btnTouch = false; tx = ty = 0;
                continue;
            }
            if (t.startsWith("name:")) {
                curName = t.substring(5).trim().toLowerCase(Locale.US);
                continue;
            }
            if (t.contains("INPUT_PROP_DIRECT")) direct = true;
            if (t.contains("014a")) btnTouch = true;
            Matcher m = RANGE.matcher(line);
            if (m.find()) {
                if ("0035".equals(m.group(1))) { hx = true; tx = Integer.parseInt(m.group(3)); }
                else { hy = true; ty = Integer.parseInt(m.group(3)); }
            }
        }
        addCandidate(found, cur, curName, tx, ty, hx, hy, direct, btnTouch);
        found.sort((a, b) -> Long.compare(deviceScore(b), deviceScore(a)));
        while (found.size() > 2) found.remove(found.size() - 1);
        return found;
    }

    private static void addCandidate(List<Stream> out, String path, String name,
                                     int tx, int ty, boolean hx, boolean hy,
                                     boolean direct, boolean btnTouch) {
        if (path == null || !hx || !hy || !direct || !btnTouch || tx <= 0 || ty <= 0) return;
        Stream st = new Stream();
        st.dev = path;
        st.name = name == null ? "" : name;
        st.maxX = tx;
        st.maxY = ty;
        out.add(st);
    }

    /** Real touch panels win: name hints first, then largest ABS range. */
    private static long deviceScore(Stream st) {
        long sc = (long) st.maxX * (long) st.maxY;
        String n = st.name + " " + st.dev;
        if (n.contains("touch") || n.contains("fts") || n.contains("goodix")
                || n.contains("syna") || n.contains("ilitek") || n.contains("capacitive")
                || n.contains("nvt") || n.contains("tcm") || n.contains("gt9")
                || n.contains("focal") || n.contains("vivo_ts")) {
            sc += 1L << 40;
        }
        return sc;
    }

    private void launch() {
        // Kill previous readers by exact process name (-x): -f patterns
        // match this very sh -c command line (it contains the launch text)
        // and SIGTERM the launcher shell itself (exit=143).
        // The app creates + world-writes the log files itself: the shell
        // user service runs in this app's mount namespace, where shell-side
        // truncation/creation in our files dir can fail (non-zero exit).
        // getevent then only appends (O_APPEND), which also makes the
        // reader's own truncation safe.
        for (Stream st : streams) {
            try {
                new FileOutputStream(st.file).close();
                android.system.Os.chmod(st.file.getAbsolutePath(), 0666);
                File err = new File(st.file.getAbsolutePath() + ".err");
                new FileOutputStream(err).close();
                android.system.Os.chmod(err.getAbsolutePath(), 0666);
            } catch (Exception ignored) { }
        }
        StringBuilder cmd = new StringBuilder("/system/bin/pkill -x getevent >/dev/null 2>&1; ");
        for (Stream st : streams) {
            String f = st.file.getAbsolutePath();
            // Plain backgrounded getevent (orphaned to init when the
            // launcher shell exits): verified on-device. setsid/subshell
            // variants die silently in the user-service context.
            cmd.append("/system/bin/getevent -t ").append(st.dev)
                    .append(" >> '").append(f).append("' 2>> '").append(f).append(".err' & ");
        }
        NovaShizuku.exec(app, cmd.toString(), (ok, out) -> {
            starting = false;
            if (!ok) {
                String tail = out == null ? "" : out.trim();
                int nl = tail.lastIndexOf('\n');
                if (nl >= 0) tail = tail.substring(nl + 1);
                status = "Couldn't start reader" + (tail.isEmpty() ? "" : " \u00B7 " + tail);
                return;
            }
            running = true;
            status = "Waiting for touch";
            reader = new Thread(this::loop, "NOVA-TouchWatch");
            reader.setDaemon(true);
            reader.start();
        });
    }

    void stop() {
        running = false;
        starting = false;
        if (NovaShizuku.canUse()) NovaShizuku.exec(app, "/system/bin/pkill -x getevent >/dev/null 2>&1", null);
    }

    /** Master tracking pause: kill every finger stream right now. */
    static void stopAll(Context c) {
        NovaShizuku.init(c);
        if (NovaShizuku.canUse()) {
            NovaShizuku.exec(c, "/system/bin/pkill -x getevent >/dev/null 2>&1", null);
        }
        status = "Paused (Tracking off)";
    }

    private void loop() {
        long lastByteMs = System.currentTimeMillis();
        try {
            while (running) {
                boolean anyBytes = false;
                for (Stream st : streams) {
                    if (tail(st)) {
                        anyBytes = true;
                        lastByteMs = System.currentTimeMillis();
                    }
                }
                if (anyBytes) continue;
                if (System.currentTimeMillis() - lastByteMs > 60000L) {
                    status = "Reader stale \u00B7 restarting";
                    break;
                }
                Thread.sleep(25);
            }
        } catch (Exception ignored) {
        } finally {
            running = false;
            for (Stream st : streams) {
                try { if (st.raf != null) st.raf.close(); } catch (Exception ignored) { }
                st.raf = null;
            }
        }
    }

    private boolean tail(Stream st) throws Exception {
        if (st.raf == null) {
            try { st.raf = new RandomAccessFile(st.file, "r"); }
            catch (Exception e) { return false; }
        }
        long len = st.raf.length();
        if (len < st.pos) st.pos = 0;
        if (len == st.pos) return false;
        int n = (int) Math.min(len - st.pos, 65536);
        byte[] buf = new byte[n];
        st.raf.seek(st.pos);
        int got = st.raf.read(buf);
        if (got <= 0) return false;
        st.pos += got;
        if (st.pos > 6L * 1024 * 1024) {
            try {
                st.raf.setLength(0);
                st.raf.seek(0);
                st.pos = 0;
                st.pending.setLength(0);
            } catch (Exception ignored) { }
        }
        st.pending.append(new String(buf, 0, got, "US-ASCII"));
        int nl;
        while ((nl = st.pending.indexOf("\n")) >= 0) {
            String line = st.pending.substring(0, nl);
            st.pending.delete(0, nl + 1);
            parseLine(st, line);
        }
        return true;
    }

    private void parseLine(Stream st, String line) {
        int rb = line.indexOf(']');
        if (rb < 0) return;
        String[] p = line.substring(rb + 1).trim().split("\\s+");
        if (p.length > 3 && p[0].endsWith(":")) p = java.util.Arrays.copyOfRange(p, 1, p.length);
        if (p.length < 3) return;
        int type, code;
        long val;
        try {
            type = Integer.parseInt(p[0], 16);
            code = Integer.parseInt(p[1], 16);
            val = Long.parseLong(p[2], 16);
        } catch (NumberFormatException e) { return; }
        if (type == 3) {
            if (code == 0x2f) st.slot = (int) val;
            else if (st.slot == 0 && code == 0x35) { st.rx = (int) val; st.moved = true; }
            else if (st.slot == 0 && code == 0x36) { st.ry = (int) val; st.moved = true; }
            else if (st.slot == 0 && code == 0x39) { st.down = val != 0xFFFFFFFFL; }
        } else if (type == 1 && code == 0x14a) {
            st.down = val != 0;
        } else if (type == 0 && code == 0) {
            if (st.down && !st.wasDown) {
                status = "Tracking";
                float[] xy = map(st, st.rx, st.ry);
                final float x = xy[0], y = xy[1];
                MAIN.post(() -> l.onDown(x, y));
            } else if (st.down && st.moved) {
                float[] xy = map(st, st.rx, st.ry);
                // Coalesce: at most one pending move post; it reads the newest position.
                moveX = xy[0];
                moveY = xy[1];
                if (!movePending) {
                    movePending = true;
                    MAIN.post(moveTask);
                }
            } else if (!st.down && st.wasDown) {
                boolean anyDown = false;
                for (Stream o : streams) anyDown |= o.down;
                if (!anyDown) MAIN.post(l::onUp);
            }
            st.wasDown = st.down;
            st.moved = false;
        }
    }

    private volatile float moveX, moveY;
    private volatile boolean movePending;
    private final Runnable moveTask = new Runnable() {
        @Override public void run() {
            movePending = false;
            l.onMove(moveX, moveY);
        }
    };

    private final Point cachedReal = new Point();
    private int cachedRotation;
    private long cachedAtMs;

    private float[] map(Stream st, int rx, int ry) {
        long nowMs = android.os.SystemClock.uptimeMillis();
        if (cachedAtMs == 0L || nowMs - cachedAtMs > 800L) {
            WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            Display d = wm.getDefaultDisplay();
            d.getRealSize(cachedReal);
            cachedRotation = d.getRotation();
            cachedAtMs = nowMs;
        }
        Point real = cachedReal;
        int pw = Math.min(real.x, real.y), ph = Math.max(real.x, real.y);
        float fx = st.maxX > 0 ? rx / (float) st.maxX : 0f;
        float fy = st.maxY > 0 ? ry / (float) st.maxY : 0f;
        switch (cachedRotation) {
            case Surface.ROTATION_90: return new float[]{fy * ph, (1f - fx) * pw};
            case Surface.ROTATION_180: return new float[]{(1f - fx) * pw, (1f - fy) * ph};
            case Surface.ROTATION_270: return new float[]{(1f - fy) * ph, fx * pw};
            default: return new float[]{fx * pw, fy * ph};
        }
    }
}
