package com.novaos.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.view.MotionEvent;

/**
 * Translucent host for Quick Controls when it is opened over another app (from the
 * Dynamic Island). Closing the panel finishes this activity and returns to the app
 * that was underneath.
 */
public final class QuickControlsActivity extends Activity {
    private QuickControls quickControls;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x00000000);
        quickControls = new QuickControls(this, root, new QuickControls.Actions() {
            @Override public void openSettings(String action) {
                QuickControlsActivity.this.openSettings(action);
            }
            @Override public void requestWriteSettings() {
                Toast.makeText(QuickControlsActivity.this,
                        "Allow NOVA Launcher to modify system settings, then come back",
                        Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            Uri.parse("package:" + getPackageName())));
                } catch (ActivityNotFoundException ex) {
                    openSettings(Settings.ACTION_SETTINGS);
                }
            }
            @Override public void openNovaSettings() {
                Intent intent = new Intent(QuickControlsActivity.this, HomeActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                intent.putExtra(HomeActivity.EXTRA_OPEN_SETTINGS, true);
                startActivity(intent);
            }
            @Override public void powerStateChanged() {
                Motion.setPowerSaver(QuickControls.batterySaver(QuickControlsActivity.this));
            }
        });
        quickControls.setOnClose(this::finish);
        quickControls.build();
        setContentView(root);
        quickControls.open();
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action));
        } catch (ActivityNotFoundException | SecurityException ex) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            catch (ActivityNotFoundException ex2) {
                Toast.makeText(this, "Can't open settings", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (quickControls != null && !quickControls.isOpen()) quickControls.open();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (quickControls != null) quickControls.start();
    }

    @Override
    protected void onStop() {
        if (quickControls != null) quickControls.stop();
        super.onStop();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (quickControls != null && quickControls.onDispatchTouch(ev)) {
            if (ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
                MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onBackPressed() {
        if (quickControls != null && quickControls.isOpen()) quickControls.close();
        else super.onBackPressed();
    }
}
