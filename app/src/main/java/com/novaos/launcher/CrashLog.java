package com.novaos.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;

/** Keeps the last uncaught exception so it can be read after a crash. */
final class CrashLog {
    private CrashLog() { }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "last_crash.txt");
    }

    static void install(Context c) {
        final Context app = c.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            // The system process itself died; that is not a NOVA fault and is not worth a crash screen.
            for (Throwable x = e; x != null; x = x.getCause()) {
                if (x instanceof android.os.DeadSystemException) { if (prev != null) prev.uncaughtException(t, e); return; }
            }
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                try (FileOutputStream out = new FileOutputStream(file(app))) {
                    out.write(sw.toString().getBytes("UTF-8"));
                }
            } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    /** Shows the saved trace once, with a Copy button. */
    static void showIfAny(Activity a) {
        try {
            File f = file(a);
            if (!f.exists()) return;
            byte[] buf = new byte[(int) Math.min(f.length(), 12000)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int n = in.read(buf);
                if (n < 0) n = 0;
                buf = java.util.Arrays.copyOf(buf, n);
            }
            final String trace = new String(buf, "UTF-8");
            f.delete();
            TextView tv = new TextView(a);
            tv.setText(trace);
            tv.setTextSize(10f);
            tv.setTextIsSelectable(true);
            tv.setPadding(32, 24, 32, 24);
            ScrollView sv = new ScrollView(a);
            sv.addView(tv);
            new AlertDialog.Builder(a)
                    .setTitle("Crash")
                    .setView(sv)
                    .setPositiveButton("Copy", (d, w) -> {
                        ClipboardManager cm = (ClipboardManager)
                                a.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("crash", trace));
                    })
                    .setNegativeButton("Close", null)
                    .show();
        } catch (Throwable ignored) { }
    }
}
