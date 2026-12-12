package com.novaos.launcher;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;

/**
 * "Shima" glass: frosted dark surfaces, one consistent light source and layered soft shadows.
 * Every NOVA window, card, pill and dock draws from here so elevation stays consistent.
 */
final class NovaTheme {
    static final int BG = 0xFF05070C;          // deepest background
    static final int SURFACE = 0xFF121826;     // opaque fallback surface
    static final int TEXT = 0xFFF4F7FC;
    static final int DIM = 0xFF9BA7BE;
    static final int ACCENT = 0xFF7AA2FF;
    static final int ACCENT_2 = 0xFFB98CFF;

    // Glass recipe: cool blue-black, brighter at the top edge like light hitting frosted glass.
    private static final int GLASS_TOP = 0xE6252F42;
    private static final int GLASS_BOTTOM = 0xE60A0E17;
    private static final int GLASS_STROKE = 0x5CD7E8FF;
    private static final int GLASS_STROKE_STRONG = 0x99D7E8FF;

    private NovaTheme() { }

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    static GradientDrawable glass(Context context, float radiusDp) {
        return glass(context, radiusDp, GLASS_TOP, GLASS_BOTTOM, GLASS_STROKE, 1);
    }

    static GradientDrawable glassStrong(Context context, float radiusDp) {
        return glass(context, radiusDp, 0xF22E394F, 0xF20B1019, GLASS_STROKE_STRONG, 1);
    }

    static GradientDrawable glass(Context context, float radiusDp, int top, int bottom,
                                  int strokeColor, int strokeDp) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        drawable.setCornerRadius(dp(context, radiusDp));
        drawable.setStroke(dp(context, strokeDp), strokeColor);
        return drawable;
    }

    static GradientDrawable pill(Context context, float radiusDp, int color, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radiusDp));
        drawable.setStroke(dp(context, 1), strokeColor);
        return drawable;
    }

    /** Accent wash used for selected states and the island's inner glow. */
    static GradientDrawable accentWash(Context context, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0x337AA2FF, 0x22B98CFF, 0x0D000000});
        drawable.setCornerRadius(dp(context, radiusDp));
        drawable.setStroke(dp(context, 1), 0x557AA2FF);
        return drawable;
    }

    /** Soft layered elevation; the background's rounded outline supplies the shadow shape. */
    static void elevate(View view, Context context, float elevationDp) {
        view.setElevation(dp(context, elevationDp));
        view.setClipToOutline(false);
    }
}
