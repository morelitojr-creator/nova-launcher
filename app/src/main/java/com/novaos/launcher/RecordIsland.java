package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Second island shown while the screen is being recorded. It pinches off the side of the
 * Dynamic Island like a drop of liquid and holds the timer, pause/resume and stop.
 *
 * It follows the main island live: beside it while the island is a pill or sits in the
 * bezel, folded back into it while the island is expanded (the expanded island carries its
 * own record row), and gone while the island is hidden or Quick Controls is open.
 */
final class RecordIsland {
    private static RecordIsland current;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static void show(Context context) {
        MAIN.post(() -> {
            if (current != null) return;
            Context app = context.getApplicationContext();
            if (!Settings.canDrawOverlays(app)) return;
            RecordIsland island = new RecordIsland(app);
            if (island.attach()) current = island;
        });
    }

    static void hide() {
        MAIN.post(() -> {
            RecordIsland island = current;
            current = null;
            if (island != null) island.close();
        });
    }

    private final Context context;
    private final WindowManager wm;
    private final int gap;
    private final int pillW;
    private final int pillH;
    private final Goo goo;
    private WindowManager.LayoutParams gooLp;
    private LinearLayout controls;
    private WindowManager.LayoutParams controlsLp;
    private TextView timer;
    private ImageView dot;
    private ImageView pauseIcon;

    private boolean attached;
    private boolean closing;
    private float sep;
    private float exit;
    private boolean exitSlide;
    private float sepTarget = -1f;
    private ValueAnimator anim;
    private boolean controlsShown;
    private int appliedX = Integer.MIN_VALUE;
    private int appliedY = Integer.MIN_VALUE;
    private int lastWantX = Integer.MIN_VALUE;
    private int lastWantY = Integer.MIN_VALUE;
    private long unstableAt;
    private long lastLabelAt;
    private Rect lastRect;
    private boolean leftSide;
    private int fillColor = NovaTheme.SURFACE;

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (!attached) return;
            step();
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private RecordIsland(Context c) {
        context = c;
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        gap = dp(12);
        pillH = dp(36);
        pillW = dp(150);
        goo = new Goo(c);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                context.getResources().getDisplayMetrics()));
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private boolean attach() {
        if (wm == null) return false;
        controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(dp(12), 0, dp(4), 0);

        dot = new ImageView(context);
        dot.setImageResource(R.drawable.ic_record);
        dot.setColorFilter(0xFFFF4D4D, android.graphics.PorterDuff.Mode.SRC_IN);
        controls.addView(dot, new LinearLayout.LayoutParams(dp(14), dp(14)));

        timer = new TextView(context);
        timer.setTextColor(NovaTheme.TEXT);
        timer.setTextSize(13f);
        timer.setTypeface(NovaType.strong());
        timer.setText(ScreenRecordService.elapsedLabel());
        timer.setMinWidth(dp(40));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(8);
        tlp.rightMargin = dp(6);
        controls.addView(timer, tlp);

        FrameLayout pauseBtn = circleButton();
        pauseIcon = new ImageView(context);
        pauseIcon.setImageResource(R.drawable.ic_pause);
        pauseIcon.setColorFilter(NovaTheme.TEXT, android.graphics.PorterDuff.Mode.SRC_IN);
        pauseBtn.addView(pauseIcon, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        pauseBtn.setContentDescription("Pause recording");
        pauseBtn.setOnClickListener(v -> ScreenRecordService.togglePause(context));
        controls.addView(pauseBtn, new LinearLayout.LayoutParams(dp(30), dp(30)));

        FrameLayout stopBtn = circleButton();
        View square = new View(context);
        GradientDrawable sq = new GradientDrawable();
        sq.setColor(0xFFFF6B6B);
        sq.setCornerRadius(dp(2));
        square.setBackground(sq);
        stopBtn.addView(square, new FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER));
        stopBtn.setContentDescription("Stop recording");
        stopBtn.setOnClickListener(v -> ScreenRecordService.stop(context));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(30), dp(30));
        slp.leftMargin = dp(4);
        controls.addView(stopBtn, slp);
        controls.setAlpha(0f);

        // Drawing window: fixed, full width, never takes touches (same trick as the island).
        gooLp = new WindowManager.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        gooLp.gravity = Gravity.TOP | Gravity.LEFT;

        // Controls window: pill-sized, moved only once the island has settled.
        controlsLp = new WindowManager.LayoutParams(pillW, pillH, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        controlsLp.gravity = Gravity.TOP | Gravity.LEFT;
        controlsLp.x = -pillW * 2;
        controlsLp.y = 0;

        try {
            wm.addView(goo, gooLp);
            wm.addView(controls, controlsLp);
        } catch (RuntimeException e) {
            try { wm.removeView(goo); } catch (RuntimeException ignored) { }
            return false;
        }
        attached = true;
        Choreographer.getInstance().postFrameCallback(frame);
        return true;
    }

    private FrameLayout circleButton() {
        FrameLayout f = new FrameLayout(context);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x26FFFFFF);
        f.setBackground(bg);
        f.setClickable(true);
        Motion.applyPressSoft(f);
        return f;
    }

    /** One tick: read the island, steer the separation, keep the controls window in step. */
    private void step() {
        long now = SystemClock.uptimeMillis();
        Rect r = IslandOverlayService.islandBounds();
        boolean expanded = IslandOverlayService.islandIsExpanded();
        if (r != null) lastRect = r;
        float want = (!closing && r != null && !expanded) ? 1f : 0f;
        if (want != sepTarget) {
            sepTarget = want;
            exitSlide = expanded;
            animateTo(want);
            IslandOverlayService.setRecordShift(want == 1f ? (gap + pillW) / 2f : 0f);
        }

        int sw = context.getResources().getDisplayMetrics().widthPixels;
        if (r != null) leftSide = r.right + gap + pillW > sw && r.left - gap - pillW >= 0;

        if (now - lastLabelAt > 400L) {
            lastLabelAt = now;
            fillColor = context.getSharedPreferences(IslandOverlayService.PREFS,
                    Context.MODE_PRIVATE).getBoolean("island_solid", false)
                    ? 0xFF000000 : NovaTheme.SURFACE;
            timer.setText(ScreenRecordService.elapsedLabel());
            boolean paused = ScreenRecordService.isPaused();
            pauseIcon.setImageResource(paused ? R.drawable.ic_play : R.drawable.ic_pause);
            pauseIcon.setContentDescription(paused ? "Resume recording" : "Pause recording");
            dot.setAlpha(paused ? 0.35f : (now / 500 % 2 == 0 ? 1f : 0.45f));
        }

        // Controls follow the pill, but only once the island has stopped moving.
        boolean pillWanted = want == 1f && r != null;
        int wantX = Integer.MIN_VALUE;
        int wantY = Integer.MIN_VALUE;
        if (pillWanted) {
            wantX = leftSide ? r.left - gap - pillW : r.right + gap;
            wantY = r.centerY() - pillH / 2;
        }
        if (!pillWanted || wantX != lastWantX || wantY != lastWantY) {
            unstableAt = now;
            lastWantX = wantX;
            lastWantY = wantY;
            if (controlsShown && (!pillWanted || wantX != appliedX || wantY != appliedY)) {
                showControls(false);
            }
        }
        if (pillWanted && sep >= 0.9f && now - unstableAt >= 140L) {
            if (wantX != appliedX || wantY != appliedY) {
                appliedX = wantX;
                appliedY = wantY;
                controlsLp.x = wantX;
                controlsLp.y = wantY;
                try { wm.updateViewLayout(controls, controlsLp); } catch (RuntimeException ignored) { }
            }
            if (!controlsShown) showControls(true);
        }
        goo.invalidate();

        if (closing && sep <= 0.01f) finish();
    }

    private void showControls(boolean show) {
        controlsShown = show;
        controlsLp.flags = show
                ? controlsLp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                : controlsLp.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { wm.updateViewLayout(controls, controlsLp); } catch (RuntimeException ignored) { }
        controls.animate().cancel();
        controls.animate().alpha(show ? 1f : 0f).setDuration(show ? 200L : 110L).start();
    }

    private void animateTo(float target) {
        if (anim != null) anim.cancel();
        boolean enable = ValueAnimator.areAnimatorsEnabled();
        if (target > 0f) {
            // Liquid drop: pinches off the island with an overshoot.
            if (exit > 0f) sep = 0f;
            exit = 0f;
            anim = ValueAnimator.ofFloat(sep, target);
            anim.setDuration(enable ? 820L : 1L);
            anim.setInterpolator(new OvershootInterpolator(0.9f));
            anim.addUpdateListener(a -> sep = (float) a.getAnimatedValue());
            anim.start();
            return;
        }
        if (sep <= 0.01f) {
            sep = 0f;
            return;
        }
        if (!exitSlide) {
            // Absorbed: wind-up on its thread, then it snaps into the island.
            anim = ValueAnimator.ofFloat(sep, 0f);
            anim.setDuration(enable ? 560L : 1L);
            anim.setInterpolator(new AccelerateDecelerateInterpolator());
            anim.addUpdateListener(a -> sep = (float) a.getAnimatedValue());
            anim.start();
            return;
        }
        // Island expanding (seek): the pill slides off toward the screen edge.
        final boolean[] cancelled = {false};
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(enable ? (exitSlide ? 340L : 220L) : 1L);
        anim.setInterpolator(new android.view.animation.AccelerateInterpolator(1.6f));
        anim.addUpdateListener(a -> exit = (float) a.getAnimatedValue());
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationCancel(android.animation.Animator animation) {
                cancelled[0] = true;
            }
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (cancelled[0]) return;
                sep = 0f;
                exit = 0f;
            }
        });
        anim.start();
    }

    private void close() {
        if (!attached || closing) return;
        closing = true;
        if (controlsShown) showControls(false);
    }

    private void finish() {
        if (!attached) return;
        attached = false;
        IslandOverlayService.setRecordShift(0f);
        Choreographer.getInstance().removeFrameCallback(frame);
        if (anim != null) anim.cancel();
        try { wm.removeView(controls); } catch (RuntimeException ignored) { }
        try { wm.removeView(goo); } catch (RuntimeException ignored) { }
    }

    /** Draws the pill and the liquid neck that links it to the island while it separates. */
    private final class Goo extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        Goo(Context c) {
            super(c);
        }

        @Override protected void onDraw(Canvas canvas) {
            float p = sep;
            Rect r = lastRect;
            if (p <= 0.01f || r == null) return;
            paint.setColor(fillColor);
            paint.setStyle(Paint.Style.FILL);
            if (exit > 0f) paint.setAlpha(Math.round(255 * (1f - (exitSlide ? 0.9f : 1f) * exit)));

            canvas.save();
            canvas.translate(leftSide ? r.left : r.right, r.centerY());
            if (leftSide) canvas.scale(-1f, 1f);
            if (exit > 0f && exitSlide) {
                float dist = context.getResources().getDisplayMetrics().widthPixels * 0.5f + pillW;
                canvas.translate(exit * dist, 0f);
            }

            float hi = r.height();
            // Pill: starts as a small bead inside the island edge, squashed, then fills out.
            boolean absorbingShape = sepTarget == 0f && !exitSlide;
            float h;
            float w;
            if (absorbingShape) {
                // Drawn in like liquid: full height all the way, the trailing end
                // pulls in toward the island until only a bead is left to merge.
                h = pillH;
                float squeeze = Math.max(0f, Math.min(1f, (p - 0.15f) / 0.6f));
                w = pillH + (pillW - pillH) * squeeze;
            } else {
                float rise = Math.min(1f, p * 1.8f);
                h = pillH * (0.4f + 0.6f * rise);
                float grow = Math.max(0f, Math.min(1f, (p - 0.12f) / 0.88f));
                w = pillH * 0.8f + (pillW - pillH * 0.8f) * grow;
            }
            float left = -pillH * 0.6f + (gap + pillH * 0.6f) * p;
            rect.set(left, -h / 2f, left + w, h / 2f);
            canvas.drawRoundRect(rect, h / 2f, h / 2f, paint);

            // Neck: a bulge from the island's straight edge that thins out and snaps.
            float d = left;
            boolean absorbing = sepTarget == 0f && !exitSlide;
            float breakAt = gap * (absorbing ? 1.9f : 0.92f);
            if (d < breakAt) {
                float t0 = Math.min(hi, h) * 0.42f;
                float thin = d <= 0f ? 1f : (float) Math.pow(1f - d / breakAt, 1.05f);
                float waist = t0 * thin;
                float ctl = Math.max(0f, 2f * waist - t0);
                float x0 = -Math.min(hi, r.width()) * 0.5f;
                float x1 = left + h * 0.5f;
                float mid = (x0 + x1) / 2f;
                path.reset();
                path.moveTo(x0, -t0);
                path.quadTo(mid, -ctl, x1, -t0);
                path.lineTo(x1, t0);
                path.quadTo(mid, ctl, x0, t0);
                path.close();
                canvas.drawPath(path, paint);
            }

            // Surface ripple on the island edge as the drop leaves or is swallowed.
            float edge = Math.max(0f, Math.min(1f, p / 0.42f));
            if (p < 0.42f) {
                float bump = (float) Math.sin(Math.PI * edge);
                float br = Math.min(hi, pillH) * 0.5f * (0.25f + 0.75f * bump);
                canvas.drawCircle(br * 0.35f, 0f, br, paint);
            }
            canvas.restore();
        }
    }
}
