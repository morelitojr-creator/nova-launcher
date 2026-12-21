package com.novaos.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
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
    private static final int REQUEST_SCREEN_RECORD = 4103;
    private static final int REQUEST_RECORD_AUDIO = 4104;

    private QuickControls quickControls;
    private int pendingRecordAudio = ScreenRecordService.AUDIO_NONE;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        showStatusBar();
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
                Intent intent = new Intent(QuickControlsActivity.this, LiteActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(intent);
            }
            @Override public void openOptimizer() {
                if (android.provider.Settings.canDrawOverlays(QuickControlsActivity.this)) {
                    FloatToolsService.openTool(QuickControlsActivity.this, "optimizer");
                    quickControls.close();
                } else {
                    openNovaSettings();
                }
            }
            @Override public void powerStateChanged() {
                Motion.setPowerSaver(QuickControls.batterySaver(QuickControlsActivity.this));
            }
            @Override public void startScreenRecord(int audioMode) { beginScreenRecord(audioMode); }
        });
        quickControls.setOnClose(this::finish);
        quickControls.build();
        IslandOverlayService.notifyQcActivityOpened();
        quickControls.setMorphListener(new QuickControls.MorphListener() {
            @Override public void onSheetMeasured(android.graphics.Rect rect) {
                IslandOverlayService o = IslandOverlayService.instance;
                if (o != null) o.onSheetMeasuredFromQc(rect);
            }
            @Override public void onCardShowing() {
                IslandOverlayService o = IslandOverlayService.instance;
                if (o != null) o.qcFadeIslandOut();
            }
            @Override public void onCloseScrub(float progress) {
                IslandOverlayService o = IslandOverlayService.instance;
                if (o != null) o.qcRevealScrub(progress);
            }
            @Override public void onCloseSpringBack() {
                IslandOverlayService o = IslandOverlayService.instance;
                if (o != null) o.qcHideIslandAgain();
            }
            @Override public void onClosed() {
                IslandOverlayService o = IslandOverlayService.instance;
                if (o != null) o.qcLandedClosed();
            }
        });
        setContentView(root);
        IslandOverlayService ovl = IslandOverlayService.instance;
        if (ovl != null && ovl.consumeQcLaunchMorph()) {
            ovl.setShowCardCallback(() -> quickControls.showCardCrossfade(150L));
            quickControls.openMorphPrepare(null);
        } else {
            quickControls.open();
        }
    }

    /** Starts the record flow: mic permission (when audio is wanted), then projection consent. */
    private void beginScreenRecord(int audioMode) {
        if (ScreenRecordService.isRecording()) {
            ScreenRecordService.stop(this);
            finish();
            return;
        }
        pendingRecordAudio = audioMode;
        if (audioMode != ScreenRecordService.AUDIO_NONE
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},
                    REQUEST_RECORD_AUDIO);
            return;
        }
        requestScreenRecordConsent();
    }

    private void requestScreenRecordConsent() {
        android.media.projection.MediaProjectionManager manager =
                (android.media.projection.MediaProjectionManager)
                        getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) return;
        try {
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_RECORD);
        } catch (RuntimeException ex) {
            Toast.makeText(this, "Can't start recording", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_SCREEN_RECORD) return;
        if (resultCode == RESULT_OK && data != null) {
            Intent svc = new Intent(this, ScreenRecordService.class)
                    .setAction(ScreenRecordService.ACTION_START)
                    .putExtra(ScreenRecordService.EXTRA_RESULT_CODE, resultCode)
                    .putExtra(ScreenRecordService.EXTRA_RESULT_DATA, data)
                    .putExtra(ScreenRecordService.EXTRA_AUDIO, pendingRecordAudio);
            try {
                if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
                else startService(svc);
            } catch (RuntimeException ex) {
                Toast.makeText(this, "Can't start recording", Toast.LENGTH_SHORT).show();
            }
            finish();
        }
        pendingRecordAudio = ScreenRecordService.AUDIO_NONE;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_RECORD_AUDIO) return;
        if (grantResults.length > 0
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestScreenRecordConsent();
        } else {
            pendingRecordAudio = ScreenRecordService.AUDIO_NONE;
            Toast.makeText(this, "Microphone permission is needed for audio",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void openSettings(String action) {        try {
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
        // Panel already closed but activity still alive (its completion was
        // dropped): finish instead of sitting invisible over the home screen.
        // A visible panel (e.g. Settings launched from a tile) stays open.
        if (quickControls != null && !quickControls.isOpen()) finish();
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
    protected void onDestroy() {
        IslandOverlayService.notifyQcActivityClosed(); // always: task dismissal skips isFinishing
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (quickControls != null && quickControls.isOpen()) quickControls.close();
        else super.onBackPressed();
    }

    /** Quick Controls always brings the status bar back, even over an immersive app. */
    private void showStatusBar() {
        try {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            if (android.os.Build.VERSION.SDK_INT >= 30 && getWindow().getInsetsController() != null) {
                getWindow().getInsetsController().show(android.view.WindowInsets.Type.statusBars());
            }
        } catch (RuntimeException ignored) { }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) showStatusBar();
    }
}
