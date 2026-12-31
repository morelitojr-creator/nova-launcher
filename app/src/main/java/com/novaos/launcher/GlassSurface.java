package com.novaos.launcher;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.Path;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.view.View;

/** Liquid-glass pane: blurred wallpaper behind it, cool tint, top sheen and a bright rim. */
final class GlassSurface extends Drawable {
    private final View host;
    private final float radius;
    private final Paint fill = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF box = new RectF();
    private final int[] loc = new int[2];
    private final int[] rootLoc = new int[2];
    private int lastW = -1, lastH = -1;

    GlassSurface(View host, float radiusDp) {
        this.host = host;
        this.radius = NovaTheme.dp(host.getContext(), radiusDp);
        ColorMatrix sat = new ColorMatrix();
        sat.setSaturation(1.5f);
        fill.setColorFilter(new ColorMatrixColorFilter(sat));
        tint.setColor(0x26FFFFFF);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(NovaTheme.dp(host.getContext(), 1));
        GlassBackdrop.register(this);
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;
        box.set(b);
        if (lastW != b.width() || lastH != b.height()) {
            lastW = b.width(); lastH = b.height();
            sheen.setShader(new LinearGradient(0, b.top, 0, b.top + b.height() * 0.6f,
                    0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            rim.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                    new int[]{0xB3FFFFFF, 0x33FFFFFF, 0x66FFFFFF}, new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
        }
        clip.reset();
        clip.addRoundRect(box, radius, radius, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clip);
        android.graphics.Bitmap bd = GlassBackdrop.bitmap();
        if (bd != null && host.getRootView() != null) {
            host.getLocationInWindow(loc);
            host.getRootView().getLocationInWindow(rootLoc);
            int x = loc[0] - rootLoc[0], y = loc[1] - rootLoc[1];
            Rect src = new Rect(x / GlassBackdrop.SCALE, y / GlassBackdrop.SCALE,
                    (x + b.width()) / GlassBackdrop.SCALE + 1, (y + b.height()) / GlassBackdrop.SCALE + 1);
            canvas.drawBitmap(bd, src, b, fill);
        } else {
            canvas.drawColor(0x40101820);
        }
        canvas.drawRect(box, tint);
        canvas.drawRect(box, sheen);
        canvas.restoreToCount(save);
        box.inset(rim.getStrokeWidth() / 2f, rim.getStrokeWidth() / 2f);
        canvas.drawRoundRect(box, radius, radius, rim);
    }

    GlassSurface tint(int argb) { tint.setColor(argb); return this; }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
