package com.novaos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Fired by AlarmManager when a secondary timer finishes; starts the
 *  ring service so the finish is audible even with the pane closed. */
public final class TimerDoneReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Intent i = new Intent(context, AlarmRingService.class)
                .setAction(AlarmRingService.ACTION_START);
        i.putExtra("title", "Timer finished");
        String label = intent == null ? null : intent.getStringExtra("timer_label");
        i.putExtra("subtitle", label == null ? "" : label);
        i.putExtra("stopLabel", "Dismiss");
        i.putExtra("kind", "timer");
        try {
            context.startForegroundService(i);
        } catch (RuntimeException e) {
            try {
                context.startService(i);
            } catch (RuntimeException ignored) { }
        }
    }
}
