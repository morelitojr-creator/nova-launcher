package com.novaos.launcher;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.TypedValue;
import android.view.View;

/**
 * Liquid Glass. Panes are genuinely translucent so the wallpaper and app content show
 * through, with a corner specular spot, a bright rim, a beveled inner edge and a faint
 * bounce glow along the bottom. One light direction, one radius scale, one shadow scale.
 */
final class NovaTheme {
    static final int BG = 0xFF05070C;          // deepest background
    static final int SURFACE = 0xFF121826;     // opaque fallback surface
    static final int TEXT = 0xFFF4F7FC;
    static final int DIM = 0xFF9BA7BE;
    static final int ACCENT = 0xFF7AA2FF;
    static final int ACCENT_2 = 0xFFB98CFF;

    // Cool blue glass, low alpha: the wallpaper should read through the pane.
    private static final int GLASS_TOP = 0x7A2E4A7A;
    private static final int GLASS_MID = 0x5C16233A;
    private static final int GLASS_BOTTOM = 0x52101929;
    private static final int GLASS_TOP_STRONG = 0x8C35558A;
    private static final int GLASS_MID_STRONG = 0x7020334F;
    private static final int GLASS_BOTTOM_STRONG = 0x5C121B2C;

    // Readability-first pane for panels whose text sits over the bright home clock.
    private static final int PANEL_TOP = 0xE62B3B55;
    private static final int PANEL_MID = 0xD91A2436;
    private static final int PANEL_BOTTOM = 0xCC101724;

    private static final int RIM = 0x30FFFFFF;
    private static final int RIM_INNER = 0x12FFFFFF;

    private NovaTheme() { }

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    static Drawable glass(Context context, float radiusDp) {
        return pane(context, radiusDp, GLASS_TOP, GLASS_MID, GLASS_BOTTOM, 0x4D);
    }

    static Drawable glassStrong(Context context, float radiusDp) {
        return pane(context, radiusDp, GLASS_TOP_STRONG, GLASS_MID_STRONG, GLASS_BOTTOM_STRONG, 0x5A);
    }

    /** Stronger pane for sheets that carry dense text over the bright home screen. */
    static Drawable panel(Context context, float radiusDp) {
        return pane(context, radiusDp, PANEL_TOP, PANEL_MID, PANEL_BOTTOM, 0x3D);
    }

    private static Drawable pane(Context context, float radiusDp, int top, int mid, int bottom,
                                 int spotAlpha) {
        int radius = dp(context, radiusDp);

        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, mid, bottom});
        base.setCornerRadius(radius);
        base.setStroke(dp(context, 1), RIM);

        // Specular spot hugging the top-left corner, like light catching curved glass.
        GradientDrawable spot = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{spotAlpha, 0x14FFFFFF, 0x00FFFFFF});
        spot.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        spot.setGradientRadius(Math.max(dp(context, 40), radius * 3));
        spot.setGradientCenter(0.18f, -0.12f);
        spot.setCornerRadius(radius);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{base, spot});

        // Inner bevel: a hairline inset by 1dp reads as a polished glass edge.
        GradientDrawable bevel = new GradientDrawable();
        bevel.setColor(0x00000000);
        bevel.setCornerRadius(Math.max(0, radius - dp(context, 1)));
        bevel.setStroke(dp(context, 1), RIM_INNER);
        layers.addLayer(bevel);
        layers.setLayerInset(layers.getNumberOfLayers() - 1,
                dp(context, 1), dp(context, 1), dp(context, 1), dp(context, 1));

        // Bounce light refracted through the bottom edge.
        GradientDrawable bounce = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0x0FFFFFFF, 0x00FFFFFF});
        bounce.setCornerRadius(radius);
        layers.addLayer(bounce);
        layers.setLayerInset(layers.getNumberOfLayers() - 1,
                dp(context, 1), dp(context, 1), dp(context, 1), dp(context, 1));

        layers.setPadding(0, 0, 0, 0);
        return layers;
    }

    /** Small chip/cell surface: tint + rim + a touch of gloss, for tiles and icon wells. */
    static Drawable pill(Context context, float radiusDp, int color, int strokeColor) {
        int radius = dp(context, radiusDp);
        GradientDrawable base = new GradientDrawable();
        base.setColor(color);
        base.setCornerRadius(radius);
        base.setStroke(dp(context, 1), strokeColor);

        GradientDrawable spot = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x2EFFFFFF, 0x00FFFFFF});
        spot.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        spot.setGradientRadius(Math.max(dp(context, 24), radius * 2));
        spot.setGradientCenter(0.2f, -0.15f);
        spot.setCornerRadius(radius);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{base, spot});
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
}
