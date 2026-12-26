package com.novaos.launcher;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/** Receives the pairing code typed into the notification and pairs + connects. */
public final class AdbPairReceiver extends BroadcastReceiver {
    @Override public void onReceive(final Context c, Intent intent) {
        Bundle in = RemoteInput.getResultsFromIntent(intent);
        if (in == null) return;
        CharSequence code = in.getCharSequence("code");
        int port = NovaAdb.pairingPort();
        if (code == null || port <= 0) { NovaAdb.postCodeNotification(c); return; }
        final PendingResult pr = goAsync();
        NovaAdb.pair(c, port, code.toString().trim(), (ok, msg) -> {
            if (ok) NovaAdb.connect(c, 0, (ok2, m2) -> pr.finish());
            else { NovaAdb.postCodeNotification(c); pr.finish(); }
        });
    }
}
