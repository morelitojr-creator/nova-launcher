package com.novaos.launcher;

import android.app.Activity;
import android.os.Bundle;

/** Notification target: hands the downloaded update to the installer, then closes. */
public final class UpdateInstallActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        NovaUpdater.install(this);
        finish();
    }
}
