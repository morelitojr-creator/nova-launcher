package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;

/** Tells the separate Dynamic Island Remastered app that the clock just started something. */
final class IslandSignal {
    private IslandSignal() { }

    static void clock(Context context) {
        try {
            context.sendBroadcast(new Intent("com.dynamicisland.remastered.NOVA_CLOCK")
                    .setPackage("com.dynamicisland.remastered")
                    .putExtra("package", context.getPackageName()));
        } catch (RuntimeException ignored) { }
    }
}
