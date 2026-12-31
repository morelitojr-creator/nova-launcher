package com.novaos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Alarm target for scheduled Focus lock-ins. */
public final class FocusScheduleReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        FocusSchedule.fire(context, intent.getIntExtra("sched_id", -1),
                intent.getStringExtra("boundary"));
    }
}
