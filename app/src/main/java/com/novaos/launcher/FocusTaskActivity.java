package com.novaos.launcher;

import android.app.Activity;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Full-screen "task not done" screen. No dismiss, no snooze: the focus
 *  task is not complete, so the phone cannot leave this screen. */
public final class FocusTaskActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NovaTheme.immersive(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(28), dp(24), dp(28), dp(24));
        root.setBackgroundColor(NovaTheme.BG);
        setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView heading = new TextView(this);
        heading.setText("Focus task not done");
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        heading.setTextColor(NovaTheme.TEXT);
        root.addView(heading);
        // Consume the back gesture: the phone cannot leave focus alarm mode.
    }

    @Override
    public void onBackPressed() {
        // No-op: the task is not done, so the phone cannot leave this screen.
    }

    private int dp(int v) {
        return NovaTheme.dp(this, v);
    }
}
