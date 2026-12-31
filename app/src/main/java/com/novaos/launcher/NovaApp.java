package com.novaos.launcher;

import android.app.Application;

/** Process entry point: loads the bundled fonts before any UI (activity or overlay service) exists. */
public final class NovaApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        CrashLog.install(this);
        NovaType.init(this);
        NovaTheme.refresh(this);
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_MODERATE) {
            AppCatalog.trimActiveIcons(level >= TRIM_MEMORY_COMPLETE ? 0 : 1024 * 1024);
            FrostedGlass.trim();
        }
    }
}
