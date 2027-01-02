package com.novaos.launcher;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.List;

/** Widgets and scene wallpapers: test, turn on, import. The image wallpaper is never changed here. */
public final class ScenesActivity extends Activity {
    private static final int REQUEST_IMPORT = 8231;
    private LinearLayout list;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        NovaTheme.immersive(this);
        NovaTheme.refresh(this);
        NovaType.init(this);
        ScrollView scroll = new ScrollView(this);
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
        TextView title = text("Widgets & live wallpapers", 22, NovaTheme.TEXT, true);
        title.setPadding(dp(4), 0, 0, dp(10));
        list.addView(title);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.addView(button("Import", v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQUEST_IMPORT);
        }), new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, dp(42), 1f);
        gap.leftMargin = dp(8);
        top.addView(button("Format guide", v -> shareGuide()), gap);
        list.addView(top);

        List<SceneStore.Entry> all = SceneStore.list(this);
        LinearLayout fpsRow = new LinearLayout(this);
        fpsRow.setOrientation(LinearLayout.HORIZONTAL);
        list.addView(fpsRow);
        {
            int cur = getSharedPreferences("nova_home", MODE_PRIVATE).getInt("scene_fps", 0);
            String[] labels = {"Auto", "12", "24", "30", "60"};
            int[] values = {0, 12, 24, 30, 60};
            TextView fpsLabel = text("Rate", 13, NovaTheme.DIM, true);
            fpsLabel.setGravity(Gravity.CENTER_VERTICAL);
            fpsRow.addView(fpsLabel, new LinearLayout.LayoutParams(dp(44), dp(42)));
            for (int i = 0; i < labels.length; i++) {
                final int val = values[i];
                TextView b = button(labels[i], v -> {
                    getSharedPreferences("nova_home", MODE_PRIVATE).edit()
                            .putInt("scene_fps", val).apply();
                    build();
                });
                b.setTextColor(val == cur ? NovaTheme.ACCENT : NovaTheme.TEXT);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
                lp.leftMargin = dp(6);
                fpsRow.addView(b, lp);
            }
        }

        section("WIDGETS");
        for (SceneStore.Entry e : all) if (e.type.equals("widget")) row(e);
        section("LIVE WALLPAPERS");
        for (SceneStore.Entry e : all) if (e.type.equals("wallpaper") && !e.interactive) row(e);
        section("INTERACTIVE WALLPAPERS");
        for (SceneStore.Entry e : all) if (e.type.equals("wallpaper") && e.interactive) row(e);
    }

    private void row(SceneStore.Entry e) {
        boolean wall = e.type.equals("wallpaper");
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF16181C);
        bg.setCornerRadius(dp(16));
        card.setBackground(bg);

        NovaScene scene = SceneStore.load(this, e.id);
        if (scene != null) {
            NovaSceneView preview = new NovaSceneView(this, scene);
            preview.setInteractive(true);
            GradientDrawable pbg = new GradientDrawable();
            pbg.setColor(wall ? 0xFF000000 : 0xFF23262B);
            pbg.setCornerRadius(dp(12));
            preview.setBackground(pbg);
            int h = wall ? dp(130) : dp(Math.min(120, scene.hDp));
            int w = wall ? ViewGroup.LayoutParams.MATCH_PARENT : dp(scene.wDp);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(w, h);
            plp.bottomMargin = dp(8);
            card.addView(preview, plp);
        }

        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(text(e.name, 15, NovaTheme.TEXT, true));
        String kind = !wall ? "Widget" : e.interactive ? "Interactive wallpaper" : "Live wallpaper";
        names.addView(text(e.builtin ? kind : kind + " \u00B7 imported", 12, NovaTheme.DIM, false));
        line.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        boolean on = wall ? e.id.equals(SceneStore.activeWallpaper(this)) : SceneStore.widgetOn(this, e.id);
        if (!e.builtin) {
            TextView del = button("Remove", v -> { SceneStore.delete(this, e.id); build(); });
            del.setTextColor(NovaTheme.DIM);
            line.addView(del, new LinearLayout.LayoutParams(dp(78), dp(38)));
        }
        TextView act = button(on ? "On" : wall ? "Use" : "Add", v -> {
            if (wall) SceneStore.setWallpaper(this, on ? "" : e.id);
            else SceneStore.setWidget(this, e.id, !on);
            build();
        });
        if (on) {
            GradientDrawable ab = new GradientDrawable();
            ab.setColor(0xFFFFFFFF);
            ab.setCornerRadius(dp(19));
            act.setBackground(ab);
            act.setTextColor(0xFF000000);
        }
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(70), dp(38));
        alp.leftMargin = dp(6);
        line.addView(act, alp);
        card.addView(line);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        list.addView(card, clp);
    }

    private void shareGuide() {
        try {
            InputStream in = getAssets().open("scenes/FORMAT.md");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, "Make me a NOVA scene JSON file using this format:\n\n"
                    + new String(out.toByteArray(), "UTF-8"));
            startActivity(Intent.createChooser(send, "Format guide"));
        } catch (Exception ignored) { }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQUEST_IMPORT || result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        if (SceneStore.importUri(this, uri) == null) {
            Toast.makeText(this, "Not a valid NOVA scene", Toast.LENGTH_SHORT).show();
        }
        build();
    }

    private void section(String label) {
        TextView t = text(label, 12, NovaTheme.DIM, true);
        t.setPadding(dp(4), dp(18), 0, dp(2));
        list.addView(t);
    }

    private TextView button(String label, View.OnClickListener click) {
        TextView t = text(label, 13, NovaTheme.TEXT, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x26FFFFFF);
        bg.setCornerRadius(dp(21));
        t.setBackground(bg);
        t.setClickable(true);
        t.setOnClickListener(click);
        Motion.applyPressSoft(t);
        return t;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(bold ? NovaType.strong() : NovaType.body());
        return t;
    }

    private int dp(int v) { return NovaTheme.dp(this, v); }
}
