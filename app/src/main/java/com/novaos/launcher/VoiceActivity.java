package com.novaos.launcher;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Microphone-permission trampoline for NOVA Keys voice typing. The keyboard
 * itself does the listening (system SpeechRecognizer, results typed in place);
 * this activity only exists because an InputMethodService cannot show the
 * runtime permission dialog. It asks once, broadcasts the outcome to the IME,
 * and finishes immediately.
 */
public final class VoiceActivity extends Activity {
    public static final String ACTION_START_LISTENING = "com.novaos.launcher.VOICE_START";
    private static final int REQUEST_MIC = 7708;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            broadcastStart();
            finish();
            return;
        }
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_MIC);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_MIC && grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            broadcastStart();
        } else {
            Toast.makeText(this, "Microphone permission denied",
                    Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private void broadcastStart() {
        Intent out = new Intent(ACTION_START_LISTENING);
        out.setComponent(new ComponentName(this, NovaImeService.class));
        sendBroadcast(out);
    }
}
