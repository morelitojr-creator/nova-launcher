package com.novaos.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Pair with and connect to this phone's wireless debugging, from inside NOVA. */
public class AdbPairActivity extends Activity {
    private TextView status;


    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(NovaTheme.BG);
        getWindow().setNavigationBarColor(NovaTheme.BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(NovaTheme.BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18), dp(40), dp(18), dp(24));
        scroll.addView(col);
        setContentView(scroll);

        TextView title = label("Built-in debugging", 22f, NovaTheme.TEXT, true);
        col.addView(title);
        status = label("", 13f, NovaTheme.DIM, false);
        status.setPadding(0, dp(4), 0, dp(14));
        col.addView(status);

        col.addView(button("Pair", this::doPair), lp());
        col.addView(button("Connect", this::doConnect), lp());
        if (checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
        col.addView(button("Open Wireless debugging", () -> {
            try {
                startActivity(new Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS"));
            } catch (RuntimeException e) {
                startActivity(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
            }
        }), lp());
        refresh(null);
        NovaAdb.startDiscovery(this, p -> refresh(null));
    }

    @Override protected void onResume() {
        super.onResume();
        refresh(null);
    }

    private boolean helperOn() {
        String v = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return v != null && v.contains(getPackageName() + "/");
    }

    /** One tap: arm the code reader and open Wireless debugging; it pairs by itself. */
    private void doPair() {
        if (!helperOn()) {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return;
        }
        NovaAdb.arm();
        refresh("Waiting for pairing dialog");
        try {
            startActivity(new Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS"));
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
        }
    }

    private void doConnect() {
        refresh("Connecting…");
        NovaAdb.connect(this, 0, (ok, msg) -> refresh(msg));
    }

    private void refresh(String override) {
        String s = override != null ? override
                : NovaAdb.connected() ? "Connected"
                : NovaAdb.paired(this) ? "Paired · not connected"
                : NovaAdb.pairingPort() > 0 ? "Pairing code window found" : "Not paired";
        status.setText(s);
    }

    private int parse(String s) {
        try { return Integer.parseInt(s.trim()); } catch (RuntimeException e) { return -1; }
    }

    private TextView label(String t, float sp, int color, boolean strong) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        if (strong) v.setTypeface(NovaType.strong());
        return v;
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setTextColor(NovaTheme.TEXT);
        e.setHintTextColor(NovaTheme.DIM);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        e.setPadding(dp(16), 0, dp(16), 0);
        e.setBackground(NovaTheme.pill(this, 14, 0xFF14161A, 0));
        return e;
    }

    private View button(String text, Runnable r) {
        TextView v = label(text, 15f, NovaTheme.TEXT, true);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(16), dp(14), dp(16), dp(14));
        v.setBackground(NovaTheme.pill(this, 14, NovaTheme.ACTIVE_SURFACE, 0));
        v.setClickable(true);
        Motion.applyPress(v);
        v.setOnClickListener(x -> r.run());
        return v;
    }

    private LinearLayout.LayoutParams lp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(8);
        return p;
    }

    private int dp(int v) { return NovaTheme.dp(this, v); }
}
