package com.novaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * Reminders: a small editable list. Enabled reminders fly across the
 * screen (transparent ticker overlay from NavService) once per their
 * interval — default hourly.
 */
final class NovaRemindersPane extends NovaToolPane {
    static final class Item {
        String text = "";
        int intervalMin = 60;
        boolean enabled = true;
        boolean onHour;
    }

    private static final String PREFS = "nova_reminders";
    private static final int[] PRESETS = {15, 30, 60, 120, 240};

    private final LinearLayout list;
    private List<Item> items = new ArrayList<>();

    NovaRemindersPane(Context context) {
        super(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(16));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout head = row();
        TextView t = title("Reminders");
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(head, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout addRow = row();
        addRow.setPadding(0, dp(10), 0, 0);
        final EditText input = new EditText(context);
        input.setHint("Reminder text");
        input.setTextColor(NovaTheme.TEXT);
        input.setHintTextColor(NovaTheme.DIM);
        input.setTextSize(14f);
        input.setSingleLine(true);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        input.setBackground(cell(14));
        addRow.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = action("Add", true);
        add.setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            if (value.isEmpty()) return;
            Item it = new Item();
            it.text = value;
            items.add(0, it);
            save(context, items);
            input.setText("");
            rebuild(true);
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.leftMargin = dp(8);
        addRow.addView(add, addLp);
        root.addView(addRow, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(scroll(list));
        items = load(context);
        rebuild(false);
    }

    private void rebuild(boolean animate) {
        list.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = text("No reminders", 13f, NovaTheme.DIM);
            empty.setPadding(dp(4), dp(14), dp(4), 0);
            list.addView(empty);
            return;
        }
        int n = 0;
        for (final Item it : items) {
            LinearLayout row = card(14);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));

            TextView textView = text(it.text, 14f, it.enabled ? NovaTheme.TEXT : NovaTheme.DIM);
            textView.setTypeface(NovaType.strong());
            textView.setMaxLines(2);
            textView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textLp.rightMargin = dp(8);
            row.addView(textView, textLp);

            final TextView interval = deskButton(fmtInterval(it.intervalMin, it.onHour), false);
            interval.setContentDescription("Interval " + fmtInterval(it.intervalMin, it.onHour));
            interval.setOnClickListener(v -> {
                if (!it.onHour && it.intervalMin == 60) {
                    it.onHour = true;
                } else {
                    it.onHour = false;
                    int next = PRESETS[0];
                    for (int p : PRESETS) {
                        if (p > it.intervalMin) { next = p; break; }
                        if (p == PRESETS[PRESETS.length - 1]) next = PRESETS[0];
                    }
                    it.intervalMin = next;
                }
                interval.setText(fmtInterval(it.intervalMin, it.onHour));
                interval.setContentDescription("Interval " + fmtInterval(it.intervalMin, it.onHour));
                save(context, items);
            });
            row.addView(interval);

            final TextView toggle = deskButton(it.enabled ? "On" : "Off", it.enabled);
            toggle.setOnClickListener(v -> {
                it.enabled = !it.enabled;
                toggle.setText(it.enabled ? "On" : "Off");
                toggle.setBackground(it.enabled ? accent(10) : cell(10));
                toggle.setTextColor(it.enabled ? NovaTheme.BG : NovaTheme.TEXT);
                textView.setTextColor(it.enabled ? NovaTheme.TEXT : NovaTheme.DIM);
                save(context, items);
            });
            LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            toggleLp.leftMargin = dp(6);
            row.addView(toggle, toggleLp);

            TextView del = deskButton("\u00D7", false);
            del.setTextColor(0xFFFF8F9E);
            del.setOnClickListener(v -> {
                items.remove(it);
                save(context, items);
                rebuild(false);
            });
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            delLp.leftMargin = dp(6);
            row.addView(del, delLp);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    -1, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            list.addView(row, lp);
            if (animate) Motion.revealRow(row, Math.min(180L, n++ * 32L));
        }
    }

    private static String fmtInterval(int minutes, boolean onHour) {
        return onHour ? "On the hour" : fmtInterval(minutes);
    }

    private static String fmtInterval(int minutes) {
        if (minutes < 60) return minutes + "m";
        int h = minutes / 60;
        int m = minutes % 60;
        return m == 0 ? h + "h" : h + "h " + m + "m";
    }

    // ---------------------------------------------------------------- storage

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { return ""; }
    }

    private static String dec(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); }
        catch (Exception e) { return s; }
    }

    static List<Item> load(Context c) {
        List<Item> out = new ArrayList<>();
        String raw = prefs(c).getString("items", "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            String[] p = line.split("\t");
            if (p.length < 3) continue;
            try {
                Item it = new Item();
                it.text = dec(p[0]);
                it.intervalMin = Math.max(1, Integer.parseInt(p[1]));
                it.enabled = "1".equals(p[2]);
                it.onHour = p.length > 3 && "1".equals(p[3]);
                if (!it.text.isEmpty()) out.add(it);
            } catch (RuntimeException ignored) { }
        }
        return out;
    }

    static void save(Context c, List<Item> items) {
        List<String> lines = new ArrayList<>();
        for (Item it : items) {
            lines.add(enc(it.text) + "\t" + it.intervalMin + "\t" + (it.enabled ? "1" : "0")
                    + "\t" + (it.onHour ? "1" : "0"));
        }
        prefs(c).edit().putString("items", String.join("\n", lines)).apply();
    }

    static long lastShown(Context c, String text) {
        return prefs(c).getLong("last_" + text.hashCode(), 0L);
    }

    static void setLastShown(Context c, String text, long atMs) {
        prefs(c).edit().putLong("last_" + text.hashCode(), atMs).apply();
    }
}
