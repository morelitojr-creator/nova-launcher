package com.novaos.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;

/** iOS-style continuous-corner (superellipse) app icon shape. */
final class IconShape {
    private IconShape() { }

    /** Superellipse path filling a size x size square. */
    static Path squircle(float left, float top, float size) {
        final float n = 5f;
        final int steps = 72;
        float r = size / 2f, cx = left + r, cy = top + r;
        Path p = new Path();
        for (int i = 0; i <= steps; i++) {
            double t = Math.PI * 2 * i / steps;
            double c = Math.cos(t), s = Math.sin(t);
            float x = (float) (cx + r * Math.signum(c) * Math.pow(Math.abs(c), 2.0 / n));
            float y = (float) (cy + r * Math.signum(s) * Math.pow(Math.abs(s), 2.0 / n));
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
        p.close();
        return p;
    }

    /** Renders an adaptive icon edge to edge inside the squircle; null for other drawables. */
    static Bitmap fromAdaptive(Drawable source, int size) {
        if (!(source instanceof AdaptiveIconDrawable)) return null;
        AdaptiveIconDrawable ad = (AdaptiveIconDrawable) source;
        Drawable bg = ad.getBackground(), fg = ad.getForeground();
        if (bg == null && fg == null) return null;
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.clipPath(squircle(0, 0, size));
        int pad = Math.round(size * 0.25f);
        Paint fill = new Paint();
        fill.setColor(0xFF1B1C20);
        cv.drawRect(0, 0, size, size, fill);
        for (Drawable d : new Drawable[]{bg, fg}) {
            if (d == null) continue;
            d.setBounds(-pad, -pad, size + pad, size + pad);
            d.draw(cv);
        }
        // glass finish: soft top sheen + hairline rim
        Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        sheen.setShader(new android.graphics.LinearGradient(0, 0, 0, size * 0.55f,
                0x40FFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, size, size, sheen);
        return out;
    }
}
