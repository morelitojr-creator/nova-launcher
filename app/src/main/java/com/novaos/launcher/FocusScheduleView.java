package com.novaos.launcher;

import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Focus schedules: a list of recurring lock-ins with springy cards, toggles and an editor. */
final class FocusScheduleView extends LinearLayout {
    private static final String[] DAYS = {"M", "T", "W", "T", "F", "S", "S"};
    private static final int[] PRESETS = {25, 45, 60, 90, 120};

    private final Context ctx;
    private final LinearLayout list;
    private List<FocusSchedule.Item> items = new ArrayList<>();
    private final List<TextView> statusViews = new ArrayList<>();
    private final List<View> barViews = new ArrayList<>();
    private final List<FocusSchedule.Item> shown = new ArrayList<>();

    FocusScheduleView(Context c) {
        super(c);
        ctx = c;
        setOrientation(VERTICAL);

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(c);
        t.setText("Schedule");
        t.setTextSize(16f);
        t.setTypeface(NovaType.strong());
        t.setTextColor(NovaTheme.TEXT);
        head.addView(t, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = new TextView(c);
        add.setText("+ Add");
        add.setTextSize(13f);
        add.setTypeface(NovaType.strong());
        add.setTextColor(NovaTheme.BG);
        add.setGravity(Gravity.CENTER);
        add.setPadding(dp(16), 0, dp(16), 0);
        add.setBackground(NovaTheme.pill(c, 16, NovaTheme.ACCENT, 0));
        Motion.applyPress(add);
        add.setOnClickListener(v -> edit(null));
        head.addView(add, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        addView(head, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(OVER_SCROLL_NEVER);
        list = new LinearLayout(c);
        list.setOrientation(VERTICAL);
        sv.addView(list, new ScrollView.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
        LayoutParams slp = new LayoutParams(-1, 0, 1f);
        slp.topMargin = dp(10);
        addView(sv, slp);
        rebuild(true);
    }

    private int dp(float v) { return NovaTheme.dp(ctx, v); }

    private static String hm(int h, int m) { return String.format(java.util.Locale.US, "%02d:%02d", h, m); }

    // ---------------- list ----------------

    void rebuild(boolean animate) {
        items = FocusSchedule.load(ctx);
        Collections.sort(items, (a, b) -> (a.hour * 60 + a.minute) - (b.hour * 60 + b.minute));
        list.removeAllViews();
        statusViews.clear(); barViews.clear(); shown.clear();
        int n = 0;
        for (FocusSchedule.Item it : items) {
            View card = card(it);
            LayoutParams lp = new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            list.addView(card, lp);
            if (animate && ValueAnimatorOn()) pop(card, n++);
        }
        tick();
    }

    private boolean ValueAnimatorOn() { return android.animation.ValueAnimator.areAnimatorsEnabled(); }

    private void pop(View v, int i) {
        v.setScaleX(0.86f); v.setScaleY(0.86f);
        v.setTranslationY(dp(22));
        long d = 460;
        v.animate().scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(40L * i).setDuration(d)
                .setInterpolator(new SpringInterpolator(0.55f, d)).start();
    }

    private View card(final FocusSchedule.Item it) {
        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(NovaTheme.pill(ctx, 20, 0xFF16181C, 0x14FFFFFF));
        Motion.applyPress(card);
        card.setOnClickListener(v -> edit(it));

        LinearLayout top = new LinearLayout(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(VERTICAL);
        int endMin = (it.hour * 60 + it.minute + it.durMin) % 1440;
        TextView time = new TextView(ctx);
        time.setText(hm(it.hour, it.minute) + "  \u2192  " + hm(endMin / 60, endMin % 60));
        time.setTextSize(20f);
        time.setTypeface(NovaType.mono());
        time.setTextColor(it.enabled ? NovaTheme.TEXT : NovaTheme.DIM);
        left.addView(time);
        TextView app = new TextView(ctx);
        app.setText(it.label + " \u00b7 " + FocusLock.duration(it.durMin));
        app.setTextSize(12f);
        app.setTypeface(NovaType.medium());
        app.setTextColor(NovaTheme.DIM);
        app.setSingleLine();
        left.addView(app);
        top.addView(left, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Toggle tg = new Toggle(ctx, it.enabled);
        tg.setOnClickListener(v -> {
            it.enabled = !it.enabled;
            tg.set(it.enabled);
            persist(it);
            time.setTextColor(it.enabled ? NovaTheme.TEXT : NovaTheme.DIM);
            tick();
        });
        top.addView(tg, new LayoutParams(dp(50), dp(30)));
        card.addView(top);

        LinearLayout days = new LinearLayout(ctx);
        days.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 7; i++) {
            TextView d = new TextView(ctx);
            d.setText(DAYS[i]);
            d.setTextSize(10f);
            d.setGravity(Gravity.CENTER);
            d.setTypeface(NovaType.strong());
            boolean on = it.mask == 0 ? false : (it.mask & (1 << i)) != 0;
            d.setTextColor(on ? NovaTheme.BG : NovaTheme.DIM);
            d.setBackground(NovaTheme.pill(ctx, 9, on ? NovaTheme.ACCENT : 0x1AFFFFFF, 0));
            LayoutParams lp = new LayoutParams(dp(20), dp(20));
            lp.rightMargin = dp(5);
            days.addView(d, lp);
        }
        TextView status = new TextView(ctx);
        status.setTextSize(11f);
        status.setTypeface(NovaType.medium());
        status.setTextColor(NovaTheme.DIM);
        status.setGravity(Gravity.END);
        days.addView(status, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LayoutParams dlp = new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(10);
        card.addView(days, dlp);

        View bar = new View(ctx);
        bar.setBackground(NovaTheme.pill(ctx, 2, NovaTheme.ACCENT, 0));
        bar.setVisibility(GONE);
        LayoutParams blp = new LayoutParams(0, dp(3));
        blp.topMargin = dp(8);
        card.addView(bar, blp);

        statusViews.add(status); barViews.add(bar); shown.add(it);
        return card;
    }

    private void persist(FocusSchedule.Item changed) {
        List<FocusSchedule.Item> all = FocusSchedule.load(ctx);
        for (FocusSchedule.Item x : all) if (x.id == changed.id) x.enabled = changed.enabled;
        FocusSchedule.save(ctx, all);
        if (changed.enabled && !FocusLock.navReady(ctx)) {
            try {
                ctx.startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException ignored) { }
        }
        FocusSchedule.rescheduleAll(ctx);
    }

    /** Called once a second by the Clock pane. */
    void tick() {
        long now = System.currentTimeMillis();
        for (int i = 0; i < shown.size(); i++) {
            FocusSchedule.Item it = shown.get(i);
            TextView st = statusViews.get(i);
            View bar = barViews.get(i);
            if (!it.enabled) { st.setText("Off"); st.setTextColor(NovaTheme.DIM); bar.setVisibility(GONE); continue; }
            long left = FocusSchedule.insideRemaining(it, now);
            if (left > 0) {
                long s = left / 1000;
                st.setText("Active \u00b7 " + (s / 3600 > 0 ? (s / 3600) + ":" : "") + String.format(java.util.Locale.US, "%02d:%02d", (s / 60) % 60, s % 60));
                st.setTextColor(NovaTheme.ACCENT);
                float frac = 1f - left / (it.durMin * 60000f);
                View parent = (View) bar.getParent();
                int full = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
                ViewGroup.LayoutParams lp = bar.getLayoutParams();
                lp.width = Math.max(dp(4), (int) (full * frac));
                bar.setLayoutParams(lp);
                bar.setVisibility(VISIBLE);
            } else {
                long mins = Math.max(1, (FocusSchedule.nextStart(it, now) - now + 59999) / 60000);
                String in = mins >= 1440 ? (mins / 1440) + " d " + ((mins % 1440) / 60) + " h" : FocusLock.duration(mins);
                st.setText("In " + in);
                st.setTextColor(NovaTheme.DIM);
                bar.setVisibility(GONE);
            }
        }
    }

    // ---------------- editor ----------------

    private String pickPkg, pickLabel;
    private int pickH, pickM, pickDur, pickMask, pickMode;

    private void edit(final FocusSchedule.Item existing) {
        final boolean isNew = existing == null;
        pickPkg = isNew ? "" : existing.pkg;
        pickLabel = isNew ? "" : existing.label;
        pickH = isNew ? 9 : existing.hour;
        pickM = isNew ? 0 : existing.minute;
        pickDur = isNew ? 60 : existing.durMin;
        pickMask = isNew ? 0b0011111 : existing.mask;
        pickMode = isNew ? 0 : existing.mode;

        final LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(VERTICAL);
        col.setPadding(dp(20), dp(14), dp(20), dp(6));

        final TextView time = big(hm(pickH, pickM));
        time.setOnClickListener(v -> new TimePickerDialog(ctx, (tp, h, m) -> {
            pickH = h; pickM = m;
            time.setText(hm(h, m));
            squish(time);
        }, pickH, pickM, true).show());
        col.addView(label("Start"));
        col.addView(time, new LayoutParams(-1, dp(56)));

        col.addView(label("Length"));
        LinearLayout step = new LinearLayout(ctx);
        step.setGravity(Gravity.CENTER_VERTICAL);
        final TextView dur = new TextView(ctx);
        dur.setTextSize(20f);
        dur.setTypeface(NovaType.mono());
        dur.setTextColor(NovaTheme.TEXT);
        dur.setGravity(Gravity.CENTER);
        dur.setText(FocusLock.duration(pickDur));
        TextView minus = stepBtn("\u2212"), plus = stepBtn("+");
        minus.setOnClickListener(v -> { pickDur = Math.max(5, pickDur - 5); dur.setText(FocusLock.duration(pickDur)); squish(dur); });
        plus.setOnClickListener(v -> { pickDur = Math.min(720, pickDur + 5); dur.setText(FocusLock.duration(pickDur)); squish(dur); });
        step.addView(minus, new LayoutParams(dp(46), dp(46)));
        step.addView(dur, new LayoutParams(0, dp(46), 1f));
        step.addView(plus, new LayoutParams(dp(46), dp(46)));
        col.addView(step);
        LinearLayout chips = new LinearLayout(ctx);
        for (final int m : PRESETS) {
            TextView ch = new TextView(ctx);
            ch.setText(FocusLock.duration(m));
            ch.setTextSize(11f);
            ch.setTypeface(NovaType.medium());
            ch.setTextColor(NovaTheme.TEXT);
            ch.setGravity(Gravity.CENTER);
            ch.setBackground(NovaTheme.pill(ctx, 14, 0x1AFFFFFF, 0));
            Motion.applyPressSoft(ch);
            ch.setOnClickListener(v -> { pickDur = m; dur.setText(FocusLock.duration(pickDur)); squish(dur); });
            LayoutParams lp = new LayoutParams(0, dp(30), 1f);
            lp.rightMargin = dp(4);
            chips.addView(ch, lp);
        }
        LayoutParams clp = new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(6);
        col.addView(chips, clp);

        col.addView(label("Mode"));
        LinearLayout modes = new LinearLayout(ctx);
        final TextView appChip = modeChip("App lock");
        final TextView textChip = modeChip("Text lock");
        modes.addView(appChip, new LayoutParams(0, dp(36), 1f));
        LayoutParams textChipLp = new LayoutParams(0, dp(36), 1f);
        textChipLp.leftMargin = dp(8);
        modes.addView(textChip, textChipLp);
        col.addView(modes, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView appSectionLabel = label("App");
        col.addView(appSectionLabel);
        final TextView app = new TextView(ctx);
        app.setText(pickLabel.isEmpty() ? "Choose app" : pickLabel);
        app.setTextSize(14f);
        app.setTypeface(NovaType.strong());
        app.setTextColor(NovaTheme.TEXT);
        app.setGravity(Gravity.CENTER_VERTICAL);
        app.setPadding(dp(14), 0, dp(14), 0);
        app.setBackground(NovaTheme.pill(ctx, 14, 0x1AFFFFFF, 0));
        Motion.applyPressSoft(app);
        app.setOnClickListener(v -> pickApp(app));
        col.addView(app, new LayoutParams(-1, dp(44)));

        final TextView textSectionLabel = label("Text");
        col.addView(textSectionLabel);
        final EditText textField = new EditText(ctx);
        textField.setText(isNew ? "" : (existing.mode == 1 ? existing.label : ""));
        textField.setHint("Text to show");
        textField.setTextColor(NovaTheme.TEXT);
        textField.setHintTextColor(NovaTheme.DIM);
        textField.setTextSize(15f);
        textField.setSingleLine(false);
        textField.setMaxLines(3);
        textField.setPadding(dp(14), dp(10), dp(14), dp(10));
        textField.setBackground(NovaTheme.pill(ctx, 14, 0x1AFFFFFF, 0));
        col.addView(textField, new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
        final Runnable applyMode = () -> {
            styleModeChip(appChip, pickMode == 0);
            styleModeChip(textChip, pickMode == 1);
            appSectionLabel.setVisibility(pickMode == 0 ? View.VISIBLE : View.GONE);
            app.setVisibility(pickMode == 0 ? View.VISIBLE : View.GONE);
            textSectionLabel.setVisibility(pickMode == 1 ? View.VISIBLE : View.GONE);
            textField.setVisibility(pickMode == 1 ? View.VISIBLE : View.GONE);
        };
        appChip.setOnClickListener(v -> { pickMode = 0; applyMode.run(); squish(appChip); });
        textChip.setOnClickListener(v -> { pickMode = 1; applyMode.run(); squish(textChip); });
        applyMode.run();

        col.addView(label("Repeat"));
        LinearLayout days = new LinearLayout(ctx);
        for (int i = 0; i < 7; i++) {
            final int bit = 1 << i;
            final TextView d = new TextView(ctx);
            d.setText(DAYS[i]);
            d.setTextSize(12f);
            d.setGravity(Gravity.CENTER);
            d.setTypeface(NovaType.strong());
            styleDay(d, (pickMask & bit) != 0);
            d.setOnClickListener(v -> {
                pickMask ^= bit;
                styleDay(d, (pickMask & bit) != 0);
                squish(d);
            });
            LayoutParams lp = new LayoutParams(0, dp(34), 1f);
            lp.rightMargin = dp(4);
            days.addView(d, lp);
        }
        col.addView(days);

        AlertDialog.Builder b = new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setView(col)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null);
        if (!isNew) b.setNeutralButton("Delete", (d, w) -> remove(existing));
        final AlertDialog dlg = b.create();
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (pickMode == 0 && pickPkg.isEmpty()) { Toast.makeText(ctx, "Choose an app", Toast.LENGTH_SHORT).show(); return; }
            List<FocusSchedule.Item> all = FocusSchedule.load(ctx);
            FocusSchedule.Item it = null;
            if (!isNew) for (FocusSchedule.Item x : all) if (x.id == existing.id) it = x;
            if (it == null) { it = new FocusSchedule.Item(); it.id = FocusSchedule.nextId(all); all.add(it); }
            it.mode = pickMode;
            if (pickMode == 1) {
                it.pkg = "";
                String customText = textField.getText().toString().trim();
                it.label = customText.isEmpty() ? "Focus" : customText;
            } else {
                it.pkg = pickPkg; it.label = pickLabel;
            }
            it.hour = pickH; it.minute = pickM;
            it.durMin = pickDur; it.mask = pickMask; it.enabled = true;
            FocusSchedule.save(ctx, all);
            if (!FocusLock.navReady(ctx)) {
                try { ctx.startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (RuntimeException ignored) { }
            }
            FocusSchedule.rescheduleAll(ctx);
            dlg.dismiss();
            rebuild(true);
        });
    }

    private void remove(FocusSchedule.Item it) {
        List<FocusSchedule.Item> all = FocusSchedule.load(ctx);
        for (int i = 0; i < all.size(); i++) if (all.get(i).id == it.id) { all.remove(i); break; }
        FocusSchedule.save(ctx, all);
        FocusSchedule.cancel(ctx, it.id);
        rebuild(false);
    }

    private TextView modeChip(String s) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(13f);
        t.setTypeface(NovaType.strong());
        t.setGravity(Gravity.CENTER);
        Motion.applyPressSoft(t);
        return t;
    }

    private void styleModeChip(TextView t, boolean on) {
        t.setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
        t.setBackground(NovaTheme.pill(ctx, 12, on ? NovaTheme.ACCENT : 0x1AFFFFFF, 0));
    }

    private void styleDay(TextView d, boolean on) {
        d.setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
        d.setBackground(NovaTheme.pill(ctx, 12, on ? NovaTheme.ACCENT : 0x1AFFFFFF, 0));
    }

    private void squish(View v) {
        v.setScaleX(0.82f); v.setScaleY(0.82f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(new SpringInterpolator(0.45f, 380)).start();
    }

    private TextView big(String s) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(30f);
        t.setTypeface(NovaType.mono());
        t.setTextColor(NovaTheme.ACCENT);
        t.setGravity(Gravity.CENTER);
        t.setBackground(NovaTheme.pill(ctx, 16, 0x1AFFFFFF, 0));
        Motion.applyPressSoft(t);
        return t;
    }

    private TextView stepBtn(String s) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(22f);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(NovaTheme.TEXT);
        t.setBackground(NovaTheme.pill(ctx, 16, 0x1AFFFFFF, 0));
        Motion.applyPress(t);
        return t;
    }

    private TextView label(String s) {
        TextView t = new TextView(ctx);
        t.setText(s.toUpperCase());
        t.setTextSize(10.5f);
        t.setLetterSpacing(0.14f);
        t.setTypeface(NovaType.strong());
        t.setTextColor(NovaTheme.ACCENT);
        t.setPadding(0, dp(14), 0, dp(6));
        return t;
    }

    private void pickApp(final TextView target) {
        PackageManager pm = ctx.getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        final List<String[]> apps = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        try {
            for (ResolveInfo info : pm.queryIntentActivities(q, 0)) {
                if (info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg == null || pkg.equals(ctx.getPackageName()) || !seen.add(pkg)) continue;
                CharSequence l = info.loadLabel(pm);
                apps.add(new String[]{l == null ? pkg : l.toString(), pkg});
            }
        } catch (RuntimeException ignored) { }
        Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        String[] labels = new String[apps.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = apps.get(i)[0];
        new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert).setItems(labels, (d, which) -> {
            pickLabel = apps.get(which)[0];
            pickPkg = apps.get(which)[1];
            target.setText(pickLabel);
            squish(target);
        }).show();
    }

    /** Small switch with a spring knob. */
    private static final class Toggle extends View {
        private boolean on;
        private float frac;
        private android.animation.ValueAnimator anim;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Toggle(Context c, boolean on) {
            super(c);
            this.on = on;
            frac = on ? 1f : 0f;
            setClickable(true);
        }

        void set(boolean v) {
            on = v;
            if (anim != null) anim.cancel();
            anim = android.animation.ValueAnimator.ofFloat(frac, v ? 1f : 0f);
            anim.setDuration(420);
            anim.setInterpolator(new SpringInterpolator(0.5f, 420));
            anim.addUpdateListener(a -> { frac = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            p.setColor(blend(0x33FFFFFF, NovaTheme.ACCENT, Math.max(0f, Math.min(1f, frac))));
            c.drawRoundRect(new RectF(0, 0, w, h), r, r, p);
            float kr = r - NovaTheme.dp(getContext(), 3);
            float cx = r + (w - 2 * r) * frac;
            p.setColor(0xFFFFFFFF);
            c.drawCircle(cx, r, kr * (1f + 0.12f * (float) Math.sin(frac * Math.PI)), p);
        }

        private static int blend(int a, int b, float t) {
            int al = (int) (((a >>> 24) & 255) * (1 - t) + ((b >>> 24) & 255) * t);
            int rr = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
            int gg = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
            int bb = (int) ((a & 255) * (1 - t) + (b & 255) * t);
            return (al << 24) | (rr << 16) | (gg << 8) | bb;
        }
    }
}
