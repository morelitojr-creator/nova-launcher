package com.novaos.launcher;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

/**
 * Optional Dynamic Island that floats over other apps.
 * Started/stopped from NOVA Settings; keep-alive is handled by START_STICKY,
 * a watchdog that re-attaches the window, and the boot receiver.
 * Battery/charging works on its own; notification/music data comes from
 * {@link DynamicIslandService} when notification access is granted.
 */
public final class IslandOverlayService extends Service {
    public static final String PREFS = "nova_launcher";
    public static final String KEY_OVERLAY_ON = "island_overlay_on";

    private static volatile boolean homeVisible;
    private static volatile boolean running;

    private WindowManager wm;
    private LinearLayout island;
    private ImageView islandIcon;
    private LinearLayout islandLabels;
    private TextView islandTitle, islandDetail;
    private ImageView islandArt;
    private LinearLayout islandControls;
    private ImageView islandPlayPause, islandPrev, islandNext;
    private ImageView islandReply, islandDismiss;
    private LinearLayout islandReplyRow;
    private EditText islandReplyText;
    private LinearLayout islandSeekRow;
    private SeekBar islandSeek;
    private LinearLayout islandCustomRow;
    private boolean islandSeeking;
    private String lastCustomKey = "";
    private boolean islandExpanded;
    private boolean islandMerged;
    private ValueAnimator islandMergeAnimator;
    private int islandMergeGeneration;
    private final Runnable mergeIsland = () -> setIslandMerged(true);
    private ValueAnimator islandHeightAnimator;
    private int islandAnimGeneration;
    private WindowManager.LayoutParams islandLp;
    private final Runnable collapseIsland = () -> setIslandExpanded(false);
    private int batteryPercent = -1;
    private boolean charging;
    private int islandCycle;
    private String islandKind = "battery";
    private String islandPackage;
    private boolean receiversRegistered;

    private final Handler handler = new Handler(Looper.getMainLooper());

    /** Re-attaches the window if the system dropped it, and refreshes content. */
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (!Settings.canDrawOverlays(IslandOverlayService.this)) {
                stopSelf();
                return;
            }
            if (island != null && island.getParent() == null) {
                try { wm.addView(island, islandParams()); } catch (RuntimeException ignored) { }
            }
            render();
            handler.postDelayed(this, 5000L);
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            updateBattery(i);
            if (islandMerged) setIslandMerged(false);
            render();
        }
    };
    private final BroadcastReceiver islandReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (islandMerged) setIslandMerged(false);
            render();
        }
    };

    /** Called by HomeActivity so the overlay does not duplicate the home-screen island. */
    public static void setHomeVisible(boolean visible) { homeVisible = visible; }

    public static boolean isRunning() { return running; }

    public static void start(Context context) {
        Intent intent = new Intent(context, IslandOverlayService.class);
        try { context.startService(intent); } catch (RuntimeException ignored) { }
    }

    public static void stop(Context context) {
        try { context.stopService(new Intent(context, IslandOverlayService.class)); }
        catch (RuntimeException ignored) { }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        updateBattery(registerReceiver(batteryReceiver,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        registerReceiver(islandReceiver, new IntentFilter(DynamicIslandService.ACTION_UPDATED));
        receiversRegistered = true;
        handler.post(watchdog);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (wm == null || !Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (island == null) buildIsland();
        try {
            if (island.getParent() == null) wm.addView(island, islandParams());
        } catch (RuntimeException ignored) { }
        render();
        IslandKeepAliveJobService.schedule(this);
        NavGuardService.start(this);
        // START_STICKY: Android restarts us after the process is killed (while it is allowed to).
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(collapseIsland);
        handler.removeCallbacks(mergeIsland);
        if (receiversRegistered) {
            try { unregisterReceiver(batteryReceiver); } catch (RuntimeException ignored) { }
            try { unregisterReceiver(islandReceiver); } catch (RuntimeException ignored) { }
            receiversRegistered = false;
        }
        removeIsland();
        super.onDestroy();
    }

    private WindowManager.LayoutParams islandParams() {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = cutoutTop() + dp(6);   // clear the punch-hole camera
        islandLp = lp;
        return lp;
    }

    /** Height of the display cutout so the floating island never covers the camera. */
    private int cutoutTop() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowManager windows = (WindowManager) getSystemService(WINDOW_SERVICE);
                if (windows != null) {
                    WindowInsets insets = windows.getMaximumWindowMetrics().getWindowInsets();
                    return insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout()).top;
                }
            } catch (RuntimeException ignored) { }
        }
        return 0;
    }

    private void buildIsland() {
        island = new LinearLayout(this);
        island.setOrientation(LinearLayout.VERTICAL);
        island.setPadding(dp(14), dp(8), dp(16), dp(8));
        island.setBackground(NovaTheme.glassStrong(this, 26));
        NovaTheme.elevate(island, this, 16);
        island.setClickable(true);
        island.setContentDescription("NOVA Dynamic Island. Tap to expand controls; long press to open its app.");

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        island.addView(row);

        islandIcon = new ImageView(this);
        islandIcon.setImageResource(R.drawable.ic_sparkle);
        islandIcon.setColorFilter(0xFF9BC2FF);
        islandIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        islandIcon.setContentDescription("NOVA status");
        row.addView(islandIcon, new LinearLayout.LayoutParams(dp(26), dp(26)));

        islandArt = new ImageView(this);
        islandArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        islandArt.setVisibility(View.GONE);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setColor(0x00000000);
        artBg.setCornerRadius(dp(10));
        islandArt.setBackground(artBg);
        islandArt.setClipToOutline(true);
        row.addView(islandArt, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout labels = new LinearLayout(this);
        islandLabels = labels;
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(8), 0, 0, 0);
        islandTitle = new TextView(this);
        islandTitle.setTextColor(0xFFFFFFFF);
        islandTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        islandTitle.setTypeface(Typeface.DEFAULT_BOLD);
        islandTitle.setSingleLine(true);
        islandTitle.setEllipsize(TextUtils.TruncateAt.END);
        islandDetail = new TextView(this);
        islandDetail.setTextColor(0xFF9AA3B2);
        islandDetail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        islandDetail.setSingleLine(true);
        islandDetail.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(islandTitle, new LinearLayout.LayoutParams(dp(206), ViewGroup.LayoutParams.WRAP_CONTENT));
        labels.addView(islandDetail, new LinearLayout.LayoutParams(dp(206), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(labels);

        islandControls = new LinearLayout(this);
        islandControls.setOrientation(LinearLayout.HORIZONTAL);
        islandControls.setGravity(Gravity.CENTER);
        islandControls.setPadding(0, dp(6), 0, 0);
        islandControls.setVisibility(View.GONE);
        islandPrev = islandControlButton(R.drawable.ic_prev, "Previous track", () -> {
            DynamicIslandService.skipPrevious();
            restartIslandCollapse();
            render();
        });
        islandPlayPause = islandControlButton(R.drawable.ic_pause, "Play or pause", () -> {
            if ("timer".equals(islandKind)) {
                if (DynamicIslandService.timerRunning(this)) DynamicIslandService.pauseTimer(this);
                else DynamicIslandService.resumeTimer(this);
            } else {
                DynamicIslandService.playPause();
            }
            restartIslandCollapse();
            render();
        });
        islandNext = islandControlButton(R.drawable.ic_next, "Next track", () -> {
            DynamicIslandService.skipNext();
            restartIslandCollapse();
            render();
        });
        ((LinearLayout) islandControls).addView(islandPrev);
        ((LinearLayout) islandControls).addView(islandPlayPause);
        ((LinearLayout) islandControls).addView(islandNext);
        ((LinearLayout) islandControls).addView(islandControlButton(R.drawable.ic_open, "Open app", () -> {
            restartIslandCollapse();
            openTarget();
        }));
        ((LinearLayout) islandControls).addView(islandControlButton(R.drawable.ic_sparkle, "Show next update", () -> {
            islandCycle++;
            restartIslandCollapse();
            render();
        }));
        islandReply = islandControlButton(R.drawable.ic_reply, "Reply", () -> showIslandReply());
        islandDismiss = islandControlButton(R.drawable.ic_win_close, "Dismiss notification", () -> {
            DynamicIslandService.dismissLatestNotification();
            restartIslandCollapse();
            render();
        });
        ((LinearLayout) islandControls).addView(islandReply);
        ((LinearLayout) islandControls).addView(islandDismiss);
        island.addView(islandControls);

        islandReplyRow = new LinearLayout(this);
        islandReplyRow.setOrientation(LinearLayout.HORIZONTAL);
        islandReplyRow.setGravity(Gravity.CENTER_VERTICAL);
        islandReplyRow.setPadding(0, dp(8), 0, 0);
        islandReplyRow.setVisibility(View.GONE);
        islandReplyText = new EditText(this);
        islandReplyText.setHint("Write a reply");
        islandReplyText.setHintTextColor(0xFF9AA3B2);
        islandReplyText.setTextColor(0xFFFFFFFF);
        islandReplyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        islandReplyText.setSingleLine(true);
        islandReplyText.setBackground(NovaTheme.pill(this, 18, 0x24FFFFFF, 0x1FFFFFFF));
        islandReplyText.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams replyLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        replyLp.rightMargin = dp(6);
        islandReplyText.setLayoutParams(replyLp);
        islandReplyRow.addView(islandReplyText);
        islandReplyRow.addView(islandControlButton(R.drawable.ic_send, "Send reply", this::sendIslandReply));
        island.addView(islandReplyRow);

        islandSeekRow = new LinearLayout(this);
        islandSeekRow.setOrientation(LinearLayout.HORIZONTAL);
        islandSeekRow.setGravity(Gravity.CENTER_VERTICAL);
        islandSeekRow.setPadding(0, dp(4), 0, 0);
        islandSeekRow.setVisibility(View.GONE);
        islandSeek = new SeekBar(this);
        islandSeek.setMax(1000);
        try {
            islandSeek.setProgressTintList(
                    android.content.res.ColorStateList.valueOf(0xFF7AA2FF));
            islandSeek.setProgressBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        } catch (RuntimeException ignored) { }
        islandSeek.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        islandSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) { }
            @Override public void onStartTrackingTouch(SeekBar bar) { islandSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                islandSeeking = false;
                DynamicIslandService.seekToFraction(bar.getProgress() / 1000f);
                restartIslandCollapse();
                render();
            }
        });
        ((LinearLayout) islandSeekRow).addView(islandSeek);
        island.addView(islandSeekRow);

        islandCustomRow = new LinearLayout(this);
        islandCustomRow.setOrientation(LinearLayout.HORIZONTAL);
        islandCustomRow.setGravity(Gravity.CENTER);
        islandCustomRow.setPadding(0, dp(8), 0, 0);
        islandCustomRow.setVisibility(View.GONE);
        island.addView(islandCustomRow);

        island.setOnClickListener(v -> {
            if (islandMerged) {
                setIslandMerged(false);
                render();
            } else {
                setIslandExpanded(!islandExpanded);
                render();
            }
        });
        island.setOnLongClickListener(v -> { openTarget(); return true; });
        Motion.applyPress(island);
    }

    private ImageView islandControlButton(int iconRes, String description, Runnable action) {
        ImageView button = new ImageView(this);
        button.setImageResource(iconRes);
        button.setColorFilter(0xFFFFFFFF);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(9), dp(9), dp(9), dp(9));
        button.setContentDescription(description);
        button.setBackground(NovaTheme.pill(this, 19, 0x24FFFFFF, 0x1FFFFFFF));
        button.setClickable(true);
        Motion.applyPress(button);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(38));
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        button.setLayoutParams(lp);
        return button;
    }

    /** Expands the floating island in place; it stays open while used, collapsing after 10s idle. */
    private void setIslandExpanded(boolean expanded) {
        islandExpanded = expanded;
        handler.removeCallbacks(collapseIsland);
        if (expanded) handler.postDelayed(collapseIsland, 10000L);
        if (island == null || islandControls == null) return;
        if (expanded) {
            islandControls.setVisibility(View.VISIBLE);
            animateIslandHeight(true);
            ViewGroup row = (ViewGroup) islandControls;
            for (int i = 0; i < row.getChildCount(); i++) {
                Motion.pop(row.getChildAt(i), 0.55f, i * 45L, 300L);
            }
            if (islandArt != null && islandArt.getVisibility() == View.VISIBLE) {
                Motion.pop(islandArt, 0.9f, 0L, 260L);
            } else if (islandIcon != null) {
                Motion.pop(islandIcon, 0.85f, 0L, 260L);
            }
        } else {
            hideIslandReply();
            animateIslandHeight(false);
        }
    }

    private void setIslandFocusable(boolean focusable) {
        if (islandLp == null || wm == null || island == null) return;
        if (focusable) {
            islandLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            islandLp.flags |= WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        } else {
            islandLp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            islandLp.flags &= ~WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        }
        try { wm.updateViewLayout(island, islandLp); } catch (RuntimeException ignored) { }
    }

    private void showIslandReply() {
        if (islandReplyRow == null || islandReplyText == null) return;
        islandReplyRow.setVisibility(View.VISIBLE);
        Motion.pop(islandReplyRow, 0.95f, 0L, 200L);
        restartIslandCollapse();
        setIslandFocusable(true);
        islandReplyText.requestFocus();
        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(islandReplyText, 0);
    }

    private void hideIslandReply() {
        if (islandReplyRow != null) islandReplyRow.setVisibility(View.GONE);
        if (islandReplyText != null) {
            islandReplyText.setText("");
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(islandReplyText.getWindowToken(), 0);
        }
        setIslandFocusable(false);
    }

    private void sendIslandReply() {
        String text = islandReplyText == null ? ""
                : islandReplyText.getText().toString().trim();
        boolean ok = DynamicIslandService.replyToLatest(text);
        hideIslandReply();
        restartIslandCollapse();
        render();
        Toast.makeText(this, ok ? "Reply sent" : "Couldn't send reply", Toast.LENGTH_SHORT).show();
    }

    /** Smoothly grows/shrinks the floating window to fit the controls row instead of jumping. */
    private void animateIslandHeight(boolean expand) {
        int widthSpec = View.MeasureSpec.makeMeasureSpec(
                Math.max(0, island.getWidth()), View.MeasureSpec.AT_MOST);
        islandControls.measure(widthSpec,
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int controlsHeight = islandControls.getMeasuredHeight();
        int start = island.getHeight();
        if (start <= 0 || controlsHeight <= 0 || islandLp == null || wm == null) {
            if (!expand) islandControls.setVisibility(View.GONE);
            return;
        }
        final int generation = ++islandAnimGeneration;
        int end = expand ? start + controlsHeight : Math.max(dp(36), start - controlsHeight);
        if (islandHeightAnimator != null) islandHeightAnimator.cancel();
        islandHeightAnimator = ValueAnimator.ofInt(start, end);
        islandHeightAnimator.setDuration(expand ? 320L : 230L);
        islandHeightAnimator.setInterpolator(expand
                ? new OvershootInterpolator(0.85f) : new DecelerateInterpolator(1.6f));
        islandHeightAnimator.addUpdateListener(a -> {
            islandLp.height = (Integer) a.getAnimatedValue();
            try { wm.updateViewLayout(island, islandLp); } catch (RuntimeException ignored) { }
        });
        islandHeightAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation != islandAnimGeneration) return;
                islandLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                try { wm.updateViewLayout(island, islandLp); } catch (RuntimeException ignored) { }
                if (!expand) islandControls.setVisibility(View.GONE);
            }
        });
        islandHeightAnimator.start();
    }

    private void restartIslandCollapse() {
        if (!islandExpanded) return;
        handler.removeCallbacks(collapseIsland);
        handler.postDelayed(collapseIsland, 10000L);
    }

    /** After ~5 idle seconds the floating island shrinks up into the camera bezel. */
    private void scheduleIslandMerge() {
        handler.removeCallbacks(mergeIsland);
        if (!islandExpanded && !islandMerged && island != null) {
            handler.postDelayed(mergeIsland, 4500L);
        }
    }

    private void setIslandMerged(boolean merged) {
        if (island == null || islandLp == null || islandLabels == null || wm == null) return;
        if (merged == islandMerged && island.getHeight() > 0) {
            if (!merged) scheduleIslandMerge();
            return;
        }
        islandMerged = merged;
        handler.removeCallbacks(mergeIsland);
        int mergedHeight = dp(44);
        int mergedY = Math.max(0, (cutoutTop() - mergedHeight) / 2);
        int normalY = cutoutTop() + dp(6);
        if (!merged) {
            islandLabels.setVisibility(View.VISIBLE);
            islandLabels.setAlpha(0f);
            islandLabels.animate().alpha(1f).setDuration(220L).start();
        } else {
            islandLabels.animate().alpha(0f).setDuration(180L).start();
        }
        int startHeight = island.getHeight();
        int startY = islandLp.y;
        int endHeight;
        if (merged) {
            endHeight = mergedHeight;
        } else {
            island.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            endHeight = Math.max(startHeight, island.getMeasuredHeight());
        }
        int endY = merged ? mergedY : normalY;
        final int generation = ++islandMergeGeneration;
        if (islandMergeAnimator != null) islandMergeAnimator.cancel();
        islandMergeAnimator = ValueAnimator.ofInt(0, 1000);
        islandMergeAnimator.setDuration(320L);
        islandMergeAnimator.setInterpolator(new DecelerateInterpolator(1.4f));
        islandMergeAnimator.addUpdateListener(a -> {
            float f = (Integer) a.getAnimatedValue() / 1000f;
            islandLp.height = startHeight + Math.round((endHeight - startHeight) * f);
            islandLp.y = startY + Math.round((endY - startY) * f);
            try { wm.updateViewLayout(island, islandLp); } catch (RuntimeException ignored) { }
        });
        islandMergeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation != islandMergeGeneration) return;
                if (merged) {
                    islandLabels.setVisibility(View.GONE);
                    islandLp.height = mergedHeight;
                } else {
                    islandLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                }
                islandLp.y = endY;
                try { wm.updateViewLayout(island, islandLp); } catch (RuntimeException ignored) { }
            }
        });
        islandMergeAnimator.start();
        if (!merged) scheduleIslandMerge();
    }

    private void refreshCustomActions(java.util.List<String> labels) {
        String key = TextUtils.join("|", labels);
        if (key.equals(lastCustomKey)) return;
        lastCustomKey = key;
        islandCustomRow.removeAllViews();
        for (int i = 0; i < labels.size(); i++) {
            final int index = i;
            TextView pill = new TextView(this);
            pill.setText(labels.get(i));
            pill.setTextColor(0xFFFFFFFF);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(12), dp(6), dp(12), dp(6));
            pill.setBackground(NovaTheme.pill(this, 14, 0x24FFFFFF, 0x1FFFFFFF));
            pill.setClickable(true);
            Motion.applyPress(pill);
            pill.setOnClickListener(v -> {
                DynamicIslandService.invokeCustomAction(index);
                restartIslandCollapse();
                render();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            pill.setLayoutParams(lp);
            islandCustomRow.addView(pill);
        }
    }

    private void render() {
        if (island == null) return;
        island.setVisibility(homeVisible ? View.GONE : View.VISIBLE);
        DynamicIslandService.Snapshot state = DynamicIslandService.snapshot();
        ArrayList<String> options = new ArrayList<>();
        if (!TextUtils.isEmpty(state.timerLabel)) options.add("timer");
        if (!TextUtils.isEmpty(state.musicTitle)) options.add("music");
        if (charging) options.add("charging");
        if (!TextUtils.isEmpty(state.notificationTitle)) options.add("notification");
        if (options.isEmpty()) options.add("battery");
        if (!(islandExpanded && options.contains(islandKind))) {
            islandKind = options.get(islandCycle % options.size());
        }
        islandPackage = null;
        showArt(null);

        String batteryStatus = batteryPercent < 0 ? ""
                : (charging ? batteryPercent + "% · charging" : batteryPercent + "% battery");

        if ("timer".equals(islandKind)) {
            islandIcon.setImageResource(R.drawable.ic_timer);
            islandIcon.setColorFilter(0xFF7AA2FF);
            islandTitle.setText(state.timerLabel);
            String timerDetail = !TextUtils.isEmpty(state.pomodoroLabel)
                    ? state.pomodoroLabel + (state.timerRunning ? "" : " · paused")
                    : (state.timerRunning ? "Timer running" : "Timer paused");
            islandDetail.setText(appendStatus(timerDetail, batteryStatus));
        } else if ("music".equals(islandKind)) {
            islandIcon.setImageResource(state.musicPlaying ? R.drawable.ic_note : R.drawable.ic_pause);
            islandIcon.setColorFilter(0xFF9BC2FF);
            islandTitle.setText(state.musicTitle);
            String line = (state.musicPlaying ? "Now playing" : "Paused")
                    + (TextUtils.isEmpty(state.musicDetail) ? "" : " · " + state.musicDetail);
            islandDetail.setText(appendStatus(line, batteryStatus));
            islandPackage = state.musicPackage;
            showArt(state.musicArt);
        } else if ("charging".equals(islandKind)) {
            islandIcon.setImageResource(R.drawable.ic_bolt);
            islandIcon.setColorFilter(0xFFFFD166);
            islandTitle.setText("Charging");
            islandDetail.setText(batteryPercent >= 0 ? batteryPercent + "% · plugged in" : "Power connected");
        } else if ("notification".equals(islandKind)) {
            islandIcon.setImageResource(R.drawable.ic_bell);
            islandIcon.setColorFilter(0xFFB98CFF);
            islandTitle.setText(state.notificationTitle);
            String detail = TextUtils.isEmpty(state.notificationDetail) ? "New notification" : state.notificationDetail;
            if (state.notificationCount > 1) detail += " · " + state.notificationCount + " notifications";
            islandDetail.setText(appendStatus(detail, batteryStatus));
            islandPackage = state.notificationPackage;
        } else {
            islandIcon.setImageResource(batteryPercent >= 0 ? R.drawable.ic_battery : R.drawable.ic_sparkle);
            islandIcon.setColorFilter(0xFF9BC2FF);
            islandTitle.setText(batteryPercent >= 0 ? "Battery" : "NOVA");
            islandDetail.setText(batteryPercent >= 0
                    ? batteryPercent + "%" + (charging ? " · charging" : " remaining")
                    : "Tap for live updates");
        }

        if (islandControls != null) {
            boolean music = "music".equals(islandKind);
            islandControls.setVisibility(islandExpanded ? View.VISIBLE : View.GONE);
            if (islandPrev != null) islandPrev.setVisibility(music ? View.VISIBLE : View.GONE);
            if (islandNext != null) islandNext.setVisibility(music ? View.VISIBLE : View.GONE);
            boolean timer = "timer".equals(islandKind);
            if (islandPlayPause != null) {
                islandPlayPause.setVisibility(music || timer ? View.VISIBLE : View.GONE);
                if (music) {
                    islandPlayPause.setImageResource(
                            state.musicPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
                } else if (timer) {
                    islandPlayPause.setImageResource(
                            state.timerRunning ? R.drawable.ic_pause : R.drawable.ic_play);
                }
            }
            boolean notif = "notification".equals(islandKind);
            if (islandReply != null) {
                islandReply.setVisibility(notif && state.notificationCanReply ? View.VISIBLE : View.GONE);
            }
            if (islandDismiss != null) {
                islandDismiss.setVisibility(notif ? View.VISIBLE : View.GONE);
            }
            if (!notif && islandReplyRow != null
                    && islandReplyRow.getVisibility() == View.VISIBLE) {
                islandReplyRow.setVisibility(View.GONE);
                setIslandFocusable(false);
            }
            boolean musicSeek = music && state.seekFraction >= 0;
            if (islandSeekRow != null) {
                islandSeekRow.setVisibility(
                        islandExpanded && musicSeek ? View.VISIBLE : View.GONE);
            }
            if (islandSeek != null && musicSeek && !islandSeeking) {
                islandSeek.setProgress(Math.round(state.seekFraction * 1000));
            }
            if (islandCustomRow != null) {
                boolean showCustom = islandExpanded && music
                        && state.customActionLabels != null && !state.customActionLabels.isEmpty();
                islandCustomRow.setVisibility(showCustom ? View.VISIBLE : View.GONE);
                if (showCustom) refreshCustomActions(state.customActionLabels);
            }
        }
        scheduleIslandMerge();
    }

    private void showArt(android.graphics.Bitmap art) {
        if (islandArt == null) return;
        if (art != null) {
            islandArt.setImageBitmap(art);
            islandArt.setVisibility(View.VISIBLE);
            islandIcon.setVisibility(View.GONE);
        } else {
            islandArt.setVisibility(View.GONE);
            islandIcon.setVisibility(View.VISIBLE);
        }
    }

    private String appendStatus(String line, String status) {
        if (TextUtils.isEmpty(status)) return line;
        return TextUtils.isEmpty(line) ? status : line + " · " + status;
    }

    private void updateBattery(Intent intent) {
        if (intent == null) return;
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level >= 0 && scale > 0) batteryPercent = Math.round(level * 100f / scale);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
    }

    private void openTarget() {
        if (!TextUtils.isEmpty(islandPackage)) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(islandPackage);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { startActivity(launch); return; } catch (RuntimeException ignored) { }
            }
        }
        if ("charging".equals(islandKind) || "battery".equals(islandKind)) {
            try {
                startActivity(new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException ignored) { }
        }
    }

    private void removeIsland() {
        if (wm != null && island != null && island.getParent() != null) {
            try { wm.removeView(island); } catch (RuntimeException ignored) { }
        }
        island = null;
    }
}
