package com.novaos.launcher;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.TypedValue;
import android.view.View;

/**
 * Liquid Glass: translucent dark panes with a specular sheen sweeping from the top-left,
 * a bright rim light and a faint bounce glow along the bottom edge. Alpha is low enough
 * that the wallpaper and app content show through, which is what makes it read as glass
 * rather than a flat card. All surfaces share one light direction and one radius scale.
 */
final class NovaTheme {
    static final int BG = 0xFF05070C;          // deepest background
    static final int SURFACE = 0xFF121826;     // opaque fallback surface
    static final int TEXT = 0xFFF4F7FC;
    static final int DIM = 0xFF9BA7BE;
    static final int ACCENT = 0xFF7AA2FF;
    static final int ACCENT_2 = 0xFFB98CFF;

    // Transparent glass panes: cool blue-black, wallpaper visible through them.
    private static final int GLASS_TOP = 0x9E34435E;
    private static final int GLASS_MID = 0x8C1D2738;
    private static final int GLASS_BOTTOM = 0x80101624;
    private static final int GLASS_TOP_STRONG = 0xB03A4B69;
    private static final int GLASS_MID_STRONG = 0x9E202B3E;
    private static final int GLASS_BOTTOM_STRONG = 0x8C131B29;

    // Rim light: bright at the top edge where the light hits, softer all round.
    private static final int RIM = 0x8CFFFFFF;
    private static final int RIM_INNER = 0x24FFFFFF;

    // Specular sweep, top-left to bottom-right.
    private static final int SHEEN_A = 0x4DFFFFFF;
    private static final int SHEEN_B = 0x12FFFFFF;
    private static final int SHEEN_C = 0x00FFFFFF;

    private NovaTheme() { }

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    static Drawable glass(Context context, float radiusDp) {
        return pane(context, radiusDp, GLASS_TOP, GLASS_MID, GLASS_BOTTOM, 0.55f);
    }

    static Drawable glassStrong(Context context, float radiusDp) {
        return pane(context, radiusDp, GLASS_TOP_STRONG, GLASS_MID_STRONG, GLASS_BOTTOM_STRONG, 0.75f);
    }

    private static Drawable pane(Context context, float radiusDp, int top, int mid, int bottom,
                                 float sheenStrength) {
        int radius = dp(context, radiusDp);

        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, mid, bottom});
        base.setCornerRadius(radius);
        base.setStroke(dp(context, 1), RIM);

        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{scale(SHEEN_A, sheenStrength), scale(SHEEN_B, sheenStrength), SHEEN_C});
        sheen.setCornerRadius(radius);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{base, sheen});

        // Inner rim: a second hairline inset by 1dp gives the pane a beveled glass edge.
        GradientDrawable bevel = new GradientDrawable();
        bevel.setColor(0x00000000);
        bevel.setCornerRadius(Math.max(0, radius - dp(context, 1)));
        bevel.setStroke(dp(context, 1), RIM_INNER);
        layers.addLayer(bevel);
        layers.setLayerInset(layers.getNumberOfLayers() - 1,
                dp(context, 1), dp(context, 1), dp(context, 1), dp(context, 1));

        // Bounce light: light refracted through the bottom of the pane.
        GradientDrawable bounce = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0x1FFFFFFF, 0x00FFFFFF});
        bounce.setCornerRadius(radius);
        layers.addLayer(bounce);
        layers.setLayerInset(layers.getNumberOfLayers() - 1,
                dp(context, 1), dp(context, 1), dp(context, 1), dp(context, 1));

        layers.setPadding(0, 0, 0, 0);
        return layers;
    }

    /** Small chip/cell surface: tint + rim + sheen, used for grid tiles and icon wells. */
    static Drawable pill(Context context, float radiusDp, int color, int strokeColor) {
        int radius = dp(context, radiusDp);
        GradientDrawable base = new GradientDrawable();
        base.setColor(color);
        base.setCornerRadius(radius);
        base.setStroke(dp(context, 1), strokeColor);

        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0x33FFFFFF, 0x0AFFFFFF, 0x00FFFFFF});
        sheen.setCornerRadius(radius);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{base, sheen});
        layers.setPadding(0, 0, 0, 0);
        return layers;
    }

    /** Accent wash used for selected states and the island's inner glow. */
    static Drawable accentWash(Context context, float radiusDp) {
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

    private static int scale(int color, float factor) {
        int alpha = Math.round(((color >>> 24) & 0xFF) * factor);
        alpha = Math.max(0, Math.min(255, alpha));
        return (alpha << 24) | (color & 0x00FFFFFF);
    }
}
