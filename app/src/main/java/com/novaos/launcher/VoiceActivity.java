package com.novaos.launcher;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityNotFoundException;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Thin trampoline for voice typing: hands off to the system speech screen
 * (which owns the microphone permission itself) and forwards the recognised
 * text to {@link NovaImeService}, so no RECORD_AUDIO permission is needed
 * and nothing is recorded by NOVA itself.
 */
public final class VoiceActivity extends Activity {
    public static final String ACTION_RESULT = "com.novaos.launcher.VOICE_RESULT";
    public static final String EXTRA_TEXT = "text";
    private static final int REQUEST_VOICE = 9101;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now");
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            startActivityForResult(intent, REQUEST_VOICE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Voice typing unavailable on this phone", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VOICE && resultCode == RESULT_OK && data != null) {
            ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty() && matches.get(0) != null
                    && !matches.get(0).trim().isEmpty()) {
                Intent out = new Intent(ACTION_RESULT);
                out.setComponent(new ComponentName(this, NovaImeService.class));
                out.putExtra(EXTRA_TEXT, matches.get(0));
                sendBroadcast(out);
            }
        }
        finish();
    }
}
