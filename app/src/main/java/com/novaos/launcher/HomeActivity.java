package com.novaos.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * NOVA Launcher: a minimal home screen.
 * Clock and date (drawn by the system, no timers of ours), real battery level, search, and the list of launchable apps.
 * Receivers are registered only while the screen is visible, so nothing runs in the background.
 */
public class HomeActivity extends Activity {

    private static final int BG = 0xFF0B0D12;
    private static final int SURFACE = 0xFF1A1F2B;
    private static final int TEXT = 0xFFE8EBF2;
    private static final int DIM = 0xFF98A2B6;
    private static final int ACCENT = 0xFF7AA2FF;

    private static class AppEntry {
        String label;
        String pkg;
        String cls;
        Drawable icon;
    }

    private final List<AppEntry> all = new ArrayList<>();
    private final List<AppEntry> shown = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private TextView batteryView;
    private EditText search;
    private ListView listView;
    private AppAdapter adapter;
    private boolean receiversRegistered;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateBattery(i); }
    };
    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { loadApps(); }
    };

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(20), dp(12), dp(20), 0);

        // ---- header: clock/date on the left, battery and settings on the right ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        TextClock time = new TextClock(this);
        time.setFormat12Hour("h:mm");
        time.setFormat24Hour("HH:mm");
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 52);
        time.setTextColor(TEXT);
        time.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        TextClock date = new TextClock(this);
        date.setFormat12Hour("EEEE, MMM d");
        date.setFormat24Hour("EEEE, MMM d");
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        date.setTextColor(DIM);
        left.addView(time);
        left.addView(date);
        header.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        batteryView = new TextView(this);
        batteryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        batteryView.setTextColor(TEXT);
        batteryView.setGravity(Gravity.END);
        TextView settings = new TextView(this);
        settings.setText("Home settings");
        settings.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        settings.setTextColor(ACCENT);
        settings.setPadding(0, dp(10), 0, dp(10));
        settings.setOnClickListener(v -> openHomeSettings());
        right.addView(batteryView);
        right.addView(settings);
        header.addView(right, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(header);

        // ---- search ----
        search = new EditText(this);
        search.setHint("Search apps");
        search.setHintTextColor(DIM);
        search.setTextColor(TEXT);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_GO);
        search.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable box = new GradientDrawable();
        box.setColor(SURFACE);
        box.setCornerRadius(dp(14));
        search.setBackground(box);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { applyFilter(); }
        });
        search.setOnEditorActionListener((v, actionId, event) -> {
            if (!shown.isEmpty()) launch(shown.get(0));   // Enter opens the first match
            return true;
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(8);
        sp.bottomMargin = dp(8);
        root.addView(search, sp);

        // ---- app list ----
        adapter = new AppAdapter();
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setVerticalScrollBarEnabled(false);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((p, v, pos, id) -> launch(shown.get(pos)));
        listView.setOnItemLongClickListener((p, v, pos, id) -> { openAppInfo(shown.get(pos)); return true; });
        root.addView(listView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    @Override
    protected void onStart() {
        super.onStart();
        updateBattery(registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        registerReceiver(packageReceiver, pf);
        receiversRegistered = true;
        loadApps();
    }

    @Override
    protected void onStop() {
        if (receiversRegistered) {
            unregisterReceiver(batteryReceiver);
            unregisterReceiver(packageReceiver);
            receiversRegistered = false;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        io.shutdown();
        super.onDestroy();
    }

    /** Home button pressed while we are already open: reset to the clean state. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        search.setText("");
        search.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        listView.setSelection(0);
    }

    /** A home screen has nowhere to go "back" to. Back only clears the search box. */
    @Override
    public void onBackPressed() {
        if (search.length() > 0) search.setText("");
    }

    // ------------------------------------------------------------------ data

    private void updateBattery(Intent i) {
        if (i == null) return;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        if (level < 0 || scale <= 0) { batteryView.setText("Battery unknown"); return; }
        int pct = Math.round(level * 100f / scale);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
        batteryView.setText(pct + "%" + (charging ? " · charging" : ""));
    }

    /** Reads the launchable apps off the main thread, then updates the list. */
    private void loadApps() {
        try {
            io.execute(() -> {
                PackageManager pm = getPackageManager();
                Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> found = pm.queryIntentActivities(query, 0);
                List<AppEntry> out = new ArrayList<>();
                for (ResolveInfo ri : found) {
                    ActivityInfo ai = ri.activityInfo;
                    if (ai == null || ai.packageName.equals(getPackageName())) continue;
                    AppEntry e = new AppEntry();
                    e.label = String.valueOf(ri.loadLabel(pm));
                    e.pkg = ai.packageName;
                    e.cls = ai.name;
                    e.icon = ri.loadIcon(pm);
                    out.add(e);
                }
                Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
                main.post(() -> {
                    all.clear();
                    all.addAll(out);
                    applyFilter();
                });
            });
        } catch (RuntimeException ignored) {
            // executor already shut down (screen is closing)
        }
    }

    private void applyFilter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();
        for (AppEntry e : all) {
            if (q.isEmpty() || e.label.toLowerCase(Locale.ROOT).contains(q)) shown.add(e);
        }
        adapter.notifyDataSetChanged();
    }

    // --------------------------------------------------------------- actions

    private void launch(AppEntry e) {
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(e.pkg, e.cls)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException ex) {
            Toast.makeText(this, "Can't open " + e.label, Toast.LENGTH_SHORT).show();
        }
    }

    private void openAppInfo(AppEntry e) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", e.pkg, null)));
        } catch (ActivityNotFoundException ex) {
            Toast.makeText(this, "Can't open app info", Toast.LENGTH_SHORT).show();
        }
    }

    private void openHomeSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
        } catch (ActivityNotFoundException ex) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            catch (ActivityNotFoundException ex2) { Toast.makeText(this, "Can't open settings", Toast.LENGTH_SHORT).show(); }
        }
    }

    // --------------------------------------------------------------- adapter

    private static class Holder {
        ImageView icon;
        TextView label;
    }

    private class AppAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            Holder h;
            if (v == null) {
                LinearLayout row = new LinearLayout(HomeActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(4), dp(8), dp(4), dp(8));
                h = new Holder();
                h.icon = new ImageView(HomeActivity.this);
                row.addView(h.icon, new LinearLayout.LayoutParams(dp(44), dp(44)));
                h.label = new TextView(HomeActivity.this);
                h.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
                h.label.setTextColor(TEXT);
                h.label.setSingleLine(true);
                h.label.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.leftMargin = dp(16);
                row.addView(h.label, lp);
                row.setTag(h);
                v = row;
            } else {
                h = (Holder) v.getTag();
            }
            AppEntry e = shown.get(position);
            h.icon.setImageDrawable(e.icon);
            h.label.setText(e.label);
            return v;
        }
    }
}
