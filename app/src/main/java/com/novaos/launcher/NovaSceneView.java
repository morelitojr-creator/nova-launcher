package com.novaos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * Draws one {@link NovaScene}. Runs only while the view is on screen and the window is visible,
 * at the scene's own low frame rate (halved in battery saver, a single still frame in potato mode).
 * Touch is only consumed when {@link #setInteractive(boolean)} is on, so home gestures keep working.
 */
final class NovaSceneView extends View {
    private final NovaScene scene;
    private final NovaScene.Env env = new NovaScene.Env();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean interactive;
    private boolean running;
    private boolean wantRun = true;
    private long startMs = SystemClock.uptimeMillis();
    private long lastMs;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            invalidate();
            handler.postDelayed(this, interval());
        }
    };

    NovaSceneView(Context context, NovaScene scene) {
        super(context);
        this.scene = scene;
        env.density = context.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setContentDescription(scene.name);
    }

    NovaScene scene() { return scene; }

    void setInteractive(boolean on) { interactive = on; if (!on) env.down = false; }

    /** Host can freeze the scene (drawer up, screen off) without detaching it. */
    void setActive(boolean active) {
        wantRun = active;
        refreshRunning();
    }

    private long interval() {
        int fps = scene.fps;
        try {
            int override = getContext().getSharedPreferences("nova_home", android.content.Context.MODE_PRIVATE)
                    .getInt("scene_fps", 0);
            if (override > 0) fps = override;
        } catch (RuntimeException ignored) { }
        if (Motion.isPowerSaver()) fps = Math.max(1, fps / 2);
        fps = Math.max(5, Math.min(60, fps));
        return Math.max(16L, 1000L / fps);
    }

    private void refreshRunning() {
        boolean should = wantRun && isShown() && getWindowVisibility() == VISIBLE
                && !Motion.potatoOn(getContext());
        if (should && !running) {
            running = true;
            lastMs = SystemClock.uptimeMillis();
            handler.post(tick);
        } else if (!should && running) {
            running = false;
            handler.removeCallbacks(tick);
        }
        if (!should) invalidate(); // one still frame
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); refreshRunning(); }
    @Override protected void onDetachedFromWindow() {
        running = false;
        handler.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }
    @Override protected void onWindowVisibilityChanged(int v) { super.onWindowVisibilityChanged(v); refreshRunning(); }
    @Override protected void onVisibilityChanged(View changed, int v) { super.onVisibilityChanged(changed, v); refreshRunning(); }

    @Override protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (now - lastMs) / 1000f);
        lastMs = now;
        env.w = getWidth();
        env.h = getHeight();
        env.dt = dt;
        env.t = (now - startMs) / 1000f;
        env.refresh(getContext(), System.currentTimeMillis());
        if (scene.bg != 0) canvas.drawColor(scene.bg);
        for (int i = 0; i < scene.layers.size(); i++) {
            scene.layers.get(i).draw(canvas, env);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        if (!interactive) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                env.tx = ev.getX(); env.ty = ev.getY(); env.down = true;
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                env.down = false;
                return true;
            default:
                return true;
        }
    }

    /** Asks fish layers to breed the closest adult pair (points-free). */
    void breed() { env.breedSeq++; }

    /** Lays an egg at a point (shop purchase); hatches into a baby fish. */
    void layEgg(float x, float y) {
        env.eggX = x;
        env.eggY = y;
        env.eggSeq++;
    }

    /** Drops food at a point (immersive Feed button); fish layers react. */
    void feed(float x, float y) {
        env.foodX = x;
        env.foodY = y;
        env.foodSeq++;
    }

    /** Feeds touch from a parent that owns the gesture (immersive mode over the whole home). */
    void feedTouch(float x, float y, boolean down) {
        env.tx = x; env.ty = y; env.down = down;
    }
}
