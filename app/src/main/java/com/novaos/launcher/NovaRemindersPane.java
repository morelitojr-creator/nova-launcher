package com.novaos.launcher;

import android.app.AlertDialog;
import android.content.Context;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Reminders: each one flies across the screen on the clock (every hour by default) while the
 * active hours are open. Alarms are exact and armed by {@link ReminderStore}.
 */
final class NovaRemindersPane extends NovaToolPane {
    private final LinearLayout list;
    private final TextView master;
    private final TextView fromLabel;
    private final TextView toLabel;
    private List<ReminderStore.Reminder> items;

    NovaRemindersPane(Context context) {
        super(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(16));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout head = row();
        head.addView(title("Reminders"), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        master = deskButton("", false);
        head.addView(master);
        root.addView(head, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout addRow = row();
        addRow.setPadding(0, dp(10), 0, 0);
        final EditText input = new EditText(context);
        input.setHint("Reminder text");
        input.setTextColor(NovaTheme.TEXT);
        input.setHintTextColor(NovaTheme.DIM);
        input.setTextSize(14f);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        input.setBackground(cell(14));
        addRow.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = action("Add", true);
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.leftMargin = dp(8);
        addRow.addView(add, addLp);
        root.addView(addRow, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout hours = card(14);
        hours.setOrientation(LinearLayout.HORIZONTAL);
        hours.setGravity(Gravity.CENTER_VERTICAL);
        hours.setPadding(dp(12), dp(8), dp(10), dp(8));
        TextView hoursName = text("Active", 13f, NovaTheme.DIM);
        hours.addView(hoursName, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView fromMinus = deskButton("\u2212", false);
        fromLabel = text("", 13f, NovaTheme.TEXT);
        fromLabel.setTypeface(NovaType.strong());
        fromLabel.setGravity(Gravity.CENTER);
        TextView fromPlus = deskButton("+", false);
        TextView dash = text("\u2013", 13f, NovaTheme.DIM);
        TextView toMinus = deskButton("\u2212", false);
        toLabel = text("", 13f, NovaTheme.TEXT);
        toLabel.setTypeface(NovaType.strong());
        toLabel.setGravity(Gravity.CENTER);
        TextView toPlus = deskButton("+", false);
        hours.addView(fromMinus);
        hours.addView(fromLabel, new LinearLayout.LayoutParams(dp(58), ViewGroup.LayoutParams.WRAP_CONTENT));
        hours.addView(fromPlus);
        LinearLayout.LayoutParams dashLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dashLp.leftMargin = dp(6);
        dashLp.rightMargin = dp(6);
        hours.addView(dash, dashLp);
        hours.addView(toMinus);
        hours.addView(toLabel, new LinearLayout.LayoutParams(dp(58), ViewGroup.LayoutParams.WRAP_CONTENT));
        hours.addView(toPlus);
        TextView preview = deskButton("Preview", false);
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pvLp.leftMargin = dp(10);
        hours.addView(preview, pvLp);
        LinearLayout.LayoutParams hoursLp = new LinearLayout.LayoutParams(-1,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        hoursLp.topMargin = dp(10);
        root.addView(hours, hoursLp);

        if (NavService.live == null && !Settings.canDrawOverlays(context)) {
            TextView need = text("Needs NOVA navigation or overlay permission", 12f, 0xFFFF8F9E);
            need.setPadding(dp(4), dp(8), dp(4), 0);
            root.addView(need);
        }

        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(10), 0, 0);
        root.addView(scroll(list));

        items = ReminderStore.load(context);
        refreshHeader();

        master.setOnClickListener(v -> {
            ReminderStore.setEnabled(context, !ReminderStore.enabled(context));
            refreshHeader();
        });
        add.setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            if (value.isEmpty()) return;
            ReminderStore.Reminder r = ReminderStore.create(value);
            items.add(0, r);
            ReminderStore.save(context, items);
            input.setText("");
            rebuild(true);
        });
        fromMinus.setOnClickListener(v -> shift(-1, 0));
        fromPlus.setOnClickListener(v -> shift(1, 0));
        toMinus.setOnClickListener(v -> shift(0, -1));
        toPlus.setOnClickListener(v -> shift(0, 1));
        preview.setOnClickListener(v -> ReminderStore.flyNow(context));
        rebuild(false);
    }

    private void shift(int fromDelta, int toDelta) {
        ReminderStore.setWindow(context, ReminderStore.fromHour(context) + fromDelta,
                ReminderStore.toHour(context) + toDelta);
        refreshHeader();
    }

    private void refreshHeader() {
        boolean on = ReminderStore.enabled(context);
        master.setText(on ? "On" : "Off");
        master.setBackground(on ? accent(10) : cell(10));
        master.setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
        fromLabel.setText(hourLabel(ReminderStore.fromHour(context)));
        toLabel.setText(hourLabel(ReminderStore.toHour(context)));
    }

    private static String hourLabel(int h) {
        int x = h % 12 == 0 ? 12 : h % 12;
        return x + (h < 12 ? " AM" : " PM");
    }

    private void rebuild(boolean animate) {
        list.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = text("No reminders", 13f, NovaTheme.DIM);
            empty.setPadding(dp(4), dp(8), dp(4), 0);
            list.addView(empty);
            return;
        }
        int n = 0;
        for (final ReminderStore.Reminder it : items) {
            LinearLayout row = card(14);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(10), dp(10));

            final TextView label = text(it.text, 14f, it.enabled ? NovaTheme.TEXT : NovaTheme.DIM);
            label.setTypeface(NovaType.strong());
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setOnClickListener(v -> edit(it));
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            labelLp.rightMargin = dp(8);
            row.addView(label, labelLp);

            final TextView every = deskButton(ReminderStore.everyLabel(it.every), false);
            every.setOnClickListener(v -> {
                int next = ReminderStore.EVERY[0];
                for (int i = 0; i < ReminderStore.EVERY.length; i++) {
                    if (ReminderStore.EVERY[i] == it.every) {
                        next = ReminderStore.EVERY[(i + 1) % ReminderStore.EVERY.length];
                        break;
                    }
                }
                it.every = next;
                every.setText(ReminderStore.everyLabel(next));
                ReminderStore.save(context, items);
            });
            row.addView(every);

            final TextView toggle = deskButton(it.enabled ? "On" : "Off", it.enabled);
            toggle.setOnClickListener(v -> {
                it.enabled = !it.enabled;
                toggle.setText(it.enabled ? "On" : "Off");
                toggle.setBackground(it.enabled ? accent(10) : cell(10));
                toggle.setTextColor(it.enabled ? NovaTheme.BG : NovaTheme.TEXT);
                label.setTextColor(it.enabled ? NovaTheme.TEXT : NovaTheme.DIM);
                ReminderStore.save(context, items);
            });
            LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            toggleLp.leftMargin = dp(6);
            row.addView(toggle, toggleLp);

            TextView del = deskButton("\u00D7", false);
            del.setTextColor(0xFFFF8F9E);
            del.setContentDescription("Delete reminder");
            del.setOnClickListener(v -> {
                items.remove(it);
                ReminderStore.save(context, items);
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

    private void edit(final ReminderStore.Reminder it) {
        final EditText field = new EditText(context);
        field.setText(it.text);
        field.setSelection(it.text.length());
        field.setTextColor(NovaTheme.TEXT);
        field.setSingleLine(true);
        field.setPadding(dp(16), dp(12), dp(16), dp(12));
        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setView(field)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    String value = field.getText().toString().trim();
                    if (value.isEmpty()) return;
                    it.text = value;
                    ReminderStore.save(context, items);
                    rebuild(false);
                })
                .show();
    }
}
