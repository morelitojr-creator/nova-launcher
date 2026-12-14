package com.novaos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Fires when a timed app disable expires: re-enable via Shizuku, clear the record. */
public final class ToolDisableReceiver extends BroadcastReceiver {
    static final String ACTION_ENABLE = "com.novaos.launcher.TOOL_ENABLE";
    static final String EXTRA_PKG = "pkg";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String pkg = intent.getStringExtra(EXTRA_PKG);
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return;
        NovaShizuku.exec(context, "pm enable --user 0 " + pkg, (ok, output) -> {
            if (ok) {
                context.getSharedPreferences("nova-mini-apps", Context.MODE_PRIVATE)
                        .edit().remove("disable_until_" + pkg).apply();
            }
        });
    }
}
