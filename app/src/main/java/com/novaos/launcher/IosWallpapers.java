package com.novaos.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;

/** Procedural iOS-style gradient-mesh wallpapers (no bundled images). */
final class IosWallpapers {
    static final String[] NAMES = {"Glass", "Sunset", "Aurora", "Bloom", "Graphite", "Ocean"};

    // base, then 4 blobs: colour, x, y (fractions), radius (fraction of the long side)
    private static final int[] BASE = {0xFF0A1B4A, 0xFF2B0B3F, 0xFF03151B, 0xFF1D1030, 0xFF0D0E12, 0xFF021A33};
    private static final int[][] BLOB = {
            {0xFF3D7BFF, 0xFF9B5CFF, 0xFFFF5C8A, 0xFF29D3E0},
            {0xFFFF7A45, 0xFFFF4D8D, 0xFF7A3CFF, 0xFFFFC15C},
            {0xFF00E0A4, 0xFF2B6BFF, 0xFF8B5CFF, 0xFF00B8D9},
            {0xFFFF9ACB, 0xFFB388FF, 0xFF6EC5FF, 0xFFFFD6A5},
            {0xFF3A3F4B, 0xFF5A6070, 0xFF2A2D36, 0xFF7A8296},
            {0xFF0E7AFE, 0xFF00C2FF, 0xFF1B4DB3, 0xFF7CE0FF}};
    private static final float[][] POS = {
            {0.22f, 0.20f, 0.70f}, {0.78f, 0.30f, 0.62f}, {0.55f, 0.85f, 0.72f}, {0.12f, 0.78f, 0.55f}};

    private IosWallpapers() { }

    static Bitmap make(int index, int w, int h) {
        index = Math.max(0, Math.min(NAMES.length - 1, index));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(BASE[index]);
        float side = Math.max(w, h);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        for (int i = 0; i < 4; i++) {
            int c = BLOB[index][i];
            float cx = POS[i][0] * w, cy = POS[i][1] * h, r = POS[i][2] * side;
            p.setShader(new RadialGradient(cx, cy, r,
                    new int[]{(c & 0xFFFFFF) | 0xE6000000, (c & 0xFFFFFF) | 0x66000000, c & 0xFFFFFF},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            cv.drawRect(0, 0, w, h, p);
        }
        // faint diagonal sheen, like light across glass
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0x22FFFFFF, 0x00FFFFFF, 0x14FFFFFF}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, h, p);
        return bmp;
    }
}
