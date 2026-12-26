package com.novaos.launcher;

import android.content.Context;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Real finger tracking over every app, via Shizuku: a shell-side `getevent` writes touch events to a
 * private file that is tailed here. Gives exact down/move/up and coordinates, which accessibility cannot.
 */
final class TouchWatch {
    interface Listener {
        void onDown(float x, float y);
        void onMove(float x, float y);
        void onUp();
    }

    private static final Pattern RANGE = Pattern.compile("\\b(0035|0036)\\s*:\\s*value\\s+-?\\d+,\\s*min\\s+(-?\\d+),\\s*max\\s+(\\d+)");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private final Context app;
    private final Listener l;
    private volatile boolean running;
    private volatile boolean starting;
    private Thread reader;
    private int maxX, maxY;
    private File file;

    TouchWatch(Context c, Listener l) {
        this.app = c.getApplicationContext();
        this.l = l;
    }

    private static volatile String status = "Starting";
    static String status() { return status; }

    boolean running() { return running; }

    void start() {
        if (running || starting) return;
        NovaShizuku.init(app);
        if (!NovaShizuku.binderAlive()) { status = "Shizuku not running"; return; }
        if (!NovaShizuku.granted()) { status = "Shizuku access not granted"; return; }
        File dir = app.getExternalFilesDir(null);
        if (dir == null) { status = "No storage"; return; }
        status = "Finding touchscreen";
        file = new File(dir, "touch.log");
        starting = true;
        NovaShizuku.exec(app, "getevent -p", (ok, out) -> {
            if (!ok || out == null) { starting = false; status = "Shizuku shell not ready"; return; }
            String dev = null, cur = null, curName = "";
            int mx = 0, my = 0, tx = 0, ty = 0;
            boolean hx = false, hy = false;
            long bestScore = -1;
            for (String line : out.split("\n")) {
                String t = line.trim();
                if (t.startsWith("add device")) {
                    if (cur != null && hx && hy) {
                        long sc = deviceScore(cur, curName, tx, ty);
                        if (sc > bestScore) { bestScore = sc; dev = cur; mx = tx; my = ty; }
                    }
                    int i = t.indexOf("/dev/input/");
                    cur = i >= 0 ? t.substring(i).trim() : null;
                    curName = "";
                    hx = hy = false; tx = ty = 0;
                    continue;
                }
                if (t.startsWith("name:")) {
                    curName = t.substring(5).trim().toLowerCase(java.util.Locale.US);
                    continue;
                }
                Matcher m = RANGE.matcher(line);
                if (m.find()) {
                    if ("0035".equals(m.group(1))) { hx = true; tx = Integer.parseInt(m.group(3)); }
                    else { hy = true; ty = Integer.parseInt(m.group(3)); }
                }
            }
            if (cur != null && hx && hy) {
                long sc = deviceScore(cur, curName, tx, ty);
                if (sc > bestScore) { dev = cur; mx = tx; my = ty; }
            }
            if (dev == null || mx <= 0 || my <= 0) { starting = false; status = "No touchscreen found"; return; }
            maxX = mx; maxY = my;
            launch(dev);
        });
    }

    /** Real touch panels win: name hints first, then largest ABS range.
     *  (Picking the first ABS device can silently pick a non-touch
     *  input device, after which the hold menu simply never fires.) */
    private static long deviceScore(String path, String name, int x, int y) {
        long sc = (long) x * (long) y;
        String n = (name == null ? "" : name) + " " + (path == null ? "" : path);
        if (n.contains("touch") || n.contains("fts") || n.contains("goodix")
                || n.contains("syna") || n.contains("ilitek") || n.contains("capacitive")
                || n.contains("nvt") || n.contains("tcm") || n.contains("gt9")
                || n.contains("focal")) {
            sc += 1L << 40;
        }
        return sc;
    }

    private void launch(String dev) {
        String f = file.getAbsolutePath();
        String cmd = "pkill -f 'getevent -t' >/dev/null 2>&1; : > '" + f + "'; "
                + "setsid sh -c \"exec getevent -t " + dev + " > '" + f + "' 2>/dev/null\" >/dev/null 2>&1 &";
        NovaShizuku.exec(app, cmd, (ok, out) -> {
            starting = false;
            if (!ok) { status = "Couldn't start reader"; return; }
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
        if (NovaShizuku.canUse()) NovaShizuku.exec(app, "pkill -f 'getevent -t' >/dev/null 2>&1", null);
    }

    private void loop() {
        RandomAccessFile raf = null;
        long pos = 0;
        StringBuilder pending = new StringBuilder();
        int rx = 0, ry = 0, slot = 0;
        boolean down = false, wasDown = false, moved = false;
        long lastByteMs = System.currentTimeMillis();
        try {
            while (running) {
                if (raf == null) {
                    try { raf = new RandomAccessFile(file, "r"); } catch (Exception e) { Thread.sleep(500); continue; }
                }
                long len = raf.length();
                if (len < pos) pos = 0;
                if (len == pos) {
                    if (System.currentTimeMillis() - lastByteMs > 60000L) break;
                    Thread.sleep(25); continue;
                }
                int n = (int) Math.min(len - pos, 65536);
                byte[] buf = new byte[n];
                raf.seek(pos);
                int got = raf.read(buf);
                if (got <= 0) { Thread.sleep(25); continue; }
                pos += got;
                lastByteMs = System.currentTimeMillis();
                if (pos > 6L * 1024 * 1024) {
                    // keep the log small: truncate in place (shell keeps appending at its own offset)
                    NovaShizuku.exec(app, ": > '" + file.getAbsolutePath() + "'", null);
                }
                pending.append(new String(buf, 0, got, "US-ASCII"));
                int nl;
                while ((nl = pending.indexOf("\n")) >= 0) {
                    String line = pending.substring(0, nl);
                    pending.delete(0, nl + 1);
                    int rb = line.indexOf(']');
                    if (rb < 0) continue;
                    String[] p = line.substring(rb + 1).trim().split("\\s+");
                    if (p.length > 3 && p[0].endsWith(":")) p = java.util.Arrays.copyOfRange(p, 1, p.length);
                    if (p.length < 3) continue;
                    int type, code;
                    long val;
                    try {
                        type = Integer.parseInt(p[0], 16);
                        code = Integer.parseInt(p[1], 16);
                        val = Long.parseLong(p[2], 16);
                    } catch (NumberFormatException e) { continue; }
                    if (type == 3) {
                        if (code == 0x2f) slot = (int) val;
                        else if (slot == 0 && code == 0x35) { rx = (int) val; moved = true; }
                        else if (slot == 0 && code == 0x36) { ry = (int) val; moved = true; }
                        else if (slot == 0 && code == 0x39) { down = val != 0xFFFFFFFFL; }
                    } else if (type == 1 && code == 0x14a) {
                        down = val != 0;
                    } else if (type == 0 && code == 0) {
                        if (down && !wasDown) {
                            status = "Tracking";
                            float[] xy = map(rx, ry);
                            final float x = xy[0], y = xy[1];
                            MAIN.post(() -> l.onDown(x, y));
                        } else if (down && moved) {
                            float[] xy = map(rx, ry);
                            final float x = xy[0], y = xy[1];
                            MAIN.post(() -> l.onMove(x, y));
                        } else if (!down && wasDown) {
                            MAIN.post(l::onUp);
                        }
                        wasDown = down;
                        moved = false;
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            running = false;
            try { if (raf != null) raf.close(); } catch (Exception ignored) { }
        }
    }

    private float[] map(int rx, int ry) {
        WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        Display d = wm.getDefaultDisplay();
        Point real = new Point();
        d.getRealSize(real);
        int pw = Math.min(real.x, real.y), ph = Math.max(real.x, real.y);
        float fx = rx / (float) maxX, fy = ry / (float) maxY;
        switch (d.getRotation()) {
            case Surface.ROTATION_90: return new float[]{fy * ph, (1f - fx) * pw};
            case Surface.ROTATION_180: return new float[]{(1f - fx) * pw, (1f - fy) * ph};
            case Surface.ROTATION_270: return new float[]{(1f - fy) * ph, fx * pw};
            default: return new float[]{fx * pw, fy * ph};
        }
    }
}
