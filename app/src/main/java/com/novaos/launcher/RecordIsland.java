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
import android.provider.Settings;
import android.util.TypedValue;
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
            if (island != null) island.detach();
        });
    }

    private final Context context;
    private final WindowManager wm;
    private final float density;
    private final Goo goo;
    private WindowManager.LayoutParams lp;
    private LinearLayout content;
    private TextView timer;
    private ImageView dot;
    private ImageView pauseIcon;
    private boolean attached;
    private boolean closing;
    private ValueAnimator anim;
    private int screenW;

    private final int overlap;
    private final int gap;
    private final int pillW;
    private final int pillH;
    private final int viewW;
    private final int viewH;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!attached) return;
            timer.setText(ScreenRecordService.elapsedLabel());
            boolean paused = ScreenRecordService.isPaused();
            pauseIcon.setImageResource(paused ? R.drawable.ic_play : R.drawable.ic_pause);
            pauseIcon.setContentDescription(paused ? "Resume recording" : "Pause recording");
            dot.setAlpha(paused ? 0.35f : (System.currentTimeMillis() / 500 % 2 == 0 ? 1f : 0.45f));
            place();
            MAIN.postDelayed(this, 400L);
        }
    };

    private RecordIsland(Context c) {
        context = c;
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        density = c.getResources().getDisplayMetrics().density;
        overlap = dp(18);
        gap = dp(12);
        pillH = dp(36);
        pillW = dp(150);
        viewW = overlap + gap + pillW + dp(8);
        viewH = pillH + dp(10);
        goo = new Goo(c);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                context.getResources().getDisplayMetrics()));
    }

    private int fill() {
        boolean solid = context.getSharedPreferences(IslandOverlayService.PREFS,
                Context.MODE_PRIVATE).getBoolean("island_solid", false);
        return solid ? 0xFF000000 : NovaTheme.SURFACE;
    }

    private boolean attach() {
        if (wm == null) return false;
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(12), 0, dp(4), 0);
        content.setAlpha(0f);

        dot = new ImageView(context);
        dot.setImageResource(R.drawable.ic_record);
        dot.setColorFilter(0xFFFF4D4D, android.graphics.PorterDuff.Mode.SRC_IN);
        content.addView(dot, new LinearLayout.LayoutParams(dp(14), dp(14)));

        timer = new TextView(context);
        timer.setTextColor(NovaTheme.TEXT);
        timer.setTextSize(13f);
        timer.setTypeface(NovaType.strong());
        timer.setText(ScreenRecordService.elapsedLabel());
        timer.setMinWidth(dp(40));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(8);
        tlp.rightMargin = dp(6);
        content.addView(timer, tlp);

        View spacer = new View(context);
        content.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        FrameLayout pauseBtn = circleButton();
        pauseIcon = new ImageView(context);
        pauseIcon.setImageResource(R.drawable.ic_pause);
        pauseIcon.setColorFilter(NovaTheme.TEXT, android.graphics.PorterDuff.Mode.SRC_IN);
        pauseBtn.addView(pauseIcon, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        pauseBtn.setContentDescription("Pause recording");
        pauseBtn.setOnClickListener(v -> ScreenRecordService.togglePause(context));
        content.addView(pauseBtn, new LinearLayout.LayoutParams(dp(30), dp(30)));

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
        content.addView(stopBtn, slp);

        goo.addView(content, new FrameLayout.LayoutParams(pillW, pillH));

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(viewW, viewH, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        place();
        try {
            wm.addView(goo, lp);
        } catch (RuntimeException e) {
            return false;
        }
        attached = true;
        goo.setSeparation(0f);
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(ValueAnimator.areAnimatorsEnabled() ? 720L : 1L);
        anim.setInterpolator(new OvershootInterpolator(0.8f));
        anim.addUpdateListener(a -> goo.setSeparation((float) a.getAnimatedValue()));
        anim.start();
        MAIN.post(tick);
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

    /** Sits to the right of the island, vertically centred on it. */
    private void place() {
        if (lp == null) return;
        int sw = context.getResources().getDisplayMetrics().widthPixels;
        Rect r = IslandOverlayService.islandBounds();
        int right;
        int cy;
        if (r != null) {
            right = r.right;
            cy = r.centerY();
        } else {
            right = sw / 2 + dp(60);
            cy = dp(24);
        }
        int x = Math.max(0, Math.min(sw - viewW, right - overlap));
        int y = Math.max(0, cy - viewH / 2);
        if (lp.x != x || lp.y != y) {
            lp.x = x;
            lp.y = y;
            if (attached) {
                try { wm.updateViewLayout(goo, lp); } catch (RuntimeException ignored) { }
            }
        }
        screenW = sw;
    }

    private void detach() {
        if (!attached || closing) return;
        closing = true;
        MAIN.removeCallbacks(tick);
        if (anim != null) anim.cancel();
        float from = goo.sep;
        anim = ValueAnimator.ofFloat(from, 0f);
        anim.setDuration(ValueAnimator.areAnimatorsEnabled() ? 380L : 1L);
        anim.setInterpolator(new AccelerateDecelerateInterpolator());
        anim.addUpdateListener(a -> goo.setSeparation((float) a.getAnimatedValue()));
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                remove();
            }
        });
        anim.start();
    }

    private void remove() {
        attached = false;
        try { wm.removeView(goo); } catch (RuntimeException ignored) { }
    }

    /** Draws the pill and the liquid neck that links it to the island while it separates. */
    private final class Goo extends FrameLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        float sep;

        Goo(Context c) {
            super(c);
            setWillNotDraw(false);
        }

        void setSeparation(float p) {
            sep = p;
            float appear = Math.max(0f, Math.min(1f, (p - 0.72f) / 0.28f));
            content.setAlpha(appear);
            content.setScaleX(0.9f + 0.1f * appear);
            content.setScaleY(0.9f + 0.1f * appear);
            content.setPivotX(0f);
            float e = Math.max(0f, p);
            float left = (overlap - pillH * 0.6f) + (gap + pillH * 0.6f) * e;
            content.setTranslationX(left);
            content.setTranslationY((viewH - pillH) / 2f);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            paint.setColor(fill());
            paint.setStyle(Paint.Style.FILL);
            float p = Math.max(0f, sep);
            float cy = viewH / 2f;
            float left = (overlap - pillH * 0.6f) + (gap + pillH * 0.6f) * p;
            float grow = Math.max(0f, Math.min(1f, (p - 0.15f) / 0.85f));
            float w = pillH + (pillW - pillH) * grow;
            rect.set(left, cy - pillH / 2f, left + w, cy + pillH / 2f);
            canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, paint);

            float a = overlap;
            float d = left - a;
            float breakAt = gap * 0.85f;
            if (d > 0f && d < breakAt) {
                float t0 = dp(7);
                float waist = t0 * (float) Math.pow(1f - d / breakAt, 1.3f);
                float ctl = Math.max(0f, 2f * waist - t0);
                float x0 = a - dp(5);
                float x1 = left + dp(6);
                float mid = (x0 + x1) / 2f;
                path.reset();
                path.moveTo(x0, cy - t0);
                path.quadTo(mid, cy - ctl, x1, cy - t0);
                path.lineTo(x1, cy + t0);
                path.quadTo(mid, cy + ctl, x0, cy + t0);
                path.close();
                canvas.drawPath(path, paint);
            }
        }
    }
}
