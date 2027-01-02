package com.novaos.launcher;

import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Clock: island timer + multi-timers, stopwatch with laps, world clock,
 *  alarms. The main timer drives the Dynamic Island chip (same prefs/API
 *  as always); extra timers and alarms ring via AlarmManager. */
final class NovaTimerPane extends NovaToolPane {

    // ---------- shared alarm/timer store (also used by AlarmActivity) ----------

    static final class AlarmItem {
        int id;
        int hour;
        int minute;
        int mask; // bit0=Mon .. bit6=Sun; 0 = once
        String label = "";
        boolean enabled = true;
        long snoozeUntil;
    }

    static final class TimerItem {
        int id;
        String label = "";
        long totalMs;
        long endAt;      // 0 = paused
        long remaining;  // valid when paused
    }

    private static final String PREFS = "nova_clock";

    static SharedPreferences clockPrefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String enc(String v) {
        try {
            return java.net.URLEncoder.encode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return v == null ? "" : v;
        }
    }

    static String dec(String v) {
        try {
            return java.net.URLDecoder.decode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return v == null ? "" : v;
        }
    }

    static String fmtHMS(long ms) {
        if (ms < 0) ms = 0;
        long sec = ms / 1000;
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.US, "%d:%02d", m, s);
    }

    static String fmtStopwatch(long ms) {
        if (ms < 0) ms = 0;
        long cs = (ms % 1000) / 10;
        long sec = ms / 1000;
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d.%02d", h, m, s, cs)
                : String.format(Locale.US, "%02d:%02d.%02d", m, s, cs);
    }

    static List<AlarmItem> loadAlarms(Context c) {
        List<AlarmItem> out = new ArrayList<>();
        String data = clockPrefs(c).getString("alarms_data", "");
        if (data.isEmpty()) return out;
        for (String line : data.split("\n")) {
            String[] p = line.split("\t", -1);
            if (p.length < 7) continue;
            AlarmItem a = new AlarmItem();
            try {
                a.id = Integer.parseInt(p[0]);
                a.hour = Integer.parseInt(p[1]);
                a.minute = Integer.parseInt(p[2]);
                a.mask = Integer.parseInt(p[3]);
                a.enabled = "1".equals(p[4]);
                a.snoozeUntil = Long.parseLong(p[5]);
            } catch (RuntimeException e) {
                continue;
            }
            a.label = dec(p[6 < p.length ? 6 : p.length - 1]);
            out.add(a);
        }
        return out;
    }

    static void saveAlarms(Context c, List<AlarmItem> items) {
        List<String> lines = new ArrayList<>();
        for (AlarmItem a : items) {
            lines.add(a.id + "\t" + a.hour + "\t" + a.minute + "\t" + a.mask + "\t"
                    + (a.enabled ? "1" : "0") + "\t" + a.snoozeUntil + "\t" + enc(a.label));
        }
        clockPrefs(c).edit().putString("alarms_data", String.join("\n", lines)).apply();
    }

    static long nextAlarmMillis(int hour, int minute, int mask, long now) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime n = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone);
        for (int add = 0; add < 8; add++) {
            LocalDateTime cand = n.plusDays(add).withHour(hour).withMinute(minute)
                    .withSecond(0).withNano(0);
            long at = cand.atZone(zone).toInstant().toEpochMilli();
            if (at <= now) continue;
            if (mask == 0) return at;
            int bit = 1 << (cand.getDayOfWeek().getValue() - 1);
            if ((mask & bit) != 0) return at;
        }
        return now + 86400000L;
    }

    private static PendingIntent alarmPi(Context c, AlarmItem a, long triggerAt) {
        Intent i = new Intent(c, AlarmActivity.class);
        i.putExtra("alarm_id", a.id);
        i.putExtra("alarm_label", a.label == null ? "" : a.label);
        i.putExtra("trigger_at", triggerAt);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 3000 + a.id, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void scheduleAlarm(Context c, AlarmItem a) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        if (!a.enabled) {
            cancelAlarm(c, a.id);
            return;
        }
        long now = System.currentTimeMillis();
        long at = a.snoozeUntil > now ? a.snoozeUntil
                : nextAlarmMillis(a.hour, a.minute, a.mask, now);
        PendingIntent pi = alarmPi(c, a, at);
        try {
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, pi), pi);
        } catch (RuntimeException ignored) { }
    }

    static void cancelAlarm(Context c, int id) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        AlarmItem dummy = new AlarmItem();
        dummy.id = id;
        try {
            am.cancel(alarmPi(c, dummy, 0));
        } catch (RuntimeException ignored) { }
    }

    static void onAlarmDismissed(Context c, int id) {
        List<AlarmItem> items = loadAlarms(c);
        AlarmItem found = null;
        for (AlarmItem a : items) {
            if (a.id == id) {
                found = a;
                a.snoozeUntil = 0;
                if (a.mask == 0) a.enabled = false;
                break;
            }
        }
        saveAlarms(c, items);
        if (found != null) scheduleAlarm(c, found);
    }

    static void snoozeAlarm(Context c, int id) {
        List<AlarmItem> items = loadAlarms(c);
        AlarmItem found = null;
        for (AlarmItem a : items) {
            if (a.id == id) {
                found = a;
                a.snoozeUntil = System.currentTimeMillis() + 10 * 60000L;
                a.enabled = true;
                break;
            }
        }
        saveAlarms(c, items);
        if (found != null) scheduleAlarm(c, found);
    }

    static String repeatText(int mask) {
        if (mask == 0) return "Once";
        if (mask == 0x7F) return "Daily";
        if (mask == 0x1F) return "Weekdays";
        String[] names = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            if ((mask & (1 << i)) != 0) parts.add(names[i]);
        }
        return String.join(", ", parts);
    }

    static List<TimerItem> loadTimers(Context c) {
        List<TimerItem> out = new ArrayList<>();
        String data = clockPrefs(c).getString("timers_data", "");
        if (data.isEmpty()) return out;
        for (String line : data.split("\n")) {
            String[] p = line.split("\t", -1);
            if (p.length < 5) continue;
            TimerItem t = new TimerItem();
            try {
                t.id = Integer.parseInt(p[0]);
                t.totalMs = Long.parseLong(p[1]);
                t.endAt = Long.parseLong(p[2]);
                t.remaining = Long.parseLong(p[3]);
            } catch (RuntimeException e) {
                continue;
            }
            t.label = dec(p[4]);
            out.add(t);
        }
        return out;
    }

    static void saveTimers(Context c, List<TimerItem> items) {
        List<String> lines = new ArrayList<>();
        for (TimerItem t : items) {
            lines.add(t.id + "\t" + t.totalMs + "\t" + t.endAt + "\t" + t.remaining
                    + "\t" + enc(t.label));
        }
        clockPrefs(c).edit().putString("timers_data", String.join("\n", lines)).apply();
    }

    private static PendingIntent timerPi(Context c, TimerItem t) {
        Intent i = new Intent(c, TimerDoneReceiver.class);
        i.putExtra("timer_id", t.id);
        i.putExtra("timer_label", t.label == null ? "" : t.label);
        return PendingIntent.getBroadcast(c, 4000 + t.id, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void scheduleTimerDone(Context c, TimerItem t) {
        IslandSignal.clock(c);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = timerPi(c, t);
        try {
            if (t.endAt <= 0) {
                am.cancel(pi);
                return;
            }
            am.setExact(AlarmManager.RTC_WAKEUP, t.endAt, pi);
        } catch (RuntimeException e) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.endAt, pi);
            } catch (RuntimeException ignored) { }
        }
    }

    static void cancelTimerDone(Context c, int id) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        TimerItem dummy = new TimerItem();
        dummy.id = id;
        try {
            am.cancel(timerPi(c, dummy));
        } catch (RuntimeException ignored) { }
    }

    // ---------- custom views ----------

    private static final class RingView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float stroke;
        private float progress;

        RingView(Context c) {
            super(c);
            stroke = 9f * c.getResources().getDisplayMetrics().density;
            bgPaint.setStyle(Paint.Style.STROKE);
            bgPaint.setStrokeWidth(stroke);
            bgPaint.setColor(0x2EFFFFFF);
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeWidth(stroke);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
            arcPaint.setColor(NovaTheme.ACCENT);
        }

        void setProgress(float p) {
            float v = Math.max(0f, Math.min(1f, p));
            if (v != progress) {
                progress = v;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float inset = stroke / 2f + 2f;
            RectF r = new RectF(inset, inset, getWidth() - inset, getHeight() - inset);
            canvas.drawArc(r, 0f, 360f, false, bgPaint);
            if (progress > 0f) {
                canvas.drawArc(r, -90f, 360f * progress, false, arcPaint);
            }
        }
    }

    private static final class SwitchView extends View {
        private boolean on;
        private float frac;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private android.animation.ValueAnimator animator;

        SwitchView(Context c) {
            super(c);
            knobPaint.setColor(0xFFFFFFFF);
            setClickable(true);
        }

        boolean isOn() {
            return on;
        }

        void setOn(boolean v) {
            setOn(v, false);
        }

        void setOn(boolean v, boolean animate) {
            on = v;
            if (animator != null) animator.cancel();
            if (animate && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                animator = android.animation.ValueAnimator.ofFloat(frac, v ? 1f : 0f);
                animator.setDuration(160L);
                animator.addUpdateListener(a -> {
                    frac = (float) a.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            } else {
                frac = v ? 1f : 0f;
                invalidate();
            }
        }

        private static int lerpColor(int a, int b, float f) {
            int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
            int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
            int r = (int) (ar + (br - ar) * f);
            int g = (int) (ag + (bg - ag) * f);
            int bl = (int) (ab + (bb - ab) * f);
            return 0xFF000000 | (r << 16) | (g << 8) | bl;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float h = getHeight();
            float w = getWidth();
            float r = h / 2f;
            trackPaint.setColor(lerpColor(0xFF3A3F46, NovaTheme.ACCENT, frac));
            canvas.drawRoundRect(0, 0, w, h, r, r, trackPaint);
            float kr = r - 3f * getResources().getDisplayMetrics().density;
            float cx = r + (w - 2f * r) * frac;
            canvas.drawCircle(cx, h / 2f, Math.max(0f, kr), knobPaint);
        }
    }

    // ---------- pane state ----------

    private final Handler main = new Handler(Looper.getMainLooper());
    private int tabIndex;
    private final TextView[] tabBtns = new TextView[5];
    private final LinearLayout[] tabPages = new LinearLayout[5];

    // timer tab
    private RingView ring;
    private TextView bigRemaining;
    private TextView bigState;
    private TextView mainStartPause;
    private long mainTimerTotal;
    private final int[] stepVals = {0, 5, 0};
    private final TextView[] stepViews = new TextView[3];
    private final List<TimerItem> timers = new ArrayList<>();
    private LinearLayout multiList;
    private final java.util.Map<Integer, TextView> multiRemainViews = new java.util.HashMap<>();
    private final java.util.Map<Integer, TextView> multiStateViews = new java.util.HashMap<>();
    private final java.util.Map<Integer, TextView> multiToggleViews = new java.util.HashMap<>();

    // stopwatch tab
    private TextView swTime;
    private TextView swStartPause;
    private TextView swLapBtn;
    private TextView swResetBtn;
    private LinearLayout lapList;
    private boolean swRunning;
    private long swStartAt;
    private long swBase;
    private final List<Long> laps = new ArrayList<>(); // lap durations

    // world tab
    private LinearLayout worldRows;
    private final List<String[]> worldZones = new ArrayList<>(); // [zoneId, label] excl. local
    private final List<TextView> worldTimeViews = new ArrayList<>();
    private final List<TextView> worldSubViews = new ArrayList<>();
    private final List<ZoneId> worldZoneIds = new ArrayList<>();

    // alarms tab
    private LinearLayout alarmRows;
    private final List<AlarmItem> alarms = new ArrayList<>();

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!isAttachedToWindow()) return;
            refresh();
            long delay = (tabIndex == 1 && swRunning) ? 33L : 250L;
            main.postDelayed(this, delay);
        }
    };

    NovaTimerPane(Context context) {
        super(context);
        alarms.addAll(loadAlarms(context));
        timers.addAll(loadTimers(context));
        mainTimerTotal = clockPrefs(context).getLong("main_timer_total", 0);
        loadStopwatch(context);
        loadWorldZones(context);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(12));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout tabs = row();
        String[] names = {"Timer", "Stopwatch", "World", "Alarms", "Focus"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView b = deskButton(names[i], false);
            b.setTextSize(11f);
            b.setPadding(dp(2), dp(6), dp(2), dp(6));
            b.setBackground(cell(18));
            b.setContentDescription(names[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) lp.leftMargin = dp(6);
            tabs.addView(b, lp);
            tabBtns[i] = b;
            b.setOnClickListener(v -> showTab(idx));
        }
        root.addView(tabs, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));

        tabPages[0] = buildTimerPage();
        tabPages[1] = buildStopwatchPage();
        tabPages[2] = buildWorldPage();
        tabPages[3] = buildAlarmPage();
        tabPages[4] = buildFocusPage();
        for (int i = 0; i < tabPages.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            lp.topMargin = dp(12);
            root.addView(tabPages[i], lp);
        }
        showTab(0);
        refresh();
        main.post(tick);
        springIn(tabPages[0], 60L);
    }

    private void showTab(int idx) {
        tabIndex = idx;
        for (int i = 0; i < tabPages.length; i++) {
            boolean on = i == idx;
            tabBtns[i].setBackground(on ? accent(18) : cell(18));
            tabBtns[i].setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
            tabPages[i].setVisibility(on ? VISIBLE : GONE);
            if (on) {
                Motion.pop(tabBtns[i], 0.94f, 0L, 160L);
                springIn(tabPages[i], 40L);
            }
        }
    }


    // ---------- focus tab ----------

    private static final int[] FOCUS_MIN = {15, 30, 60, 120, 180, 240, 360, 480};
    private ScrollView focusScroll;
    private LinearLayout focusActive;
    private TextView focusAppBtn;
    private TextView focusStart;
    private TextView focusRemain;
    private TextView focusAppLabel;
    private final TextView[] focusChips = new TextView[FOCUS_MIN.length];
    private int focusSel = 1;
    private String focusPkg;
    private FocusScheduleView schedView;
    private int focusMode;
    private TextView focusModeNow, focusModeSched;
    private String focusPkgLabel;

    private LinearLayout buildFocusPage() {
        LinearLayout col = pageColumn();

        LinearLayout modes = row();
        focusModeNow = deskButton("Now", false);
        focusModeSched = deskButton("Schedule", false);
        focusModeNow.setTextSize(12f); focusModeSched.setTextSize(12f);
        LinearLayout.LayoutParams m1 = new LinearLayout.LayoutParams(0, dp(34), 1f);
        LinearLayout.LayoutParams m2 = new LinearLayout.LayoutParams(0, dp(34), 1f);
        m2.leftMargin = dp(6);
        modes.addView(focusModeNow, m1);
        modes.addView(focusModeSched, m2);
        focusModeNow.setOnClickListener(v -> { focusMode = 0; refreshFocus(); });
        focusModeSched.setOnClickListener(v -> { focusMode = 1; refreshFocus(); });
        LinearLayout.LayoutParams modesLp = matchWrap();
        modesLp.bottomMargin = dp(10);
        col.addView(modes, modesLp);

        // Idle: pick an app + a duration, then lock in.
        LinearLayout idle = pageColumn();
        idle.setPadding(0, 0, 0, dp(12));
        idle.addView(section("App"));
        focusAppBtn = deskButton("Choose app", false);
        focusAppBtn.setTextSize(14f);
        focusAppBtn.setBackground(cell(14));
        LinearLayout.LayoutParams appLp = matchWrap();
        appLp.height = dp(48);
        idle.addView(focusAppBtn, appLp);
        focusAppBtn.setOnClickListener(v -> showFocusAppPicker());

        idle.addView(section("Duration"));
        for (int r = 0; r < 2; r++) {
            LinearLayout chips = row();
            for (int c = 0; c < 4; c++) {
                final int idx = r * 4 + c;
                TextView chip = deskButton(FocusLock.duration(FOCUS_MIN[idx]), false);
                chip.setBackground(cell(16));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
                if (c > 0) lp.leftMargin = dp(6);
                chips.addView(chip, lp);
                focusChips[idx] = chip;
                chip.setOnClickListener(v -> {
                    focusSel = idx;
                    styleFocusChips();
                });
            }
            LinearLayout.LayoutParams rowLp = matchWrap();
            if (r > 0) rowLp.topMargin = dp(6);
            idle.addView(chips, rowLp);
        }
        styleFocusChips();

        focusStart = action("Lock in", true);
        LinearLayout.LayoutParams startLp = matchWrap();
        startLp.topMargin = dp(18);
        idle.addView(focusStart, startLp);
        focusStart.setOnClickListener(v -> confirmFocusStart());

        focusScroll = new ScrollView(context);
        focusScroll.setVerticalScrollBarEnabled(false);
        focusScroll.addView(idle, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(focusScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Locked: app name + countdown, nothing to tap.
        focusActive = pageColumn();
        focusActive.setGravity(Gravity.CENTER);
        focusAppLabel = title("");
        focusAppLabel.setGravity(Gravity.CENTER);
        focusActive.addView(focusAppLabel, matchWrap());
        focusRemain = text("0:00", 46f, NovaTheme.ACCENT);
        focusRemain.setTypeface(NovaType.mono());
        focusRemain.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams remLp = matchWrap();
        remLp.topMargin = dp(10);
        focusActive.addView(focusRemain, remLp);
        focusActive.setVisibility(GONE);
        col.addView(focusActive, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        schedView = new FocusScheduleView(context);
        schedView.setVisibility(GONE);
        col.addView(schedView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return col;
    }

    private void styleFocusChips() {
        for (int i = 0; i < focusChips.length; i++) {
            boolean on = i == focusSel;
            focusChips[i].setBackground(on ? accent(16) : cell(16));
            focusChips[i].setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
        }
    }

    private void refreshFocus() {
        if (focusScroll == null) return;
        boolean locked = FocusLock.active(context);
        boolean sched = focusMode == 1;
        focusModeNow.setBackground(sched ? cell(17) : accent(17));
        focusModeNow.setTextColor(sched ? NovaTheme.TEXT : NovaTheme.BG);
        focusModeSched.setBackground(sched ? accent(17) : cell(17));
        focusModeSched.setTextColor(sched ? NovaTheme.BG : NovaTheme.TEXT);
        if (schedView != null) {
            if (sched && schedView.getVisibility() != VISIBLE) schedView.rebuild(true);
            schedView.setVisibility(sched ? VISIBLE : GONE);
            if (sched) schedView.tick();
        }
        if (sched) {
            focusScroll.setVisibility(GONE);
            focusActive.setVisibility(GONE);
            return;
        }
        focusScroll.setVisibility(locked ? GONE : VISIBLE);
        focusActive.setVisibility(locked ? VISIBLE : GONE);
        if (locked) {
            focusAppLabel.setText(FocusLock.label(context) + (FocusLock.counting() ? "" : " \u00b7 paused"));
            focusRemain.setText(fmtHMS(FocusLock.remainingMs(context)));
            return;
        }
        focusAppBtn.setText(focusPkgLabel == null ? "Choose app" : focusPkgLabel);
        focusStart.setText(FocusLock.navReady(context) ? "Lock in" : "Turn on NOVA navigation");
    }

    private void showFocusAppPicker() {
        if (!(context instanceof android.app.Activity)) {
            toast("Open Clock full screen");
            return;
        }
        PackageManager pm = context.getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<String[]> apps = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        try {
            for (ResolveInfo info : pm.queryIntentActivities(query, 0)) {
                if (info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg == null || pkg.equals(context.getPackageName()) || !seen.add(pkg)) continue;
                CharSequence label = info.loadLabel(pm);
                apps.add(new String[]{label == null ? pkg : label.toString(), pkg});
            }
        } catch (RuntimeException ignored) { }
        Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        String[] labels = new String[apps.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = apps.get(i)[0];
        new AlertDialog.Builder(context).setItems(labels, (d, which) -> {
            focusPkgLabel = apps.get(which)[0];
            focusPkg = apps.get(which)[1];
            refreshFocus();
        }).show();
    }

    private void confirmFocusStart() {
        if (!FocusLock.navReady(context)) {
            try {
                context.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException e) {
                toast("Can't open settings");
            }
            return;
        }
        if (focusPkg == null) {
            toast("Choose an app");
            return;
        }
        if (!(context instanceof android.app.Activity)) {
            toast("Open Clock full screen");
            return;
        }
        final long minutes = FOCUS_MIN[focusSel];
        final String pkg = focusPkg;
        final String label = focusPkgLabel;
        new AlertDialog.Builder(context)
                .setTitle("Lock in " + label + " for " + FocusLock.duration(minutes) + "?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Lock in", (d, w) -> {
                    FocusLock.start(context, pkg, label, minutes * 60000L);
                    refreshFocus();
                })
                .show();
    }

    // ---------- timer tab ----------

    private LinearLayout pageColumn() {
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void addSteppers(LinearLayout parent, int[] vals, TextView[] views) {
        String[] labs = {"HR", "MIN", "SEC"};
        int[] maxs = {23, 59, 59};
        LinearLayout r = row();
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout colu = new LinearLayout(context);
            colu.setOrientation(LinearLayout.VERTICAL);
            colu.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView up = text("\u25b2", 13f, NovaTheme.DIM);
            up.setGravity(Gravity.CENTER);
            up.setPadding(dp(14), dp(6), dp(14), dp(6));
            up.setContentDescription("Increase " + labs[i]);
            up.setOnClickListener(v -> {
                vals[idx] = (vals[idx] + 1) % (maxs[idx] + 1);
                views[idx].setText(fmtStep(vals[idx]));
            });
            TextView val = text(fmtStep(vals[i]), 26f, NovaTheme.TEXT);
            val.setTypeface(NovaType.mono());
            val.setGravity(Gravity.CENTER);
            views[i] = val;
            TextView down = text("\u25bc", 13f, NovaTheme.DIM);
            down.setGravity(Gravity.CENTER);
            down.setPadding(dp(14), dp(6), dp(14), dp(6));
            down.setContentDescription("Decrease " + labs[i]);
            down.setOnClickListener(v -> {
                vals[idx] = (vals[idx] - 1 + maxs[idx] + 1) % (maxs[idx] + 1);
                views[idx].setText(fmtStep(vals[idx]));
            });
            TextView lab = text(labs[i], 9.5f, NovaTheme.DIM);
            lab.setGravity(Gravity.CENTER);
            colu.addView(up);
            colu.addView(val);
            colu.addView(down);
            colu.addView(lab);
            r.addView(colu, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(6);
        parent.addView(r, lp);
    }

    private static String fmtStep(int v) {
        return String.format(Locale.US, "%02d", v);
    }

    private LinearLayout buildTimerPage() {
        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout col = pageColumn();
        sc.addView(col, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout ringBox = new FrameLayout(context);
        ring = new RingView(context);
        ringBox.addView(ring, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout centerCol = new LinearLayout(context);
        centerCol.setOrientation(LinearLayout.VERTICAL);
        centerCol.setGravity(Gravity.CENTER);
        bigRemaining = text("0:00", 44f, NovaTheme.TEXT);
        bigRemaining.setTypeface(NovaType.mono());
        bigRemaining.setGravity(Gravity.CENTER);
        bigRemaining.setIncludeFontPadding(false);
        centerCol.addView(bigRemaining);
        bigState = text("", 12f, NovaTheme.DIM);
        bigState.setGravity(Gravity.CENTER);
        centerCol.addView(bigState);
        ringBox.addView(centerCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        LinearLayout.LayoutParams ringLp = new LinearLayout.LayoutParams(dp(228), dp(228));
        ringLp.gravity = Gravity.CENTER_HORIZONTAL;
        ringLp.topMargin = dp(6);
        col.addView(ringBox, ringLp);

        int[][] presetRows = {{1, 5, 10}, {15, 30, 60}};
        for (int[] rowMinutes : presetRows) {
            LinearLayout r = row();
            LinearLayout.LayoutParams rlp = matchWrap();
            rlp.topMargin = dp(8);
            col.addView(r, rlp);
            for (int minutes : rowMinutes) {
                final int mins = minutes;
                TextView preset = deskButton(mins + " min", false);
                preset.setBackground(cell(19));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
                lp.setMargins(dp(3), 0, dp(3), 0);
                r.addView(preset, lp);
                preset.setOnClickListener(v -> {
                    long total = mins * 60000L;
                    DynamicIslandService.setTimer(context, total);
                    rememberMainTotal(total);
                    refresh();
                });
            }
        }

        addSteppers(col, stepVals, stepViews);

        LinearLayout btnRow = row();
        LinearLayout.LayoutParams btnLp = matchWrap();
        btnLp.topMargin = dp(10);
        btnLp.height = dp(48);
        col.addView(btnRow, btnLp);
        mainStartPause = action("Start", true);
        btnRow.addView(mainStartPause, new LinearLayout.LayoutParams(0, -1, 1.35f));
        TextView cancelBtn = action("Cancel", false);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(0, -1, 1f);
        cancelLp.leftMargin = dp(8);
        btnRow.addView(cancelBtn, cancelLp);
        mainStartPause.setOnClickListener(v -> {
            if (DynamicIslandService.timerRunning(context)) {
                DynamicIslandService.pauseTimer(context);
            } else if (DynamicIslandService.timerRemainingMs(context) > 0) {
                DynamicIslandService.resumeTimer(context);
            } else {
                long total = (stepVals[0] * 3600L + stepVals[1] * 60L + stepVals[2]) * 1000L;
                if (total <= 0) total = 5 * 60000L;
                DynamicIslandService.setTimer(context, total);
                rememberMainTotal(total);
            }
            refresh();
        });
        cancelBtn.setOnClickListener(v -> {
            DynamicIslandService.cancelTimer(context);
            DynamicIslandService.cancelPomodoro(context);
            refresh();
        });

        TextView pomodoro = quietAction("Pomodoro \u00b7 25 / 5");
        LinearLayout.LayoutParams pomoLp = matchWrap();
        pomoLp.height = dp(42);
        pomoLp.topMargin = dp(8);
        col.addView(pomodoro, pomoLp);
        pomodoro.setOnClickListener(v -> {
            DynamicIslandService.startPomodoro(context);
            refresh();
        });

        TextView timersHeader = section("Timers");
        timersHeader.setPadding(dp(2), dp(14), dp(2), dp(6));
        col.addView(timersHeader);

        multiList = new LinearLayout(context);
        multiList.setOrientation(LinearLayout.VERTICAL);
        col.addView(multiList);
        rebuildMulti();

        TextView addTimer = deskButton("+ Add timer", false);
        addTimer.setBackground(cell(21));
        LinearLayout.LayoutParams addLp = matchWrap();
        addLp.height = dp(42);
        addLp.topMargin = dp(6);
        col.addView(addTimer, addLp);
        addTimer.setOnClickListener(v -> showAddTimerDialog());

        TextView pad = text("", 11f, NovaTheme.DIM);
        pad.setPadding(0, dp(10), 0, 0);
        col.addView(pad);
        return wrapPage(sc);
    }

    private LinearLayout wrapPage(View content) {
        LinearLayout page = pageColumn();
        page.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    private void rememberMainTotal(long total) {
        mainTimerTotal = total;
        clockPrefs(context).edit().putLong("main_timer_total", total).apply();
    }

    private void rebuildMulti() {
        multiRemainViews.clear();
        multiStateViews.clear();
        multiToggleViews.clear();
        multiList.removeAllViews();
        for (TimerItem t : timers) {
            final TimerItem item = t;
            LinearLayout r = row();
            r.setPadding(dp(12), dp(10), dp(12), dp(10));
            r.setBackground(cell(16));
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            TextView name = text(item.label, 14.5f, NovaTheme.TEXT);
            name.setTypeface(NovaType.strong());
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            labels.addView(name);
            TextView state = text("", 11.5f, NovaTheme.DIM);
            labels.addView(state);
            multiStateViews.put(item.id, state);
            r.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView remain = text("", 17f, NovaTheme.TEXT);
            remain.setTypeface(NovaType.mono());
            multiRemainViews.put(item.id, remain);
            r.addView(remain);
            TextView toggle = deskButton("Pause", false);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(80), dp(38));
            tlp.leftMargin = dp(10);
            r.addView(toggle, tlp);
            multiToggleViews.put(item.id, toggle);
            toggle.setOnClickListener(v -> {
                long now = System.currentTimeMillis();
                if (item.endAt > 0 && item.endAt > now) {
                    item.remaining = Math.max(0, item.endAt - now);
                    item.endAt = 0;
                    cancelTimerDone(context, item.id);
                } else if (item.endAt > 0) {
                    item.endAt = now + item.totalMs;
                    item.remaining = 0;
                    scheduleTimerDone(context, item);
                } else if (item.remaining > 0) {
                    item.endAt = now + item.remaining;
                    item.remaining = 0;
                    scheduleTimerDone(context, item);
                }
                saveTimers(context, timers);
                refreshMultiRow(item);
            });
            TextView del = text("\u2715", 15f, NovaTheme.DIM);
            del.setPadding(dp(10), dp(8), dp(4), dp(8));
            del.setContentDescription("Delete timer");
            del.setOnClickListener(v -> {
                cancelTimerDone(context, item.id);
                timers.remove(item);
                saveTimers(context, timers);
                rebuildMulti();
            });
            r.addView(del);
            LinearLayout.LayoutParams lp = matchWrap();
            lp.bottomMargin = dp(8);
            multiList.addView(r, lp);
            refreshMultiRow(item);
        }
    }

    private void refreshMultiRow(TimerItem item) {
        TextView remain = multiRemainViews.get(item.id);
        TextView state = multiStateViews.get(item.id);
        TextView toggle = multiToggleViews.get(item.id);
        if (remain == null || state == null || toggle == null) return;
        long now = System.currentTimeMillis();
        if (item.endAt > 0) {
            long left = item.endAt - now;
            if (left <= 0) {
                remain.setText("0:00");
                state.setText("Done");
                state.setTextColor(NovaTheme.ACCENT);
                toggle.setText("Restart");
            } else {
                remain.setText(fmtHMS(left));
                state.setText("Running");
                state.setTextColor(NovaTheme.DIM);
                toggle.setText("Pause");
            }
        } else {
            remain.setText(fmtHMS(item.remaining));
            state.setText("Paused");
            state.setTextColor(NovaTheme.DIM);
            toggle.setText("Resume");
        }
    }

    private void showAddTimerDialog() {
        if (!(context instanceof android.app.Activity)) {
            toast("Open Clock full screen to add timers");
            return;
        }
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(18), dp(14), dp(18), dp(6));
        TextView title = text("New timer", 17f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        view.addView(title);
        EditText label = new EditText(context);
        label.setSingleLine(true);
        label.setHint("Label");
        label.setTextColor(NovaTheme.TEXT);
        label.setHintTextColor(NovaTheme.DIM);
        label.setTextSize(14f);
        label.setPadding(dp(12), dp(8), dp(12), dp(8));
        label.setBackground(cell(12));
        LinearLayout.LayoutParams labelLp = matchWrap();
        labelLp.topMargin = dp(12);
        labelLp.height = dp(44);
        view.addView(label, labelLp);
        final int[] vals = {0, 10, 0};
        final TextView[] views = new TextView[3];
        LinearLayout presets = row();
        LinearLayout.LayoutParams presetsLp = matchWrap();
        presetsLp.topMargin = dp(12);
        view.addView(presets, presetsLp);
        for (int mins : new int[]{5, 10, 15, 30, 60}) {
            final int m = mins;
            TextView chip = deskButton(m + "m", false);
            chip.setBackground(cell(18));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            presets.addView(chip, lp);
            chip.setOnClickListener(v -> {
                vals[0] = m >= 60 ? 1 : 0;
                vals[1] = m >= 60 ? 0 : m;
                vals[2] = 0;
                for (int i = 0; i < 3; i++) views[i].setText(fmtStep(vals[i]));
            });
        }
        addSteppers(view, vals, views);
        AlertDialog dialog = new AlertDialog.Builder(context).setView(view).create();
        LinearLayout btns = row();
        LinearLayout.LayoutParams btnsLp = matchWrap();
        btnsLp.topMargin = dp(14);
        btnsLp.height = dp(44);
        view.addView(btns, btnsLp);
        TextView cancel = deskButton("Cancel", false);
        btns.addView(cancel, new LinearLayout.LayoutParams(0, -1, 1f));
        cancel.setOnClickListener(v -> dialog.dismiss());
        TextView start = deskButton("Start", true);
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(0, -1, 1f);
        startLp.leftMargin = dp(8);
        btns.addView(start, startLp);
        start.setOnClickListener(v -> {
            long total = (vals[0] * 3600L + vals[1] * 60L + vals[2]) * 1000L;
            if (total <= 0) return;
            TimerItem t = new TimerItem();
            t.id = nextTimerId();
            String lab = label.getText().toString().trim();
            t.label = lab.isEmpty() ? "Timer" : lab;
            t.totalMs = total;
            t.endAt = System.currentTimeMillis() + total;
            timers.add(t);
            saveTimers(context, timers);
            scheduleTimerDone(context, t);
            rebuildMulti();
            dialog.dismiss();
        });
        try {
            dialog.show();
        } catch (RuntimeException e) {
            toast("Open Clock full screen to add timers");
        }
    }

    private int nextTimerId() {
        int max = 0;
        for (TimerItem t : timers) max = Math.max(max, t.id);
        return max + 1;
    }

    // ---------- stopwatch tab ----------

    private void loadStopwatch(Context c) {
        SharedPreferences p = clockPrefs(c);
        swBase = p.getLong("sw_base", 0);
        swStartAt = p.getLong("sw_start", 0);
        swRunning = swStartAt > 0;
        String lapsStr = p.getString("sw_laps", "");
        if (!lapsStr.isEmpty()) {
            for (String part : lapsStr.split(",")) {
                try {
                    laps.add(Long.parseLong(part));
                } catch (RuntimeException ignored) { }
            }
        }
    }

    private void saveStopwatch() {
        List<String> parts = new ArrayList<>();
        for (Long l : laps) parts.add(String.valueOf(l));
        clockPrefs(context).edit()
                .putLong("sw_base", swBase)
                .putLong("sw_start", swRunning ? swStartAt : 0)
                .putString("sw_laps", String.join(",", parts))
                .apply();
    }

    private long swElapsed() {
        return swRunning ? swBase + (System.currentTimeMillis() - swStartAt) : swBase;
    }

    private LinearLayout buildStopwatchPage() {
        LinearLayout col = pageColumn();
        swTime = text("00:00.00", 52f, NovaTheme.TEXT);
        swTime.setTypeface(NovaType.mono());
        swTime.setGravity(Gravity.CENTER);
        swTime.setIncludeFontPadding(false);
        LinearLayout.LayoutParams timeLp = matchWrap();
        timeLp.topMargin = dp(28);
        col.addView(swTime, timeLp);

        LinearLayout btnRow = row();
        LinearLayout.LayoutParams btnLp = matchWrap();
        btnLp.height = dp(52);
        btnLp.topMargin = dp(20);
        btnRow.setPadding(dp(6), 0, dp(6), 0);
        col.addView(btnRow, btnLp);
        swLapBtn = action("Lap", false);
        btnRow.addView(swLapBtn, new LinearLayout.LayoutParams(0, -1, 1f));
        swStartPause = action("Start", true);
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(0, -1, 1.35f);
        startLp.setMargins(dp(8), 0, dp(8), 0);
        btnRow.addView(swStartPause, startLp);
        swResetBtn = action("Reset", false);
        btnRow.addView(swResetBtn, new LinearLayout.LayoutParams(0, -1, 1f));
        swStartPause.setOnClickListener(v -> {
            long now = System.currentTimeMillis();
            if (swRunning) {
                swBase += now - swStartAt;
                swStartAt = 0;
                swRunning = false;
            } else {
                swStartAt = now;
                swRunning = true;
                IslandSignal.clock(context);
            }
            saveStopwatch();
            refresh();
        });
        swLapBtn.setOnClickListener(v -> {
            if (!swRunning) return;
            long total = 0;
            for (Long l : laps) total += l;
            long lap = Math.max(0, swElapsed() - total);
            laps.add(lap);
            saveStopwatch();
            rebuildLaps();
        });
        swResetBtn.setOnClickListener(v -> {
            swRunning = false;
            swStartAt = 0;
            swBase = 0;
            laps.clear();
            saveStopwatch();
            rebuildLaps();
            refresh();
        });

        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        lapList = new LinearLayout(context);
        lapList.setOrientation(LinearLayout.VERTICAL);
        lapList.setPadding(dp(6), dp(14), dp(6), dp(16));
        sc.addView(lapList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        col.addView(sc, scLp);
        rebuildLaps();
        return col;
    }

    private void rebuildLaps() {
        lapList.removeAllViews();
        if (laps.isEmpty()) return;
        long fastest = Long.MAX_VALUE;
        long slowest = -1;
        for (Long l : laps) {
            fastest = Math.min(fastest, l);
            slowest = Math.max(slowest, l);
        }
        long cumulative = 0;
        long[] totals = new long[laps.size()];
        for (int i = 0; i < laps.size(); i++) {
            cumulative += laps.get(i);
            totals[i] = cumulative;
        }
        for (int i = laps.size() - 1; i >= 0; i--) {
            long lap = laps.get(i);
            LinearLayout r = row();
            r.setPadding(dp(14), dp(10), dp(14), dp(10));
            r.setBackground(cell(14));
            TextView num = text("Lap " + (i + 1), 14f, NovaTheme.TEXT);
            num.setTypeface(NovaType.strong());
            r.addView(num, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            int lapColor = (laps.size() > 1 && lap == fastest) ? NovaTheme.ACCENT
                    : (laps.size() > 1 && lap == slowest) ? NovaTheme.DIM : NovaTheme.TEXT;
            TextView lapTime = text(fmtStopwatch(lap), 14f, lapColor);
            lapTime.setTypeface(NovaType.mono());
            r.addView(lapTime);
            TextView total = text(fmtStopwatch(totals[i]), 14f, NovaTheme.DIM);
            total.setTypeface(NovaType.mono());
            total.setPadding(dp(14), 0, 0, 0);
            r.addView(total);
            LinearLayout.LayoutParams lp = matchWrap();
            lp.bottomMargin = dp(8);
            lapList.addView(r, lp);
        }
    }

    // ---------- world clock tab ----------

    private void loadWorldZones(Context c) {
        String data = clockPrefs(c).getString("world_zones", "");
        if (data.isEmpty()) {
            worldZones.add(new String[]{"Asia/Manila", "Manila"});
            saveWorldZones(c);
            return;
        }
        for (String line : data.split("\n")) {
            int cut = line.indexOf('\t');
            if (cut <= 0) continue;
            worldZones.add(new String[]{line.substring(0, cut), line.substring(cut + 1)});
        }
        if (worldZones.isEmpty()) worldZones.add(new String[]{"Asia/Manila", "Manila"});
    }

    private void saveWorldZones(Context c) {
        List<String> lines = new ArrayList<>();
        for (String[] z : worldZones) lines.add(z[0] + "\t" + z[1]);
        clockPrefs(c).edit().putString("world_zones", String.join("\n", lines)).apply();
    }

    private LinearLayout buildWorldPage() {
        LinearLayout col = pageColumn();
        LinearLayout head = row();
        TextView header = section("World clock");
        head.addView(header, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = deskButton("+ Add", false);
        add.setBackground(cell(17));
        head.addView(add, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        col.addView(head, matchWrap());
        add.setOnClickListener(v -> showAddCityDialog());

        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        worldRows = new LinearLayout(context);
        worldRows.setOrientation(LinearLayout.VERTICAL);
        worldRows.setPadding(0, dp(10), 0, dp(12));
        sc.addView(worldRows, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = dp(4);
        col.addView(sc, scLp);
        rebuildWorld();
        return col;
    }

    private void rebuildWorld() {
        worldRows.removeAllViews();
        worldTimeViews.clear();
        worldSubViews.clear();
        worldZoneIds.clear();
        List<String[]> all = new ArrayList<>();
        String localId = ZoneId.systemDefault().getId();
        String localLabel = localId;
        int slash = localId.lastIndexOf('/');
        if (slash >= 0) localLabel = localId.substring(slash + 1).replace('_', ' ');
        all.add(new String[]{localId, localLabel, "Local"});
        for (String[] z : worldZones) {
            if (!z[0].equals(localId)) all.add(new String[]{z[0], z[1], ""});
        }
        for (int i = 0; i < all.size(); i++) {
            final int idx = i;
            String[] z = all.get(i);
            ZoneId zone;
            try {
                zone = ZoneId.of(z[0]);
            } catch (RuntimeException e) {
                continue;
            }
            worldZoneIds.add(zone);
            LinearLayout r = row();
            r.setPadding(dp(12), dp(10), dp(12), dp(10));
            r.setBackground(cell(16));
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            TextView city = text(z[1], 15.5f, NovaTheme.TEXT);
            city.setTypeface(NovaType.strong());
            labels.addView(city);
            TextView sub = text("", 11.5f, NovaTheme.DIM);
            sub.setPadding(0, dp(2), 0, 0);
            labels.addView(sub);
            worldSubViews.add(sub);
            r.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView time = text("", 20f, NovaTheme.TEXT);
            time.setTypeface(NovaType.mono());
            worldTimeViews.add(time);
            r.addView(time);
            if (idx > 0) {
                r.setOnLongClickListener(v -> {
                    worldZones.remove(idx - 1);
                    saveWorldZones(context);
                    rebuildWorld();
                    return true;
                });
            }
            LinearLayout.LayoutParams lp = matchWrap();
            lp.bottomMargin = dp(8);
            worldRows.addView(r, lp);
            refreshWorldRow(worldZoneIds.size() - 1, z[2]);
        }
    }

    private void refreshWorldRow(int i, String prefix) {
        if (i < 0 || i >= worldZoneIds.size() || i >= worldTimeViews.size()) return;
        ZoneId zone = worldZoneIds.get(i);
        ZonedDateTime now = ZonedDateTime.now(zone);
        worldTimeViews.get(i).setText(now.format(
                DateTimeFormatter.ofPattern("h:mm a", Locale.US)));
        String offset = zone.getRules().getOffset(now.toInstant()).toString();
        String date = now.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US));
        ZonedDateTime localNow = ZonedDateTime.now(ZoneId.systemDefault());
        String day = "";
        if (now.toLocalDate().isAfter(localNow.toLocalDate())) day = "Tomorrow \u00b7 ";
        else if (now.toLocalDate().isBefore(localNow.toLocalDate())) day = "Yesterday \u00b7 ";
        String sub = (prefix == null || prefix.isEmpty() ? "" : prefix + " \u00b7 ")
                + "GMT" + offset + " \u00b7 " + day + date;
        if (i < worldSubViews.size()) worldSubViews.get(i).setText(sub);
    }

    private void refreshWorld() {
        for (int i = 0; i < worldZoneIds.size(); i++) {
            refreshWorldRow(i, i == 0 ? "Local" : "");
        }
    }

    private void showAddCityDialog() {
        if (!(context instanceof android.app.Activity)) {
            toast("Open Clock full screen to add cities");
            return;
        }
        String[][] presets = {
                {"Asia/Manila", "Manila"}, {"Asia/Tokyo", "Tokyo"},
                {"Asia/Seoul", "Seoul"}, {"Asia/Shanghai", "Shanghai"},
                {"Asia/Singapore", "Singapore"}, {"Asia/Bangkok", "Bangkok"},
                {"Asia/Jakarta", "Jakarta"}, {"Asia/Dubai", "Dubai"},
                {"Asia/Kolkata", "Mumbai"}, {"Europe/Moscow", "Moscow"},
                {"Europe/Berlin", "Berlin"}, {"Europe/London", "London"},
                {"America/New_York", "New York"}, {"America/Chicago", "Chicago"},
                {"America/Los_Angeles", "Los Angeles"}, {"America/Sao_Paulo", "Sao Paulo"},
                {"Australia/Sydney", "Sydney"}, {"Pacific/Auckland", "Auckland"},
        };
        List<String[]> available = new ArrayList<>();
        java.util.Set<String> have = new java.util.HashSet<>();
        for (String[] z : worldZones) have.add(z[0]);
        for (String[] p : presets) {
            if (!have.contains(p[0])) available.add(p);
        }
        if (available.isEmpty()) return;
        String[] labels = new String[available.size()];
        for (int i = 0; i < available.size(); i++) labels[i] = available.get(i)[1];
        try {
            new AlertDialog.Builder(context)
                    .setTitle("Add city")
                    .setItems(labels, (d, which) -> {
                        worldZones.add(available.get(which));
                        saveWorldZones(context);
                        rebuildWorld();
                    })
                    .show();
        } catch (RuntimeException e) {
            toast("Open Clock full screen to add cities");
        }
    }

    // ---------- alarms tab ----------

    private LinearLayout buildAlarmPage() {
        LinearLayout col = pageColumn();
        LinearLayout head = row();
        TextView header = section("Alarms");
        head.addView(header, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = deskButton("+ Alarm", false);
        add.setBackground(cell(17));
        head.addView(add, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        col.addView(head, matchWrap());
        add.setOnClickListener(v -> showAlarmEditor(null));

        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        alarmRows = new LinearLayout(context);
        alarmRows.setOrientation(LinearLayout.VERTICAL);
        alarmRows.setPadding(0, dp(10), 0, dp(12));
        sc.addView(alarmRows, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = dp(4);
        col.addView(sc, scLp);
        rebuildAlarms();
        return col;
    }

    private static String fmtClockTime(int hour, int minute) {
        int h12 = hour % 12;
        if (h12 == 0) h12 = 12;
        return String.format(Locale.US, "%d:%02d %s", h12, minute, hour < 12 ? "AM" : "PM");
    }

    private String nextAlarmText(AlarmItem a) {
        if (!a.enabled) return "Off";
        long at = a.snoozeUntil > System.currentTimeMillis() ? a.snoozeUntil
                : nextAlarmMillis(a.hour, a.minute, a.mask, System.currentTimeMillis());
        ZonedDateTime zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(at),
                ZoneId.systemDefault());
        ZonedDateTime now = ZonedDateTime.now();
        String day;
        if (zdt.toLocalDate().equals(now.toLocalDate())) day = "Today";
        else if (zdt.toLocalDate().equals(now.plusDays(1).toLocalDate())) day = "Tomorrow";
        else day = zdt.format(DateTimeFormatter.ofPattern("EEE", Locale.US));
        return day + " \u00b7 " + fmtClockTime(a.hour, a.minute);
    }

    private void rebuildAlarms() {
        alarmRows.removeAllViews();
        List<AlarmItem> sorted = new ArrayList<>(alarms);
        java.util.Collections.sort(sorted,
                (x, y) -> Integer.compare(x.hour * 60 + x.minute, y.hour * 60 + y.minute));
        for (AlarmItem a : sorted) {
            final AlarmItem item = a;
            LinearLayout r = row();
            r.setPadding(dp(14), dp(10), dp(12), dp(10));
            r.setBackground(cell(16));
            r.setClickable(true);
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            TextView time = text(fmtClockTime(item.hour, item.minute), 24f,
                    item.enabled ? NovaTheme.TEXT : NovaTheme.DIM);
            time.setTypeface(NovaType.mono());
            labels.addView(time);
            String subText = repeatText(item.mask)
                    + (item.label == null || item.label.isEmpty() ? "" : " \u00b7 " + item.label);
            TextView sub = text(subText, 12f, NovaTheme.DIM);
            sub.setPadding(0, dp(2), 0, 0);
            labels.addView(sub);
            TextView next = text(nextAlarmText(item), 11.5f,
                    item.enabled ? NovaTheme.ACCENT : NovaTheme.DIM);
            next.setPadding(0, dp(2), 0, 0);
            labels.addView(next);
            r.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            SwitchView sw = new SwitchView(context);
            sw.setOn(item.enabled);
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(52), dp(30));
            swLp.leftMargin = dp(10);
            r.addView(sw, swLp);
            sw.setOnClickListener(v -> {
                item.enabled = !sw.isOn();
                sw.setOn(item.enabled, true);
                saveAlarms(context, alarms);
                scheduleAlarm(context, item);
                rebuildAlarms();
            });
            r.setOnClickListener(v -> showAlarmEditor(item));
            LinearLayout.LayoutParams lp = matchWrap();
            lp.bottomMargin = dp(8);
            alarmRows.addView(r, lp);
        }
    }

    private void showAlarmEditor(AlarmItem existing) {
        if (!(context instanceof android.app.Activity)) {
            toast("Open Clock full screen to edit alarms");
            return;
        }
        final AlarmItem item = existing == null ? new AlarmItem() : existing;
        final boolean isNew = existing == null;
        final int[] picked = {isNew ? 7 : item.hour, isNew ? 30 : item.minute};
        final int[] maskHolder = {item.mask};

        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(18), dp(14), dp(18), dp(6));
        TextView title = text(isNew ? "New alarm" : "Edit alarm", 17f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        view.addView(title);

        final TextView timePill = deskButton(fmtClockTime(picked[0], picked[1]), false);
        timePill.setBackground(cell(24));
        timePill.setTextSize(20f);
        LinearLayout.LayoutParams timeLp = matchWrap();
        timeLp.height = dp(52);
        timeLp.topMargin = dp(14);
        view.addView(timePill, timeLp);
        timePill.setOnClickListener(v -> {
            try {
                new TimePickerDialog(context, (tp, h, m) -> {
                    picked[0] = h;
                    picked[1] = m;
                    timePill.setText(fmtClockTime(h, m));
                }, picked[0], picked[1], false).show();
            } catch (RuntimeException ignored) { }
        });

        EditText label = new EditText(context);
        label.setSingleLine(true);
        label.setHint("Label");
        label.setTextColor(NovaTheme.TEXT);
        label.setHintTextColor(NovaTheme.DIM);
        label.setTextSize(14f);
        label.setPadding(dp(12), dp(8), dp(12), dp(8));
        label.setBackground(cell(12));
        label.setText(item.label == null ? "" : item.label);
        LinearLayout.LayoutParams labelLp = matchWrap();
        labelLp.topMargin = dp(10);
        labelLp.height = dp(44);
        view.addView(label, labelLp);

        // quick repeat pills
        LinearLayout quick = row();
        LinearLayout.LayoutParams quickLp = matchWrap();
        quickLp.topMargin = dp(12);
        view.addView(quick, quickLp);
        TextView onceBtn = deskButton("Once", false);
        TextView dailyBtn = deskButton("Daily", false);
        TextView weekBtn = deskButton("Weekdays", false);
        TextView[] quickBtns = {onceBtn, dailyBtn, weekBtn};
        int[] quickMasks = {0, 0x7F, 0x1F};
        for (int i = 0; i < 3; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) lp.leftMargin = dp(6);
            quick.addView(quickBtns[i], lp);
        }

        // day toggles Su Mo Tu We Th Fr Sa (bits Sun=6..Sat=5)
        LinearLayout days = row();
        LinearLayout.LayoutParams daysLp = matchWrap();
        daysLp.topMargin = dp(8);
        view.addView(days, daysLp);
        String[] dayLabels = {"Su", "Mo", "Tu", "We", "Th", "Fr", "Sa"};
        int[] dayBits = {6, 0, 1, 2, 3, 4, 5};
        TextView[] dayBtns = new TextView[7];
        for (int i = 0; i < 7; i++) {
            TextView d = deskButton(dayLabels[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) lp.leftMargin = dp(4);
            days.addView(d, lp);
            dayBtns[i] = d;
        }
        Runnable restyleDays = () -> {
            for (int i = 0; i < 3; i++) {
                boolean on = maskHolder[0] == quickMasks[i];
                quickBtns[i].setBackground(on ? accent(18) : cell(18));
                quickBtns[i].setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
            }
            for (int i = 0; i < 7; i++) {
                boolean on = (maskHolder[0] & (1 << dayBits[i])) != 0;
                dayBtns[i].setBackground(on ? accent(18) : cell(18));
                dayBtns[i].setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
            }
        };
        for (int i = 0; i < 3; i++) {
            final int qm = quickMasks[i];
            quickBtns[i].setOnClickListener(v -> {
                maskHolder[0] = qm;
                restyleDays.run();
            });
        }
        for (int i = 0; i < 7; i++) {
            final int bit = 1 << dayBits[i];
            dayBtns[i].setOnClickListener(v -> {
                maskHolder[0] ^= bit;
                restyleDays.run();
            });
        }
        restyleDays.run();

        AlertDialog dialog = new AlertDialog.Builder(context).setView(view).create();
        LinearLayout btns = row();
        LinearLayout.LayoutParams btnsLp = matchWrap();
        btnsLp.topMargin = dp(16);
        btnsLp.height = dp(44);
        view.addView(btns, btnsLp);
        if (!isNew) {
            TextView del = deskButton("Delete", false);
            btns.addView(del, new LinearLayout.LayoutParams(0, -1, 1f));
            del.setOnClickListener(v -> {
                cancelAlarm(context, item.id);
                alarms.remove(item);
                saveAlarms(context, alarms);
                rebuildAlarms();
                dialog.dismiss();
            });
        }
        TextView cancel = deskButton("Cancel", false);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(0, -1, 1f);
        if (!isNew) cancelLp.leftMargin = dp(8);
        btns.addView(cancel, cancelLp);
        cancel.setOnClickListener(v -> dialog.dismiss());
        TextView save = deskButton("Save", true);
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, -1, 1.2f);
        saveLp.leftMargin = dp(8);
        btns.addView(save, saveLp);
        save.setOnClickListener(v -> {
            item.hour = picked[0];
            item.minute = picked[1];
            item.mask = maskHolder[0];
            item.label = label.getText().toString().trim();
            item.snoozeUntil = 0;
            if (isNew) {
                item.id = nextAlarmId();
                item.enabled = true;
                alarms.add(item);
            }
            saveAlarms(context, alarms);
            scheduleAlarm(context, item);
            rebuildAlarms();
            dialog.dismiss();
        });
        try {
            dialog.show();
        } catch (RuntimeException e) {
            toast("Open Clock full screen to edit alarms");
        }
    }

    private int nextAlarmId() {
        int max = 0;
        for (AlarmItem a : alarms) max = Math.max(max, a.id);
        return max + 1;
    }

    // ---------- refresh ----------

    private void refresh() {
        refreshFocus();
        if (bigRemaining != null) {
            long remaining = DynamicIslandService.timerRemainingMs(context);
            boolean running = DynamicIslandService.timerRunning(context);
            bigRemaining.setText(remaining > 0 ? fmtHMS(remaining) : "0:00");
            String pomodoro = DynamicIslandService.pomodoroLabel(context);
            bigState.setText(!pomodoro.isEmpty() ? pomodoro
                    : running ? "Running" : remaining > 0 ? "Paused" : "");
            if (ring != null) {
                ring.setProgress(mainTimerTotal > 0
                        ? (float) remaining / (float) mainTimerTotal : 0f);
            }
            if (mainStartPause != null) {
                mainStartPause.setText(running ? "Pause"
                        : remaining > 0 ? "Resume" : "Start");
            }
        }
        for (TimerItem t : timers) refreshMultiRow(t);
        if (swTime != null) {
            swTime.setText(fmtStopwatch(swElapsed()));
            if (swStartPause != null) swStartPause.setText(swRunning ? "Pause" : "Start");
            if (swLapBtn != null) {
                swLapBtn.setEnabled(swRunning);
                swLapBtn.setAlpha(swRunning ? 1f : 0.45f);
            }
            if (swResetBtn != null) {
                boolean canReset = !swRunning && swElapsed() > 0;
                swResetBtn.setEnabled(canReset);
                swResetBtn.setAlpha(canReset ? 1f : 0.45f);
            }
        }
        if (tabIndex == 2) refreshWorld();
    }

    @Override
    protected void onDetachedFromWindow() {
        main.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }
}
