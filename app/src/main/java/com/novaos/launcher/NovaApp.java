package com.novaos.launcher;

import android.app.Application;

/** Process entry point: loads the bundled fonts before any UI (activity or overlay service) exists. */
public final class NovaApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        CrashLog.install(this);
        NovaShizuku.compileAfterUpdate(this);
        NovaType.init(this);
        NovaTheme.refresh(this);
    }
}
