package com.novaos.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** Minimal launcher settings, using the existing NOVA matte settings-row convention. */
public final class HomeSettingsActivity extends Activity {
    private LinearLayout list;
    private LauncherPrefs.Settings settings;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        NovaTheme.immersive(this);
        NovaTheme.refresh(this);
        NovaType.init(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(NovaTheme.BG);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(18), dp(16), dp(28));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        build();
        if (getIntent().getBooleanExtra("pick_pack", false)) list.post(this::chooseIconPack);
    }

    private void build() {
        settings = LauncherPrefs.settings(this);
        list.removeAllViews();
        TextView title = text("Home settings", 24, NovaTheme.TEXT, true);
        title.setPadding(dp(4), 0, 0, dp(10));
        list.addView(title);

        section("LAYOUT");
        row("Grid size", gridLabel(), false, () -> chooseGrid());
        section("COLOR");
        addAccentRow();
        section("ICONS");
        addIconSizeRow();
        row("Icon pack", IconPacks.label(this), !IconPacks.current(this).isEmpty(), this::chooseIconPack);
        toggleRow("Show app names", settings.showLabels, value -> {
            LauncherPrefs.setBoolean(this, "show_labels", value);
            build();
        });
        section("HOME SCREEN");
        toggleRow("Dock", settings.showDock, value -> {
            LauncherPrefs.setBoolean(this, "show_dock", value);
            build();
        });
        toggleRow("Lock home layout", settings.locked, value -> {
            LauncherPrefs.setBoolean(this, "locked", value);
            build();
        });
        section("APP DRAWER");
        toggleRow("Search", settings.drawerSearch, value -> {
            LauncherPrefs.setBoolean(this, "drawer_search", value);
            build();
        });
        addSeekRow("Swipe up to open", 12, 70, LauncherPrefs.swipeOpen(this),
                v -> LauncherPrefs.setInt(this, "swipe_open", v));
        addSeekRow("Swipe down to close", 12, 70, LauncherPrefs.swipeClose(this),
                v -> LauncherPrefs.setInt(this, "swipe_close", v));
        section("RESET");
        row("Reset home layout", "", false, this::confirmReset);
    }

    private static final int PICK_PACK = 31;

    private void chooseIconPack() {
        final List<String[]> packs = IconPacks.installed(this);
        final List<String> names = new ArrayList<>();
        names.add("System icons");
        for (String[] pk : packs) names.add(pk[1]);
        names.add("Choose file…");
        new AlertDialog.Builder(this)
                .setTitle("Icon pack")
                .setItems(names.toArray(new CharSequence[0]), (d, which) -> {
                    if (which == 0) {
                        IconPacks.choose(this, "");
                        build();
                    } else if (which == names.size() - 1) {
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("*/*");
                        try { startActivityForResult(i, PICK_PACK); }
                        catch (RuntimeException e) { Toast.makeText(this, "No file picker", Toast.LENGTH_SHORT).show(); }
                    } else {
                        IconPacks.choose(this, packs.get(which - 1)[0]);
                        build();
                    }
                }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_PACK || result != RESULT_OK || data == null || data.getData() == null) return;
        final android.net.Uri uri = data.getData();
        new Thread(() -> {
            boolean ok = IconPacks.importFile(getApplicationContext(), uri);
            runOnUiThread(() -> {
                if (!ok) Toast.makeText(this, "Not an icon pack", Toast.LENGTH_SHORT).show();
                build();
            });
        }).start();
    }

    private String gridLabel() {
        if (settings.columns == 5 && settings.rows == 5) return "5 × 5";
        if (settings.columns == 5 && settings.rows == 6) return "5 × 6";
        return "4 × 5";
    }

    private void chooseGrid() {
        String[] values = {"4 × 5", "5 × 5", "5 × 6"};
        int checked = settings.columns == 4 ? 0 : settings.rows == 6 ? 2 : 1;
        new AlertDialog.Builder(this).setTitle("Grid size").setSingleChoiceItems(values, checked,
                (dialog, which) -> {
                    LauncherPrefs.setGrid(this, which);
                    dialog.dismiss();
                    build();
                }).setNegativeButton("Cancel", null).show();
    }

    private void addAccentRow() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackground(NovaTheme.pill(this, 16, NovaTheme.SOFT_SURFACE, 0));
        card.addView(text("Accent color", 15, NovaTheme.TEXT, true), new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        for (final int color : NovaTheme.ACCENTS) {
            View dot = new View(this);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(color);
            g.setStroke(dp(color == NovaTheme.ACCENT ? 2 : 1),
                    color == NovaTheme.ACCENT ? 0xFFFFFFFF : 0x55FFFFFF);
            dot.setBackground(g);
            dot.setContentDescription("Accent color");
            dot.setOnClickListener(v -> {
                NovaTheme.setAccent(this, color);
                build();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(24), dp(24));
            lp.leftMargin = dp(8);
            card.addView(dot, lp);
        }
        addCard(card);
    }

    private interface IntSetter { void set(int value); }

    private void addSeekRow(String name, int min, int max, int current, IntSetter setter) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(10));
        card.setBackground(NovaTheme.pill(this, 16, NovaTheme.SOFT_SURFACE, 0));
        card.addView(text(name, 15, NovaTheme.TEXT, true));
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(current - min);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(NovaTheme.ACCENT));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(NovaTheme.ACCENT));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(4);
        card.addView(bar, barLp);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) setter.set(progress + min);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        addCard(card);
    }

    private void addIconSizeRow() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(10));
        card.setBackground(NovaTheme.pill(this, 16, NovaTheme.SOFT_SURFACE, 0));
        TextView label = text("Icon size", 15, NovaTheme.TEXT, true);
        card.addView(label);
        SeekBar bar = new SeekBar(this);
        bar.setMax(26);
        bar.setProgress(settings.iconSize - 34);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(NovaTheme.ACCENT));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(NovaTheme.ACCENT));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(4);
        card.addView(bar, barLp);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) LauncherPrefs.setIconSize(HomeSettingsActivity.this, progress + 34);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        addCard(card);
    }

    private interface Toggle { void changed(boolean enabled); }

    private void toggleRow(String name, boolean enabled, Toggle callback) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(12), dp(10));
        row.setBackground(NovaTheme.pill(this, 16, enabled ? NovaTheme.ACTIVE_SURFACE : NovaTheme.SOFT_SURFACE, 0));
        TextView title = text(name, 15, NovaTheme.TEXT, true);
        row.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        android.widget.Switch toggle = new android.widget.Switch(this);
        toggle.setChecked(enabled);
        toggle.setOnCheckedChangeListener((button, checked) -> callback.changed(checked));
        row.addView(toggle);
        row.setClickable(true);
        row.setContentDescription(name + (enabled ? ", on" : ", off"));
        row.setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
        addCard(row);
    }

    private void row(String name, String state, boolean active, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        row.setBackground(NovaTheme.pill(this, 16, active ? NovaTheme.ACTIVE_SURFACE : NovaTheme.SOFT_SURFACE, 0));
        row.setClickable(true);
        TextView left = text(name, 15, NovaTheme.TEXT, true);
        row.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!state.isEmpty()) {
            TextView right = text(state, 12, active ? NovaTheme.ACCENT : NovaTheme.DIM, false);
            row.addView(right);
        }
        row.setOnClickListener(v -> action.run());
        Motion.applyPressSoft(row);
        addCard(row);
    }

    private void confirmReset() {
        new AlertDialog.Builder(this).setTitle("Reset home layout")
                .setMessage("Remove home icons and dock favourites?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset", (dialog, which) -> {
                    LauncherPrefs.resetLayout(this);
                    finish();
                })
                .show();
    }

    private void section(String value) {
        TextView label = text(value, 11, NovaTheme.DIM, true);
        label.setLetterSpacing(0.08f);
        label.setPadding(dp(4), dp(18), dp(4), dp(6));
        list.addView(label);
    }

    private void addCard(View view) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        list.addView(view, lp);
    }

    private TextView text(String value, float size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (strong) view.setTypeface(NovaType.strong());
        return view;
    }

    private int dp(float value) { return NovaTheme.dp(this, value); }
}
