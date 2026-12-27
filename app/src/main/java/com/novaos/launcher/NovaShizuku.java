package com.novaos.launcher;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuProvider;

/**
 * Optional Shizuku bridge. Shizuku is a separate app the user installs and starts with ADB or
 * root; NOVA does not bundle it. With access, NOVA can request true freeform windows, trim
 * caches and change system settings without asking for broad permissions of its own.
 */
final class NovaShizuku {
    static final int PERMISSION_REQUEST = 7101;

    interface Callback {
        void done(boolean ok, String output);
    }

    private static final class Command {
        final String line;
        final Callback callback;

        Command(String line, Callback callback) {
            this.line = line;
            this.callback = callback;
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final ArrayDeque<Command> PENDING = new ArrayDeque<>();
    private static Context appContext;
    private static Shizuku.UserServiceArgs userArgs;
    private static INovaShell shell;
    private static boolean binding;
    private static boolean listeners;
    private static boolean timeoutScheduled;
    private static Runnable pendingAction;

    private static final Runnable TIMEOUT = () -> {
        timeoutScheduled = false;
        if (shell != null || !binding) return;
        binding = false;
        while (!PENDING.isEmpty()) {
            Command command = PENDING.removeFirst();
            if (command.callback != null) {
                command.callback.done(false, "Shizuku user service did not connect");
            }
        }
    };


    private NovaShizuku() { }

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            binding = false;
            shell = INovaShell.Stub.asInterface(service);
            MAIN.removeCallbacks(TIMEOUT);
            timeoutScheduled = false;
            while (!PENDING.isEmpty()) {
                Command command = PENDING.removeFirst();
                run(command.line, command.callback);
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            binding = false;
            shell = null;
        }
    };

    static void init(Context context) {
        if (context == null) return;
        appContext = context.getApplicationContext();
        if (userArgs == null) {
            userArgs = new Shizuku.UserServiceArgs(
                    new ComponentName(appContext, NovaShellService.class))
                    .daemon(false)
                    .processNameSuffix("shizuku")
                    .debuggable(BuildConfig.DEBUG)
                    .version(1);
        }
        if (listeners) return;
        listeners = true;
        try {
            Shizuku.addBinderReceivedListenerSticky(() -> {
                if (granted()) bind();
            });
            Shizuku.addBinderDeadListener(() -> {
                binding = false;
                shell = null;
            });
            Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> {
                if (requestCode != PERMISSION_REQUEST) return;
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    bind();
                    Runnable action = pendingAction;
                    pendingAction = null;
                    if (action != null) action.run();
                } else {
                    pendingAction = null;
                    if (appContext != null) {
                        Toast.makeText(appContext, "Shizuku access was denied",
                                Toast.LENGTH_SHORT).show();
                    }
                }
            });
        } catch (Throwable ignored) { }
    }

    static boolean installed(Context context) {
        if (context == null) return false;
        try {
            return context.getPackageManager().getPackageInfo(
                    ShizukuProvider.MANAGER_APPLICATION_ID, 0) != null;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return false;
        }
    }

    static boolean binderAlive() {
        try {
            return !Shizuku.isPreV11() && Shizuku.pingBinder();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean granted() {
        try {
            return binderAlive()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean canUse() {
        return (binderAlive() && granted() && shell != null) || NovaAdb.connected();
    }

    static String status(Context context) {
        if (NovaAdb.connected() && !binderAlive()) return "Built-in · connected";
        if (!installed(context)) return "Not installed";
        if (!binderAlive()) return "Installed · not running";
        if (!granted()) return "Running · access not granted";
        if (shell == null) {
            bind();
            return "Running · connecting…";
        }
        return "Running · access granted";
    }

    static void request(Activity activity, Runnable afterGrant) {
        if (activity == null) return;
        init(activity);
        if (!installed(activity)) {
            Toast.makeText(activity, "Install Shizuku first, then start it with ADB or root",
                    Toast.LENGTH_LONG).show();
            openManager(activity);
            return;
        }
        if (!binderAlive()) {
            Toast.makeText(activity, "Start Shizuku, then come back and tap again",
                    Toast.LENGTH_LONG).show();
            openManager(activity);
            return;
        }
        if (granted()) {
            bind();
            if (afterGrant != null) afterGrant.run();
            return;
        }
        pendingAction = afterGrant;
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST);
        } catch (Throwable ex) {
            pendingAction = null;
            Toast.makeText(activity, "Shizuku could not show its permission prompt",
                    Toast.LENGTH_LONG).show();
        }
    }

    static void openManager(Activity activity) {
        if (activity == null) return;
        Intent intent = activity.getPackageManager()
                .getLaunchIntentForPackage(ShizukuProvider.MANAGER_APPLICATION_ID);
        if (intent == null) {
            Toast.makeText(activity, "Shizuku is not installed", Toast.LENGTH_SHORT).show();
            return;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(intent);
        } catch (RuntimeException ex) {
            Toast.makeText(activity, "Could not open Shizuku", Toast.LENGTH_SHORT).show();
        }
    }

    static void bind() {
        if (shell != null || binding || !binderAlive() || !granted() || userArgs == null) return;
        binding = true;
        try {
            Shizuku.bindUserService(userArgs, CONNECTION);
        } catch (Throwable ex) {
            binding = false;
        }
    }

    static void exec(Context context, String command, Callback callback) {
        init(context);
        if (TextUtils.isEmpty(command)) {
            if (callback != null) callback.done(false, "Empty command");
            return;
        }
        if (shell != null) {
            run(command, callback);
            return;
        }
        if (NovaAdb.connected()) {
            NovaAdb.exec(command, callback);
            return;
        }
        if (!binderAlive() && NovaAdb.paired(context)) {
            // No Shizuku: bring the built-in connection up by itself, then run the command.
            NovaAdb.ensure(context, (ok, msg) -> {
                if (ok) NovaAdb.exec(command, callback);
                else if (callback != null) callback.done(false, "Built-in debugging isn't connected");
            });
            return;
        }
        PENDING.addLast(new Command(command, callback));
        bind();
        if (!timeoutScheduled) {
            timeoutScheduled = true;
            MAIN.postDelayed(TIMEOUT, 6000L);
        }
    }

    private static void run(String command, Callback callback) {
        INovaShell service = shell;
        if (service == null) {
            if (callback != null) callback.done(false, "Shizuku is not connected");
            return;
        }
        IO.execute(() -> {
            String output;
            try {
                output = service.exec(command);
            } catch (Throwable ex) {
                output = "error: " + ex.getClass().getSimpleName();
            }
            final String result = output == null ? "" : output;
            final boolean ok = !result.startsWith("error:") && result.contains("exit=0");
            MAIN.post(() -> {
                if (callback != null) callback.done(ok, result);
            });
        });
    }

    private static long lastBrightnessAt;

    /** Brightness 10..255 through the shell when WRITE_SETTINGS isn't granted. */
    static boolean setBrightness(Context context, int value, boolean force) {
        if (!canUse()) return false;
        long now = android.os.SystemClock.uptimeMillis();
        if (!force && now - lastBrightnessAt < 80L) return true;
        lastBrightnessAt = now;
        int v = Math.max(1, Math.min(255, value));
        exec(context, "settings put system screen_brightness_mode 0; "
                + "settings put system screen_brightness " + v, null);
        return true;
    }

    static void enableFreeform(Context context, Callback callback) {
        exec(context, "settings put global enable_freeform_support 1; "
                + "settings put global force_resizable_activities 1", callback);
    }

    static void boost(Context context, Callback callback) {
        exec(context, "am kill-all; pm trim-caches 999G", callback);
    }

    static void compileSpeed(Context context, Callback callback) {
        exec(context, "cmd package compile -f -m speed " + context.getPackageName(), callback);
    }

    /** Every install discards AOT code; Android only recompiles overnight
     *  on the charger, so freshly updated builds feel janky. Recompile
     *  once per versionCode through the shell; marked seen only on
     *  success, so a missing Shizuku retries on the next launch. */
    static void compileAfterUpdate(Context context) {
        try {
            android.content.SharedPreferences p = context.getSharedPreferences(
                    "nova_launcher", android.content.Context.MODE_PRIVATE);
            int vc = BuildConfig.VERSION_CODE;
            if (p.getInt("compiled_vc", 0) >= vc) return;
            compileSpeed(context, (ok, out) -> {
                if (ok) p.edit().putInt("compiled_vc", vc).apply();
            });
        } catch (Throwable ignored) { }
    }

    static void setScreenTimeout(Context context, int milliseconds, Callback callback) {
        exec(context, "settings put system screen_off_timeout " + milliseconds, callback);
    }
}
