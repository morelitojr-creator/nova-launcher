package com.novaos.launcher;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/** Wallpaper customizer. Imported images are decoded and saved in NOVA's private files directory. */
public final class WallpaperActivity extends Activity {
    private static final int REQUEST_IMAGE = 8112;
    private LinearLayout list;
    private View preview;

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
    }

    private void build() {
        list.removeAllViews();
        TextView title = text("Wallpaper", 24, NovaTheme.TEXT, true);
        title.setPadding(dp(4), 0, 0, dp(10));
        list.addView(title);

        preview = new View(this);
        preview.setBackground(WallpaperStore.background(this));
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(128));
        previewLp.bottomMargin = dp(14);
        list.addView(preview, previewLp);
        if (WallpaperStore.hasImage(this)) {
            WallpaperStore.loadImageAsync(this, bitmap -> {
                if (bitmap != null && preview != null) {
                    preview.setBackground(new android.graphics.drawable.BitmapDrawable(getResources(), bitmap));
                }
            });
        }

        section("NOVA");
        row("System wallpaper", "", "system".equals(WallpaperStore.mode(this)), this::useSystemWallpaper);
        row("NOVA Ember", "", "nova".equals(WallpaperStore.mode(this)), () -> {
            WallpaperStore.setNova(this);
            build();
        });

        section("SOLID COLOUR");
        LinearLayout swatches = new LinearLayout(this);
        swatches.setGravity(Gravity.CENTER_VERTICAL);
        swatches.setOrientation(LinearLayout.HORIZONTAL);
        for (int color : WallpaperStore.SOLIDS) {
            View swatch = new View(this);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(color);
            bg.setCornerRadius(dp(12));
            if ("solid".equals(WallpaperStore.mode(this)) && WallpaperStore.solidColor(this) == color) {
                bg.setStroke(dp(2), NovaTheme.ACCENT);
            }
            swatch.setBackground(bg);
            swatch.setContentDescription("Solid colour");
            swatch.setClickable(true);
            swatch.setOnClickListener(v -> {
                WallpaperStore.setSolid(this, color);
                build();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            swatches.addView(swatch, lp);
        }
        addCard(swatches);

        section("GRADIENTS");
        for (int i = 0; i < WallpaperStore.GRADIENTS.length; i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(9), dp(14), dp(9));
            GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    WallpaperStore.GRADIENTS[i]);
            gradient.setCornerRadius(dp(12));
            row.setBackground(gradient);
            TextView label = text("Gradient " + (i + 1), 14, NovaTheme.TEXT, true);
            row.addView(label, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if ("gradient".equals(WallpaperStore.mode(this)) && WallpaperStore.gradientIndex(this) == i) {
                TextView selected = text("✓", 18, NovaTheme.ACCENT, true);
                row.addView(selected);
            }
            row.setClickable(true);
            row.setOnClickListener(v -> {
                WallpaperStore.setGradient(this, index);
                build();
            });
            addCard(row);
        }

        section("IMAGE");
        row("Pick image", "", false, this::pickImage);
        for (int i = 0; i < WallpaperStore.STOCK.length; i++) {
            final int index = i;
            LinearLayout stockRow = new LinearLayout(this);
            stockRow.setGravity(Gravity.CENTER_VERTICAL);
            stockRow.setPadding(dp(14), dp(9), dp(14), dp(9));
            stockRow.setBackground(NovaTheme.pill(this, 16, NovaTheme.SOFT_SURFACE, 0));
            ImageView thumb = new ImageView(this);
            thumb.setImageResource(WallpaperStore.STOCK[i]);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setContentDescription("Stock " + (i + 1));
            LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(dp(46), dp(46));
            thumbLp.rightMargin = dp(12);
            stockRow.addView(thumb, thumbLp);
            TextView stockLabel = text("Stock " + (i + 1), 14, NovaTheme.TEXT, true);
            stockRow.addView(stockLabel, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if ("image".equals(WallpaperStore.mode(this))
                    && WallpaperStore.stockIndex(this) == i) {
                stockRow.addView(text("\u2713", 18, NovaTheme.ACCENT, true));
            }
            stockRow.setClickable(true);
            stockRow.setOnClickListener(v -> {
                WallpaperStore.setStock(this, index);
                build();
            });
            addCard(stockRow);
        }

        section("WIDGETS & LIVE");
        LinearLayout scenesRow = new LinearLayout(this);
        scenesRow.setGravity(Gravity.CENTER_VERTICAL);
        scenesRow.setPadding(dp(16), dp(14), dp(12), dp(14));
        scenesRow.setBackground(NovaTheme.pill(this, 16, NovaTheme.SOFT_SURFACE, 0));
        scenesRow.addView(text("Widgets & live wallpapers", 15, NovaTheme.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        scenesRow.setClickable(true);
        scenesRow.setOnClickListener(v -> startActivity(new Intent(this, ScenesActivity.class)));
        addCard(scenesRow);

        section("APPEARANCE");
        addDimRow();
        addDrawerOpacityRow();
        checkRow("Blur drawer background", WallpaperStore.blurDrawer(this),
                WallpaperStore::setBlur);
        checkRow("Wallpaper parallax", WallpaperStore.parallax(this),
                WallpaperStore::setParallax);
    }

    private void useSystemWallpaper() {
        if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            WallpaperStore.setSystem(this);
            build();
        } else {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, 8113);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == 8113 && results.length > 0
                && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            WallpaperStore.setSystem(this);
        }
        build();
    }

    private void addDrawerOpacityRow() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(8));
        card.setBackground(NovaTheme.pill(this, 16, NovaTheme.SOFT_SURFACE, 0));
        TextView label = text("Drawer opacity", 15, NovaTheme.TEXT, true);
        card.addView(label);
        SeekBar seek = new SeekBar(this);
        seek.setMax(80);
        seek.setProgress(Math.max(0, WallpaperStore.drawerOpacity(this) - 20));
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(NovaTheme.ACCENT));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(NovaTheme.ACCENT));
        card.addView(seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser) WallpaperStore.setDrawerOpacity(WallpaperActivity.this, value + 20);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        addCard(card);
    }

    private void addDimRow() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(8));
        card.setBackground(NovaTheme.pill(this, 16, NovaTheme.SOFT_SURFACE, 0));
        TextView label = text("Dim amount", 15, NovaTheme.TEXT, true);
        card.addView(label);
        SeekBar seek = new SeekBar(this);
        seek.setMax(75);
        seek.setProgress(WallpaperStore.dim(this));
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(NovaTheme.ACCENT));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(NovaTheme.ACCENT));
        card.addView(seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser) WallpaperStore.setDim(WallpaperActivity.this, value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        addCard(card);
    }

    private interface BoolSetter { void set(android.content.Context context, boolean value); }

    private void checkRow(String name, boolean checked, BoolSetter setter) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(12), dp(10));
        row.setBackground(NovaTheme.pill(this, 16, checked ? NovaTheme.ACTIVE_SURFACE : NovaTheme.SOFT_SURFACE, 0));
        TextView label = text(name, 15, NovaTheme.TEXT, true);
        row.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        CheckBox check = new CheckBox(this);
        check.setButtonTintList(android.content.res.ColorStateList.valueOf(NovaTheme.ACCENT));
        check.setChecked(checked);
        check.setOnCheckedChangeListener((button, value) -> setter.set(this, value));
        row.addView(check);
        row.setClickable(true);
        row.setOnClickListener(v -> check.setChecked(!check.isChecked()));
        addCard(row);
    }

    private void pickImage() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(Intent.createChooser(intent, "Choose wallpaper"), REQUEST_IMAGE); }
        catch (RuntimeException e) { android.widget.Toast.makeText(this, "No image picker available", android.widget.Toast.LENGTH_SHORT).show(); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_IMAGE || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        WallpaperStore.importImage(this, uri, success -> {
            if (success) {
                build();
            } else {
                android.widget.Toast.makeText(this, "Couldn't load that image", android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void section(String value) {
        TextView label = text(value, 11, NovaTheme.DIM, true);
        label.setLetterSpacing(0.08f);
        label.setPadding(dp(4), dp(16), dp(4), dp(6));
        list.addView(label);
    }

    private void row(String name, String state, boolean active, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        row.setBackground(NovaTheme.pill(this, 16, active ? NovaTheme.ACTIVE_SURFACE : NovaTheme.SOFT_SURFACE, 0));
        TextView label = text(name, 15, NovaTheme.TEXT, true);
        row.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setClickable(true);
        row.setOnClickListener(v -> action.run());
        Motion.applyPressSoft(row);
        addCard(row);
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
