package com.novaos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/** Auto-starts the over-other-apps island after reboot, only if the user turned it on. */
public final class IslandBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        FocusSchedule.rescheduleAll(context);
        ReminderStore.reschedule(context);
        NovaAdb.autoReconnect(context);
        GameMode.onHome(context); // a restart ends any game session; undo its changes
        if (FocusLock.active(context)) {
            NavGuardService.start(context);
            if (Settings.canDrawOverlays(context)) FocusLock.enter(context);
        }
        boolean on = context.getSharedPreferences(IslandOverlayService.PREFS, Context.MODE_PRIVATE)
                .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false);
        if (on && Settings.canDrawOverlays(context)) {
            IslandOverlayService.start(context);
            IslandKeepAliveJobService.schedule(context);
            NavGuardService.start(context);
        }
    }
}
